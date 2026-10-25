package com.taskflow.shared.presentation.rest;

import static com.taskflow.support.web.SpaCsrf.validToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.web.TestSupportController;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/**
 * 요청 검증 오류의 계약 매핑 — {@code fieldErrors[].code} 는 계약 {@code FieldErrorCode}, {@code field} 는 계약 경로 표기
 * (README §2.1·§3·§7·§17, D-045, 테스트 전략 V-01~V-08). 실제 /api/v1 경로(테스트 전용 컨트롤러)에서 확인한다.
 */
@ActiveProfiles(TestSupportController.PROFILE)
class RequestValidationTest extends IntegrationTest {

    private static final String BASE = TestSupportController.BASE_PATH;
    private static final String ID_1 = "0192f1a0-5b7c-7e3a-9c41-3d2f8b6a1e20";
    private static final String ID_2 = "0192f1a0-6c2d-7b11-8e55-9a0b1c2d3e4f";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mockMvc;

    // ── 본문: Bean Validation 제약 → FieldErrorCode (매핑마다 하나) ───────────────────────────────

    static Stream<Arguments> bodyViolations() {
        return Stream.of(
                // REQUIRED
                violation("NotNull: null", b -> b.put("requiredNumber", null), "requiredNumber", "REQUIRED"),
                violation("NotNull: 속성 없음", b -> b.remove("requiredNumber"), "requiredNumber", "REQUIRED"),
                violation("NotEmpty: 빈 목록", b -> b.put("tags", List.of()), "tags", "REQUIRED"),
                violation("NotBlank: 공백뿐(중첩 객체)", b -> b.put("nested", Map.of("label", "  ")), "nested.label", "REQUIRED"),
                violation("NotBlank: 목록 안 객체", b -> b.put("items", List.of(Map.of("name", "i"), Map.of("name", ""))),
                        "items[1].name", "REQUIRED"),
                // TOO_SHORT / TOO_LONG — Size 의 어느 경계를 넘었는지
                violation("Size: 문자열 min 미만", b -> b.put("code", "a"), "code", "TOO_SHORT"),
                violation("Size: 문자열 max 초과", b -> b.put("code", "abcdef"), "code", "TOO_LONG"),
                violation("Size: 목록 min 미만", b -> b.put("labels", List.of()), "labels", "TOO_SHORT"),
                violation("Size: 목록 max 초과", b -> b.put("labels", List.of("a", "b", "c")), "labels", "TOO_LONG"),
                // OUT_OF_RANGE
                violation("Max", b -> b.put("size", 101), "size", "OUT_OF_RANGE"),
                violation("Digits: 정수부", b -> b.put("amount", new BigDecimal("1234.5")), "amount", "OUT_OF_RANGE"),
                violation("Digits: 소수부", b -> b.put("amount", new BigDecimal("1.234")), "amount", "OUT_OF_RANGE"),
                // INVALID_FORMAT
                violation("Pattern", b -> b.put("key", "ABC"), "key", "INVALID_FORMAT"),
                violation("Email", b -> b.put("email", "not-an-email"), "email", "INVALID_FORMAT"),
                // DUPLICATE
                violation("UniqueElements", b -> b.put("participantIds", List.of(ID_1, ID_1)), "participantIds", "DUPLICATE"),
                // 그 밖의 제약 → INVALID_VALUE
                violation("AssertTrue", b -> b.put("accepted", false), "accepted", "INVALID_VALUE"),
                // 타입 변환 실패(Jackson) → INVALID_FORMAT, enum 밖 값 → INVALID_VALUE
                violation("JSON 숫자 자리에 문자열", b -> b.put("size", "abc"), "size", "INVALID_FORMAT"),
                violation("JSON 숫자 자리에 객체", b -> b.put("requiredNumber", Map.of()), "requiredNumber", "INVALID_FORMAT"),
                violation("UUID 형식 아님", b -> b.put("ownerId", "not-a-uuid"), "ownerId", "INVALID_FORMAT"),
                violation("UUID 짧은 형식(JDK 는 받음)", b -> b.put("ownerId", "1-2-3-4-5"), "ownerId", "INVALID_FORMAT"),
                violation("UUID Base64 24자(Jackson 기본은 받음)", b -> b.put("ownerId", "AAAAAAAAAAAAAAAAAAAAAA=="), "ownerId",
                        "INVALID_FORMAT"),
                violation("목록 안 UUID 형식 아님", b -> b.put("participantIds", List.of(ID_1, "zzz")),
                        "participantIds[1]", "INVALID_FORMAT"),
                violation("enum 밖 값", b -> b.put("color", "BLUE"), "color", "INVALID_VALUE"),
                // 알 수 없는 속성 → UNKNOWN_FIELD (additionalProperties: false)
                violation("알 수 없는 최상위 속성", b -> b.put("extra", true), "extra", "UNKNOWN_FIELD"),
                violation("서버 소유 필드 위조", b -> b.put("createdAt", "2026-10-25T00:00:00Z"), "createdAt", "UNKNOWN_FIELD"),
                violation("알 수 없는 중첩 속성", b -> b.put("nested", Map.of("label", "n", "extra", 1)), "nested.extra",
                        "UNKNOWN_FIELD"),
                violation("목록 안 객체의 알 수 없는 속성", b -> b.put("items", List.of(Map.of("name", "i", "extra", 1))),
                        "items[0].extra", "UNKNOWN_FIELD"));
    }

    @ParameterizedTest(name = "{0} → {2} {3}")
    @MethodSource("bodyViolations")
    @WithMockUser
    void bodyViolationIsReportedWithContractFieldErrorCode(String description, Consumer<Map<String, Object>> change,
            String field, String code) throws Exception {
        Map<String, Object> body = validBody();
        change.accept(body);

        List<Map<String, Object>> fieldErrors = fieldErrors(postConstraints(JSON.writeValueAsString(body)), 400,
                "VALIDATION_FAILED");

        assertThat(fieldErrors).extracting(error -> error.get("field"), error -> error.get("code"))
                .containsExactly(tuple(field, code));
        assertThat(fieldErrors).allSatisfy(error -> assertThat((String) error.get("message")).isNotBlank());
    }

    @Test
    @WithMockUser
    void validBodyPasses() throws Exception {
        MvcResult result = mockMvc.perform(postConstraints(JSON.writeValueAsString(validBody()))).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    @WithMockUser
    void multipleViolationsAreAllReportedSortedByField() throws Exception {
        Map<String, Object> body = validBody();
        body.put("size", 101);
        body.put("code", "a");
        body.put("key", "ABC");

        assertThat(fieldErrors(postConstraints(JSON.writeValueAsString(body)), 400, "VALIDATION_FAILED"))
                .extracting(error -> error.get("field"), error -> error.get("code"))
                .containsExactly(tuple("code", "TOO_SHORT"), tuple("key", "INVALID_FORMAT"), tuple("size", "OUT_OF_RANGE"));
    }

    @Test
    @WithMockUser
    void rejectedValuesAreNotEchoedInMessages() throws Exception {
        Map<String, Object> body = validBody();
        body.put("email", "secret-value@@");
        body.put("key", "SECRETKEY");
        String constraintBody = content(postConstraints(JSON.writeValueAsString(body)));

        Map<String, Object> typeMismatch = validBody();
        typeMismatch.put("size", "SECRET-NUMBER");
        String jsonBody = content(postConstraints(JSON.writeValueAsString(typeMismatch)));

        assertThat(constraintBody).doesNotContain("secret-value").doesNotContain("SECRETKEY");
        assertThat(jsonBody).doesNotContain("SECRET-NUMBER");
    }

    @Test
    @WithMockUser
    void bodyThatCannotBeInterpretedIsMalformedRequest() throws Exception {
        // 깨진 JSON, 최상위 타입 불일치(배열·문자열), 빈 본문, 값 뒤에 붙은 토큰(Jackson 3 FAIL_ON_TRAILING_TOKENS 기본 켜짐)
        for (String body : List.of("{\"requiredNumber\": ", "[]", "\"text\"", "", "{} {}")) {
            assertThat(fieldErrors(postConstraints(body), 400, "MALFORMED_REQUEST")).as("본문 %s", body).isEmpty();
        }
    }

    @Test
    @WithMockUser
    void unknownFieldPathIsCutToTheContractLength() throws Exception {
        Map<String, Object> body = validBody();
        body.put("x".repeat(300), 1);

        List<Map<String, Object>> fieldErrors = fieldErrors(postConstraints(JSON.writeValueAsString(body)), 400,
                "VALIDATION_FAILED");

        assertThat(fieldErrors).singleElement().satisfies(error -> {
            assertThat(error.get("code")).isEqualTo("UNKNOWN_FIELD");
            assertThat((String) error.get("field")).isEqualTo("x".repeat(200)); // FieldError.field maxLength 200
        });
    }

    // ── 쿼리 파라미터: 400 VALIDATION_FAILED, field = HTTP 파라미터 이름 ─────────────────────────────

    static Stream<Arguments> queryViolations() {
        return Stream.of(
                Arguments.of("projectId 없음", "", "projectId", "REQUIRED"),
                Arguments.of("projectId 빈 값", "projectId=", "projectId", "REQUIRED"),
                Arguments.of("UUID 형식 아님(V-06 쿼리)", "projectId=not-a-uuid", "projectId", "INVALID_FORMAT"),
                Arguments.of("UUID 짧은 형식(JDK 는 받음)", "projectId=1-2-3-4-5", "projectId", "INVALID_FORMAT"),
                Arguments.of("enum 밖", "projectId=" + ID_1 + "&color=BLUE", "color", "INVALID_VALUE"),
                Arguments.of("반복 enum 중 하나가 밖", "projectId=" + ID_1 + "&colors=RED&colors=BLUE", "colors", "INVALID_VALUE"),
                Arguments.of("size 최대 초과(V-01)", "projectId=" + ID_1 + "&size=101", "size", "OUT_OF_RANGE"),
                Arguments.of("size 0(V-02)", "projectId=" + ID_1 + "&size=0", "size", "OUT_OF_RANGE"),
                Arguments.of("size 숫자 아님(V-02)", "projectId=" + ID_1 + "&size=abc", "size", "INVALID_FORMAT"),
                Arguments.of("Pattern", "projectId=" + ID_1 + "&tag=Bad!", "tag", "INVALID_FORMAT"),
                Arguments.of("HTTP 이름(q) ≠ Java 이름", "projectId=" + ID_1 + "&q=toolong", "q", "TOO_LONG"));
    }

    @ParameterizedTest(name = "{0} → {2} {3}")
    @MethodSource("queryViolations")
    @WithMockUser
    void queryParameterViolationIsReportedByParameterName(String description, String query, String field, String code)
            throws Exception {
        assertThat(fieldErrors(get(BASE + "/query?" + query), 400, "VALIDATION_FAILED"))
                .extracting(error -> error.get("field"), error -> error.get("code"))
                .containsExactly(tuple(field, code));
    }

    @Test
    @WithMockUser
    void validQueryPasses() throws Exception {
        MvcResult result = mockMvc.perform(get(BASE + "/query?projectId=" + ID_1 + "&color=RED&colors=GREEN&size=100&tag=abc&q=abc"))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
    }

    // ── 경로 변수: 형식·제약 위반은 404 RESOURCE_NOT_FOUND (D-045) ─────────────────────────────────

    @Test
    @WithMockUser
    void uuidPathVariablePasses() throws Exception {
        MvcResult result = mockMvc.perform(get(BASE + "/items/" + ID_2)).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat((String) JsonPath.read(content(result), "$.id")).isEqualTo(ID_2);
    }

    @Test
    @WithMockUser
    void uuidInputIsCaseInsensitiveLikeTheRfc() throws Exception {
        String upper = ID_2.toUpperCase();
        MvcResult path = mockMvc.perform(get(BASE + "/items/" + upper)).andReturn();
        assertThat(path.getResponse().getStatus()).isEqualTo(200);
        assertThat((String) JsonPath.read(content(path), "$.id")).isEqualTo(ID_2); // 응답은 소문자(D-006)

        Map<String, Object> body = validBody();
        body.put("ownerId", upper);
        assertThat(mockMvc.perform(postConstraints(JSON.writeValueAsString(body))).andReturn().getResponse().getStatus())
                .isEqualTo(200);
        assertThat(mockMvc.perform(get(BASE + "/query?projectId=" + upper)).andReturn().getResponse().getStatus())
                .isEqualTo(200);
    }

    @Test
    @WithMockUser
    void nonUuidPathVariableIsNotFoundWithoutRevealingTheFormat() throws Exception {
        // " " 는 경로 세그먼트 %20 — UUID 변환기가 null 로 바꿔 '변환 뒤 누락'이 되는 경우
        for (String id : List.of("not-a-uuid", "1234", ID_1 + "0", "1-2-3-4-5", "0-0-0-0-0", " ")) {
            MvcResult result = mockMvc.perform(get(BASE + "/items/{id}", id)).andReturn();
            assertThat(result.getResponse().getStatus()).as("경로 %s", id).isEqualTo(404);
            String body = content(result);
            assertThat((String) JsonPath.read(body, "$.code")).isEqualTo("RESOURCE_NOT_FOUND");
            assertThat((List<?>) JsonPath.read(body, "$.fieldErrors")).isEmpty();
            // 존재하지 않는 리소스와 같은 응답 — 형식 정보를 주지 않는다
            assertThat((String) JsonPath.read(body, "$.detail")).isEqualTo("The requested resource was not found.");
        }
    }

    @Test
    @WithMockUser
    void constrainedPathVariableViolationIsNotFound() throws Exception {
        assertThat(fieldErrors(get(BASE + "/codes/abcd"), 404, "RESOURCE_NOT_FOUND")).isEmpty();
        assertThat(mockMvc.perform(get(BASE + "/codes/abc")).andReturn().getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void authenticationIsCheckedBeforeThePathFormat() throws Exception {
        // 검사 순서(README §2.2): 인증(401) → … → 리소스 접근(404)
        assertThat(fieldErrors(get(BASE + "/items/not-a-uuid"), 401, "AUTHENTICATION_REQUIRED")).isEmpty();
    }

    // ── 도우미 ──────────────────────────────────────────────────────────────────

    private static Arguments violation(String description, Consumer<Map<String, Object>> change, String field,
            String code) {
        return Arguments.of(description, change, field, code);
    }

    private static Map<String, Object> validBody() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("requiredNumber", 1);
        body.put("tags", List.of("a"));
        body.put("code", "abc");
        body.put("labels", List.of("x"));
        body.put("size", 10);
        body.put("amount", new BigDecimal("1.5"));
        body.put("key", "abc");
        body.put("email", "user@example.com");
        body.put("ownerId", ID_1);
        body.put("color", "RED");
        body.put("participantIds", new ArrayList<>(List.of(ID_1, ID_2)));
        body.put("nested", Map.of("label", "n"));
        body.put("items", List.of(Map.of("name", "i")));
        body.put("accepted", true);
        return body;
    }

    private static RequestBuilder postConstraints(String json) {
        return post(BASE + "/constraints").with(validToken()).contentType(MediaType.APPLICATION_JSON).content(json);
    }

    private String content(RequestBuilder request) throws Exception {
        return content(mockMvc.perform(request).andReturn());
    }

    private static String content(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private List<Map<String, Object>> fieldErrors(RequestBuilder request, int status, String code) throws Exception {
        MvcResult result = mockMvc.perform(request).andReturn();
        String body = content(result);
        assertThat(result.getResponse().getStatus()).as(body).isEqualTo(status);
        assertThat(result.getResponse().getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat((String) JsonPath.read(body, "$.code")).isEqualTo(code);
        return JsonPath.read(body, "$.fieldErrors");
    }
}
