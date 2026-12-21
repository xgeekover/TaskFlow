package com.taskflow.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.support.contract.ContractValidator;
import com.taskflow.support.contract.ObservedErrorCodes;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * 계약 게이트 ③·P-20 검증기의 자기 검증 (테스트 전략 §7 "도입 조건", §14.2 상시 장치) — <b>일부러 틀린 응답</b>을 잡는지 본다:
 * 필수 누락·타입·nullable(3.1 {@code type: [x, 'null']})·enum·format(uuid·date-time·email)·판별 유니온·선언되지 않은 상태 코드·
 * {@code default} 로만 덮이는 성공 상태·오퍼레이션별 허용 오류 코드·본문 유무·미디어 타입·필수 헤더({@code Retry-After}).
 * 정본 계약 파일을 쓰고, networknt 3.0.8 이 Boot 가 고정한 Jackson 3.1.7 에서 동작하는지도 여기서 드러난다.
 */
class ResponseSchemaValidatorSelfTest {

    private static final String JSON = "application/json";
    private static final String PROBLEM = "application/problem+json";
    private static final Function<String, String> NO_HEADERS = name -> null;
    private static final String USER_ID = "0192f1a0-5b7c-7e3a-9c41-3d2f8b6a1e20";
    private static final String WORKSPACE_ID = "0192f1a0-6c2d-7b11-8e55-9a0b1c2d3e4f";

    private final ContractValidator contract = ContractValidator.shared();

    private static String currentUser(String override) {
        String base = """
                {"id":"%s","email":"user@example.com","displayName":"홍길동","locale":"ko","timeZone":"Asia/Seoul",
                 "personalWorkspaceId":"%s","systemAdmin":false,"version":0,"createdAt":"2026-10-25T03:00:00.123456Z",
                 "updatedAt":"2026-10-25T03:00:00Z"}""".formatted(USER_ID, WORKSPACE_ID);
        return override == null ? base : override;
    }

    private static String problem(int status, String code) {
        return """
                {"type":"urn:taskflow:problem:%s","title":"t","status":%d,"detail":null,"instance":"/api/v1/x",
                 "code":"%s","fieldErrors":[],"traceId":"abc","currentVersion":null}"""
                .formatted(code.toLowerCase().replace('_', '-'), status, code);
    }

    private List<String> check(String method, String path, int status, String type, String body) {
        return contract.violations(method, path, status, type, body, NO_HEADERS);
    }

    @Test
    void conformingResponsesPass() {
        assertThat(check("GET", "/api/v1/auth/me", 200, JSON, currentUser(null))).isEmpty();
        assertThat(check("POST", "/api/v1/auth/register", 201, "application/json;charset=UTF-8", currentUser(null)))
                .isEmpty();
        assertThat(check("POST", "/api/v1/auth/logout", 204, null, "")).isEmpty();
        assertThat(check("POST", "/api/v1/auth/login", 401, PROBLEM, problem(401, "INVALID_CREDENTIALS"))).isEmpty();
        // 3.1 nullable: Workspace.description 은 [string, null]
        String workspace = """
                {"id":"%s","type":"TEAM","name":"디자인팀","description":null,"myRole":"OWNER","memberCount":1,"attachmentMaxFileSizeBytes":null,"attachmentQuotaBytes":null,
                 "version":0,"createdAt":"2026-10-25T03:00:00Z","updatedAt":"2026-10-25T03:00:00Z"}""".formatted(WORKSPACE_ID);
        assertThat(check("GET", "/api/v1/workspaces/" + WORKSPACE_ID, 200, JSON, workspace)).isEmpty();
    }

    @Test
    void schemaViolationsAreDetected() {
        String missing = currentUser(null).replace(",\n \"personalWorkspaceId\":\"" + WORKSPACE_ID + "\"", "")
                .replace("\"personalWorkspaceId\":\"" + WORKSPACE_ID + "\",", "");
        assertThat(check("GET", "/api/v1/auth/me", 200, JSON, missing)).as("필수 필드 누락").isNotEmpty();
        assertThat(check("GET", "/api/v1/auth/me", 200, JSON, currentUser(null).replace("\"version\":0", "\"version\":\"0\"")))
                .as("타입").isNotEmpty();
        assertThat(check("GET", "/api/v1/auth/me", 200, JSON, currentUser(null).replace("\"홍길동\"", "null")))
                .as("nullable 이 아닌 필드의 null").isNotEmpty();
        assertThat(check("GET", "/api/v1/auth/me", 200, JSON, currentUser(null).replace("\"ko\"", "\"fr\"")))
                .as("enum 밖").isNotEmpty();
        assertThat(check("GET", "/api/v1/auth/me", 200, JSON, currentUser(null).replace(USER_ID, "not-a-uuid")))
                .as("format: uuid").isNotEmpty();
        assertThat(check("GET", "/api/v1/auth/me", 200, JSON,
                currentUser(null).replace("2026-10-25T03:00:00Z", "2026-10-25")))
                .as("format: date-time").isNotEmpty();
        assertThat(check("GET", "/api/v1/auth/me", 200, JSON,
                currentUser(null).replace("user@example.com", "not an email")))
                .as("format: email").isNotEmpty();
        assertThat(check("GET", "/api/v1/auth/me", 200, JSON, currentUser(null).replace("\"홍길동\"", "\"\"")))
                .as("minLength").isNotEmpty();
    }

    @Test
    void discriminatedUnionChecksTheValueTypeOfTheMatchingBranch() {
        String text = "{\"fieldId\":\"%s\",\"fieldKey\":\"risk_note\",\"fieldType\":\"TEXT\",\"value\":\"a\"}"
                .formatted(USER_ID);
        assertThat(contract.schemaViolations("CustomFieldValue", text)).isEmpty();
        assertThat(contract.schemaViolations("CustomFieldValue", text.replace("\"a\"", "42")))
                .as("TEXT 인데 숫자 값").isNotEmpty();
        assertThat(contract.schemaViolations("CustomFieldValue", text.replace("TEXT", "LONG_TEXT")))
                .as("판별 값 밖").isNotEmpty();
    }

    @Test
    void undeclaredStatusesAndSuccessCoveredOnlyByDefaultAreDetected() {
        assertThat(check("POST", "/api/v1/auth/logout", 401, PROBLEM, problem(401, "AUTHENTICATION_REQUIRED")))
                .as("logout 에는 401 이 없다(공개·멱등 — D-048 A-03)").isNotEmpty();
        assertThat(check("POST", "/api/v1/auth/register", 200, JSON, currentUser(null)))
                .as("register 의 성공은 201 — 200 은 default 로만 덮인다").isNotEmpty();
        assertThat(check("GET", "/api/v1/auth/me", 500, PROBLEM, problem(500, "INTERNAL_ERROR")))
                .as("default 로 덮이는 오류는 허용").isEmpty();
        assertThat(check("GET", "/api/v1/auth/csrf", 405, PROBLEM, problem(405, "METHOD_NOT_ALLOWED")))
                .as("4XX 범위 응답").isEmpty();
        assertThat(check("GET", "/api/v1/no-such-path", 200, JSON, "{}")).as("계약에 없는 경로").isNotEmpty();
    }

    @Test
    void errorCodesMustBeDeclaredForTheOperationAndStatus() {
        assertThat(check("POST", "/api/v1/auth/login", 401, PROBLEM, problem(401, "AUTHENTICATION_REQUIRED")))
                .as("login 의 401 은 INVALID_CREDENTIALS 뿐(응답 설명 재정의)").isNotEmpty();
        assertThat(check("POST", "/api/v1/auth/register", 400, PROBLEM, problem(400, "PASSWORD_POLICY_VIOLATION")))
                .as("register 400 은 재정의 설명에 있다").isEmpty();
        assertThat(check("POST", "/api/v1/auth/login", 400, PROBLEM, problem(400, "PASSWORD_POLICY_VIOLATION")))
                .as("공통 BadRequest 설명에 있지만 ErrorCode 표의 주요 발생이 login 이 아니다").isNotEmpty();
        assertThat(check("POST", "/api/v1/auth/login", 400, PROBLEM, problem(400, "VALIDATION_FAILED")))
                .as("공통 코드").isEmpty();
        assertThat(check("PATCH", "/api/v1/workspaces/" + WORKSPACE_ID, 403, PROBLEM, problem(403, "ACCESS_DENIED")))
                .isEmpty();
        assertThat(check("PATCH", "/api/v1/workspaces/" + WORKSPACE_ID, 409, PROBLEM, problem(409, "MEMBER_ALREADY_EXISTS")))
                .as("updateWorkspace 409 는 VERSION_CONFLICT 뿐").isNotEmpty();
        assertThat(check("POST", "/api/v1/workspaces/" + WORKSPACE_ID + "/members", 422, PROBLEM,
                problem(422, "LAST_OWNER_REQUIRED"))).as("addWorkspaceMember 422 목록 밖").isNotEmpty();
    }

    @Test
    void bodyPresenceAndMediaTypeAreChecked() {
        assertThat(check("POST", "/api/v1/auth/logout", 204, JSON, "{}")).as("204 에 본문").isNotEmpty();
        assertThat(check("POST", "/api/v1/auth/register", 201, JSON, "")).as("201 에 본문 없음").isNotEmpty();
        assertThat(check("GET", "/api/v1/auth/me", 200, PROBLEM, currentUser(null))).as("미디어 타입").isNotEmpty();
    }

    @Test
    void declaredHeadersMustBePresentAndValid() {
        String body = problem(429, "RATE_LIMITED");
        assertThat(contract.violations("POST", "/api/v1/auth/login", 429, PROBLEM, body, NO_HEADERS))
                .as("Retry-After 없음").isNotEmpty();
        assertThat(contract.violations("POST", "/api/v1/auth/login", 429, PROBLEM, body,
                Map.of("Retry-After", "0")::get)).as("Retry-After < 1").isNotEmpty();
        assertThat(contract.violations("POST", "/api/v1/auth/login", 429, PROBLEM, body,
                Map.of("Retry-After", "30")::get)).isEmpty();
    }

    /**
     * 계약 밖 요청(405 등 — {@code Client#performOutsideContract})의 problem 은 계약 {@code Problem} 스키마와 상태 일치로 본다
     * (P8-FIX-B4). 위반이면 {@code assertProblemConforms} 가 실패한다 — 위반한 응답의 코드는 기록하지 않는다.
     */
    @Test
    void problemsOutsideTheContractAreCheckedAgainstTheProblemSchema() {
        assertThat(contract.problemViolations(405, PROBLEM, problem(405, "METHOD_NOT_ALLOWED"))).isEmpty();
        assertThat(contract.problemViolations(405, PROBLEM + ";charset=UTF-8", problem(405, "METHOD_NOT_ALLOWED")))
                .isEmpty();
        assertThat(contract.problemViolations(405, PROBLEM, problem(405, "NOT_A_CONTRACT_CODE")))
                .as("code 는 ErrorCode enum").anyMatch(violation -> violation.contains("/code"));
        assertThat(contract.problemViolations(405, PROBLEM, problem(405, "METHOD_NOT_ALLOWED")
                .replace("\"traceId\":\"abc\",", ""))).as("필수 traceId 누락").anyMatch(violation -> violation.contains("traceId"));
        assertThat(contract.problemViolations(404, PROBLEM, problem(405, "METHOD_NOT_ALLOWED")))
                .as("본문 status ≠ 응답 상태").anyMatch(violation -> violation.contains("응답 상태 404"));
        assertThat(contract.problemViolations(200, JSON, "{\"anything\":1}")).as("problem 이 아니면 보지 않는다").isEmpty();
        assertThat(contract.problemViolations(404, PROBLEM, "")).as("본문 없는 HEAD").isEmpty();
        assertThat(contract.problemViolations(400, PROBLEM, problem(400, "METHOD_NOT_ALLOWED")))
                .as("코드의 HTTP 는 계약 ErrorCode 표의 하나").anyMatch(violation -> violation.contains("HTTP 405"));
        assertThat(ObservedErrorCodes.observed()).as("전제").doesNotContain("NOT_A_CONTRACT_CODE");
        assertThatThrownBy(() -> contract.assertProblemConforms("DELETE", "/api/v1/workspaces/x?y=1", 405, PROBLEM,
                problem(405, "NOT_A_CONTRACT_CODE")))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("DELETE /api/v1/workspaces/x → 405");
        assertThat(ObservedErrorCodes.observed()).as("위반한 응답의 코드는 P-21 보고서에 넣지 않는다")
                .doesNotContain("NOT_A_CONTRACT_CODE");
    }

    /**
     * P8-FIX-B6 ⑤(P8-FIX-B4 리뷰 C2-R2) — 계약 ErrorCode 표에서 읽은 코드 → HTTP({@link ContractValidator#codeStatuses()})가 백엔드
     * {@link ErrorCode} 의 모든 값과 계약 enum 의 모든 코드를 덮고, 상태도 백엔드와 같다. 표의 HTTP 칸이 세 자리 하나가 아니게 바뀌면(예:
     * {@code 409/412}) 그 행은 조용히 빠져 계약 밖 problem 의 상태 검사가 그 코드에서 꺼지므로 여기서 크게 실패해야 한다 — 같은 검사를 형식이 바뀐
     * 계약 사본(행 하나를 두 상태로·행 하나 삭제)에 돌려 빠진 코드를 짚는지도 본다.
     */
    @Test
    void theParsedStatusTableCoversEveryErrorCode() throws IOException {
        assertThat(uncoveredCodes(contract)).as("ErrorCode 표에서 상태를 읽지 못한 코드(백엔드 enum·계약 enum 기준)").isEmpty();
        Map<String, Integer> backend = new TreeMap<>();
        for (ErrorCode code : ErrorCode.values()) {
            backend.put(code.name(), code.httpStatus());
        }
        assertThat(new TreeMap<>(contract.codeStatuses())).as("코드별 HTTP — 백엔드 ErrorCode 와 같다").isEqualTo(backend);

        Path path = Path.of(System.getProperty("taskflow.contract.path", "../../contracts/openapi.yaml")).toAbsolutePath()
                .normalize();
        String yaml = Files.readString(path, StandardCharsets.UTF_8);
        String row = "| `VERSION_CONFLICT` | 409 |";
        assertThat(yaml).as("전제 — 표의 행 꼴").containsOnlyOnce(row);
        String twoStatuses = yaml.replace(row, "| `VERSION_CONFLICT` | 409/412 |");
        assertThat(uncoveredCodes(ContractValidator.fromYaml(twoStatuses))).as("HTTP 칸이 세 자리 하나가 아닌 행")
                .containsExactly("VERSION_CONFLICT");
        String withoutRow = yaml.replaceFirst("(?m)^[ \\t]*" + Pattern.quote(row) + ".*\\R", "");
        assertThat(withoutRow).as("전제 — 행을 지웠다").doesNotContain(row);
        assertThat(uncoveredCodes(ContractValidator.fromYaml(withoutRow))).as("행이 없음").containsExactly("VERSION_CONFLICT");
    }

    /** 백엔드 {@link ErrorCode}·계약 {@code ErrorCode.enum} 의 코드 중 상태 표에 없는 것. */
    private static Set<String> uncoveredCodes(ContractValidator validator) {
        Set<String> expected = new TreeSet<>(validator.errorCodes());
        Arrays.stream(ErrorCode.values()).map(Enum::name).forEach(expected::add);
        expected.removeAll(validator.codeStatuses().keySet());
        return expected;
    }

    @Test
    void assertConformsFailsWithTheViolations() {
        assertThatThrownBy(() -> contract.assertConforms("POST", "/api/v1/auth/logout", 401, PROBLEM,
                problem(401, "AUTHENTICATION_REQUIRED"), NO_HEADERS))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("logout 401");
    }
}
