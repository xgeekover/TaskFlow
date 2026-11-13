package com.taskflow.support.contract;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SchemaRegistryConfig;
import com.networknt.schema.dialect.Dialects;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * 계약 게이트 ③(응답 ⊆ 스키마)과 P-20(오퍼레이션별 허용 오류 코드) — 테스트 전략 §7, D-028·D-045·D-047.
 *
 * <p>요청(메서드·경로)으로 계약 오퍼레이션을 찾고, 응답이 그 오퍼레이션의 <b>그 상태 코드</b> 응답 정의를 지키는지 본다:
 * <ol>
 *   <li>상태 코드가 계약에 있다 — 정확한 코드, 없으면 범위({@code 4XX}), 없으면 {@code default}. 단 {@code default} 는 오류
 *       응답에만 쓴다(성공 상태가 {@code default} 로만 덮이면 계약에 없는 성공 응답이다).</li>
 *   <li>본문: 정의에 {@code content} 가 없으면 본문이 없어야 하고, 있으면 그 미디어 타입이어야 하며 본문이 스키마를 지켜야 한다 —
 *       networknt json-schema-validator 3.0.8, OpenAPI 3.1 방언(= JSON Schema 2020-12), <b>format 도 검사</b>(uuid·date-time·
 *       email·uri 등). 스키마는 계약 문서 안의 JSON 포인터로 읽어 {@code $ref} 가 문서 안에서 풀린다.</li>
 *   <li>problem 응답의 {@code code} 가 이 오퍼레이션·상태에 선언된 코드다(P-20): 응답 정의가 설명을 재정의했으면 그 설명의 백틱
 *       코드, 아니면 참조한 공통 응답(BadRequest 등) 설명의 코드 중 계약 {@code ErrorCode} 표의 "주요 발생" 열이 오퍼레이션을
 *       특정하지 않거나(공통) 이 오퍼레이션을 적은 것.</li>
 *   <li>응답 정의의 헤더(Set-Cookie 제외 — 설명용)가 있고 정수 스키마면 값이 그 범위다(예: 429 의 {@code Retry-After} ≥ 1).</li>
 * </ol>
 * 판정은 계약 파일만 읽는다 — 기대값을 테스트에 하드코딩하지 않는다. 자기 검증은 {@code contract.ResponseSchemaValidatorSelfTest}.
 */
public final class ContractValidator {

    static final String CONTRACT_IRI = "https://contract.taskflow.local/contracts/openapi.yaml";

    private static final Set<String> HTTP_METHODS = Set.of("get", "put", "post", "delete", "options", "head", "patch",
            "trace");
    private static final Pattern BACKTICK = Pattern.compile("`([^`]+)`");
    private static final Pattern CODE_NAME = Pattern.compile("[A-Z][A-Z0-9_]*");
    private static final Pattern OPERATION_NAME = Pattern.compile("[a-z][A-Za-z0-9]*");
    private static final String PROBLEM_JSON = "application/problem+json";

    private static volatile ContractValidator shared;

    private final JsonNode root;
    private final List<Operation> operations;
    private final Set<String> errorCodes;
    /** 코드 → "주요 발생" 열에 적힌 오퍼레이션 ID(비면 공통 — 어느 오퍼레이션에서나). */
    private final Map<String, Set<String>> codeOccurrences;
    /** 코드 → "HTTP" 열의 상태(코드마다 하나로 고정 — 계약 ErrorCode 설명). */
    private final Map<String, Integer> codeStatuses;
    private final SchemaRegistry registry;
    private final Map<String, Schema> schemas = new ConcurrentHashMap<>();
    private final JsonMapper json = JsonMapper.builder().build();

    /** 계약 오퍼레이션 하나. */
    public record Operation(String method, String path, String operationId, String pointer, Pattern pattern,
            int variables, JsonNode node) {
    }

    private ContractValidator(String yaml) {
        this.root = YAMLMapper.builder().build().readTree(yaml);
        this.operations = parseOperations(root);
        this.errorCodes = new TreeSet<>();
        root.path("components").path("schemas").path("ErrorCode").path("enum")
                .forEach(code -> errorCodes.add(code.asString()));
        Set<String> operationIds = new LinkedHashSet<>();
        operations.forEach(operation -> operationIds.add(operation.operationId()));
        String errorCodeTable = root.path("components").path("schemas").path("ErrorCode").path("description")
                .asString("");
        this.codeOccurrences = parseOccurrences(errorCodeTable, operationIds);
        this.codeStatuses = parseStatuses(errorCodeTable);
        this.registry = SchemaRegistry.withDefaultDialect(Dialects.getOpenApi31(), builder -> builder
                .schemas(Map.of(CONTRACT_IRI, yaml))
                .schemaRegistryConfig(SchemaRegistryConfig.builder().formatAssertionsEnabled(true).build()));
    }

    /** 정본 계약({@code taskflow.contract.path} — build.gradle 이 넘긴다). JVM 에서 한 번 읽는다. */
    public static ContractValidator shared() {
        ContractValidator current = shared;
        if (current == null) {
            synchronized (ContractValidator.class) {
                current = shared;
                if (current == null) {
                    Path path = Path.of(System.getProperty("taskflow.contract.path", "../../contracts/openapi.yaml"))
                            .toAbsolutePath().normalize();
                    try {
                        current = new ContractValidator(Files.readString(path, StandardCharsets.UTF_8));
                    } catch (IOException e) {
                        throw new UncheckedIOException("계약 파일을 읽지 못했다: " + path, e);
                    }
                    shared = current;
                }
            }
        }
        return current;
    }

    /** 자기 검증용 — 임의 계약 문서. */
    public static ContractValidator fromYaml(String yaml) {
        return new ContractValidator(yaml);
    }

    public Set<String> errorCodes() {
        return errorCodes;
    }

    /**
     * ErrorCode 설명 표에서 읽은 코드 → HTTP 열({@link #problemViolations} 가 쓰는 값 — HTTP 칸이 세 자리 하나인 행만 들어간다). 자기 검증용:
     * 표 형식이 바뀌어 조용히 빠지는 코드가 없는지 {@code contract.ResponseSchemaValidatorSelfTest} 가 본다(P8-FIX-B6 ⑤ — P8-FIX-B4 리뷰 C2-R2).
     */
    public Map<String, Integer> codeStatuses() {
        return Map.copyOf(codeStatuses);
    }

    /** 메서드·요청 경로(쿼리 제외)에 맞는 계약 오퍼레이션 — 경로 변수가 적은(구체적인) 것이 이긴다. */
    public Optional<Operation> operation(String method, String requestPath) {
        String path = stripQuery(requestPath);
        return operations.stream()
                .filter(operation -> operation.method().equalsIgnoreCase(method))
                .filter(operation -> operation.pattern().matcher(path).matches())
                .min(Comparator.comparingInt(Operation::variables));
    }

    /**
     * 응답의 계약 위반 목록(없으면 빈 목록).
     *
     * @param contentType 응답 Content-Type(없으면 null)
     * @param body        응답 본문(없으면 빈 문자열)
     * @param headers     응답 헤더 조회(이름 → 첫 값, 없으면 null)
     */
    public List<String> violations(String method, String requestPath, int status, String contentType, String body,
            Function<String, String> headers) {
        List<String> violations = new ArrayList<>();
        Optional<Operation> found = operation(method, requestPath);
        if (found.isEmpty()) {
            violations.add("계약에 없는 요청: " + method + " " + stripQuery(requestPath));
            return violations;
        }
        Operation operation = found.get();
        String where = operation.operationId() + " " + status;
        JsonNode responses = operation.node().path("responses");
        String key = Integer.toString(status);
        if (!responses.has(key)) {
            key = (status / 100) + "XX";
        }
        if (!responses.has(key)) {
            key = "default";
        }
        if (!responses.has(key)) {
            violations.add(where + ": 계약 응답 목록에 없는 상태 코드");
            return violations;
        }
        if (key.equals("default") && status < 400) {
            violations.add(where + ": 성공 상태가 계약에 명시돼 있지 않다(default 는 오류 응답 전용)");
            return violations;
        }

        JsonNode response = responses.get(key);
        String responsePointer = operation.pointer() + "/responses/" + escape(key);
        String override = null;
        boolean shared = false;
        if (response.has("$ref")) {
            override = response.path("description").asString(null);
            responsePointer = pointerOf(response.get("$ref").asString());
            response = root.at(responsePointer);
            shared = true;
        }

        checkBody(where, response, responsePointer, contentType, body, violations);
        checkHeaders(where, response, headers, violations);
        if (PROBLEM_JSON.equals(mediaType(contentType)) && !body.isBlank()) {
            checkProblemCode(where, operation, response, override, shared, body, violations);
        }
        return violations;
    }

    /** 컴포넌트 스키마({@code components.schemas.<name>}) 하나로 JSON 을 검증한 위반 목록 — 자기 검증·부분 검증용. */
    public List<String> schemaViolations(String componentSchema, String jsonText) {
        String pointer = "/components/schemas/" + escape(componentSchema);
        Schema schema = schemas.computeIfAbsent(pointer,
                p -> registry.getSchema(SchemaLocation.of(CONTRACT_IRI + "#" + p)));
        List<String> violations = new ArrayList<>();
        for (Error error : schema.validate(jsonText, InputFormat.JSON)) {
            violations.add(error.getInstanceLocation() + " — " + error.getMessage());
        }
        return violations;
    }

    /** 위반이 있으면 {@link AssertionError}. 관측한 problem {@code code} 는 {@link ObservedErrorCodes} 에 모은다(P-21). */
    public void assertConforms(String method, String requestPath, int status, String contentType, String body,
            Function<String, String> headers) {
        if (PROBLEM_JSON.equals(mediaType(contentType)) && !body.isBlank()) {
            String code = json.readTree(body).path("code").asString(null);
            if (code != null) {
                ObservedErrorCodes.record(code);
            }
        }
        List<String> violations = violations(method, requestPath, status, contentType, body, headers);
        if (!violations.isEmpty()) {
            throw new AssertionError("계약 위반 (" + method + " " + stripQuery(requestPath) + " → " + status + "):\n  - "
                    + String.join("\n  - ", violations) + "\n  본문: " + abbreviate(body));
        }
    }

    /**
     * 계약에 오퍼레이션이 <b>없는</b> 요청(경로는 있고 메서드가 없는 405 등 — {@code support.api.Client#performOutsideContract})의
     * problem 응답 위반 목록. 오퍼레이션이 없으니 응답 정의·P-20 은 볼 수 없고, 계약 {@code Problem} 스키마({@code code} 는
     * {@code ErrorCode} enum)와 본문 {@code status} = 응답 상태 = 그 코드의 계약 표 HTTP 열만 본다. problem 이 아니거나 본문이
     * 없으면(HEAD) 빈 목록.
     */
    public List<String> problemViolations(int status, String contentType, String body) {
        List<String> violations = new ArrayList<>();
        if (!PROBLEM_JSON.equals(mediaType(contentType)) || body.isBlank()) {
            return violations;
        }
        schemaViolations("Problem", body).forEach(violation -> violations.add("Problem 스키마 위반 " + violation));
        JsonNode problem = json.readTree(body);
        JsonNode bodyStatus = problem.path("status");
        if (!bodyStatus.isNumber() || bodyStatus.asInt() != status) {
            violations.add("problem 본문 status " + bodyStatus + " 가 응답 상태 " + status + " 와 다르다");
        }
        String code = problem.path("code").asString(null);
        Integer documented = code == null ? null : codeStatuses.get(code);
        if (documented != null && documented != status) {
            violations.add("코드 " + code + " 는 계약 ErrorCode 표에서 HTTP " + documented + " 인데 응답 상태는 " + status);
        }
        return violations;
    }

    /**
     * {@link #problemViolations} 가 있으면 {@link AssertionError}. 없으면 problem {@code code} 를 {@link ObservedErrorCodes} 에 모은다
     * (P-21 — 계약 밖 요청의 405 {@code METHOD_NOT_ALLOWED} 도 보고서에 들어간다, P8-T23 T23-G08). problem 이 아니거나 본문이 없으면
     * 아무것도 하지 않는다.
     */
    public void assertProblemConforms(String method, String requestPath, int status, String contentType, String body) {
        List<String> violations = problemViolations(status, contentType, body);
        if (!violations.isEmpty()) {
            throw new AssertionError("계약 Problem 위반 (계약 밖 요청 " + method + " " + stripQuery(requestPath) + " → " + status
                    + "):\n  - " + String.join("\n  - ", violations) + "\n  본문: " + abbreviate(body));
        }
        if (PROBLEM_JSON.equals(mediaType(contentType)) && !body.isBlank()) {
            String code = json.readTree(body).path("code").asString(null);
            if (code != null) {
                ObservedErrorCodes.record(code);
            }
        }
    }

    // ── 본문 ─────────────────────────────────────────────────────────────────────

    private void checkBody(String where, JsonNode response, String responsePointer, String contentType, String body,
            List<String> violations) {
        JsonNode content = response.path("content");
        if (content.isMissingNode() || content.isEmpty()) {
            if (!body.isEmpty()) {
                violations.add(where + ": 계약은 본문이 없는 응답인데 본문이 있다");
            }
            return;
        }
        String media = mediaType(contentType);
        if (media == null || !content.has(media)) {
            violations.add(where + ": 응답 Content-Type " + contentType + " 이 계약 미디어 타입 " + names(content) + " 이 아니다");
            return;
        }
        if (body.isEmpty()) {
            violations.add(where + ": 계약은 본문이 있는 응답인데 본문이 없다");
            return;
        }
        String schemaPointer = responsePointer + "/content/" + escape(media) + "/schema";
        Schema schema = schemas.computeIfAbsent(schemaPointer,
                pointer -> registry.getSchema(SchemaLocation.of(CONTRACT_IRI + "#" + pointer)));
        for (Error error : schema.validate(body, InputFormat.JSON)) {
            violations.add(where + ": 스키마 위반 " + error.getInstanceLocation() + " — " + error.getMessage());
        }
    }

    // ── 헤더 ─────────────────────────────────────────────────────────────────────

    private void checkHeaders(String where, JsonNode response, Function<String, String> headers,
            List<String> violations) {
        JsonNode declared = response.path("headers");
        for (Map.Entry<String, JsonNode> entry : declared.properties()) {
            String name = entry.getKey();
            if (name.equalsIgnoreCase("Set-Cookie")) {
                continue; // 쿠키 설명용 — 값은 쿠키 테스트가 따로 본다
            }
            JsonNode header = entry.getValue();
            if (header.has("$ref")) {
                header = root.at(pointerOf(header.get("$ref").asString()));
            }
            String value = headers.apply(name);
            if (value == null) {
                violations.add(where + ": 계약이 정한 응답 헤더 " + name + " 가 없다");
                continue;
            }
            JsonNode schema = header.path("schema");
            if ("integer".equals(schema.path("type").asString(null))) {
                try {
                    long number = Long.parseLong(value.trim());
                    if (schema.has("minimum") && number < schema.get("minimum").asLong()) {
                        violations.add(where + ": 헤더 " + name + "=" + value + " 가 최솟값 " + schema.get("minimum") + " 보다 작다");
                    }
                } catch (NumberFormatException notInteger) {
                    violations.add(where + ": 헤더 " + name + "=" + value + " 가 정수가 아니다");
                }
            }
        }
    }

    // ── P-20 오퍼레이션별 허용 코드 ────────────────────────────────────────────────

    private void checkProblemCode(String where, Operation operation, JsonNode response, String override,
            boolean sharedResponse, String body, List<String> violations) {
        String code = json.readTree(body).path("code").asString(null);
        if (code == null) {
            return; // 스키마 검사가 required 위반으로 이미 잡는다
        }
        Set<String> allowed = codesIn(override);
        if (allowed.isEmpty()) {
            Set<String> fromDescription = codesIn(response.path("description").asString(""));
            if (sharedResponse) {
                fromDescription.removeIf(candidate -> {
                    Set<String> occurrences = codeOccurrences.getOrDefault(candidate, Set.of());
                    return !occurrences.isEmpty() && !occurrences.contains(operation.operationId());
                });
            }
            allowed = fromDescription;
        }
        if (!allowed.contains(code)) {
            violations.add(where + ": 오류 코드 " + code + " 는 이 오퍼레이션·상태에 선언되지 않았다(허용 " + allowed + ")");
        }
    }

    private Set<String> codesIn(String description) {
        Set<String> codes = new TreeSet<>();
        if (description == null) {
            return codes;
        }
        Matcher matcher = BACKTICK.matcher(description);
        while (matcher.find()) {
            String token = matcher.group(1);
            if (CODE_NAME.matcher(token).matches() && errorCodes.contains(token)) {
                codes.add(token);
            }
        }
        return codes;
    }

    /** ErrorCode 설명 표 {@code | `CODE` | HTTP | 의미 | 주요 발생 |} 의 마지막 열에서 오퍼레이션 ID 를 모은다. */
    private static Map<String, Set<String>> parseOccurrences(String table, Set<String> operationIds) {
        Map<String, Set<String>> occurrences = new LinkedHashMap<>();
        for (String line : table.split("\n")) {
            String[] cells = line.split("\\|", -1);
            if (cells.length < 6) {
                continue;
            }
            Matcher codeCell = BACKTICK.matcher(cells[1]);
            if (!codeCell.find() || !CODE_NAME.matcher(codeCell.group(1)).matches()) {
                continue;
            }
            Set<String> ids = new TreeSet<>();
            Matcher token = BACKTICK.matcher(cells[4]);
            while (token.find()) {
                String candidate = token.group(1);
                if (OPERATION_NAME.matcher(candidate).matches() && operationIds.contains(candidate)) {
                    ids.add(candidate);
                }
            }
            occurrences.put(codeCell.group(1), ids);
        }
        return occurrences;
    }

    /** ErrorCode 설명 표 {@code | `CODE` | HTTP | 의미 | 주요 발생 |} 의 HTTP 열(세 자리 숫자)을 모은다. */
    private static Map<String, Integer> parseStatuses(String table) {
        Map<String, Integer> statuses = new LinkedHashMap<>();
        for (String line : table.split("\n")) {
            String[] cells = line.split("\\|", -1);
            if (cells.length < 6) {
                continue;
            }
            Matcher codeCell = BACKTICK.matcher(cells[1]);
            String http = cells[2].strip();
            if (codeCell.find() && CODE_NAME.matcher(codeCell.group(1)).matches() && http.matches("[1-5][0-9]{2}")) {
                statuses.put(codeCell.group(1), Integer.valueOf(http));
            }
        }
        return statuses;
    }

    // ── 계약 해석 ─────────────────────────────────────────────────────────────────

    private static List<Operation> parseOperations(JsonNode root) {
        String basePath = "";
        JsonNode servers = root.path("servers");
        if (servers.isArray() && !servers.isEmpty()) {
            String path = URI.create(servers.get(0).path("url").asString("")).getPath();
            basePath = path == null || path.equals("/") ? "" : path;
        }
        List<Operation> operations = new ArrayList<>();
        for (Map.Entry<String, JsonNode> pathEntry : root.path("paths").properties()) {
            String template = pathEntry.getKey();
            for (Map.Entry<String, JsonNode> methodEntry : pathEntry.getValue().properties()) {
                String method = methodEntry.getKey();
                if (!HTTP_METHODS.contains(method)) {
                    continue;
                }
                String full = basePath + template;
                StringBuilder regex = new StringBuilder("^");
                Matcher variable = Pattern.compile("\\{[^}]+}").matcher(full);
                int last = 0;
                int variables = 0;
                while (variable.find()) {
                    regex.append(Pattern.quote(full.substring(last, variable.start()))).append("[^/]+");
                    last = variable.end();
                    variables++;
                }
                regex.append(Pattern.quote(full.substring(last))).append("$");
                operations.add(new Operation(method.toUpperCase(Locale.ROOT), full,
                        methodEntry.getValue().path("operationId").asString(method + " " + template),
                        "/paths/" + escape(template) + "/" + method, Pattern.compile(regex.toString()), variables,
                        methodEntry.getValue()));
            }
        }
        return List.copyOf(operations);
    }

    private static String pointerOf(String ref) {
        if (!ref.startsWith("#")) {
            throw new IllegalArgumentException("문서 밖 $ref 는 지원하지 않는다: " + ref);
        }
        return ref.substring(1);
    }

    private static String escape(String token) {
        return token.replace("~", "~0").replace("/", "~1");
    }

    static String mediaType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return null;
        }
        int semicolon = contentType.indexOf(';');
        return (semicolon < 0 ? contentType : contentType.substring(0, semicolon)).trim().toLowerCase(Locale.ROOT);
    }

    private static String stripQuery(String path) {
        int question = path.indexOf('?');
        return question < 0 ? path : path.substring(0, question);
    }

    private static List<String> names(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.propertyNames().forEach(names::add);
        return names;
    }

    private static String abbreviate(String body) {
        return body.length() <= 600 ? body : body.substring(0, 600) + "…";
    }
}
