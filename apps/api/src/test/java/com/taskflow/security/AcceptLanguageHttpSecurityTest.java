package com.taskflow.security;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.shared.infrastructure.config.AcceptLanguageRemovalValve;
import com.taskflow.shared.infrastructure.config.RejectedPathErrorPageValve;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.web.TestSupportController;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.HttpCookie;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.apache.catalina.Pipeline;
import org.apache.catalina.Valve;
import org.apache.catalina.startup.Tomcat;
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
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P8-FIX-B1 — {@code Accept-Language} 의 로캘 수가 Tomcat 상한({@code maxLocaleCount} 10, 11.0.27)을 넘어도 응답이 바뀌지 않는다(P8-T07
 * cycle-2 리뷰 N2 — 기존 결함, D-095). Tomcat 은 로캘이 상한을 넘으면 요청의 첫 {@code getLocale()} 에서 {@code IllegalArgumentException}
 * 을 던지고, Spring 의 {@code RequestContextFilter} 가 REQUEST 디스패치마다 그것을 부른다 — 그래서 고치기 전에는 공개
 * {@code GET /auth/csrf}·비로그인/로그인 {@code /auth/me}·방화벽 {@code //}·없는 경로가 모두 500 {@code INTERNAL_ERROR} + ERROR 스택
 * 2건이었다(이 클래스의 첫 실행이 그것을 빨강으로 고정했다 — P8-FIX-B1 보고). API 는 이 헤더로 응답을 바꾸지 않으므로(ADR-007) 이제
 * 엔진 파이프라인의 {@link AcceptLanguageRemovalValve} 가 모든 요청에서 Tomcat 이 헤더를 해석하기 전에 지운다 — 어떤
 * {@code Accept-Language} 든 헤더가 없을 때와 같은 응답이다. 헤더를 해석하는 것은 실제 Tomcat 의 요청 객체뿐이라 실제 HTTP 로 친다(테스트
 * 전략 E-10 — MockMvc 는 이 단계를 거치지 않는다). 컨텍스트는 다른 실제 HTTP 보안 테스트와 같은 구성이라 공유한다.
 *
 * <p>비교 기준은 늘 <b>같은 호출자·같은 전송으로 헤더 없이 보낸 같은 요청</b>이다: 상태, 요청마다 달라도 되는 헤더(전송·시각·traceId)를
 * 뺀 모든 응답 헤더(이름·값, 새로 심는 쿠키는 값만 가린다), 본문(traceId·CSRF 토큰 값만 가린다)이 같아야 한다. 그리고 이 요청들 동안
 * WARN·ERROR·스택 줄이 없다 — 로그인한 호출자의 없는 경로에 Spring 이 원래 남기는 WARN 한 줄({@link #NO_MAPPING_WARN})만 예외이고, 그
 * 줄은 요청마다 정확히 하나다.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@ExtendWith(OutputCaptureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AcceptLanguageHttpSecurityTest extends IntegrationTest {

    private static final String CSRF = "/api/v1/auth/csrf";
    private static final String ME = "/api/v1/auth/me";
    private static final String UNKNOWN = "/api/v1/p8fixb1-no-such-resource";
    private static final String WORKSPACES = "/api/v1/workspaces";
    /** 컨테이너가 경로를 읽을 수조차 없어 직접 400 을 쓰는 요청(깨진 퍼센트 이스케이프 — P8-T07 범위 밖, 호스트의 ErrorReportValve). */
    private static final String UNREADABLE = "/api/v1/auth%ZZme";

    /** 로캘 11개 — 상한 10 보다 하나 많다(ContainerPathRejectionHttpSecurityTest 와 같은 목록). */
    private static final List<String> ELEVEN = List.of("en", "ko;q=0.9", "fr;q=0.8", "de;q=0.7", "es;q=0.6", "it;q=0.5",
            "ja;q=0.4", "zh;q=0.3", "pt;q=0.2", "ru;q=0.1", "nl;q=0.05");

    private static final Language NONE = new Language("Accept-Language 없음", List.of());
    private static final Language THREE = new Language("로캘 3개", List.of("ko-KR, ko;q=0.9, en;q=0.8"));
    private static final Language ELEVEN_IN_ONE = new Language("로캘 11개(한 헤더)", List.of(String.join(", ", ELEVEN)));
    private static final Language ELEVEN_IN_TWO = new Language("로캘 11개(두 헤더 6+5)",
            List.of(String.join(", ", ELEVEN.subList(0, 6)), String.join(", ", ELEVEN.subList(6, 11))));
    private static final Language TWO_HUNDRED = new Language("로캘 200개(한 헤더)", List.of(String.join(", ", locales(200))));

    /** 요청마다 달라도 되는 헤더(전송·시각·요청마다 새 traceId) — 나머지는 헤더가 없을 때와 이름·값이 같아야 한다. */
    private static final Set<String> PER_RESPONSE_HEADERS = Set.of("date", "connection", "keep-alive",
            "transfer-encoding", "content-length", "x-trace-id");

    /**
     * 로그인한 호출자의 없는 경로가 남기는 원래 WARN 한 줄 — Spring MVC({@code o.s.web.servlet.PageNotFound})가 핸들러 없는 요청마다
     * 남긴다(이 변경과 무관 — 헤더 없는 기준 요청도 같다). 이 줄만은 요청마다 정확히 하나여야 하고, 그 밖의 WARN·ERROR 는 없어야 한다.
     */
    private static final String NO_MAPPING_WARN = "o.s.web.servlet.PageNotFound";

    /** 엔드포인트마다 비로그인·로그인 호출자의 원래 응답(상태·problem code — problem 이 아니면 null). */
    private static final List<Endpoint> ENDPOINTS = List.of(
            new Endpoint("공개 CSRF 토큰", CSRF, new Expect(200, null), new Expect(200, null)),
            new Endpoint("내 정보", ME, new Expect(401, "AUTHENTICATION_REQUIRED"), new Expect(200, null)),
            new Endpoint("방화벽 //", "/api/v1//auth/me", new Expect(400, "MALFORMED_REQUEST"),
                    new Expect(400, "MALFORMED_REQUEST")),
            new Endpoint("없는 경로", UNKNOWN, new Expect(401, "AUTHENTICATION_REQUIRED"),
                    new Expect(404, "RESOURCE_NOT_FOUND")),
            new Endpoint("컨테이너 경로 거부 %2F", "/api/v1/auth%2Fme", new Expect(400, "MALFORMED_REQUEST"),
                    new Expect(400, "MALFORMED_REQUEST")),
            new Endpoint("API 밖 공개 경로", "/actuator/info", new Expect(200, null), new Expect(200, null)));

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    WebServerApplicationContext webServerContext;

    private RegisteredUser member;

    @BeforeAll
    void createWorld() {
        member = new TestApi(mockMvc).register("p8fixb1-member");
    }

    /**
     * 실제 브라우저처럼(JDK HTTP/1.1 클라이언트, {@link RealHttpBrowser}) 로캘 11개·200개를 한 헤더로 보내도 — 비로그인·로그인 모두,
     * 공개 {@code /auth/csrf} 200(본문 토큰 = 쿠키), {@code /auth/me} 401 {@code AUTHENTICATION_REQUIRED}/200(내 이메일), 방화벽
     * {@code //} 400 {@code MALFORMED_REQUEST}, 없는 경로 401/404 {@code RESOURCE_NOT_FOUND}, 컨테이너가 거부한 {@code %2F} 400
     * {@code MALFORMED_REQUEST}, API 밖 공개 경로 200 — 헤더가 없을 때와 같은 응답이고 WARN·ERROR·스택이 없다.
     */
    @Test
    void tooManyLocalesFromABrowserChangeNoAnswer(CapturedOutput output) {
        int start = output.getAll().length();
        SoftAssertions softly = new SoftAssertions();
        int unknownPathRequests = 0;
        for (Caller caller : browsers()) {
            unknownPathRequests += assertAnswersAsWithoutTheHeader(softly, caller, List.of(ELEVEN_IN_ONE, TWO_HUNDRED));
        }
        assertQuietLog(softly, output.getAll().substring(start), unknownPathRequests);
        softly.assertAll();
    }

    /**
     * 원시 HTTP/1.0 로 헤더 줄을 그대로 보낸다 — 로캘 11개를 <b>두 헤더</b>(6 + 5, 하나씩은 상한 안)로 나눠도, 한 헤더 11개·200개도,
     * 쿠키 없는 호출자(첫 {@code /auth/csrf} 가 {@code XSRF-TOKEN} 쿠키를 심는다 — 본문 토큰 = 쿠키)와 세션 쿠키를 실은 호출자 모두
     * 헤더가 없을 때와 같은 응답이고 WARN·ERROR·스택이 없다. 컨테이너가 경로를 읽을 수조차 없어 직접 쓰는 400({@code %ZZ} — 호스트의
     * {@code ErrorReportValve} 가 응답 언어를 고르려고 로캘을 읽는다; 고치기 전에는 그 읽기가 실패해 본문·헤더 없는 400 이었다)도 헤더가
     * 없을 때와 같은 HTML 400 이다.
     */
    @Test
    void tooManyLocalesOnTheWireChangeNoAnswer(CapturedOutput output) {
        int start = output.getAll().length();
        SoftAssertions softly = new SoftAssertions();
        int unknownPathRequests = 0;
        for (Caller caller : rawCallers()) {
            unknownPathRequests += assertAnswersAsWithoutTheHeader(softly, caller,
                    List.of(ELEVEN_IN_ONE, ELEVEN_IN_TWO, TWO_HUNDRED));
        }
        assertContainersOwn400AsWithoutTheHeader(softly, List.of(ELEVEN_IN_ONE, ELEVEN_IN_TWO, TWO_HUNDRED));
        assertQuietLog(softly, output.getAll().substring(start), unknownPathRequests);
        softly.assertAll();
    }

    /**
     * 대조(AC2) — 로캘 3개(상한 안)는 같은 엔드포인트·같은 호출자(브라우저·원시)에서, 그리고 컨테이너가 직접 쓰는 400 에서 헤더가 없을
     * 때와 같은 응답이다.
     */
    @Test
    void threeLocalesChangeNothing(CapturedOutput output) {
        int start = output.getAll().length();
        SoftAssertions softly = new SoftAssertions();
        int unknownPathRequests = 0;
        for (Caller caller : browsers()) {
            unknownPathRequests += assertAnswersAsWithoutTheHeader(softly, caller, List.of(THREE));
        }
        for (Caller caller : rawCallers()) {
            unknownPathRequests += assertAnswersAsWithoutTheHeader(softly, caller, List.of(THREE));
        }
        assertContainersOwn400AsWithoutTheHeader(softly, List.of(THREE));
        assertQuietLog(softly, output.getAll().substring(start), unknownPathRequests);
        softly.assertAll();
    }

    /**
     * ADR-007 — 받아들여진 요청의 본문도 헤더로 바뀌지 않는다. 검증 실패 problem 의 {@code fieldErrors[].message} 는 Bean Validation 이
     * 요청 로캘(Spring 의 {@code LocaleContextHolder} ← 요청의 {@code getLocale()})로 만든다 — 헤더가 남아 있으면 표준 제약
     * ({@code @NotNull})의 문장이 요청 언어를 따른다({@code ko} → 한국어, 이 클래스의 첫 실행이 빨강으로 고정했다). 헤더를 지우므로 어떤
     * 언어·몇 개든 헤더가 없을 때와 같은 400 {@code VALIDATION_FAILED} 이고 아무것도 만들지 않는다.
     */
    @Test
    void aValidationProblemDoesNotFollowTheHeader(CapturedOutput output) {
        int start = output.getAll().length();
        RealHttpBrowser session = RealHttpBrowser.sameSessionAs(port, member.browser());
        byte[] invalid = "{\"name\":null}".getBytes(StandardCharsets.UTF_8);
        Exchange baseline = Exchange.of(session.post(WORKSPACES, "application/json", true, invalid));
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(baseline.code()).as("기준 — 검증 실패 %s", baseline).isEqualTo("VALIDATION_FAILED");
        softly.assertThat(baseline.<List<String>>json("$.fieldErrors[*].code")).as("기준 %s", baseline).containsExactly("REQUIRED");
        for (Language language : List.of(new Language("ko", List.of("ko")), THREE, ELEVEN_IN_ONE)) {
            Exchange answer = Exchange.of(session.send("POST", WORKSPACES,
                    Map.of("Content-Type", "application/json", "Accept-Language", language.headerValues().get(0)), invalid,
                    true));
            softly.assertThat(answer.shape()).as("검증 실패 · %s — 헤더가 없을 때와 같은 응답 %s", language, answer)
                    .isEqualTo(baseline.shape());
        }
        assertQuietLog(softly, output.getAll().substring(start), 0);
        softly.assertAll();
    }

    /**
     * 밸브의 자리: 엔진 파이프라인에 하나 — 호스트·컨텍스트를 고르기 전, 호스트 파이프라인의 밸브(P8-T07 의
     * {@link RejectedPathErrorPageValve}·Boot 의 {@code ErrorReportValve})보다 먼저다. 호스트 파이프라인에는 없다(한 번만 지운다). 엔진·호스트
     * 파이프라인은 여전히 비동기를 지원한다(밸브 하나라도 지원하지 않으면 Tomcat 이 모든 요청을 비동기 불가로 표시한다).
     */
    @Test
    void theValveSitsOnceOnTheEngineAndKeepsItAsyncCapable() {
        Tomcat tomcat = ((TomcatWebServer) webServerContext.getWebServer()).getTomcat();
        Pipeline engine = tomcat.getEngine().getPipeline();
        Pipeline host = tomcat.getHost().getPipeline();
        List<Valve> engineValves = List.of(engine.getValves());
        List<Valve> hostValves = List.of(host.getValves());
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(engineValves).as("엔진 파이프라인 %s", engineValves)
                .filteredOn(AcceptLanguageRemovalValve.class::isInstance).hasSize(1);
        softly.assertThat(hostValves).as("호스트 파이프라인 %s", hostValves)
                .noneMatch(AcceptLanguageRemovalValve.class::isInstance)
                .filteredOn(RejectedPathErrorPageValve.class::isInstance).hasSize(1);
        softly.assertThat(engine.isAsyncSupported()).as("엔진 파이프라인의 비동기 지원").isTrue();
        softly.assertThat(host.isAsyncSupported()).as("호스트 파이프라인의 비동기 지원").isTrue();
        softly.assertAll();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────────

    /**
     * 호출자의 엔드포인트마다: 헤더 없는 기준 요청이 원래 응답이고, 주어진 {@code Accept-Language} 마다 같은 요청이 같은 원래 응답이며
     * 응답 모양(상태·헤더·본문 — {@link Exchange#shape()})이 기준과 같다.
     *
     * @return 로그인한 호출자로 없는 경로에 보낸 요청 수({@link #NO_MAPPING_WARN} 줄의 기대 수)
     */
    private int assertAnswersAsWithoutTheHeader(SoftAssertions softly, Caller caller, List<Language> languages) {
        int unknownPathRequests = 0;
        for (Endpoint endpoint : ENDPOINTS) {
            if (caller.member() && endpoint.path().equals(UNKNOWN)) {
                unknownPathRequests += 1 + languages.size();
            }
            Exchange baseline = caller.get(endpoint.path(), NONE);
            assertOriginalAnswer(softly, caller, endpoint, NONE, baseline);
            for (Language language : languages) {
                Exchange answer = caller.get(endpoint.path(), language);
                assertOriginalAnswer(softly, caller, endpoint, language, answer);
                softly.assertThat(answer.shape())
                        .as("%s · %s · %s — 헤더가 없을 때와 같은 응답 %s", caller, endpoint.label(), language, answer)
                        .isEqualTo(baseline.shape());
            }
        }
        return unknownPathRequests;
    }

    /** 컨테이너가 경로를 읽을 수 없어 직접 쓰는 HTML 400({@code %ZZ}) — 주어진 헤더마다 헤더가 없을 때와 같은 응답이다. */
    private void assertContainersOwn400AsWithoutTheHeader(SoftAssertions softly, List<Language> languages) {
        Exchange baseline = raw(UNREADABLE, null, NONE);
        softly.assertThat(baseline.status()).as("기준 — 컨테이너의 400 %s", baseline).isEqualTo(400);
        softly.assertThat(baseline.all("Content-Type")).as("기준 — 컨테이너의 HTML 400")
                .anyMatch(type -> type.startsWith("text/html"));
        for (Language language : languages) {
            Exchange answer = raw(UNREADABLE, null, language);
            softly.assertThat(answer.shape()).as("경로를 읽을 수 없는 400 · %s — 헤더가 없을 때와 같은 응답 %s", language, answer)
                    .isEqualTo(baseline.shape());
        }
    }

    /** 그 엔드포인트의 원래 응답인가 — 상태·problem code, CSRF 는 본문 토큰 = 쿠키(처음이면 심은 쿠키), 내 정보는 내 이메일. */
    private void assertOriginalAnswer(SoftAssertions softly, Caller caller, Endpoint endpoint, Language language,
            Exchange answer) {
        Expect expect = caller.member() ? endpoint.member() : endpoint.anonymous();
        String label = caller + " · " + endpoint.label() + " · " + language;
        softly.assertThat(answer.status()).as("%s — 상태 %s", label, answer).isEqualTo(expect.status());
        softly.assertThat(answer.code()).as("%s — problem code %s", label, answer).isEqualTo(expect.code());
        if (answer.status() != 200) {
            return;
        }
        if (endpoint.path().equals(CSRF)) {
            String cookie = caller.csrfCookie().get();
            if (cookie == null) {
                cookie = answer.setCookie(Client.CSRF_COOKIE);
                softly.assertThat(cookie).as("%s — 쿠키 없는 첫 요청은 XSRF-TOKEN 을 심는다", label).isNotBlank();
            }
            softly.assertThat(answer.<String>json("$.token")).as("%s — 본문 토큰 = 쿠키", label).isNotBlank()
                    .isEqualTo(cookie);
        }
        if (endpoint.path().equals(ME)) {
            softly.assertThat(answer.<String>json("$.email")).as("%s — 내 정보", label).isEqualTo(member.email());
        }
    }

    /**
     * 이 요청들 동안 WARN·ERROR·스택이 없다 — 로그인한 호출자의 없는 경로가 남기는 원래 WARN({@link #NO_MAPPING_WARN})만 그 요청마다
     * 정확히 한 줄이다(헤더가 줄을 더하거나 바꾸지 않는다).
     */
    private static void assertQuietLog(SoftAssertions softly, String logged, int unknownPathRequests) {
        List<String> warnings = logged.lines().filter(line -> line.contains(" WARN ") || line.contains(" ERROR ")).toList();
        softly.assertThat(warnings).as("없는 경로의 원래 WARN 말고는 WARN·ERROR 없음")
                .filteredOn(line -> !isNoMappingWarning(line)).isEmpty();
        softly.assertThat(warnings).as("없는 경로의 원래 WARN 은 그 요청마다 한 줄")
                .filteredOn(AcceptLanguageHttpSecurityTest::isNoMappingWarning).hasSize(unknownPathRequests);
        softly.assertThat(logged).as("스택 없음").doesNotContain("Exception").doesNotContain("\tat ");
    }

    private static boolean isNoMappingWarning(String line) {
        return line.contains(" WARN ") && line.contains(NO_MAPPING_WARN)
                && line.endsWith("No mapping for GET " + UNKNOWN);
    }

    /** 실제 HTTP/1.1 브라우저 둘 — CSRF 쿠키만 받은 비로그인, MockMvc 로 가입한 사용자의 세션. 헤더는 한 줄로만 보낸다. */
    private List<Caller> browsers() {
        RealHttpBrowser anonymous = RealHttpBrowser.anonymous(port);
        RealHttpBrowser session = RealHttpBrowser.sameSessionAs(port, member.browser());
        return List.of(
                new Caller("비로그인 브라우저", false, anonymous::csrfToken,
                        (path, language) -> Exchange.of(anonymous.get(path, language.asSingleHeader()))),
                new Caller("로그인 브라우저", true, session::csrfToken,
                        (path, language) -> Exchange.of(session.get(path, language.asSingleHeader()))));
    }

    /** 원시 HTTP/1.0 호출자 둘 — 쿠키 없음(CSRF 쿠키도 없음), 세션 쿠키. 헤더 줄을 그대로 보낸다(같은 헤더 여러 줄 가능). */
    private List<Caller> rawCallers() {
        return List.of(
                new Caller("쿠키 없는 원시 HTTP/1.0", false, () -> null, (path, language) -> raw(path, null, language)),
                new Caller("세션 쿠키 원시 HTTP/1.0", true, () -> member.browser().cookies().get(Client.CSRF_COOKIE),
                        (path, language) -> raw(path, sessionCookies(), language)));
    }

    /** 원시 소켓으로 보낼 세션 쿠키(세션·CSRF) — MockMvc 로 가입한 사용자의 것({@link RealHttpBrowser} 와 같은 세션). */
    private String sessionCookies() {
        member.browser().csrfToken();
        StringJoiner cookies = new StringJoiner("; ");
        member.browser().cookies().forEach((name, value) -> cookies.add(name + "=" + value));
        return cookies.toString();
    }

    /** 원시 HTTP/1.0 {@code GET} — 요청 줄·헤더를 바이트 그대로 보내고 연결이 닫힐 때까지 응답을 읽는다(HTTP/1.0 이라 청크가 없다). */
    private Exchange raw(String target, String cookies, Language language) {
        StringBuilder head = new StringBuilder("GET ").append(target).append(" HTTP/1.0\r\n")
                .append("Host: localhost:").append(port).append("\r\n");
        if (cookies != null) {
            head.append("Cookie: ").append(cookies).append("\r\n");
        }
        for (String value : language.headerValues()) {
            head.append("Accept-Language: ").append(value).append("\r\n");
        }
        head.append("\r\n");
        String label = "원시 GET " + target + " (" + language + ")";
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(30_000);
            OutputStream out = socket.getOutputStream();
            out.write(head.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
            return Exchange.parse(label, socket.getInputStream().readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(label, e);
        }
    }

    /** 서로 다른 2글자 언어 태그 {@code count} 개({@code aa;q=0.5}, {@code ab;q=0.5} …). */
    private static List<String> locales(int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> "" + (char) ('a' + i / 26) + (char) ('a' + i % 26) + ";q=0.5")
                .toList();
    }

    /** {@code Accept-Language} 헤더 줄들(없으면 빈 목록). */
    private record Language(String label, List<String> headerValues) {

        /** {@link RealHttpBrowser} 용 — 헤더 한 줄(없으면 빈 맵). */
        Map<String, String> asSingleHeader() {
            if (headerValues.size() > 1) {
                throw new IllegalStateException(label + " — 브라우저는 같은 헤더를 한 줄로만 보낸다(원시 요청을 쓴다)");
            }
            return headerValues.isEmpty() ? Map.of() : Map.of("Accept-Language", headerValues.get(0));
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** 원래 응답 — 상태와 problem code(problem 이 아니면 null). */
    private record Expect(int status, String code) {
    }

    private record Endpoint(String label, String path, Expect anonymous, Expect member) {
    }

    /** 호출자 — 로그인했는가, 보내는 CSRF 쿠키(없으면 null), 요청 방법. */
    private record Caller(String label, boolean member, Supplier<String> csrfCookie,
            BiFunction<String, Language, Exchange> transport) {

        Exchange get(String path, Language language) {
            return transport.apply(path, language);
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** 비교할 응답 모양 — 상태, 요청마다 달라도 되는 헤더를 뺀 헤더(이름 소문자 → 값), 본문. */
    private record Shape(int status, Map<String, List<String>> headers, String body) {
    }

    /** 응답 하나(실제 HTTP 브라우저 또는 원시 소켓) — 헤더 이름은 대소문자를 가리지 않는다. */
    private record Exchange(String request, int status, Map<String, List<String>> headers, String body) {

        static Exchange of(RealHttpBrowser.Response response) {
            Map<String, List<String>> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            response.headers().map().forEach((name, values) -> headers.put(name, List.copyOf(values)));
            return new Exchange(response.request(), response.status(), headers, response.text());
        }

        static Exchange parse(String request, byte[] bytes) {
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
            if (headers.getOrDefault("Transfer-Encoding", List.of()).stream().anyMatch("chunked"::equalsIgnoreCase)) {
                throw new IllegalStateException(request + " — HTTP/1.0 응답이 청크다");
            }
            return new Exchange(request, Integer.parseInt(lines[0].split(" ")[1]), headers,
                    split < 0 ? "" : text.substring(split + 4));
        }

        List<String> all(String name) {
            return headers.getOrDefault(name, List.of());
        }

        boolean isProblem() {
            List<String> type = all("Content-Type");
            return !type.isEmpty() && type.get(0).startsWith("application/problem+json");
        }

        String code() {
            return isProblem() ? JsonPath.read(body, "$.code") : null;
        }

        <T> T json(String path) {
            return JsonPath.read(body, path);
        }

        /** 응답이 심은 이름 {@code name} 쿠키의 값(없으면 null). */
        String setCookie(String name) {
            for (String header : all("Set-Cookie")) {
                for (HttpCookie cookie : HttpCookie.parse(header)) {
                    if (cookie.getName().equals(name)) {
                        return cookie.getValue();
                    }
                }
            }
            return null;
        }

        /**
         * 요청마다 달라도 되는 것을 뺀 모양: 전송·시각·traceId 헤더를 빼고, 새로 심는 쿠키는 값만 가리고(속성은 비교), 본문의 traceId·CSRF
         * 토큰 값만 가린다 — 나머지는 바이트 그대로 비교한다.
         */
        Shape shape() {
            Map<String, List<String>> stable = new TreeMap<>();
            headers.forEach((name, values) -> {
                String lower = name.toLowerCase(Locale.ROOT);
                if (!PER_RESPONSE_HEADERS.contains(lower)) {
                    stable.put(lower, lower.equals("set-cookie")
                            ? values.stream().map(value -> value.replaceFirst("^([^=;]+)=[^;]*", "$1=…")).toList()
                            : values);
                }
            });
            String stableBody = body.replaceAll("\"traceId\":\"[^\"]*\"", "\"traceId\":\"…\"")
                    .replaceAll("\"token\":\"[^\"]*\"", "\"token\":\"…\"");
            return new Shape(status, stable, stableBody);
        }

        @Override
        public String toString() {
            String text = body.length() <= 300 ? body : body.substring(0, 300) + "…";
            return request + " → " + status + " " + all("Content-Type") + " " + text.replace('\n', ' ');
        }
    }
}
