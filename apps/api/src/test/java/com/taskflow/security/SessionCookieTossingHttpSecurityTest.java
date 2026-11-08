package com.taskflow.security;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.web.TestSupportController;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P8-T06 — 세션 쿠키 심기(계정 혼동) 방어 (D-012a 가 Phase 8 로 미룬 것, ADR-005 §6 후보 ①). 같은 사이트(형제 서브도메인 — {@code Domain=
 * <부모>}, 같은 호스트의 다른 포트)는 다른 Path·Domain 으로 {@code TASKFLOW_SESSION}·{@code XSRF-TOKEN} 을 심을 수 있고, 브라우저는 그 쿠키를
 * 우리 쿠키와 <b>같은 이름으로 함께</b> 보낸다(Path 가 긴 쪽이 먼저 — RFC 6265 §5.4). 고치기 전에는 Spring Session 이 그 값들 중 저장소에 있는
 * 첫 값을, {@code CookieCsrfTokenRepository} 가 첫 {@code XSRF-TOKEN} 을 썼다 — 공격자가 먼저 오면 피해자는 공격자 계정으로 일한다.
 *
 * <p>요청의 {@code Cookie} 는 이름=값뿐이라 Path·Domain 이 보이지 않는다. 그래서 테스트는 브라우저가 보내는 모양(같은 이름 둘, 순서 두 가지,
 * {@code Cookie} 헤더 하나·둘)을 원시 소켓으로 그대로 보내고, 다른 Path·Domain 은 서버가 지우는 좌표(응답 {@code Set-Cookie})로 확인한다.
 * 실제 HTTP 인 이유: 쿠키 해석은 Tomcat 이 한다(MockMvc 는 이름당 하나만 만든다). 기대(설계 — {@code DuplicateCookieFilter}):
 * <ul>
 *   <li>같은 이름이 둘 이상이면 <b>어느 값도 쓰지 않는다</b> — 세션은 없는 것과 같고(보호 경로 401 {@code AUTHENTICATION_REQUIRED}),
 *       CSRF 토큰도 없는 것과 같다(상태 변경 403 {@code CSRF_INVALID} + 새 정본 토큰). 새 오류 코드·응답 형식은 없다.</li>
 *   <li>세션 쿠키가 중복이면 제시된 세션을 <b>모두 끝낸다</b> — 로그아웃이 피해자 세션을 남기지 않고, 심은 세션은 다른 피해자에게도 죽는다.</li>
 *   <li>정본 좌표(host-only·{@code Path=/})가 아닌 변종을 지운다(요청 경로의 접두사 × host-only·부모 도메인, 이름당 12개). 정본은 지우지
 *       않는다 — 정본만 지우고 공격자 것이 남으면 공격자 쿠키 하나만 남아 더는 감지할 수 없다.</li>
 *   <li>로그에는 이름·개수만(INFO 한 줄) — 쿠키 값·세션 ID·토큰·경고·스택 없음.</li>
 * </ul>
 * 사용자는 MockMvc 로 가입해 쿠키 값만 옮긴다(같은 Spring Session JDBC 저장소 — {@link RealHttpBrowser} 와 같은 이유로 실제 로그인은 하나만).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@ExtendWith(OutputCaptureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SessionCookieTossingHttpSecurityTest extends IntegrationTest {

    private static final String SESSION = Client.SESSION_COOKIE;
    private static final String CSRF = Client.CSRF_COOKIE;
    private static final String ME = "/api/v1/auth/me";
    /** 형제 서브도메인이 있는 호스트 — 부모 도메인 {@code taskflow.test} 로 심은 쿠키가 이 호스트에 온다. */
    private static final String SIBLING_HOST = "app.taskflow.test";

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;

    @BeforeAll
    void api() {
        api = new TestApi(mockMvc);
    }

    /** 공격자 쿠키가 먼저(Path 가 더 긴 심은 쿠키 — 브라우저 기본 순서) / 피해자 쿠키가 먼저. */
    enum Order {
        ATTACKER_FIRST, VICTIM_FIRST;

        List<String> arrange(String victim, String attacker) {
            return this == ATTACKER_FIRST ? List.of(attacker, victim) : List.of(victim, attacker);
        }
    }

    // ── 세션 쿠키 중복 ───────────────────────────────────────────────────────────────────

    /**
     * 피해자 A 와 공격자 B 가 각자 로그인한 세션을 가진다. A 의 브라우저가 {@code TASKFLOW_SESSION} 을 둘(B·A) 보내면 — 순서·헤더 배치와
     * 무관하게 — {@code GET /auth/me} 는 401 {@code AUTHENTICATION_REQUIRED} 이고 어느 계정도 드러나지 않는다. 제시된 두 세션은 끝나서 쿠키
     * 하나로 다시 보내도 인증되지 않고 저장소에 행이 없다. (고치기 전: 공격자가 먼저면 B 로 200, 피해자가 먼저면 A 로 200, 세션은 그대로.)
     */
    @Test
    void aPlantedSessionCookieNeverAuthenticatesInEitherOrderOrHeaderLayout() {
        SoftAssertions softly = new SoftAssertions();
        for (Order order : Order.values()) {
            for (boolean twoHeaders : List.of(false, true)) {
                String label = order + (twoHeaders ? " · Cookie 헤더 둘" : " · Cookie 헤더 하나");
                Pair pair = pair("me");
                List<String> values = order.arrange(pair.victimSession(), pair.attackerSession());
                List<String> cookieHeaders = twoHeaders
                        ? List.of(SESSION + "=" + values.get(0), SESSION + "=" + values.get(1))
                        : List.of(SESSION + "=" + values.get(0) + "; " + SESSION + "=" + values.get(1));
                Raw me = send("GET", ME, localhost(), cookieHeaders, Map.of(), null);
                softly.assertThat(me.status()).as("%s — %s", label, me).isEqualTo(401);
                softly.assertThat(me.code()).as(label).isEqualTo("AUTHENTICATION_REQUIRED");
                softly.assertThat(me.body()).as("%s — 어느 계정도 드러나지 않는다", label)
                        .doesNotContain(pair.attacker().id().toString()).doesNotContain(pair.victim().id().toString());
                softly.assertThat(alone(pair.attackerSession()).status()).as("%s — 심은 공격자 세션은 끝났다", label)
                        .isEqualTo(401);
                softly.assertThat(alone(pair.victimSession()).status()).as("%s — 피해자 세션도 끝났다(다시 로그인)", label)
                        .isEqualTo(401);
                softly.assertThat(sessionRows(pair.attacker()) + sessionRows(pair.victim())).as("%s — 세션 행", label)
                        .isZero();
            }
        }
        softly.assertAll();
    }

    /**
     * 상태 변경도 같다: 유효한 CSRF 토큰(쿠키 하나 + 같은 헤더)과 세션 쿠키 둘로 {@code PATCH /auth/me} 를 보내면 401 이고 A·B 어느 쪽의
     * 표시 이름도 바뀌지 않는다. (고치기 전: 공격자가 먼저면 B 의 이름이 바뀐다 — 피해자가 공격자 계정에 쓴다.)
     */
    @Test
    void aWriteUnderAPlantedSessionChangesNeitherAccount() {
        SoftAssertions softly = new SoftAssertions();
        for (Order order : Order.values()) {
            Pair pair = pair("write");
            List<String> values = order.arrange(pair.victimSession(), pair.attackerSession());
            String token = pair.victimToken();
            Raw patch = send("PATCH", ME, localhost(),
                    List.of(SESSION + "=" + values.get(0) + "; " + SESSION + "=" + values.get(1) + "; " + CSRF + "="
                            + token),
                    Map.of(Client.CSRF_HEADER, token),
                    rename("p8t06 tossed", order == Order.ATTACKER_FIRST ? pair.attacker() : pair.victim()));
            softly.assertThat(patch.status()).as("%s — %s", order, patch).isEqualTo(401);
            softly.assertThat(patch.code()).as("%s", order).isEqualTo("AUTHENTICATION_REQUIRED");
            softly.assertThat(displayName(pair.attacker())).as("%s — 공격자 계정에 쓰지 않았다", order)
                    .isEqualTo(pair.attacker().displayName());
            softly.assertThat(displayName(pair.victim())).as("%s — 피해자 계정도 그대로", order)
                    .isEqualTo(pair.victim().displayName());
        }
        softly.assertAll();
    }

    // ── CSRF 쿠키 중복 ───────────────────────────────────────────────────────────────────

    /**
     * 피해자 A 의 세션 하나에 {@code XSRF-TOKEN} 이 둘(심은 값 K·A 의 값 T)이면 순서와 헤더가 어느 값을 싣든 상태 변경은 403
     * {@code CSRF_INVALID} 이고 부작용이 없다 — 어느 쿠키 값도 기대 토큰이 아니다. 같은 응답이 새 정본 토큰(K·T 와 다른 값, {@code Path=/},
     * Domain 없음)을 심고, A 의 세션은 그대로다(CSRF 중복은 세션을 끝내지 않는다). (고치기 전: 앞의 쿠키 값과 같은 헤더면 통과한다.)
     */
    @Test
    void duplicateCsrfCookiesNeverPassWhicheverOrderAndWhicheverTokenTheHeaderCarries() {
        RegisteredUser victim = api.register("p8t06-csrf");
        String session = victim.browser().cookie(SESSION);
        String victimToken = victim.browser().csrfToken();
        String planted = "p8t06-planted-" + UUID.randomUUID();
        SoftAssertions softly = new SoftAssertions();
        for (Order order : Order.values()) {
            for (String header : List.of(planted, victimToken)) {
                String label = order + " · 헤더 = " + (header.equals(planted) ? "심은 토큰" : "피해자 토큰");
                List<String> tokens = order.arrange(victimToken, planted);
                Raw patch = send("PATCH", ME, localhost(),
                        List.of(SESSION + "=" + session + "; " + CSRF + "=" + tokens.get(0) + "; " + CSRF + "="
                                + tokens.get(1)),
                        Map.of(Client.CSRF_HEADER, header), rename("p8t06 csrf", victim));
                softly.assertThat(patch.status()).as("%s — %s", label, patch).isEqualTo(403);
                softly.assertThat(patch.code()).as(label).isEqualTo("CSRF_INVALID");
                List<SetCookie> issued = patch.issued(CSRF);
                softly.assertThat(issued).as("%s — 새 정본 토큰 하나", label).hasSize(1);
                issued.forEach(cookie -> {
                    softly.assertThat(cookie.value()).as(label).isNotIn(planted, victimToken);
                    softly.assertThat(cookie.coordinates()).as(label).isEqualTo(Coordinates.CANONICAL);
                });
                softly.assertThat(displayName(victim)).as("%s — 부작용 없음", label).isEqualTo(victim.displayName());
            }
        }
        Raw stillSignedIn = alone(session);
        softly.assertThat(stillSignedIn.status()).as("세션은 그대로 — %s", stillSignedIn).isEqualTo(200);
        softly.assertThat(stillSignedIn.status() == 200 ? stillSignedIn.<String>json("$.id") : null)
                .isEqualTo(victim.id().toString());
        softly.assertAll();
    }

    // ── 지우는 좌표(다른 Path·다른 Domain) ────────────────────────────────────────────────────────

    /**
     * 중복된 이름은 이 요청에 올 수 있었던 비정본 좌표마다 {@code Max-Age=0} 으로 지운다 — 요청 경로 {@code /api/v1/auth/me} 의 RFC 6265
     * 경로 접두사(짧은 것부터) × (부모 도메인 {@code Domain=taskflow.test}, host-only), 이름당 12개. 정본(host-only·{@code Path=/})은
     * 어느 이름도 지우지 않는다. {@code localhost}·IP 호스트에는 부모 도메인이 없어 host-only 변종 7개뿐이다. 개발 프로필이라 Secure 없음.
     */
    @Test
    void duplicatesAreExpiredAtEveryReachablePathAndParentDomainButNeverAtTheCanonicalCoordinates() {
        List<String> duplicates = List.of(SESSION + "=p8t06-x; " + SESSION + "=p8t06-y; " + CSRF + "=p8t06-k; " + CSRF
                + "=p8t06-t");
        List<Coordinates> sibling = List.of(
                new Coordinates("/", "taskflow.test"),
                new Coordinates("/api", "taskflow.test"), new Coordinates("/api", null),
                new Coordinates("/api/", "taskflow.test"), new Coordinates("/api/", null),
                new Coordinates("/api/v1", "taskflow.test"), new Coordinates("/api/v1", null),
                new Coordinates("/api/v1/", "taskflow.test"), new Coordinates("/api/v1/", null),
                new Coordinates("/api/v1/auth", "taskflow.test"), new Coordinates("/api/v1/auth", null),
                new Coordinates("/api/v1/auth/", "taskflow.test"));
        List<Coordinates> hostOnly = List.of(new Coordinates("/api", null), new Coordinates("/api/", null),
                new Coordinates("/api/v1", null), new Coordinates("/api/v1/", null), new Coordinates("/api/v1/auth", null),
                new Coordinates("/api/v1/auth/", null), new Coordinates("/api/v1/auth/me", null));
        Map<String, List<Coordinates>> expectedByHost = new LinkedHashMap<>();
        expectedByHost.put(SIBLING_HOST + ":" + port, sibling);
        expectedByHost.put(localhost(), hostOnly);
        expectedByHost.put("127.0.0.1:" + port, hostOnly);
        SoftAssertions softly = new SoftAssertions();
        expectedByHost.forEach((host, expected) -> {
            Raw me = send("GET", ME, host, duplicates, Map.of(), null);
            softly.assertThat(me.status()).as("%s — %s", host, me).isEqualTo(401);
            for (String name : List.of(SESSION, CSRF)) {
                List<SetCookie> expiries = me.expiries(name);
                softly.assertThat(expiries.stream().map(SetCookie::coordinates).toList()).as("%s %s", host, name)
                        .containsExactlyElementsOf(expected).doesNotContain(Coordinates.CANONICAL);
                softly.assertThat(expiries).as("%s %s — 개발 프로필(Secure 없음)", host, name)
                        .noneMatch(SetCookie::secure);
            }
            softly.assertThat(me.issued(SESSION)).as("%s — 세션 쿠키를 새로 심지 않는다", host).isEmpty();
            softly.assertThat(me.issued(CSRF).stream().map(SetCookie::coordinates).toList())
                    .as("%s — CSRF 저장소의 새 토큰은 정본 좌표", host).containsExactly(Coordinates.CANONICAL);
        });
        softly.assertAll();
    }

    // ── 회복: 로그아웃·로그인 ──────────────────────────────────────────────────────────────

    /**
     * 심은 쿠키가 계속 오는 동안에도 피해자는 로그아웃·로그인할 수 있다. 로그아웃(두 순서): 204, 제시된 두 세션이 모두 끝난다(고치기 전: 앞의
     * 유효한 세션만 끝나 다른 하나가 살아 있다). 로그인: 200 으로 피해자 계정이고, 새 세션 쿠키는 정본 좌표에 심은 값·피해자의 옛 값과 다른
     * 값이며 그 쿠키 하나로 피해자로 인증된다.
     */
    @Test
    void aVictimCanStillLogOutAndLogInWhileThePlantedCookieIsSent() {
        SoftAssertions softly = new SoftAssertions();
        for (Order order : Order.values()) {
            Pair pair = pair("logout");
            List<String> values = order.arrange(pair.victimSession(), pair.attackerSession());
            String token = pair.victimToken();
            Raw logout = send("POST", "/api/v1/auth/logout", localhost(),
                    List.of(SESSION + "=" + values.get(0) + "; " + SESSION + "=" + values.get(1) + "; " + CSRF + "="
                            + token),
                    Map.of(Client.CSRF_HEADER, token), null);
            softly.assertThat(logout.status()).as("%s 로그아웃 — %s", order, logout).isEqualTo(204);
            softly.assertThat(alone(pair.victimSession()).status()).as("%s — 피해자 세션 끝남", order).isEqualTo(401);
            softly.assertThat(alone(pair.attackerSession()).status()).as("%s — 공격자 세션 끝남", order).isEqualTo(401);
        }

        Pair pair = pair("login");
        String token = pair.victimToken();
        Raw login = send("POST", "/api/v1/auth/login", localhost(),
                List.of(SESSION + "=" + pair.attackerSession() + "; " + SESSION + "=" + pair.victimSession() + "; " + CSRF
                        + "=" + token),
                Map.of(Client.CSRF_HEADER, token), "{\"email\":\"" + pair.victim().email() + "\",\"password\":\""
                        + pair.victim().password() + "\"}");
        softly.assertThat(login.status()).as("로그인 — %s", login).isEqualTo(200);
        List<SetCookie> issued = login.issued(SESSION);
        softly.assertThat(issued).as("새 세션 쿠키 하나").hasSize(1);
        softly.assertThat(login.expiries(SESSION)).as("정본은 지우지 않는다").noneMatch(
                cookie -> cookie.coordinates().equals(Coordinates.CANONICAL));
        if (login.status() == 200 && issued.size() == 1) {
            SetCookie session = issued.getFirst();
            softly.assertThat(session.coordinates()).isEqualTo(Coordinates.CANONICAL);
            softly.assertThat(session.value()).isNotIn(pair.attackerSession(), pair.victimSession());
            Raw me = alone(session.value());
            softly.assertThat(me.status()).as("새 세션 — %s", me).isEqualTo(200);
            softly.assertThat(me.status() == 200 ? me.<String>json("$.id") : null).isEqualTo(pair.victim().id().toString());
        }
        softly.assertAll();
    }

    // ── 단일 쿠키(변화 없음) ─────────────────────────────────────────────────────────────────

    /**
     * 이름마다 쿠키가 하나면 지금까지와 같다: 읽기 200·쓰기 200, 지우는 {@code Set-Cookie} 없음, 세션 유지. 대소문자만 다른 이름
     * ({@code taskflow_session})은 다른 쿠키다 — 세션 저장소·CSRF 저장소도 이름을 대소문자 구분으로 찾는다.
     */
    @Test
    void singleCookiesBehaveExactlyAsBefore() {
        RegisteredUser user = api.register("p8t06-single");
        String session = user.browser().cookie(SESSION);
        String token = user.browser().csrfToken();
        String cookies = "taskflow_session=p8t06-other-app; " + SESSION + "=" + session + "; " + CSRF + "=" + token;
        SoftAssertions softly = new SoftAssertions();
        Raw me = send("GET", ME, localhost(), List.of(cookies), Map.of(), null);
        softly.assertThat(me.status()).as("%s", me).isEqualTo(200);
        softly.assertThat(me.status() == 200 ? me.<String>json("$.id") : null).isEqualTo(user.id().toString());
        Raw patch = send("PATCH", ME, localhost(), List.of(cookies), Map.of(Client.CSRF_HEADER, token),
                rename("p8t06 single", user));
        softly.assertThat(patch.status()).as("%s", patch).isEqualTo(200);
        softly.assertThat(displayName(user)).isEqualTo("p8t06 single");
        for (Raw answer : List.of(me, patch)) {
            softly.assertThat(answer.expiries(SESSION)).as("%s", answer).isEmpty();
            softly.assertThat(answer.expiries(CSRF)).as("%s", answer).isEmpty();
            softly.assertThat(answer.expiries("taskflow_session")).as("%s", answer).isEmpty();
        }
        softly.assertThat(alone(session).status()).as("세션 유지").isEqualTo(200);
        softly.assertAll();
    }

    // ── 로그 ──────────────────────────────────────────────────────────────────────────

    /**
     * 방어는 이름·개수만 INFO 한 줄로 남긴다 — 쿠키 값(base64 원문·디코딩한 세션 ID)·CSRF 토큰은 출력 어디에도 없고 WARN·ERROR·스택이 없다.
     */
    @Test
    void theDefenceLogsNamesOnlyNoValueNoStackAndNoWarning(CapturedOutput output) {
        Pair pair = pair("log");
        String planted = "p8t06-log-" + UUID.randomUUID();
        String token = pair.victimToken();
        int start = output.getAll().length();
        List<Raw> answers = List.of(
                send("GET", ME, localhost(), List.of(SESSION + "=" + pair.attackerSession() + "; " + SESSION + "="
                        + pair.victimSession() + "; " + CSRF + "=" + planted + "; " + CSRF + "=" + token), Map.of(), null),
                send("PATCH", ME, SIBLING_HOST + ":" + port, List.of(CSRF + "=" + token, CSRF + "=" + planted),
                        Map.of(Client.CSRF_HEADER, planted), rename("p8t06 log", pair.victim())));
        String logged = output.getAll().substring(start);
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(answers.stream().map(Raw::status).toList()).isEqualTo(List.of(401, 403));
        for (String secret : List.of(pair.attackerSession(), pair.victimSession(), decoded(pair.attackerSession()),
                decoded(pair.victimSession()), token, planted)) {
            softly.assertThat(logged).as("쿠키 값·세션 ID·토큰은 로그에 없다").doesNotContain(secret);
        }
        softly.assertThat(logged.lines().filter(line -> line.contains(" WARN ") || line.contains(" ERROR ")))
                .as("WARN·ERROR 없음").isEmpty();
        softly.assertThat(logged).as("스택 없음").doesNotContain("Exception").doesNotContain("\tat ");
        List<String> defence = logged.lines().filter(line -> line.contains("Duplicate cookie")).toList();
        softly.assertThat(defence).as("방어 로그 — 요청마다 INFO 한 줄").hasSize(2).allMatch(line -> line.contains(" INFO "));
        softly.assertThat(defence).as("이름은 남긴다").anyMatch(line -> line.contains(SESSION) && line.contains(CSRF));
        softly.assertAll();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────────

    private record Pair(RegisteredUser victim, RegisteredUser attacker) {

        String victimSession() {
            return victim.browser().cookie(SESSION);
        }

        String attackerSession() {
            return attacker.browser().cookie(SESSION);
        }

        String victimToken() {
            return victim.browser().csrfToken();
        }
    }

    /** 각자 로그인한(가입 = 자동 로그인) 피해자와 공격자. */
    private Pair pair(String purpose) {
        return new Pair(api.register("p8t06-" + purpose + "-victim"), api.register("p8t06-" + purpose + "-attacker"));
    }

    /** 세션 쿠키 하나로 {@code GET /auth/me}. */
    private Raw alone(String session) {
        return send("GET", ME, localhost(), List.of(SESSION + "=" + session), Map.of(), null);
    }

    /**
     * {@code PATCH /auth/me} 본문 — 표시 이름 + 그 계정의 지금 {@code version}(낙관적 잠금). 고치기 전 동작이 그 계정으로 쓰면 성공하도록
     * 대상 계정의 버전을 싣는다(빨강이 검증 400 이 아니라 "다른 계정에 썼다"로 드러나게).
     */
    private String rename(String displayName, RegisteredUser target) {
        long version = jdbc.sql("SELECT version FROM users WHERE id = :id").param("id", target.id()).query(Long.class)
                .single();
        return "{\"displayName\":\"" + displayName + "\",\"version\":" + version + "}";
    }

    private String displayName(RegisteredUser user) {
        return jdbc.sql("SELECT display_name FROM users WHERE id = :id").param("id", user.id()).query(String.class)
                .single();
    }

    private long sessionRows(RegisteredUser user) {
        return jdbc.sql("SELECT COUNT(*) FROM SPRING_SESSION WHERE PRINCIPAL_NAME = :principal")
                .param("principal", user.id().toString()).query(Long.class).single();
    }

    /** 쿠키 값(base64) → {@code SPRING_SESSION.SESSION_ID}. */
    private static String decoded(String cookieValue) {
        return new String(Base64.getDecoder().decode(cookieValue), StandardCharsets.US_ASCII);
    }

    private String localhost() {
        return "localhost:" + port;
    }

    /**
     * 원시 HTTP/1.1 요청({@code Connection: close}) — {@code Cookie} 헤더를 적은 그대로(개수·순서) 보내고 {@code Host} 를 정한다. JDK
     * {@code HttpClient} 는 {@code Host} 를 바꾸지 못한다.
     */
    private Raw send(String method, String path, String host, List<String> cookieHeaders, Map<String, String> headers,
            String jsonBody) {
        StringBuilder head = new StringBuilder(method).append(' ').append(path).append(" HTTP/1.1\r\n")
                .append("Host: ").append(host).append("\r\n").append("Connection: close\r\n");
        cookieHeaders.forEach(cookie -> head.append("Cookie: ").append(cookie).append("\r\n"));
        headers.forEach((name, value) -> head.append(name).append(": ").append(value).append("\r\n"));
        byte[] body = jsonBody == null ? new byte[0] : jsonBody.getBytes(StandardCharsets.UTF_8);
        if (jsonBody != null) {
            head.append("Content-Type: application/json\r\n");
        }
        if (jsonBody != null || !method.equals("GET")) {
            head.append("Content-Length: ").append(body.length).append("\r\n");
        }
        head.append("\r\n");
        String label = method + " " + path + " (Host " + host + ")";
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(30_000);
            OutputStream out = socket.getOutputStream();
            out.write(head.toString().getBytes(StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
            return Raw.parse(label, socket.getInputStream().readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(label, e);
        }
    }

    /** 쿠키 좌표 — {@code domain == null} 은 host-only. */
    record Coordinates(String path, String domain) {

        static final Coordinates CANONICAL = new Coordinates("/", null);
    }

    /** 응답의 {@code Set-Cookie} 하나. */
    record SetCookie(String name, String value, Map<String, String> attributes) {

        static SetCookie parse(String header) {
            String[] parts = header.split(";");
            String[] pair = parts[0].split("=", 2);
            Map<String, String> attributes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (int i = 1; i < parts.length; i++) {
                String[] attribute = parts[i].trim().split("=", 2);
                attributes.put(attribute[0], attribute.length > 1 ? attribute[1] : "");
            }
            return new SetCookie(pair[0].trim(), pair.length > 1 ? pair[1].trim() : "", attributes);
        }

        Coordinates coordinates() {
            String domain = attributes.get("Domain");
            return new Coordinates(attributes.get("Path"), domain == null ? null : domain.toLowerCase(Locale.ROOT));
        }

        boolean expiry() {
            return "0".equals(attributes.get("Max-Age"));
        }

        boolean secure() {
            return attributes.containsKey("Secure");
        }
    }

    /** 원시 응답 — 머리는 이름 대소문자 무시, 본문은 청크를 이은 것. */
    record Raw(String request, int status, Map<String, List<String>> headers, String body) {

        static Raw parse(String request, byte[] bytes) {
            String text = new String(bytes, StandardCharsets.UTF_8);
            int split = text.indexOf("\r\n\r\n");
            String[] lines = (split < 0 ? text : text.substring(0, split)).split("\r\n");
            Map<String, List<String>> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon > 0) {
                    headers.computeIfAbsent(lines[i].substring(0, colon).trim(), name -> new ArrayList<>())
                            .add(lines[i].substring(colon + 1).trim());
                }
            }
            String body = split < 0 ? "" : text.substring(split + 4);
            boolean chunked = headers.getOrDefault("Transfer-Encoding", List.of()).stream()
                    .anyMatch(value -> value.equalsIgnoreCase("chunked"));
            return new Raw(request, Integer.parseInt(lines[0].split(" ")[1]), headers, chunked ? dechunk(body) : body);
        }

        private static String dechunk(String chunked) {
            StringBuilder body = new StringBuilder();
            int at = 0;
            while (true) {
                int lineEnd = chunked.indexOf("\r\n", at);
                int size = Integer.parseInt(chunked.substring(at, lineEnd).trim(), 16);
                if (size == 0) {
                    return body.toString();
                }
                body.append(chunked, lineEnd + 2, lineEnd + 2 + size);
                at = lineEnd + 2 + size + 2;
            }
        }

        List<SetCookie> setCookies() {
            return headers.getOrDefault("Set-Cookie", List.of()).stream().map(SetCookie::parse).toList();
        }

        /** 그 이름을 지우는 {@code Set-Cookie}(빈 값 + {@code Max-Age=0}) — 응답 순서대로. */
        List<SetCookie> expiries(String name) {
            return setCookies().stream().filter(cookie -> cookie.name().equals(name) && cookie.expiry()).toList();
        }

        /** 그 이름에 값을 심는 {@code Set-Cookie}. */
        List<SetCookie> issued(String name) {
            return setCookies().stream()
                    .filter(cookie -> cookie.name().equals(name) && !cookie.expiry() && !cookie.value().isEmpty()).toList();
        }

        String code() {
            return headers.getOrDefault("Content-Type", List.of("")).getFirst().startsWith("application/problem+json")
                    ? JsonPath.read(body, "$.code") : null;
        }

        <T> T json(String path) {
            return JsonPath.read(body, path);
        }

        @Override
        public String toString() {
            return request + " → " + status + " " + (body.length() <= 300 ? body : body.substring(0, 300) + "…");
        }
    }
}
