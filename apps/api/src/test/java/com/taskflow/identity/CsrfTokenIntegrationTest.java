package com.taskflow.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * {@code GET /auth/csrf} (계약 {@code getCsrfToken}, D-012·D-012a, 테스트 전략 C-05·C-07): 본문 토큰 = {@code XSRF-TOKEN} 쿠키 원문,
 * 헤더 이름 {@code X-XSRF-TOKEN}, 캐시 금지, 세션을 만들지 않는다. 쿠키가 있으면 같은 토큰을 돌려준다.
 */
class CsrfTokenIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Test
    void csrfTokenEqualsTheCookieIsNotCachedAndCreatesNoSession() {
        Client browser = new TestApi(mockMvc).anonymous();

        ApiResponse first = browser.get("/api/v1/auth/csrf").expectStatus(200);

        assertThat((String) first.json("$.headerName")).isEqualTo("X-XSRF-TOKEN");
        assertThat((String) first.json("$.token")).isEqualTo(browser.cookie(Client.CSRF_COOKIE)).isNotBlank();
        assertThat(first.header("Cache-Control")).contains("no-store");
        assertThat(browser.cookie(Client.SESSION_COOKIE)).isNull();
        // 쿠키가 있으면 그대로 — 같은 토큰
        assertThat((String) browser.get("/api/v1/auth/csrf").json("$.token")).isEqualTo(first.<String>json("$.token"));
    }

    /** C-05: 로그인으로 바뀐 토큰을 {@code GET /auth/csrf} 로 다시 받으면 그 값이 다음 요청에 통한다. */
    @Test
    void afterLoginTheRefetchedTokenWorks() {
        TestApi api = new TestApi(mockMvc);
        RegisteredUser user = api.register("csrfrefetch");
        Client browser = api.anonymous();
        browser.post("/api/v1/auth/login", Map.of("email", user.email(), "password", user.password())).expectStatus(200);

        String refetched = browser.get("/api/v1/auth/csrf").json("$.token");

        assertThat(refetched).isEqualTo(browser.cookie(Client.CSRF_COOKIE));
        browser.patch("/api/v1/auth/me", Map.of("displayName", "새 토큰", "version", 0)).expectStatus(200);
    }
}
