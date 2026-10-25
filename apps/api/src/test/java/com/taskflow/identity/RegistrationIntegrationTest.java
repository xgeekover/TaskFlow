package com.taskflow.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.taskflow.support.EventProbe;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** 회원가입 (계약 {@code register}, D-012, AC-001·AC-301~303, 테스트 전략 §13.3). */
class RegistrationIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    EventProbe eventProbe;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    private static Map<String, Object> registration(String email, String password, String displayName) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("password", password);
        body.put("displayName", displayName);
        return body;
    }

    @Test
    @Tag("AC-301")
    void registersWithNormalizedEmailLogsInAndCreatesThePersonalWorkspace() {
        Client browser = api.anonymous();
        String email = TestApi.uniqueEmail("normalize");
        String submitted = "  " + email.toUpperCase().replace("@EXAMPLE.COM", "@Example.COM") + " ";

        ApiResponse created = browser.post("/api/v1/auth/register",
                registration(submitted, "Passw0rd!x", "  홍길동  ")).expectStatus(201);

        assertThat((String) created.json("$.email")).isEqualTo(email);
        assertThat((String) created.json("$.displayName")).isEqualTo("홍길동");
        assertThat((String) created.json("$.locale")).isEqualTo("ko");
        assertThat((String) created.json("$.timeZone")).isEqualTo("Asia/Seoul");
        assertThat((Integer) created.json("$.version")).isZero();
        assertThat(created.setCookieHeaders()).anySatisfy(cookie -> assertThat(cookie)
                .startsWith(Client.SESSION_COOKIE + "=").contains("HttpOnly").contains("SameSite=Lax")
                .doesNotContain("Secure"));

        // 가입 = 자동 로그인
        ApiResponse me = browser.get("/api/v1/auth/me").expectStatus(200);
        assertThat((String) me.json("$.id")).isEqualTo(created.json("$.id"));
        String personalWorkspaceId = created.json("$.personalWorkspaceId");
        assertThat(personalWorkspaceId).isNotNull();

        // DB: BCrypt 해시(DelegatingPasswordEncoder 접두어), 원문 아님 (NFR-006)
        String hash = jdbc.sql("SELECT password_hash FROM users WHERE email = :email").param("email", email)
                .query(String.class).single();
        assertThat(hash).startsWith("{bcrypt}$2").doesNotContain("Passw0rd!x");

        // AC-001: PERSONAL 워크스페이스 정확히 1개, 내 역할 OWNER, 구성원 1명
        ApiResponse workspaces = browser.get("/api/v1/workspaces").expectStatus(200);
        List<Map<String, Object>> items = workspaces.json("$.items");
        assertThat(items).hasSize(1);
        assertThat(items.getFirst()).containsEntry("id", personalWorkspaceId).containsEntry("type", "PERSONAL")
                .containsEntry("myRole", "OWNER").containsEntry("memberCount", 1)
                .containsEntry("name", "개인 워크스페이스");
    }

    @Test
    void localeAndTimeZoneAreStoredAndThePersonalWorkspaceIsNamedInThatLanguage() {
        Client browser = api.anonymous();
        Map<String, Object> body = registration(TestApi.uniqueEmail("english"), "Passw0rd!en", "Jane");
        body.put("locale", "en");
        body.put("timeZone", "America/New_York");

        ApiResponse created = browser.post("/api/v1/auth/register", body).expectStatus(201);

        assertThat((String) created.json("$.locale")).isEqualTo("en");
        assertThat((String) created.json("$.timeZone")).isEqualTo("America/New_York");
        assertThat((String) browser.get("/api/v1/workspaces").json("$.items[0].name")).isEqualTo("Personal workspace");
    }

    @Test
    @Tag("AC-302")
    void duplicateEmailInAnyCaseIsRejected() {
        RegisteredUser existing = api.register("dup");

        api.anonymous().post("/api/v1/auth/register",
                        registration(existing.email().toUpperCase(), "Passw0rd!other", "다른 사람"))
                .expectProblem(409, "EMAIL_ALREADY_REGISTERED");
    }

    @Test
    @Tag("AC-302")
    void concurrentRegistrationsWithTheSameEmailCreateExactlyOneUser() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 3; round++) {
                String email = TestApi.uniqueEmail("race");
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Integer>> results = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    Client browser = api.anonymous();
                    browser.csrfToken();
                    results.add(pool.submit(() -> {
                        start.await();
                        return browser.post("/api/v1/auth/register", registration(email, "Passw0rd!race", "경쟁"))
                                .status();
                    }));
                }
                start.countDown();
                List<Integer> statuses = new ArrayList<>();
                for (Future<Integer> result : results) {
                    statuses.add(result.get(30, TimeUnit.SECONDS));
                }
                assertThat(statuses).as("라운드 %d", round).containsExactlyInAnyOrder(201, 409);
                assertThat(jdbc.sql("SELECT COUNT(*) FROM users WHERE email = :email").param("email", email)
                        .query(Long.class).single()).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @Tag("AC-303")
    void passwordPolicyBoundaries() {
        String email = TestApi.uniqueEmail("policy");
        Client browser = api.anonymous();

        ApiResponse tooShort = browser.post("/api/v1/auth/register", registration(email, "a".repeat(7), "정책"))
                .expectProblem(400, "VALIDATION_FAILED");
        assertThat((String) tooShort.json("$.fieldErrors[0].field")).isEqualTo("password");
        assertThat((String) tooShort.json("$.fieldErrors[0].code")).isEqualTo("TOO_SHORT");
        assertThat((String) browser.post("/api/v1/auth/register", registration(email, "a".repeat(65), "정책"))
                .expectProblem(400, "VALIDATION_FAILED").json("$.fieldErrors[0].code")).isEqualTo("TOO_LONG");
        // 한글 25자 = 75바이트 > 72 (BCrypt 한계)
        ApiResponse tooManyBytes = browser.post("/api/v1/auth/register", registration(email, "가".repeat(25), "정책"))
                .expectProblem(400, "PASSWORD_POLICY_VIOLATION");
        assertThat((String) tooManyBytes.json("$.fieldErrors[0].field")).isEqualTo("password");
        // 이메일과 같음(대소문자만 달라도)
        browser.post("/api/v1/auth/register", registration(email, email, "정책"))
                .expectProblem(400, "PASSWORD_POLICY_VIOLATION");
        browser.post("/api/v1/auth/register", registration(email, email.toUpperCase(), "정책"))
                .expectProblem(400, "PASSWORD_POLICY_VIOLATION");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM users WHERE email = :email").param("email", email)
                .query(Long.class).single()).isZero();

        // 경계 통과: 정확히 8자 · 64자(ASCII) · 한글 24자(72바이트)
        api.anonymous().post("/api/v1/auth/register", registration(TestApi.uniqueEmail("p8"), "a".repeat(8), "정책"))
                .expectStatus(201);
        api.anonymous().post("/api/v1/auth/register", registration(TestApi.uniqueEmail("p64"), "a".repeat(64), "정책"))
                .expectStatus(201);
        api.anonymous().post("/api/v1/auth/register", registration(TestApi.uniqueEmail("p72"), "가".repeat(24), "정책"))
                .expectStatus(201);
    }

    @Test
    void requestValidationFollowsTheContract() {
        Client browser = api.anonymous();
        String email = TestApi.uniqueEmail("invalid");

        assertField(browser.post("/api/v1/auth/register", registration("not-an-email", "Passw0rd!x", "a")),
                "email", "INVALID_FORMAT");
        assertField(browser.post("/api/v1/auth/register", registration(email, "Passw0rd!x", "　  ")),
                "displayName", "REQUIRED");
        assertField(browser.post("/api/v1/auth/register", registration(email, "Passw0rd!x", "가".repeat(51))),
                "displayName", "TOO_LONG");
        Map<String, Object> unknown = registration(email, "Passw0rd!x", "a");
        unknown.put("role", "OWNER");
        assertField(browser.post("/api/v1/auth/register", unknown), "role", "UNKNOWN_FIELD");
        Map<String, Object> badLocale = registration(email, "Passw0rd!x", "a");
        badLocale.put("locale", "fr");
        assertField(browser.post("/api/v1/auth/register", badLocale), "locale", "INVALID_VALUE");
        Map<String, Object> nullLocale = registration(email, "Passw0rd!x", "a");
        nullLocale.put("locale", null);
        assertField(browser.post("/api/v1/auth/register", nullLocale), "locale", "REQUIRED");
        Map<String, Object> badZone = registration(email, "Passw0rd!x", "a");
        badZone.put("timeZone", "Mars/Base");
        assertField(browser.post("/api/v1/auth/register", badZone), "timeZone", "INVALID_FORMAT");
        badZone.put("timeZone", "+09:00");
        assertField(browser.post("/api/v1/auth/register", badZone), "timeZone", "INVALID_FORMAT");

        browser.post("/api/v1/auth/register", "{\"email\": ").expectProblem(400, "MALFORMED_REQUEST");
        browser.perform(HttpMethod.POST, post("/api/v1/auth/register").contentType(MediaType.TEXT_PLAIN).content("x"))
                .expectProblem(415, "UNSUPPORTED_MEDIA_TYPE");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM users WHERE email = :email").param("email", email)
                .query(Long.class).single()).isZero();
    }

    @Test
    void registrationRequiresTheCsrfHeader() {
        api.anonymous().withoutCsrfHeader()
                .post("/api/v1/auth/register", registration(TestApi.uniqueEmail("nocsrf"), "Passw0rd!x", "a"))
                .expectProblem(403, "CSRF_INVALID");
    }

    /**
     * AC-001·FR-001 "가입과 같은 트랜잭션" — 연쇄의 마지막 단계(PERSONAL 워크스페이스 멤버십 INSERT)를 이 테스트의 이메일에만 반응하는
     * DB 트리거로 실패시키면(테스트 전략 E-17) 500 이고 사용자·워크스페이스가 하나도 남지 않는다. 트리거 메시지(카나리)는 응답에
     * 새지 않는다(V-09).
     */
    @Test
    @Tag("AC-001")
    void registrationIsAtomicWhenThePersonalWorkspaceStepFails() {
        String email = TestApi.uniqueEmail("atomic");
        String canary = "CANARY-" + System.nanoTime();
        String trigger = "trg_test_" + Long.toHexString(System.nanoTime());
        jdbc.sql("CREATE TRIGGER " + trigger + " BEFORE INSERT ON workspace_members FOR EACH ROW BEGIN "
                + "IF NEW.user_id = (SELECT id FROM users WHERE email = '" + email + "') THEN "
                + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = '" + canary + "'; END IF; END").update();
        try {
            ApiResponse failed = api.anonymous().post("/api/v1/auth/register",
                    registration(email, "Passw0rd!atomic", "원자성")).expectProblem(500, "INTERNAL_ERROR");
            assertThat(failed.body()).doesNotContain(canary).doesNotContain("SIGNAL").doesNotContain("workspace_members");
            assertThat(failed.setCookieHeaders()).noneMatch(cookie -> cookie.startsWith(Client.SESSION_COOKIE + "=")
                    && !cookie.startsWith(Client.SESSION_COOKIE + "=;"));
        } finally {
            jdbc.sql("DROP TRIGGER IF EXISTS " + trigger).update();
        }
        assertThat(jdbc.sql("SELECT COUNT(*) FROM users WHERE email = :email").param("email", email)
                .query(Long.class).single()).as("사용자 롤백").isZero();
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM workspaces w WHERE w.created_by NOT IN (SELECT id FROM users)
                """).query(Long.class).single()).as("고아 워크스페이스 없음(FK 가 막지만 확인)").isZero();
        // 트리거를 지운 뒤에는 같은 이메일로 가입된다 — 실패가 아무것도 남기지 않았다
        api.anonymous().post("/api/v1/auth/register", registration(email, "Passw0rd!atomic", "원자성"))
                .expectStatus(201);
    }

    /**
     * 가입 연쇄의 이벤트(UserRegistered → WorkspaceCreated)는 발행자와 <b>같은 스레드·같은 트랜잭션</b>에서 처리된다(AR-11 의 실행
     * 의미, overview §4.6 — 멀티캐스터에 실행기를 걸면 이 테스트가 깨진다).
     */
    @Test
    void registrationEventChainRunsSynchronouslyInsideTheRegistrationTransaction() {
        RegisteredUser user = api.register("sync");
        EventProbe.Observation observation = eventProbe.observed(user.personalWorkspaceId());
        assertThat(observation).isNotNull();
        assertThat(observation.threadName()).isEqualTo(Thread.currentThread().getName());
        assertThat(observation.transactionActive()).isTrue();
    }

    /** 레이트 리밋 {@code register:ip}(D-047 기본 10회/시간, R-05) — 같은 IP 의 한도+1 번째 가입은 429 + Retry-After. */
    @Test
    @Tag("AC-311")
    void registerIpRateLimit() {
        String sharedAddress = TestApi.uniqueAddress();
        int limit = 10;
        for (int i = 0; i < limit; i++) {
            api.anonymous().from(sharedAddress)
                    .post("/api/v1/auth/register", registration(TestApi.uniqueEmail("ipreg"), "Passw0rd!ip", "ip"))
                    .expectStatus(201);
        }
        ApiResponse limited = api.anonymous().from(sharedAddress)
                .post("/api/v1/auth/register", registration(TestApi.uniqueEmail("ipreg"), "Passw0rd!ip", "ip"))
                .expectProblem(429, "RATE_LIMITED");
        assertThat(Long.parseLong(limited.header("Retry-After"))).isPositive();
        // 다른 IP 는 영향 없음
        api.anonymous().post("/api/v1/auth/register", registration(TestApi.uniqueEmail("ipreg"), "Passw0rd!ip", "ip"))
                .expectStatus(201);
    }

    private static void assertField(ApiResponse response, String field, String code) {
        response.expectProblem(400, "VALIDATION_FAILED");
        List<Map<String, Object>> errors = response.json("$.fieldErrors");
        assertThat(errors).as(response.body()).anySatisfy(error -> {
            assertThat(error.get("field")).isEqualTo(field);
            assertThat(error.get("code")).isEqualTo(code);
        });
    }
}
