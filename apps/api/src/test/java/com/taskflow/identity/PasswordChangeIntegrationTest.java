package com.taskflow.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** 비밀번호 변경 (계약 {@code changePassword}, AC-313, 테스트 전략 S-09·R-05, ADR-005 §3.5). */
class PasswordChangeIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    @Test
    @Tag("AC-313")
    void wrongCurrentPasswordIs400WithTheFieldAndKeepsTheSession() {
        RegisteredUser user = api.register("pwmismatch");
        ApiResponse mismatch = user.browser().post("/api/v1/auth/me/password",
                Map.of("currentPassword", "NotMyPass1!", "newPassword", "NewPassw0rd!")).expectProblem(400,
                "CURRENT_PASSWORD_MISMATCH");
        assertThat((String) mismatch.json("$.fieldErrors[0].field")).isEqualTo("currentPassword");
        user.browser().get("/api/v1/auth/me").expectStatus(200);
    }

    @Test
    @Tag("AC-313")
    void changeKeepsThisSessionWithANewIdAndInvalidatesTheOthers() {
        RegisteredUser user = api.register("pwchange");
        Client sessionA = user.browser();
        Client sessionB = api.login(user);
        Client staleA = sessionA.cloneBrowser();
        String csrfBefore = sessionA.cookie(Client.CSRF_COOKIE);
        String newPassword = "NewPassw0rd!" + System.nanoTime();

        sessionA.post("/api/v1/auth/me/password",
                Map.of("currentPassword", user.password(), "newPassword", newPassword)).expectStatus(204);

        sessionA.get("/api/v1/auth/me").expectStatus(200);
        assertThat(sessionA.cookie(Client.SESSION_COOKIE)).as("현재 세션 ID 교체")
                .isNotEqualTo(staleA.cookie(Client.SESSION_COOKIE));
        assertThat(sessionA.cookie(Client.CSRF_COOKIE)).as("CSRF 토큰 교체").isNotEqualTo(csrfBefore);
        staleA.get("/api/v1/auth/me").expectProblem(401, "AUTHENTICATION_REQUIRED");
        sessionB.get("/api/v1/auth/me").expectProblem(401, "AUTHENTICATION_REQUIRED");

        api.anonymous().post("/api/v1/auth/login", Map.of("email", user.email(), "password", user.password()))
                .expectProblem(401, "INVALID_CREDENTIALS");
        api.anonymous().post("/api/v1/auth/login", Map.of("email", user.email(), "password", newPassword))
                .expectStatus(200);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE event_type = 'PASSWORD_CHANGED' AND actor_id = :id")
                .param("id", user.id()).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void newPasswordFollowsThePolicy() {
        RegisteredUser user = api.register("pwpolicy");
        user.browser().post("/api/v1/auth/me/password",
                Map.of("currentPassword", user.password(), "newPassword", "가".repeat(25)))
                .expectProblem(400, "PASSWORD_POLICY_VIOLATION");
        user.browser().post("/api/v1/auth/me/password",
                Map.of("currentPassword", user.password(), "newPassword", user.email()))
                .expectProblem(400, "PASSWORD_POLICY_VIOLATION");
        ApiResponse tooShort = user.browser().post("/api/v1/auth/me/password",
                Map.of("currentPassword", user.password(), "newPassword", "short")).expectProblem(400, "VALIDATION_FAILED");
        assertThat((String) tooShort.json("$.fieldErrors[0].field")).isEqualTo("newPassword");
        // 바뀌지 않았다
        api.anonymous().post("/api/v1/auth/login", Map.of("email", user.email(), "password", user.password()))
                .expectStatus(200);
    }

    /** AC-313·R-05: {@code password-change:account} 5회/15분 — 같은 사용자의 다른 세션에서 보내도 같은 카운터. */
    @Test
    @Tag("AC-313")
    void passwordChangeRateLimitIsPerAccount() {
        RegisteredUser user = api.register("pwlimit");
        Client other = api.login(user);
        for (int i = 0; i < 5; i++) {
            Client session = i % 2 == 0 ? user.browser() : other;
            session.post("/api/v1/auth/me/password", Map.of("currentPassword", "Wrong" + i + "Pass!", "newPassword",
                    "NewPassw0rd!x")).expectProblem(400, "CURRENT_PASSWORD_MISMATCH");
        }
        ApiResponse limited = user.browser().post("/api/v1/auth/me/password",
                Map.of("currentPassword", user.password(), "newPassword", "NewPassw0rd!x")).expectProblem(429,
                "RATE_LIMITED");
        assertThat(Long.parseLong(limited.header("Retry-After"))).isPositive();
    }

    @Test
    void passwordChangeRequiresSessionAndCsrf() {
        RegisteredUser user = api.register("pwcsrf");
        user.browser().withoutCsrfHeader().post("/api/v1/auth/me/password",
                Map.of("currentPassword", user.password(), "newPassword", "NewPassw0rd!x")).expectProblem(403,
                "CSRF_INVALID");
        api.anonymous().post("/api/v1/auth/me/password",
                Map.of("currentPassword", user.password(), "newPassword", "NewPassw0rd!x")).expectProblem(401,
                "AUTHENTICATION_REQUIRED");
    }
}
