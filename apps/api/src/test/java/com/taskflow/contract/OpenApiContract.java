package com.taskflow.contract;

import static org.assertj.core.api.Assumptions.assumeThat;

import java.io.IOException;
import java.io.Reader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * 드리프트 검사에 필요한 만큼만 읽은 OpenAPI 계약.
 *
 * @param operations            {@code "METHOD /api/v1/path/{}"} 형태의 모든 오퍼레이션
 * @param implementedOperations {@code x-taskflow-status: implemented} 인 오퍼레이션
 * @param errorCodes            {@code components.schemas.ErrorCode.enum} — 없으면 null
 * @param errorCodeStatuses     {@code ErrorCode} 설명 표의 코드 → HTTP 상태 (표가 없으면 빈 맵)
 * @param fieldErrorCodes       {@code components.schemas.FieldErrorCode.enum} — 없으면 null
 * @param operationDetails      오퍼레이션별 보안 선언
 * @param schemas               {@code components.schemas} 원본(형태 검사용)
 */
record OpenApiContract(Set<String> operations, Set<String> implementedOperations, Set<String> errorCodes,
        Map<String, Integer> errorCodeStatuses, Set<String> fieldErrorCodes, List<Operation> operationDetails,
        Map<String, Object> schemas) {

    static final String API_PREFIX = "/api/v1";
    private static final Set<String> HTTP_METHODS =
            Set.of("get", "put", "post", "delete", "options", "head", "patch", "trace");
    /** ErrorCode 설명 표의 행: {@code | `CODE` | 409 | ...}. */
    private static final Pattern STATUS_ROW = Pattern.compile("^\\s*\\|\\s*`([A-Z_]+)`\\s*\\|\\s*(\\d{3})\\s*\\|", Pattern.MULTILINE);

    /**
     * 오퍼레이션 하나.
     *
     * @param method          대문자 HTTP 메서드
     * @param path            {@code /api/v1/...} 경로, 경로 변수는 {@code {}}
     * @param sessionRequired 보안 선언의 모든 대안이 세션 쿠키를 요구하는가 — 하나라도 세션 없는 대안(또는 {@code security: []})이
     *                        있으면 인증 없이 호출할 수 있는 오퍼레이션이다
     */
    record Operation(String method, String path, boolean implemented, boolean sessionRequired) {

        String endpoint() {
            return method + " " + path;
        }
    }

    /** 정본 계약 파일(빌드가 {@code taskflow.contract.path} 로 넘김)을 읽는다. 없으면 통과가 아니라 <b>건너뜀</b>. */
    static OpenApiContract loadOrSkip() throws IOException {
        Path path = Path.of(System.getProperty("taskflow.contract.path", "../../contracts/openapi.yaml"))
                .toAbsolutePath().normalize();
        assumeThat(Files.isRegularFile(path))
                .as("계약 파일이 아직 없다: %s — 계약 검사를 건너뛴다(통과 아님)", path)
                .isTrue();
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            return parse(reader);
        }
    }

    static OpenApiContract parse(Reader reader) throws IOException {
        LoaderOptions options = new LoaderOptions();
        options.setCodePointLimit(20 * 1024 * 1024);
        options.setAllowDuplicateKeys(false);
        Map<String, Object> root = new Yaml(new SafeConstructor(options)).load(reader);
        return from(root == null ? Map.of() : root);
    }

    /** 경로 변수 이름 차이를 없애고({@code {taskId}} → {@code {}}) 끝 슬래시를 뗀다. */
    static String normalize(String path) {
        String normalized = path.replaceAll("\\{[^}]*}", "{}");
        return normalized.length() > 1 && normalized.endsWith("/")
                ? normalized.substring(0, normalized.length() - 1)
                : normalized;
    }

    /** 이름이 {@code name} 인 컴포넌트 스키마(없으면 빈 맵). */
    @SuppressWarnings("unchecked")
    Map<String, Object> schema(String name) {
        return schemas.get(name) instanceof Map<?, ?> schema ? (Map<String, Object>) schema : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static OpenApiContract from(Map<String, Object> root) {
        String basePath = basePath(root);
        Object globalSecurity = root.get("security");
        Set<String> operations = new TreeSet<>();
        Set<String> implemented = new TreeSet<>();
        List<Operation> details = new ArrayList<>();
        Map<String, Object> paths = (Map<String, Object>) root.getOrDefault("paths", Map.of());
        paths.forEach((rawPath, item) -> {
            String fullPath = rawPath.equals(API_PREFIX) || rawPath.startsWith(API_PREFIX + "/") ? rawPath : basePath + rawPath;
            ((Map<String, Object>) item).forEach((key, value) -> {
                if (!HTTP_METHODS.contains(key)) {
                    return;
                }
                Map<String, Object> operation = (Map<String, Object>) value;
                String method = key.toUpperCase(Locale.ROOT);
                String path = normalize(fullPath);
                boolean isImplemented = "implemented".equals(operation.get("x-taskflow-status"));
                operations.add(method + " " + path);
                if (isImplemented) {
                    implemented.add(method + " " + path);
                }
                Object security = operation.containsKey("security") ? operation.get("security") : globalSecurity;
                details.add(new Operation(method, path, isImplemented, requiresSession(security)));
            });
        });
        Map<String, Object> schemas = componentSchemas(root);
        return new OpenApiContract(operations, implemented, enumOf(schemas, "ErrorCode"), errorCodeStatuses(schemas),
                enumOf(schemas, "FieldErrorCode"), List.copyOf(details), schemas);
    }

    /** 보안 요구 목록의 모든 대안에 {@code sessionCookie} 가 있어야 "세션 필요". 비었거나 없으면 공개. */
    private static boolean requiresSession(Object security) {
        if (!(security instanceof List<?> alternatives) || alternatives.isEmpty()) {
            return false;
        }
        return alternatives.stream().allMatch(alternative ->
                alternative instanceof Map<?, ?> schemes && schemes.containsKey("sessionCookie"));
    }

    /** {@code servers[0].url} 의 경로 부분(예: "/api/v1"). 계약 경로가 이미 /api/v1 로 시작하면 쓰지 않는다. */
    private static String basePath(Map<String, Object> root) {
        if (root.get("servers") instanceof List<?> servers && !servers.isEmpty()
                && servers.getFirst() instanceof Map<?, ?> server && server.get("url") instanceof String url) {
            String path = URI.create(url).getPath();
            return path == null || path.isEmpty() || path.equals("/") ? "" : normalize(path);
        }
        return "";
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> componentSchemas(Map<String, Object> root) {
        if (root.get("components") instanceof Map<?, ?> components
                && components.get("schemas") instanceof Map<?, ?> schemas) {
            return (Map<String, Object>) schemas;
        }
        return Map.of();
    }

    private static Set<String> enumOf(Map<String, Object> schemas, String name) {
        if (schemas.get(name) instanceof Map<?, ?> schema && schema.get("enum") instanceof List<?> values) {
            return values.stream().map(String::valueOf).collect(Collectors.toCollection(TreeSet::new));
        }
        return null;
    }

    private static Map<String, Integer> errorCodeStatuses(Map<String, Object> schemas) {
        Map<String, Integer> statuses = new LinkedHashMap<>();
        if (schemas.get("ErrorCode") instanceof Map<?, ?> schema && schema.get("description") instanceof String text) {
            Matcher row = STATUS_ROW.matcher(text);
            while (row.find()) {
                statuses.put(row.group(1), Integer.valueOf(row.group(2)));
            }
        }
        return statuses;
    }
}
