package com.taskflow.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.identity.application.RateLimitKey;
import com.taskflow.identity.application.RateLimitRules;
import com.taskflow.identity.application.RateLimiter;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.mail.RecordingEmailSender;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 민감정보 비노출 (D-027·D-033, AC-314, 테스트 전략 V-12·S-07) — 가입·로그인 실패·로그인·재설정 요청·확정·비밀번호 변경 동안
 * 캡처한 애플리케이션 로그와 저장된 감사 기록 어디에도 평문 비밀번호·재설정 토큰·링크·세션 ID·세션 쿠키 값이 없다. 그리고 이
 * 컨텍스트의 런타임 설정(레이트 리밋 = D-047 기본값 그대로 — R-10, BCrypt 는 테스트 강도)을 확인한다.
 */
@ExtendWith(OutputCaptureExtension.class)
class SensitiveDataIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    RecordingEmailSender mail;

    @Autowired
    RateLimiter rateLimiter;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Test
    @Tag("AC-314")
    void secretsNeverReachLogsOrAuditRecords(CapturedOutput output) {
        TestApi api = new TestApi(mockMvc);
        RegisteredUser user = api.register("secrets");
        List<String> secrets = new ArrayList<>(List.of(user.password(), "Wr0ng-Secret-Pass!"));
        secrets.add(user.browser().cookie(Client.SESSION_COOKIE));
        secrets.add(LoginLogoutIntegrationTest.sessionIdOf(user.browser()));

        api.anonymous().post("/api/v1/auth/login", Map.of("email", user.email(), "password", "Wr0ng-Secret-Pass!"))
                .expectStatus(401);
        Client second = api.login(user);
        secrets.add(second.cookie(Client.SESSION_COOKIE));
        secrets.add(LoginLogoutIntegrationTest.sessionIdOf(second));

        api.anonymous().post("/api/v1/auth/password-reset/request", Map.of("email", user.email())).expectStatus(202);
        String body = mail.awaitMessageTo(user.email(), 1, Duration.ofSeconds(10)).orElseThrow().body();
        String token = PasswordResetIntegrationTest.tokenIn(body);
        secrets.add(token);
        secrets.add(body.lines().filter(line -> line.contains("#token=")).findFirst().orElseThrow().trim());
        String resetPassword = "Reset-Secret-Pass!1";
        secrets.add(resetPassword);
        api.anonymous().post("/api/v1/auth/password-reset/confirm", Map.of("token", token, "newPassword", resetPassword))
                .expectStatus(204);
        Client third = api.anonymous();
        third.post("/api/v1/auth/login", Map.of("email", user.email(), "password", resetPassword)).expectStatus(200);
        String changedPassword = "Changed-Secret-Pass!2";
        secrets.add(changedPassword);
        third.post("/api/v1/auth/me/password", Map.of("currentPassword", resetPassword, "newPassword", changedPassword))
                .expectStatus(204);

        String logs = output.getAll();
        List<String> audit = jdbc.sql("SELECT event_type, ip_address, user_agent, details FROM audit_logs WHERE actor_id = :id")
                .param("id", user.id()).query((rs, rowNum) -> rs.getString("event_type") + " " + rs.getString("ip_address")
                        + " " + rs.getString("user_agent") + " " + rs.getString("details"))
                .list();
        assertThat(audit).hasSizeGreaterThanOrEqualTo(5);
        for (String secret : secrets) {
            assertThat(logs).as("로그에 민감값").doesNotContain(secret);
            assertThat(audit).as("감사 기록에 민감값").noneMatch(line -> line.contains(secret));
        }
        assertThat(audit).allMatch(line -> line.contains("traceId"));
    }

    /**
     * R-10: 이 컨텍스트의 D-047 키 한도·창 = D-047 표(바꾸지 않았다). 쓰기 한도 넷(D-093)은 한도만 {@code TEST_WRITE_RATE_LIMIT} 로 올렸고 창은
     * 기본값 그대로다(통합 테스트 베이스의 한 곳 — P8-T02 F4). BCrypt 강도만 테스트용으로 낮췄다(P-07).
     */
    @Test
    void runtimeSettingsOfTheTestContext() {
        RateLimitRules defaults = RateLimitRules.defaults();
        Map<RateLimitKey, RateLimitRules.Rule> expected = new EnumMap<>(defaults.rules());
        for (RateLimitKey key : List.of(RateLimitKey.COMMENT_CREATE_USER, RateLimitKey.ATTACHMENT_UPLOAD_USER,
                RateLimitKey.TASK_CREATE_USER, RateLimitKey.PROJECT_CREATE_USER)) {
            expected.put(key, new RateLimitRules.Rule(IntegrationTest.TEST_WRITE_RATE_LIMIT, defaults.rule(key).window()));
        }
        assertThat(rateLimiter.rules()).isEqualTo(new RateLimitRules(expected, defaults.maxTrackedKeys()));
        assertThat(passwordEncoder.encode("x")).startsWith("{bcrypt}$2a$0" + TEST_BCRYPT_STRENGTH + "$");
    }
}
