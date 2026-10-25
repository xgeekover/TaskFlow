package com.taskflow.support.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;

/** {@link Client} 가 보낸 요청의 응답 — 본문은 UTF-8 로 읽는다(D-030). 계약 검증은 이미 끝난 상태다. */
public final class ApiResponse {

    private final MvcResult result;
    private final String body;

    ApiResponse(MvcResult result) throws Exception {
        this.result = result;
        this.body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    public int status() {
        return result.getResponse().getStatus();
    }

    public String body() {
        return body;
    }

    public MockHttpServletResponse raw() {
        return result.getResponse();
    }

    public String header(String name) {
        return result.getResponse().getHeader(name);
    }

    public List<String> setCookieHeaders() {
        return result.getResponse().getHeaders("Set-Cookie");
    }

    /** JsonPath 로 본문의 값. */
    public <T> T json(String path) {
        return JsonPath.read(body, path);
    }

    public Map<String, Object> jsonMap() {
        return JsonPath.read(body, "$");
    }

    /** problem 응답의 {@code code}(problem 이 아니면 null). */
    public String code() {
        String contentType = result.getResponse().getContentType();
        if (contentType == null || !contentType.startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE) || body.isBlank()) {
            return null;
        }
        return JsonPath.read(body, "$.code");
    }

    /** 상태 코드를 단언하고 자신을 돌려준다(실패 메시지에 본문 포함). */
    public ApiResponse expectStatus(int expected) {
        assertThat(status()).as("응답 상태 — 본문: %s", body).isEqualTo(expected);
        return this;
    }

    /** problem 응답의 상태와 코드를 단언한다. */
    public ApiResponse expectProblem(int expectedStatus, String expectedCode) {
        expectStatus(expectedStatus);
        assertThat(code()).as("problem code — 본문: %s", body).isEqualTo(expectedCode);
        return this;
    }

    /** 본문에서 {@code traceId}·{@code instance} 를 뺀 problem — "같은 응답" 비교용(AC 공통 규칙). */
    public Map<String, Object> problemWithoutTraceAndInstance() {
        Map<String, Object> problem = new java.util.LinkedHashMap<>(jsonMap());
        problem.remove("traceId");
        problem.remove("instance");
        return problem;
    }
}
