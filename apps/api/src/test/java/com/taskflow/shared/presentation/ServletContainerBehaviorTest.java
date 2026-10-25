package com.taskflow.shared.presentation;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.web.SessionProbeFilter;
import com.taskflow.support.web.SpaCsrf;
import com.taskflow.support.web.TestSupportController;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

/**
 * MockMvc 로는 보이지 않는 실제 서블릿 컨테이너(Tomcat) 동작: ERROR 디스패치 오류 응답, 컨테이너가 만드는 세션 쿠키,
 * 필터 순서(traceId 가 보안 응답보다 먼저).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
class ServletContainerBehaviorTest extends IntegrationTest {

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void requestRejectedByFirewallIsRenderedAsProblemViaErrorDispatch() throws Exception {
        // StrictHttpFirewall 이 ';' 를 거부 → sendError(400) → Tomcat ERROR 디스패치 → ProblemErrorController
        HttpResponse<String> response = send("/api/v1/test-support/time;jsessionid=abc");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat((String) JsonPath.read(response.body(), "$.code")).isEqualTo("MALFORMED_REQUEST");
        assertThat((String) JsonPath.read(response.body(), "$.type"))
                .isEqualTo("urn:taskflow:problem:malformed-request");
        assertThat((String) JsonPath.read(response.body(), "$.instance"))
                .isEqualTo("/api/v1/test-support/time;jsessionid=abc");
        assertThat((String) JsonPath.read(response.body(), "$.traceId"))
                .isEqualTo(response.headers().firstValue("X-Trace-Id").orElseThrow());
    }

    @Test
    void anonymousApiRequestIs401ProblemWithTraceIdOnRealServer() throws Exception {
        HttpResponse<String> response = send(TestSupportController.BASE_PATH + "/time");

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat((String) JsonPath.read(response.body(), "$.code")).isEqualTo("AUTHENTICATION_REQUIRED");
        assertThat(response.headers().firstValue("X-Trace-Id")).hasValueSatisfying(
                traceId -> assertThat(traceId).matches("[0-9a-f]{32}"));
        // 세션은 만들지 않고, SPA 가 읽을 CSRF 쿠키만 심는다 (HttpOnly 아님, SameSite=Lax, 개발 기본값은 Secure 아님).
        List<String> cookies = response.headers().allValues("Set-Cookie");
        assertThat(cookies).hasSize(1);
        List<String> attributes = attributes(cookies.getFirst());
        assertThat(attributes.getFirst()).startsWith("XSRF-TOKEN=");
        assertThat(attributes).contains("Path=/", "SameSite=Lax").doesNotContain("HttpOnly", "Secure");
    }

    @Test
    void sessionCookieUsesConfiguredNameAndAttributes() throws Exception {
        HttpResponse<String> response = send(SessionProbeFilter.PATH);

        assertThat(response.statusCode()).isEqualTo(204);
        List<String> cookies = response.headers().allValues("Set-Cookie");
        assertThat(cookies).hasSize(1);
        List<String> attributes = attributes(cookies.getFirst());
        assertThat(attributes.getFirst()).startsWith("TASKFLOW_SESSION=");
        assertThat(attributes).contains("HttpOnly", "SameSite=Lax", "Path=/");
        // 개발 기본값 TASKFLOW_COOKIE_SECURE=false (운영 프로필은 항상 Secure)
        assertThat(attributes).doesNotContain("Secure");
    }

    @Test
    void cookieTossingWithFormOrMultipartFieldIsRejectedByTheRealContainer() throws Exception {
        // D-012a: Tomcat 이 실제로 폼·multipart 본문을 파라미터로 파싱해도 서버는 _csrf 필드를 읽지 않는다.
        String tossed = "tossed-cookie-value";
        for (String field : List.of(tossed, SpaCsrf.xorMasked(tossed))) {
            HttpResponse<String> form = post("/api/v1/auth/login", tossed, "application/x-www-form-urlencoded",
                    SpaCsrf.PARAMETER + "=" + URLEncoder.encode(field, StandardCharsets.UTF_8), null);
            assertCsrfInvalid(form);

            String boundary = "taskflow-test-boundary";
            String multipartBody = "--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"" + SpaCsrf.PARAMETER + "\"\r\n\r\n"
                    + field + "\r\n--" + boundary + "--\r\n";
            HttpResponse<String> multipart = post("/api/v1/auth/login", tossed,
                    "multipart/form-data; boundary=" + boundary, multipartBody, null);
            assertCsrfInvalid(multipart);
        }
    }

    @Test
    void csrfHeaderMatchingTheCookiePassesOnTheRealContainer() throws Exception {
        HttpResponse<String> response = post("/api/v1/auth/login", "header-token", "application/json", "{}",
                "header-token");

        // CSRF 통과 → 엔드포인트 미구현(Phase 2)이라 404
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat((String) JsonPath.read(response.body(), "$.code")).isEqualTo("RESOURCE_NOT_FOUND");
    }

    private static void assertCsrfInvalid(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat((String) JsonPath.read(response.body(), "$.code")).isEqualTo("CSRF_INVALID");
    }

    private HttpResponse<String> post(String path, String csrfCookie, String contentType, String body,
            String csrfHeader) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Cookie", SpaCsrf.COOKIE + "=" + csrfCookie)
                .header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (csrfHeader != null) {
            builder.header(SpaCsrf.HEADER, csrfHeader);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static List<String> attributes(String setCookie) {
        return Arrays.stream(setCookie.split(";")).map(String::trim).toList();
    }

    private HttpResponse<String> send(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
