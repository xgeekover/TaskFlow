package com.taskflow.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.IntegrationTestBoundaries;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TestApi;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 테스트 전략 S-01: {@code TASKFLOW_COOKIE_SECURE=true}(운영 프로필은 항상 true)일 때 세션 쿠키와 CSRF 쿠키에 {@code Secure} 가
 * 붙는다. 설정이 다른 <b>별도 컨텍스트</b>다 — E-7 "컨텍스트 하나" 원칙의 예외(쿠키 속성은 기동 시 설정이라 같은 컨텍스트로는 볼 수
 * 없다), 보고서에 기록.
 */
@SpringBootTest(properties = "server.servlet.session.cookie.secure=true")
@AutoConfigureMockMvc
@Import(IntegrationTestBoundaries.class)
class SecureCookieIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Test
    void sessionAndCsrfCookiesAreSecureWhenConfigured() {
        Client browser = new TestApi(mockMvc).anonymous();
        ApiResponse csrf = browser.get("/api/v1/auth/csrf").expectStatus(200);
        // MockMvc 의 Set-Cookie 문자열은 서블릿 Cookie 의 SameSite 속성을 싣지 않는다 — 쿠키 객체로 본다(실제 컨테이너의 헤더는
        // ServletContainerBehaviorTest 가 본다).
        jakarta.servlet.http.Cookie xsrf = csrf.raw().getCookie(Client.CSRF_COOKIE);
        assertThat(xsrf).isNotNull();
        assertThat(xsrf.getSecure()).isTrue();
        assertThat(xsrf.isHttpOnly()).isFalse();
        assertThat(xsrf.getAttribute("SameSite")).isEqualTo("Lax");

        ApiResponse registered = browser.post("/api/v1/auth/register", Map.of("email", TestApi.uniqueEmail("secure"),
                "password", "Passw0rd!secure", "displayName", "보안")).expectStatus(201);
        assertThat(registered.setCookieHeaders()).anySatisfy(cookie -> assertThat(cookie)
                .startsWith(Client.SESSION_COOKIE + "=").contains("Secure").contains("HttpOnly").contains("SameSite=Lax"));
    }
}
