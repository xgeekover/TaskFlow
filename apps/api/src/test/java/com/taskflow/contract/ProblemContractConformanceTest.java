package com.taskflow.contract;

import static com.taskflow.support.web.SpaCsrf.validToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.web.TestSupportController;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;

/**
 * 실제 problem 응답이 계약 {@code Problem}·{@code FieldError} 스키마를 지키는지 — 상태 코드 계열마다 하나 이상
 * (D-010·D-028: 모든 필드 항상 존재, {@code currentVersion} 은 VERSION_CONFLICT 가 아니면 null, 빈 {@code fieldErrors} 는
 * 빈 배열, 확장 필드 없음). 기대값은 하드코딩하지 않고 계약 파일에서 읽는다.
 */
@ActiveProfiles(TestSupportController.PROFILE)
class ProblemContractConformanceTest extends IntegrationTest {

    private static final String BASE = TestSupportController.BASE_PATH;

    @Autowired
    MockMvc mockMvc;

    private ProblemContract problemContract;

    @BeforeEach
    void loadContract() throws IOException {
        problemContract = ProblemContract.of(OpenApiContract.loadOrSkip());
    }

    @Test
    void anonymousRequestIs401Problem() throws Exception {
        assertConforms(get(BASE + "/time"), 401, "AUTHENTICATION_REQUIRED");
    }

    @Test
    @WithMockUser
    void problemsOfEveryStatusClassConformToTheContract() throws Exception {
        Map<String, Object> validation = assertConforms(post(BASE + "/validation").with(validToken())
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\": \"\", \"count\": 0}"), 400, "VALIDATION_FAILED");
        assertThat((Iterable<?>) validation.get("fieldErrors")).hasSize(2);
        // 이름 없는 알 수 없는 속성 → 특정 필드가 아닌 오류(field = null)도 스키마를 지킨다
        Map<String, Object> unnamed = assertConforms(post(BASE + "/validation").with(validToken())
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\": \"a\", \"count\": 1, \"\": 1}"),
                400, "VALIDATION_FAILED");
        assertThat(JsonPath.<String>read(unnamed, "$.fieldErrors[0].code")).isEqualTo("UNKNOWN_FIELD");
        assertThat(JsonPath.<Object>read(unnamed, "$.fieldErrors[0].field")).isNull();

        assertConforms(post(BASE + "/validation").with(validToken())
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\": "), 400, "MALFORMED_REQUEST");
        assertConforms(post(BASE + "/echo"), 403, "CSRF_INVALID");
        assertConforms(get(BASE + "/not-found"), 404, "RESOURCE_NOT_FOUND");
        assertConforms(get(BASE + "/items/not-a-uuid"), 404, "RESOURCE_NOT_FOUND");
        assertConforms(put(BASE + "/echo").with(validToken()), 405, "METHOD_NOT_ALLOWED");

        Map<String, Object> conflict = assertConforms(get(BASE + "/conflict"), 409, "VERSION_CONFLICT");
        assertThat(conflict.get("currentVersion")).isEqualTo(3);
        Map<String, Object> dbConflict = assertConforms(get(BASE + "/record-changed"), 409, "VERSION_CONFLICT");
        assertThat(dbConflict).containsEntry("currentVersion", null);

        assertConforms(post(BASE + "/validation").with(validToken())
                .contentType(MediaType.TEXT_PLAIN).content("name"), 415, "UNSUPPORTED_MEDIA_TYPE");
        Map<String, Object> domain = assertConforms(get(BASE + "/domain-field-error"), 422, "CUSTOM_FIELD_REQUIRED");
        assertThat((Iterable<?>) domain.get("fieldErrors")).hasSize(2);
        assertConforms(get(BASE + "/boom"), 500, "INTERNAL_ERROR");
    }

    private Map<String, Object> assertConforms(RequestBuilder request, int status, String code) throws Exception {
        MvcResult result = mockMvc.perform(request).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(status);
        assertThat(result.getResponse().getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        Map<String, Object> body = JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$");
        assertThat(body).containsEntry("code", code);
        problemContract.assertConforms(body, status);
        return body;
    }
}
