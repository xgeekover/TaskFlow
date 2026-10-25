package com.taskflow.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.identity.application.port.EmailSender.EmailMessage;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.mail.RecordingEmailSender;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 비밀번호 재설정 요청·확정 (계약 {@code requestPasswordReset}·{@code confirmPasswordReset}, D-012·D-044·D-049, AC-309·AC-310·
 * AC-311(e)(f), 테스트 전략 S-04·S-08·R-05·R-11).
 */
class PasswordResetIntegrationTest extends IntegrationTest {

    private static final Pattern TOKEN_IN_FRAGMENT = Pattern.compile("#token=([A-Za-z0-9_-]+)");
    private static final Duration MAIL_WAIT = Duration.ofSeconds(10);

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    RecordingEmailSender mail;

    @Autowired
    Clock clock;

    @Value("${taskflow.app.base-url}")
    String appBaseUrl;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    @Test
    @Tag("AC-309")
    void requestIsAlways202AndOnlyARegisteredAccountGetsAMailWithTheTokenInTheFragment() {
        RegisteredUser user = api.register("reset", "en");
        String nobody = TestApi.uniqueEmail("nobody");

        ApiResponse registered = api.anonymous().post("/api/v1/auth/password-reset/request",
                Map.of("email", " " + user.email().toUpperCase() + " ")).expectStatus(202);
        ApiResponse unregistered = api.anonymous().post("/api/v1/auth/password-reset/request", Map.of("email", nobody))
                .expectStatus(202);
        assertThat(registered.body()).isEqualTo(unregistered.body()).isEmpty();

        EmailMessage message = mail.awaitMessageTo(user.email(), 1, MAIL_WAIT).orElseThrow();
        assertThat(message.subject()).as("수신자 언어(en)").isEqualTo("[TaskFlow] Reset your password");
        String link = linkIn(message.body());
        assertThat(link).startsWith(appBaseUrl + "/password-reset/confirm#token=").doesNotContain("?");
        String token = tokenIn(message.body());
        assertThat(token).hasSize(43).matches("[A-Za-z0-9_-]+"); // 256비트 base64url
        assertThat(mail.messagesTo(nobody)).isEmpty();

        // DB 에는 SHA-256 해시만 — 원문 토큰은 어디에도 없다
        List<byte[]> hashes = jdbc.sql("SELECT token_hash FROM password_reset_tokens WHERE user_id = :id")
                .param("id", user.id()).query(byte[].class).list();
        assertThat(hashes).singleElement().satisfies(hash -> assertThat(hash).isEqualTo(sha256(token)));
        // 감사: 가입된 이메일은 그 사용자, 미가입은 행위자 NULL(입력 이메일은 남기지 않음)
        assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE event_type = 'PASSWORD_RESET_REQUESTED' AND actor_id = :id")
                .param("id", user.id()).query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM audit_logs WHERE event_type = 'PASSWORD_RESET_REQUESTED' AND actor_id IS NULL
                   AND details NOT LIKE :email
                """).param("email", "%" + nobody + "%").query(Long.class).single()).isPositive();
    }

    @Test
    void koreanAccountGetsAKoreanMail() {
        RegisteredUser user = api.register("resetko");
        api.anonymous().post("/api/v1/auth/password-reset/request", Map.of("email", user.email())).expectStatus(202);
        EmailMessage message = mail.awaitMessageTo(user.email(), 1, MAIL_WAIT).orElseThrow();
        assertThat(message.subject()).isEqualTo("[TaskFlow] 비밀번호 재설정 안내");
        assertThat(message.body()).contains("30분");
    }

    @Test
    @Tag("AC-310")
    void confirmChangesThePasswordInvalidatesEverySessionAndConsumesTheToken() {
        RegisteredUser user = api.register("confirm");
        Client sessionA = user.browser();
        Client sessionB = api.login(user);
        String token = requestToken(user);
        String newPassword = "Reset-Passw0rd!" + System.nanoTime();

        Client stranger = api.anonymous();
        ApiResponse confirmed = stranger.post("/api/v1/auth/password-reset/confirm",
                Map.of("token", token, "newPassword", newPassword)).expectStatus(204);
        assertThat(confirmed.body()).isEmpty();
        assertThat(stranger.cookie(Client.SESSION_COOKIE)).as("자동 로그인 없음").isNull();

        sessionA.get("/api/v1/auth/me").expectProblem(401, "AUTHENTICATION_REQUIRED");
        sessionB.get("/api/v1/auth/me").expectProblem(401, "AUTHENTICATION_REQUIRED");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM SPRING_SESSION WHERE PRINCIPAL_NAME = :p")
                .param("p", user.id().toString()).query(Long.class).single()).isZero();
        api.anonymous().post("/api/v1/auth/login", Map.of("email", user.email(), "password", newPassword))
                .expectStatus(200);
        api.anonymous().post("/api/v1/auth/login", Map.of("email", user.email(), "password", user.password()))
                .expectProblem(401, "INVALID_CREDENTIALS");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE event_type = 'PASSWORD_RESET_COMPLETED' AND actor_id = :id")
                .param("id", user.id()).query(Long.class).single()).isEqualTo(1);

        // 같은 토큰 재사용 → 400
        api.anonymous().post("/api/v1/auth/password-reset/confirm", Map.of("token", token, "newPassword", "Another1!x"))
                .expectProblem(400, "PASSWORD_RESET_TOKEN_INVALID");
    }

    /** 이 브라우저의 세션이 바로 그 사용자의 것이면 쿠키까지 정리된다(자동 로그인 없음). */
    @Test
    void confirmFromTheUsersOwnBrowserAlsoClearsItsSessionCookie() {
        RegisteredUser user = api.register("confirmown");
        String token = requestToken(user);

        ApiResponse confirmed = user.browser().post("/api/v1/auth/password-reset/confirm",
                Map.of("token", token, "newPassword", "Reset-Passw0rd!own")).expectStatus(204);

        assertThat(confirmed.setCookieHeaders()).anySatisfy(cookie -> assertThat(cookie)
                .startsWith(Client.SESSION_COOKIE + "=;").contains("Max-Age=0"));
        user.browser().get("/api/v1/auth/me").expectProblem(401, "AUTHENTICATION_REQUIRED");
    }

    /** S-08: 만료·재사용·위조 토큰은 구분 없이 같은 400 본문. */
    @Test
    @Tag("AC-310")
    void expiredUsedAndForgedTokensGetTheSameResponse() {
        RegisteredUser user = api.register("expired");
        String token = requestToken(user);
        Instant now = clock.instant();
        jdbc.sql("""
                UPDATE password_reset_tokens SET created_at = :created, expires_at = :expires WHERE token_hash = :hash
                """).param("created", JdbcValues.utc(now.minus(Duration.ofMinutes(61))))
                .param("expires", JdbcValues.utc(now.minus(Duration.ofMinutes(31))))
                .param("hash", sha256(token)).update();

        ApiResponse expired = api.anonymous().post("/api/v1/auth/password-reset/confirm",
                Map.of("token", token, "newPassword", "Reset-Passw0rd!x")).expectProblem(400, "PASSWORD_RESET_TOKEN_INVALID");
        ApiResponse forged = api.anonymous().post("/api/v1/auth/password-reset/confirm",
                Map.of("token", "A".repeat(43), "newPassword", "Reset-Passw0rd!x")).expectProblem(400,
                "PASSWORD_RESET_TOKEN_INVALID");
        assertThat(expired.problemWithoutTraceAndInstance()).isEqualTo(forged.problemWithoutTraceAndInstance());
        api.anonymous().post("/api/v1/auth/login", Map.of("email", user.email(), "password", user.password()))
                .expectStatus(200);
    }

    @Test
    void aNewRequestInvalidatesTheEarlierTokenAndPolicyViolationKeepsTheTokenUsable() {
        RegisteredUser user = api.register("reissue");
        String first = requestToken(user);
        api.anonymous().post("/api/v1/auth/password-reset/request", Map.of("email", user.email())).expectStatus(202);
        String second = tokenIn(mail.awaitMessageTo(user.email(), 2, MAIL_WAIT).orElseThrow().body());
        assertThat(second).isNotEqualTo(first);

        api.anonymous().post("/api/v1/auth/password-reset/confirm", Map.of("token", first, "newPassword", "Reset-Passw0rd!1"))
                .expectProblem(400, "PASSWORD_RESET_TOKEN_INVALID");
        // 정책 위반은 토큰을 소비하지 않는다
        ApiResponse policy = api.anonymous().post("/api/v1/auth/password-reset/confirm",
                Map.of("token", second, "newPassword", user.email())).expectProblem(400, "PASSWORD_POLICY_VIOLATION");
        assertThat((String) policy.json("$.fieldErrors[0].field")).isEqualTo("newPassword");
        api.anonymous().post("/api/v1/auth/password-reset/confirm", Map.of("token", second, "newPassword", "Reset-Passw0rd!2"))
                .expectStatus(204);
    }

    /**
     * R-11·AC-311(e) — {@code reset:account} 는 가입 여부와 무관하게 정규화한 제출 이메일로 센다: 가입·미가입 이메일 모두 같은
     * 번째(4번째) 요청에서 429 가 나고, 응답(상태·Retry-After 유무·본문)이 같다. IP 는 매번 다르게.
     */
    @Test
    @Tag("AC-311")
    void resetAccountLimitDoesNotRevealWhetherTheEmailIsRegistered() {
        RegisteredUser user = api.register("resetlimit");
        String nobody = TestApi.uniqueEmail("resetnobody");
        for (int i = 0; i < 3; i++) {
            String variant = i == 1 ? user.email().toUpperCase() : user.email();
            api.anonymous().post("/api/v1/auth/password-reset/request", Map.of("email", variant)).expectStatus(202);
            api.anonymous().post("/api/v1/auth/password-reset/request", Map.of("email", nobody)).expectStatus(202);
        }
        ApiResponse registered = api.anonymous().post("/api/v1/auth/password-reset/request",
                Map.of("email", user.email())).expectProblem(429, "RATE_LIMITED");
        ApiResponse unregistered = api.anonymous().post("/api/v1/auth/password-reset/request",
                Map.of("email", nobody)).expectProblem(429, "RATE_LIMITED");
        assertThat(registered.problemWithoutTraceAndInstance()).isEqualTo(unregistered.problemWithoutTraceAndInstance());
        assertThat(registered.header("Retry-After")).isNotNull();
        assertThat(unregistered.header("Retry-After")).isNotNull();
        assertThat(mail.awaitMessageTo(user.email(), 3, MAIL_WAIT)).isPresent();
        assertThat(mail.messagesTo(nobody)).isEmpty();
    }

    /** AC-311(f) — 같은 IP 에서 서로 다른 이메일로 10회 → 11번째 429. */
    @Test
    @Tag("AC-311")
    void resetIpLimit() {
        String address = TestApi.uniqueAddress();
        for (int i = 0; i < 10; i++) {
            api.anonymous().from(address).post("/api/v1/auth/password-reset/request",
                    Map.of("email", TestApi.uniqueEmail("resetip"))).expectStatus(202);
        }
        api.anonymous().from(address).post("/api/v1/auth/password-reset/request",
                Map.of("email", TestApi.uniqueEmail("resetip"))).expectProblem(429, "RATE_LIMITED");
    }

    /**
     * S-08 "메일은 커밋 뒤" — 요청 트랜잭션의 마지막 쓰기(감사 기록)를 이 사용자에게만 반응하는 트리거로 실패시키면 응답은 500 이고
     * 토큰 행도 메일도 없다(이벤트를 발행했어도 커밋되지 않았으므로 리스너가 돌지 않는다).
     */
    @Test
    void noMailIsSentWhenTheRequestTransactionRollsBack() throws Exception {
        RegisteredUser user = api.register("rollbackmail");
        String trigger = "trg_test_" + Long.toHexString(System.nanoTime());
        jdbc.sql("CREATE TRIGGER " + trigger + " BEFORE INSERT ON audit_logs FOR EACH ROW BEGIN "
                + "IF NEW.event_type = 'PASSWORD_RESET_REQUESTED' AND NEW.actor_id = '" + user.id() + "' THEN "
                + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'injected'; END IF; END").update();
        try {
            api.anonymous().post("/api/v1/auth/password-reset/request", Map.of("email", user.email()))
                    .expectProblem(500, "INTERNAL_ERROR");
        } finally {
            jdbc.sql("DROP TRIGGER IF EXISTS " + trigger).update();
        }
        Thread.sleep(500);
        assertThat(mail.messagesTo(user.email())).isEmpty();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM password_reset_tokens WHERE user_id = :id").param("id", user.id())
                .query(Long.class).single()).isZero();
    }

    @Test
    void mailDeliveryFailureDoesNotChangeTheResponse() {
        RegisteredUser user = api.register("smtpdown");
        mail.failFor(user.email());
        api.anonymous().post("/api/v1/auth/password-reset/request", Map.of("email", user.email())).expectStatus(202);
    }

    @Test
    void resetEndpointsRequireTheCsrfHeader() {
        api.anonymous().withoutCsrfHeader().post("/api/v1/auth/password-reset/request",
                Map.of("email", TestApi.uniqueEmail("x"))).expectProblem(403, "CSRF_INVALID");
        api.anonymous().withoutCsrfHeader().post("/api/v1/auth/password-reset/confirm",
                Map.of("token", "x", "newPassword", "Passw0rd!x")).expectProblem(403, "CSRF_INVALID");
    }

    // ── 도우미 ───────────────────────────────────────────────────────────────────

    private String requestToken(RegisteredUser user) {
        int before = mail.messagesTo(user.email()).size();
        api.anonymous().post("/api/v1/auth/password-reset/request", Map.of("email", user.email())).expectStatus(202);
        return tokenIn(mail.awaitMessageTo(user.email(), before + 1, MAIL_WAIT).orElseThrow().body());
    }

    static String tokenIn(String body) {
        Matcher matcher = TOKEN_IN_FRAGMENT.matcher(body);
        assertThat(matcher.find()).as("메일 본문에 #token= 링크").isTrue();
        return matcher.group(1);
    }

    private static String linkIn(String body) {
        return body.lines().filter(line -> line.contains("#token=")).findFirst().orElseThrow().trim();
    }

    static byte[] sha256(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
