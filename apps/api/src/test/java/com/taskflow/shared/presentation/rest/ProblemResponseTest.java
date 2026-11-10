package com.taskflow.shared.presentation.rest;

import static com.taskflow.support.web.SpaCsrf.validToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.web.TestSupportController;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** 오류가 RFC 9457 problem+json(D-010)으로 나가는지 — 테스트 전용 컨트롤러로 실제 /api/v1 경로에서 검증한다. */
@ActiveProfiles(TestSupportController.PROFILE)
@WithMockUser
@ExtendWith(OutputCaptureExtension.class)
class ProblemResponseTest extends IntegrationTest {

    private static final String BASE = TestSupportController.BASE_PATH;

    @Autowired
    MockMvc mockMvc;

    @Test
    void validationFailureListsFieldErrors() throws Exception {
        String body = assertProblem(mockMvc.perform(post(BASE + "/validation").with(validToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"\", \"count\": 0}")),
                400, "VALIDATION_FAILED", BASE + "/validation");

        List<Map<String, Object>> fieldErrors = JsonPath.read(body, "$.fieldErrors");
        assertThat(fieldErrors).extracting(error -> error.get("field"), error -> error.get("code"))
                .containsExactly(tuple("count", "OUT_OF_RANGE"), tuple("name", "REQUIRED"));
        assertThat(fieldErrors).allSatisfy(error -> assertThat((String) error.get("message")).isNotBlank());
    }

    @Test
    void methodParameterValidationFailureListsFieldErrors() throws Exception {
        assertProblem(mockMvc.perform(get(BASE + "/params").param("size", "0")), 400, "VALIDATION_FAILED",
                BASE + "/params");
        mockMvc.perform(get(BASE + "/params").param("size", "0"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("size"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"));
    }

    @Test
    void typeMismatchAndMissingParameterAreValidationFailures() throws Exception {
        mockMvc.perform(get(BASE + "/params").param("size", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("size"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"));
        mockMvc.perform(get(BASE + "/params"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("size"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"));
    }

    @Test
    void malformedJsonIsReportedWithoutParserDetails() throws Exception {
        String body = assertProblem(mockMvc.perform(post(BASE + "/validation").with(validToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": ")),
                400, "MALFORMED_REQUEST", BASE + "/validation");

        assertThat(body).doesNotContainIgnoringCase("unexpected").doesNotContain("jackson").doesNotContain("line:");
    }

    @Test
    void unsupportedContentTypeIs415() throws Exception {
        assertProblem(mockMvc.perform(post(BASE + "/validation").with(validToken())
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("name")),
                415, "UNSUPPORTED_MEDIA_TYPE", BASE + "/validation");
    }

    @Test
    void domainNotFoundIs404WithClientSafeDetail() throws Exception {
        assertProblem(mockMvc.perform(get(BASE + "/not-found")), 404, "RESOURCE_NOT_FOUND", BASE + "/not-found");
        mockMvc.perform(get(BASE + "/not-found")).andExpect(jsonPath("$.detail").value("Task was not found."));
    }

    @Test
    void domainVersionConflictIs409WithCurrentVersion() throws Exception {
        assertProblem(mockMvc.perform(get(BASE + "/conflict")), 409, "VERSION_CONFLICT", BASE + "/conflict");
        mockMvc.perform(get(BASE + "/conflict")).andExpect(jsonPath("$.currentVersion").value(3));
    }

    @Test
    void domainFieldViolationsBecomeSortedFieldErrors() throws Exception {
        String body = mockMvc.perform(get(BASE + "/domain-field-error"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("CUSTOM_FIELD_REQUIRED"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        List<Map<String, Object>> fieldErrors = JsonPath.read(body, "$.fieldErrors");
        assertThat(fieldErrors).extracting(error -> error.get("field"), error -> error.get("code"), error -> error.get("message"))
                .containsExactly(
                        tuple("customFieldValues.due_reason", "REQUIRED", "Required custom field is missing."),
                        // 메시지가 없으면 코드별 기본 문장
                        tuple("customFieldValues.risk_level", "REQUIRED", "Value is required."));
        assertThat((Object) JsonPath.read(body, "$.currentVersion")).isNull();
    }

    @Test
    void mariaDbRecordChangedErrorIsAnsweredAsVersionConflictWithoutDatabaseDetails(CapturedOutput output)
            throws Exception {
        // D-042 방어: 실제 서버가 낸 오류 1020(SIGNAL) → JdbcClient → 예외 번역기 → 409. currentVersion 은 알 수 없어 null.
        String body = assertProblem(mockMvc.perform(get(BASE + "/record-changed")), 409, "VERSION_CONFLICT",
                BASE + "/record-changed");

        assertThat((Object) JsonPath.read(body, "$.currentVersion")).isNull();
        assertThat((String) JsonPath.read(body, "$.detail")).isEqualTo("The resource was modified by another request.");
        assertThat(body).doesNotContain("Record has changed").doesNotContain("restarting").doesNotContain("SIGNAL")
                .doesNotContain("SQL");
        assertThat(output.getOut()).contains("answering 409 VERSION_CONFLICT");
    }

    @Test
    void unhandledExceptionIs500WithoutLeakingInternals(CapturedOutput output) throws Exception {
        String body = assertProblem(mockMvc.perform(get(BASE + "/boom")), 500, "INTERNAL_ERROR", BASE + "/boom");

        assertThat(body).doesNotContain("INTERNAL-DETAIL").doesNotContain("select")
                .doesNotContain("IllegalStateException").doesNotContain("at com.taskflow");
        assertThat((String) JsonPath.read(body, "$.detail")).isEqualTo("An unexpected error occurred.");

        // 서버 로그에는 원인과 같은 traceId 가 남는다 (로그 패턴의 %X{traceId}).
        String traceId = JsonPath.read(body, "$.traceId");
        assertThat(output.getOut())
                .contains("[" + traceId + "]")
                .contains("Unhandled exception on GET " + BASE + "/boom")
                .contains("java.lang.IllegalStateException: INTERNAL-DETAIL");
    }

    @Test
    void unsupportedMethodIs405WithAllowHeader() throws Exception {
        assertProblem(mockMvc.perform(put(BASE + "/echo").with(validToken())), 405, "METHOD_NOT_ALLOWED", BASE + "/echo");
        mockMvc.perform(put(BASE + "/echo").with(validToken())).andExpect(header().string("Allow", containsString("POST")));
    }

    @Test
    void unknownApiPathIs404() throws Exception {
        assertProblem(mockMvc.perform(get("/api/v1/does-not-exist")), 404, "RESOURCE_NOT_FOUND",
                "/api/v1/does-not-exist");
        assertProblem(mockMvc.perform(post("/api/v1/does-not-exist").with(validToken())), 404, "RESOURCE_NOT_FOUND",
                "/api/v1/does-not-exist");
    }

    @Test
    void timestampsAreIsoUtcStringsAndBodyIsUtf8() throws Exception {
        MvcResult result = mockMvc.perform(get(BASE + "/time"))
                .andExpect(status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat((String) JsonPath.read(body, "$.at")).isEqualTo("2026-10-25T08:00:00.123456Z");
        assertThat((String) JsonPath.read(body, "$.date")).isEqualTo("2026-10-25");
        assertThat((String) JsonPath.read(body, "$.text")).isEqualTo("한글 응답");
    }

    @Test
    void traceIdIsGeneratedPerRequestAndIncomingHeaderIsIgnored() throws Exception {
        MvcResult first = mockMvc.perform(get(BASE + "/not-found").header("X-Trace-Id", "attacker-chosen-id"))
                .andReturn();
        MvcResult second = mockMvc.perform(get(BASE + "/not-found")).andReturn();

        String firstTraceId = first.getResponse().getHeader("X-Trace-Id");
        String secondTraceId = second.getResponse().getHeader("X-Trace-Id");
        assertThat(firstTraceId).matches("[0-9a-f]{32}").isNotEqualTo("attacker-chosen-id");
        assertThat(secondTraceId).matches("[0-9a-f]{32}").isNotEqualTo(firstTraceId);
        assertThat((String) JsonPath.read(first.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.traceId"))
                .isEqualTo(firstTraceId);
    }

    /**
     * V-10 (D-033, NFR-182): 수신 W3C {@code traceparent} 의 trace-id 는 서버 traceId 와 <b>같은 형식</b>(소문자 hex 32자)이라 그대로
     * 받아 쓰기 쉽다 — 그래도 응답 헤더·본문 {@code traceId} 와 그 요청의 로그 줄은 서버가 만든 값이다(수신 {@code X-Trace-Id} 도 함께
     * 보내 둘 다 무시됨을 본다). 같은 {@code traceparent} 를 다시 보내도 traceId 는 요청마다 새로 만든다.
     */
    @Test
    void anIncomingTraceparentIsIgnoredAndTheServerTraceIdIsLogged(CapturedOutput output) throws Exception {
        String incomingTraceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        String traceparent = "00-" + incomingTraceId + "-00f067aa0ba902b7-01";
        MvcResult first = mockMvc.perform(get(BASE + "/boom").header("traceparent", traceparent)
                .header("X-Trace-Id", "attacker-chosen-id")).andReturn();
        MvcResult second = mockMvc.perform(get(BASE + "/boom").header("traceparent", traceparent)).andReturn();

        String header = first.getResponse().getHeader("X-Trace-Id");
        String body = first.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(first.getResponse().getStatus()).isEqualTo(500);
        assertThat(header).matches("[0-9a-f]{32}").isNotEqualTo(incomingTraceId).isNotEqualTo("attacker-chosen-id");
        assertThat(header).doesNotContain(incomingTraceId).isNotEqualTo(traceparent);
        assertThat((String) JsonPath.read(body, "$.traceId")).isEqualTo(header);
        assertThat(second.getResponse().getHeader("X-Trace-Id")).matches("[0-9a-f]{32}")
                .isNotEqualTo(incomingTraceId).isNotEqualTo(header);
        assertThat(output.getOut()).as("그 요청의 로그 줄은 서버 traceId 로 남는다").contains("[" + header + "]")
                .doesNotContain("[" + incomingTraceId + "]").doesNotContain("[attacker-chosen-id]");
    }

    /** problem+json 의 공통 형태를 검사하고 본문을 돌려준다. */
    private String assertProblem(ResultActions actions, int status, String code, String instance) throws Exception {
        MvcResult result = actions
                .andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:taskflow:problem:" + code.toLowerCase().replace('_', '-')))
                .andExpect(jsonPath("$.title").isNotEmpty())
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.detail").isNotEmpty())
                .andExpect(jsonPath("$.instance").value(instance))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.fieldErrors").isArray())
                .andExpect(jsonPath("$.traceId").value(matchesPattern("[0-9a-f]{32}")))
                .andReturn();
        String traceHeader = result.getResponse().getHeader("X-Trace-Id");
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((String) JsonPath.read(body, "$.traceId")).isEqualTo(traceHeader);
        // 계약 Problem 의 9개 필드가 항상 존재하고(null 이어도 생략하지 않음) 그 밖의 필드는 없다 (D-028).
        Map<String, Object> problem = JsonPath.read(body, "$");
        assertThat(problem).containsOnlyKeys("type", "title", "status", "detail", "instance", "code", "fieldErrors",
                "traceId", "currentVersion");
        if (!"VERSION_CONFLICT".equals(code)) {
            assertThat(problem).containsEntry("currentVersion", null);
        }
        if (!"VALIDATION_FAILED".equals(code)) {
            assertThat((List<?>) JsonPath.read(body, "$.fieldErrors")).isEmpty();
        }
        return body;
    }
}
