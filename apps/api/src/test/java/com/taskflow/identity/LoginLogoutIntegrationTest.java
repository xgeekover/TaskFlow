package com.taskflow.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 로그인·로그아웃·세션 보안 (계약 {@code login}·{@code logout}, D-012·D-044·D-048 A-03, AC-304~306·AC-308·AC-311,
 * 테스트 전략 S-01~S-03·S-05·C-04·C-05·R-01~R-04·R-07).
 */
class LoginLogoutIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    private static Map<String, Object> credentials(String email, String password) {
        return Map.of("email", email, "password", password);
    }

    @Test
    @Tag("AC-304")
    void loginEstablishesANewSessionAndRotatesTheCsrfToken() {
        RegisteredUser user = api.register("login");
        Client browser = api.anonymous();
        String csrfBefore = browser.csrfToken();

        ApiResponse ok = browser.post("/api/v1/auth/login", credentials(user.email(), user.password()))
                .expectStatus(200);

        assertThat((String) ok.json("$.id")).isEqualTo(user.id().toString());
        assertThat((String) ok.json("$.personalWorkspaceId")).isEqualTo(user.personalWorkspaceId().toString());
        assertThat(browser.cookie(Client.SESSION_COOKIE)).isNotNull();
        assertThat(ok.setCookieHeaders()).anySatisfy(cookie -> assertThat(cookie)
                .startsWith(Client.SESSION_COOKIE + "=").contains("HttpOnly").contains("SameSite=Lax").contains("Path=/"));
        assertThat(browser.cookie(Client.CSRF_COOKIE)).as("로그인 후 CSRF 토큰 교체").isNotNull().isNotEqualTo(csrfBefore);
        browser.get("/api/v1/auth/me").expectStatus(200);

        // C-05: 로그인 전 토큰은 더 이상 통하지 않는다(새 쿠키 + 옛 헤더 → 불일치)
        browser.withoutCsrfHeader().perform(HttpMethod.PATCH, org.springframework.test.web.servlet.request
                        .MockMvcRequestBuilders.patch("/api/v1/auth/me").header(Client.CSRF_HEADER, csrfBefore)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"displayName\":\"x\"}"))
                .expectProblem(403, "CSRF_INVALID");
        // 감사: 로그인 성공 1행(가입은 감사 대상 아님)
        assertThat(auditCount("LOGIN_SUCCEEDED", user.id())).isEqualTo(1);
    }

    /** S-02 세션 고정 방지: 이미 세션이 있는 브라우저로 다시 로그인하면 세션 ID 가 바뀌고 이전 ID 는 인증되지 않는다. */
    @Test
    @Tag("AC-304")
    void loginWithAnExistingSessionChangesTheSessionId() {
        RegisteredUser user = api.register("fixation");
        Client browser = user.browser();
        String before = browser.cookie(Client.SESSION_COOKIE);
        Client stale = browser.cloneBrowser();

        browser.post("/api/v1/auth/login", credentials(user.email(), user.password())).expectStatus(200);

        String after = browser.cookie(Client.SESSION_COOKIE);
        assertThat(after).isNotNull().isNotEqualTo(before);
        browser.get("/api/v1/auth/me").expectStatus(200);
        stale.get("/api/v1/auth/me").expectProblem(401, "AUTHENTICATION_REQUIRED");
        // 공격자가 심은 세션 ID(고정 시도)는 로그인 뒤 쓸모가 없다: 바뀐 ID 의 세션 행 하나만 남는다
        assertThat(sessionRows(user.id())).isEqualTo(1);
    }

    @Test
    @Tag("AC-304")
    void wrongPasswordAndUnknownEmailGetTheSameResponseAndAreAudited() {
        RegisteredUser user = api.register("enum");
        Client attacker = api.anonymous();

        ApiResponse wrongPassword = attacker.post("/api/v1/auth/login", credentials(user.email(), "WrongPass1!"))
                .expectProblem(401, "INVALID_CREDENTIALS");
        ApiResponse unknownEmail = attacker.post("/api/v1/auth/login",
                credentials(TestApi.uniqueEmail("nobody"), "WrongPass1!")).expectProblem(401, "INVALID_CREDENTIALS");

        assertThat(wrongPassword.problemWithoutTraceAndInstance()).isEqualTo(unknownEmail.problemWithoutTraceAndInstance());
        assertThat(attacker.cookie(Client.SESSION_COOKIE)).as("실패는 세션을 만들지 않는다").isNull();
        // R-07: 401 응답 경로에서도 실패 기록이 커밋된다(REQUIRES_NEW). 없는 계정은 행위자 NULL, 입력 이메일은 남기지 않는다.
        assertThat(auditCount("LOGIN_FAILED", user.id())).isEqualTo(1);
        List<Map<String, Object>> anonymous = jdbc.sql("""
                SELECT actor_id, ip_address, details FROM audit_logs
                 WHERE event_type = 'LOGIN_FAILED' AND actor_id IS NULL AND ip_address = :ip
                """).param("ip", attacker.remoteAddress()).query().listOfRows();
        assertThat(anonymous).hasSize(1);
        assertThat((String) anonymous.getFirst().get("details")).contains("traceId").doesNotContain("@");
    }

    @Test
    @Tag("AC-306")
    void logoutInvalidatesTheSessionAndIsIdempotentWithoutASession() {
        RegisteredUser user = api.register("logout");
        Client browser = user.browser();
        Client copy = browser.cloneBrowser();
        String sessionId = sessionIdOf(browser);
        assertThat(sessionExists(sessionId)).isTrue();

        ApiResponse loggedOut = browser.post("/api/v1/auth/logout").expectStatus(204);

        assertThat(loggedOut.body()).isEmpty();
        assertThat(loggedOut.setCookieHeaders()).anySatisfy(cookie -> assertThat(cookie)
                .startsWith(Client.SESSION_COOKIE + "=;").contains("Max-Age=0"));
        assertThat(browser.cookie(Client.SESSION_COOKIE)).isNull();
        assertThat(sessionExists(sessionId)).as("세션 행 삭제").isFalse();
        copy.get("/api/v1/auth/me").expectProblem(401, "AUTHENTICATION_REQUIRED");
        assertThat(auditCount("LOGOUT", user.id())).isEqualTo(1);

        // 세션 없이(유효 CSRF 만) 다시 — 204, 감사 기록은 늘지 않는다
        browser.post("/api/v1/auth/logout").expectStatus(204);
        copy.post("/api/v1/auth/logout").expectStatus(204);
        assertThat(auditCount("LOGOUT", user.id())).isEqualTo(1);
    }

    @Test
    void logoutRequiresTheCsrfHeaderEvenWithoutASession() {
        RegisteredUser user = api.register("logoutcsrf");
        user.browser().withoutCsrfHeader().post("/api/v1/auth/logout").expectProblem(403, "CSRF_INVALID");
        user.browser().get("/api/v1/auth/me").expectStatus(200);
        api.anonymous().withoutCsrfHeader().post("/api/v1/auth/logout").expectProblem(403, "CSRF_INVALID");
    }

    @Test
    void loginRequiresTheCsrfHeaderAndAValidBody() {
        RegisteredUser user = api.register("logincsrf");
        api.anonymous().withoutCsrfHeader().post("/api/v1/auth/login", credentials(user.email(), user.password()))
                .expectProblem(403, "CSRF_INVALID");
        ApiResponse invalid = api.anonymous().post("/api/v1/auth/login", Map.of("email", "x"))
                .expectProblem(400, "VALIDATION_FAILED");
        assertThat(invalid.<List<Object>>json("$.fieldErrors")).hasSize(2);
        api.anonymous().perform(HttpMethod.POST, post("/api/v1/auth/login").contentType(MediaType.TEXT_PLAIN)
                .content("x")).expectProblem(415, "UNSUPPORTED_MEDIA_TYPE");
    }

    /** S-05·D-044: 세션 행에 유휴 만료 3600초(TASKFLOW_SESSION_TIMEOUT 60m)와 principal = 사용자 ID 가 저장된다. */
    @Test
    @Tag("AC-308")
    void sessionRowStoresTheIdleTimeoutAndTheUserIdAsPrincipal() {
        RegisteredUser user = api.register("sessionrow");
        Map<String, Object> row = jdbc.sql("""
                SELECT MAX_INACTIVE_INTERVAL, PRINCIPAL_NAME FROM SPRING_SESSION WHERE SESSION_ID = :id
                """).param("id", sessionIdOf(user.browser())).query().singleRow();
        assertThat(((Number) row.get("MAX_INACTIVE_INTERVAL")).intValue()).isEqualTo(3600);
        assertThat(row.get("PRINCIPAL_NAME")).isEqualTo(user.id().toString());
    }

    /** AC-308: 유휴 시간이 지난 세션은 401 — 시계를 움직이지 않고 세션 행의 마지막 접근 시각을 과거로 만든다(테스트 전략 §3.2). */
    @Test
    @Tag("AC-308")
    void idleExpiredSessionIsUnauthenticated() {
        RegisteredUser user = api.register("idle");
        String sessionId = sessionIdOf(user.browser());
        jdbc.sql("""
                UPDATE SPRING_SESSION
                   SET LAST_ACCESS_TIME = LAST_ACCESS_TIME - 3601000, EXPIRY_TIME = EXPIRY_TIME - 3601000
                 WHERE SESSION_ID = :id
                """).param("id", sessionId).update();

        user.browser().get("/api/v1/auth/me").expectProblem(401, "AUTHENTICATION_REQUIRED");
    }

    // ── 레이트 리밋 (D-031·D-047, AC-311) ─────────────────────────────────────────

    /** AC-311(a)·R-01·R-02: 같은 계정 틀린 비밀번호 5회 → 6번째 429. 대소문자·공백만 바꾼 이메일도 같은 카운터. */
    @Test
    @Tag("AC-311")
    void loginAccountRateLimitCountsFailuresPerNormalizedEmail() {
        RegisteredUser user = api.register("acctlimit");
        String[] variants = {user.email(), user.email().toUpperCase(), " " + user.email() + " ",
            user.email(), user.email()};
        for (String variant : variants) {
            api.anonymous().post("/api/v1/auth/login", credentials(variant, "WrongPass1!"))
                    .expectProblem(401, "INVALID_CREDENTIALS");
        }
        ApiResponse limited = api.anonymous().post("/api/v1/auth/login", credentials(user.email(), user.password()))
                .expectProblem(429, "RATE_LIMITED");
        long retryAfter = Long.parseLong(limited.header("Retry-After"));
        assertThat(retryAfter).isPositive().isLessThanOrEqualTo(15 * 60);
        // R-08: 남은 시도 수 같은 내부 정보 없음 — problem 의 9개 필드뿐이고 detail 은 코드별 고정 문장
        assertThat(limited.jsonMap()).containsOnlyKeys("type", "title", "status", "detail", "instance", "code",
                "fieldErrors", "traceId", "currentVersion");
        assertThat((String) limited.json("$.detail")).isEqualTo("Too many requests. Try again later.");
    }

    /** R-01: 성공한 로그인은 계정 카운터를 채우지 않는다(여러 기기 로그인이 막히지 않게). */
    @Test
    void successfulLoginsDoNotConsumeTheAccountLimit() {
        RegisteredUser user = api.register("success");
        for (int i = 0; i < 8; i++) {
            api.anonymous().post("/api/v1/auth/login", credentials(user.email(), user.password())).expectStatus(200);
        }
    }

    /** R-03: 없는 계정도 같은 한도·같은 응답(계정 열거 방지). */
    @Test
    void unknownAccountsHitTheSameLimit() {
        String email = TestApi.uniqueEmail("ghost");
        for (int i = 0; i < 5; i++) {
            api.anonymous().post("/api/v1/auth/login", credentials(email, "WrongPass1!"))
                    .expectProblem(401, "INVALID_CREDENTIALS");
        }
        api.anonymous().post("/api/v1/auth/login", credentials(email, "WrongPass1!")).expectProblem(429, "RATE_LIMITED");
    }

    /** AC-311(c)·R-04: 같은 IP 에서 서로 다른 계정 실패 20회 → 21번째 429. X-Forwarded-For 를 바꿔도 키가 바뀌지 않는다. */
    @Test
    @Tag("AC-311")
    void loginIpRateLimitIgnoresForwardedHeaders() {
        String address = TestApi.uniqueAddress();
        for (int i = 0; i < 20; i++) {
            Client attacker = api.anonymous().from(address);
            attacker.perform(HttpMethod.POST, post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                            .header("X-Forwarded-For", "203.0.113." + i)
                            .content("{\"email\":\"" + TestApi.uniqueEmail("spray") + "\",\"password\":\"WrongPass1!\"}"))
                    .expectProblem(401, "INVALID_CREDENTIALS");
        }
        api.anonymous().from(address).perform(HttpMethod.POST, post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON).header("X-Forwarded-For", "198.51.100.77")
                        .content("{\"email\":\"" + TestApi.uniqueEmail("spray") + "\",\"password\":\"WrongPass1!\"}"))
                .expectProblem(429, "RATE_LIMITED");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE event_type = 'LOGIN_FAILED' AND ip_address = :ip")
                .param("ip", address).query(Long.class).single()).as("감사 IP 는 소켓 주소").isEqualTo(20);
    }

    // ── 도우미 ───────────────────────────────────────────────────────────────────

    private long auditCount(String eventType, UUID actor) {
        return jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE event_type = :type AND actor_id = :actor")
                .param("type", eventType).param("actor", actor).query(Long.class).single();
    }

    private long sessionRows(UUID userId) {
        return jdbc.sql("SELECT COUNT(*) FROM SPRING_SESSION WHERE PRINCIPAL_NAME = :principal")
                .param("principal", userId.toString()).query(Long.class).single();
    }

    private boolean sessionExists(String sessionId) {
        return jdbc.sql("SELECT COUNT(*) FROM SPRING_SESSION WHERE SESSION_ID = :id").param("id", sessionId)
                .query(Long.class).single() > 0;
    }

    /** 쿠키 값(Spring Session 기본 — 세션 ID 의 base64)에서 세션 ID. */
    static String sessionIdOf(Client browser) {
        return new String(Base64.getDecoder().decode(browser.cookie(Client.SESSION_COOKIE)));
    }
}
