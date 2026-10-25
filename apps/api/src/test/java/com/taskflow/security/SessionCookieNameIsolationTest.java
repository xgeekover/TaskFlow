package com.taskflow.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.web.TestSupportController;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

/**
 * P2-T04 보안 검토 — 세션 쿠키 이름 격리(결함 없음을 증명하는 부정 테스트). 서버가 심는 세션 쿠키는 {@code TASKFLOW_SESSION}
 * (D-012·D-036) 하나뿐이어야 하고, 서블릿 컨테이너 기본 {@code JSESSIONID} 나 Spring Session 기본 {@code SESSION} 이 함께
 * 나가서는 안 된다. {@code SessionCookieConfiguration} 이 직렬화기를 직접 정의하지 않으면 이름이 {@code SESSION} 으로 돌아가고
 * (그 클래스의 경고), {@code server.servlet.session.tracking-modes=cookie} 가 없으면 컨테이너가 {@code JSESSIONID} 를 더 심는다.
 *
 * <p>MockMvc 는 실제 컨테이너가 아니라 {@code JSESSIONID} 를 재현하지 못하므로 {@code RANDOM_PORT} 실제 HTTP 로 확인한다
 * (포트 8090 은 쓰지 않는다 — qa-engineer 의 E2E 전용). 애너테이션은 {@code ServletContainerBehaviorTest} 와 같아 컨텍스트
 * 캐시를 공유한다.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
class SessionCookieNameIsolationTest extends IntegrationTest {

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void onlyTaskflowSessionCookieIsEverSetNeverJsessionidOrDefaultSession() throws Exception {
        HttpResponse<String> csrf = send(HttpRequest.newBuilder(uri("/api/v1/auth/csrf")).GET().build());
        assertThat(csrf.statusCode()).isEqualTo(200);
        assertNoForeignSessionCookie(csrf.headers().allValues("Set-Cookie"));
        String token = JsonPath.read(csrf.body(), "$.token");
        String xsrfCookie = csrf.headers().allValues("Set-Cookie").stream()
                .filter(cookie -> cookie.startsWith("XSRF-TOKEN=")).map(cookie -> cookie.split(";", 2)[0]).findFirst()
                .orElseThrow();

        String email = "cookie-name-" + System.nanoTime() + "@example.com";
        HttpResponse<String> registered = send(HttpRequest.newBuilder(uri("/api/v1/auth/register"))
                .header("Content-Type", "application/json")
                .header("X-XSRF-TOKEN", token)
                .header("Cookie", xsrfCookie)
                .POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"" + email
                        + "\",\"password\":\"Passw0rd!cookie\",\"displayName\":\"쿠키\"}"))
                .build());

        assertThat(registered.statusCode()).as(registered.body()).isEqualTo(201);
        List<String> setCookies = registered.headers().allValues("Set-Cookie");
        assertNoForeignSessionCookie(setCookies);
        // 세션 쿠키는 정확히 TASKFLOW_SESSION 하나이고 보안 속성이 붙는다(HttpOnly·SameSite=Lax, 개발 기본 Secure 아님).
        List<String> session = setCookies.stream().filter(cookie -> cookie.startsWith("TASKFLOW_SESSION=")).toList();
        assertThat(session).hasSize(1);
        assertThat(session.getFirst()).contains("HttpOnly").contains("SameSite=Lax").contains("Path=/")
                .doesNotContain("Secure");
    }

    /** 어떤 응답에도 컨테이너·프레임워크 기본 세션 쿠키({@code JSESSIONID}, 대문자/소문자 {@code SESSION})가 없어야 한다. */
    private static void assertNoForeignSessionCookie(List<String> setCookies) {
        assertThat(setCookies).noneMatch(cookie -> {
            String name = cookie.split("=", 2)[0].trim();
            return name.equalsIgnoreCase("JSESSIONID") || name.equalsIgnoreCase("SESSION");
        });
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
