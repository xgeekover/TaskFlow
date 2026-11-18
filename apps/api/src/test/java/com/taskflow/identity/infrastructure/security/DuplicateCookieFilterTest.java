package com.taskflow.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.session.MapSession;
import org.springframework.session.MapSessionRepository;
import org.springframework.session.web.http.DefaultCookieSerializer;

/**
 * P8-T06 — {@link DuplicateCookieFilter} 단위: 지우는 머리의 형식(운영 {@code Secure}, 리뷰 R4 b)과 바이트 상한(리뷰 R1). 클래스가 패키지
 * 전용이라 같은 패키지에 둔다. 실제 HTTP 동작(Tomcat 쿠키 해석·필터 순서·로그)은 {@code SessionCookieTossingHttpSecurityTest}.
 */
class DuplicateCookieFilterTest {

    private static final String SESSION = "TASKFLOW_SESSION";
    /** 개발·테스트 CSRF 쿠키 이름(application.yml {@code taskflow.security.csrf-cookie-name} — 필터는 받은 이름을 쓴다, P8-T26). */
    private static final String CSRF = "XSRF-TOKEN";
    /** {@code Set-Cookie: } + 값 + CRLF — 앞단 버퍼가 세는 줄. */
    private static final int LINE_OVERHEAD = "Set-Cookie: ".length() + "\r\n".length();

    private final MapSessionRepository sessions = new MapSessionRepository(new ConcurrentHashMap<>());

    /**
     * 운영({@code server.servlet.session.cookie.secure=true})에서는 지우는 머리마다 {@code ; Secure} — Secure 로 심은 변종은 Secure 머리로만
     * 지울 수 있다. 개발(false)에서는 없다. 형제 호스트의 {@code /api/v1/auth/me} 는 운영에서도 두 이름 모두 12개가 바이트 상한 안이다.
     */
    @Test
    void expiryHeadersCarrySecureExactlyWhenSecureCookiesAreConfigured() throws Exception {
        for (boolean secure : List.of(true, false)) {
            Filtered filtered = filter(secure, "/api/v1/auth/me", "app.taskflow.test", duplicates());
            List<String> expiries = filtered.setCookies();
            assertThat(expiries).as("secure=%s", secure).hasSize(2 * DuplicateCookieFilter.MAX_EXPIRED_VARIANTS)
                    .allMatch(header -> header.startsWith(SESSION + "=; Max-Age=0; Path=/")
                            || header.startsWith(CSRF + "=; Max-Age=0; Path=/"));
            if (secure) {
                assertThat(expiries).allMatch(header -> header.endsWith("; Secure"));
            } else {
                assertThat(expiries).noneMatch(header -> header.contains("Secure"));
            }
            assertThat(expiries).contains(SESSION + "=; Max-Age=0; Path=/; Domain=taskflow.test" + (secure ? "; Secure" : ""))
                    .doesNotContain(SESSION + "=; Max-Age=0; Path=/" + (secure ? "; Secure" : ""));
        }
    }

    /**
     * {@value DuplicateCookieFilter#MAX_EXPIRY_PATH_LENGTH}자보다 긴 경로 후보는 지우지 않는다(정확히 그 길이는 지운다). 그래도 두 이름의
     * 쿠키는 모두 버려지고(다른 쿠키는 그대로) 제시된 세션은 지워진다 — 실패는 닫힌 쪽.
     */
    @Test
    void candidatePathsLongerThanTheLimitAreNotExpiredButTheCookiesAreStillDropped() throws Exception {
        int limit = DuplicateCookieFilter.MAX_EXPIRY_PATH_LENGTH;
        String longSegment = "/api/v1/" + "a".repeat(400) + "/x";
        assertThat(DuplicateCookieFilter.cookiePaths(longSegment)).containsExactly("/", "/api", "/api/", "/api/v1", "/api/v1/");
        assertThat(DuplicateCookieFilter.cookiePaths("/" + "a".repeat(limit - 1))).containsExactly("/", "/" + "a".repeat(limit - 1));
        assertThat(DuplicateCookieFilter.cookiePaths("/" + "a".repeat(limit))).containsExactly("/");

        Cookie[] cookies = duplicates();
        Filtered filtered = filter(true, "/api/" + "a".repeat(3_000) + "/x", "app.taskflow.test", cookies);

        assertThat(filtered.setCookies()).isNotEmpty().allMatch(header -> path(header).length() <= limit);
        assertThat(Arrays.stream(filtered.forwarded().getCookies()).map(Cookie::getName)).containsExactly("other");
        assertThat(sessionIds(cookies)).allMatch(id -> sessions.findById(id) == null);
    }

    /**
     * 경로 상한 안이어도 후보가 길고(115~127자) 부모 도메인이 길면 12개는 이름당 2 KB 를 넘는다 — 이름당 줄 바이트 합은
     * {@value DuplicateCookieFilter#MAX_EXPIRY_BYTES_PER_NAME} B 를 넘지 않고(넘칠 좌표는 건너뛴다), 짧은 좌표부터 지운다. 예산보다 큰
     * 좌표 하나가 뒤의 작은 좌표를 막지 않는다.
     */
    @Test
    void eachNameStaysWithinTheExpiryByteBudgetAndSkipsWhatDoesNotFit() throws Exception {
        String host = "app." + "d".repeat(60) + "." + "e".repeat(60) + ".test";
        String path = "/api/" + "b".repeat(110) + "/c/d/e/f/g/h";
        List<DuplicateCookieFilter.Coordinates> variants = DuplicateCookieFilter.expiryCoordinates(path, host);
        DuplicateCookieFilter secure = filter(true);
        int unbounded = variants.stream()
                .mapToInt(variant -> LINE_OVERHEAD + secure.expiryHeaders(SESSION, List.of(variant)).getFirst().length()).sum();
        assertThat(unbounded).as("상한이 없으면 넘는 경우다").isGreaterThan(2 * DuplicateCookieFilter.MAX_EXPIRY_BYTES_PER_NAME);

        Filtered filtered = filter(true, path, host, duplicates());
        for (String name : List.of(SESSION, CSRF)) {
            List<String> expiries = filtered.setCookies().stream().filter(header -> header.startsWith(name + "=")).toList();
            assertThat(expiries).as(name).isNotEmpty().allMatch(header -> header.endsWith("; Secure"));
            assertThat(expiries.stream().mapToInt(header -> LINE_OVERHEAD + header.length()).sum()).as(name)
                    .isLessThanOrEqualTo(DuplicateCookieFilter.MAX_EXPIRY_BYTES_PER_NAME);
            assertThat(expiries.getFirst()).as(name).startsWith(name + "=; Max-Age=0; Path=/; Domain=");
        }

        List<DuplicateCookieFilter.Coordinates> oversizedFirst = List.of(
                new DuplicateCookieFilter.Coordinates("/" + "x".repeat(2_000), null),
                new DuplicateCookieFilter.Coordinates("/api", null));
        assertThat(secure.expiryHeaders(SESSION, oversizedFirst)).containsExactly(SESSION + "=; Max-Age=0; Path=/api; Secure");
    }

    /**
     * P8-FIX-B10 (리뷰 R2, 선택 (b)) — 운영 이름 {@code __Host-TASKFLOW_SESSION}·{@code __Host-XSRF-TOKEN} 의 중복도 감지·값 버림·세션
     * 끝냄이 그대로이고, 비정본 변종의 지우는 줄도 그대로 보낸다(접두사 규칙을 지키지 않는 클라이언트에서는 그 줄이 변종을 지운다). 그 줄은 모두
     * {@code Path} 가 {@code /} 가 아니거나 {@code Domain} 이 있다 — 접두사 규칙을 지키는 브라우저가 버리는 줄이고, 로그는 그렇게 말한다
     * ("expired" 가 아니라 보낸 줄 수 + 접두사 안내). 개발 이름이면 안내가 없다.
     */
    @Test
    void hostPrefixedNamesKeepTheDefenceAndTheExpiryHeadersAndTheLogSaysWhatWasSent() throws Exception {
        String session = "__Host-TASKFLOW_SESSION";
        String csrf = "__Host-XSRF-TOKEN";
        Cookie[] cookies = duplicates(session, csrf);
        Logged<Filtered> run = logged(() -> filter(session, csrf, true, "/api/v1/auth/me", "app.taskflow.test", cookies));
        Filtered filtered = run.result();

        assertThat(Arrays.stream(filtered.forwarded().getCookies()).map(Cookie::getName)).as("두 이름의 값은 모두 버린다")
                .containsExactly("other");
        assertThat(sessionIds(session, cookies)).as("제시된 세션은 끝난다").hasSize(2).allMatch(id -> sessions.findById(id) == null);
        for (String name : List.of(session, csrf)) {
            List<String> expiries = filtered.setCookies().stream().filter(header -> header.startsWith(name + "=; Max-Age=0; "))
                    .toList();
            assertThat(expiries).as("%s 지우는 줄", name).hasSize(DuplicateCookieFilter.MAX_EXPIRED_VARIANTS)
                    .allMatch(header -> header.endsWith("; Secure"))
                    .as("%s — 모두 Path 가 / 가 아니거나 Domain 이 있다(접두사 규칙상 버려지는 줄)", name)
                    .allMatch(header -> !path(header).equals("/") || header.contains("; Domain="));
        }
        assertThat(filtered.setCookies()).hasSize(2 * DuplicateCookieFilter.MAX_EXPIRED_VARIANTS);
        assertThat(run.lines()).as("INFO 한 줄").singleElement().satisfies(line -> assertThat(line)
                .contains("2 presented session id(s) deleted if present")
                .contains((2 * DuplicateCookieFilter.MAX_EXPIRED_VARIANTS) + " expiry header(s) sent for non-canonical variants"
                        + " (browsers that enforce the __Host- prefix ignore those for __Host- names)")
                .contains(session + " x2", csrf + " x2").doesNotContain("expired", "planted", "victim"));

        Cookie[] plain = duplicates(SESSION, CSRF);
        Logged<Filtered> development = logged(() -> filter(SESSION, CSRF, false, "/api/v1/auth/me", "app.taskflow.test", plain));
        assertThat(development.result().setCookies()).hasSize(2 * DuplicateCookieFilter.MAX_EXPIRED_VARIANTS);
        assertThat(development.lines()).singleElement().satisfies(line -> assertThat(line)
                .contains((2 * DuplicateCookieFilter.MAX_EXPIRED_VARIANTS) + " expiry header(s) sent for non-canonical variants: ")
                .doesNotContain("__Host-"));

        assertThat(List.of("__Host-XSRF-TOKEN", "__host-XSRF-TOKEN", "__HOST-x")).allMatch(DuplicateCookieFilter::isHostPrefixed);
        assertThat(List.of("XSRF-TOKEN", "__Secure-x", "_Host-x", "__Host")).noneMatch(DuplicateCookieFilter::isHostPrefixed);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────────

    /** 필터가 넘긴 요청과 응답에 쓴 {@code Set-Cookie} 원문(쓴 순서). */
    private record Filtered(HttpServletRequest forwarded, List<String> setCookies) {
    }

    /** 실행 결과와 그동안 이 필터가 남긴 로그 줄(형식을 채운 메시지). */
    private record Logged<T>(T result, List<String> lines) {
    }

    private interface Action<T> {
        T run() throws Exception;
    }

    private static <T> Logged<T> logged(Action<T> action) throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(DuplicateCookieFilter.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            T result = action.run();
            return new Logged<>(result, appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        } finally {
            logger.detachAppender(appender);
        }
    }

    private DuplicateCookieFilter filter(boolean secure) {
        return filter(SESSION, CSRF, secure);
    }

    private DuplicateCookieFilter filter(String sessionName, String csrfName, boolean secure) {
        DefaultCookieSerializer serializer = new DefaultCookieSerializer();
        serializer.setCookieName(sessionName);
        return new DuplicateCookieFilter(sessionName, csrfName, serializer, sessions, secure);
    }

    private Filtered filter(boolean secure, String uri, String host, Cookie... cookies) throws Exception {
        return filter(SESSION, CSRF, secure, uri, host, cookies);
    }

    private Filtered filter(String sessionName, String csrfName, boolean secure, String uri, String host, Cookie... cookies)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setServerName(host);
        request.setCookies(cookies);
        RecordingResponse response = new RecordingResponse();
        MockFilterChain chain = new MockFilterChain();
        filter(sessionName, csrfName, secure).doFilter(request, response, chain);
        return new Filtered((HttpServletRequest) chain.getRequest(), List.copyOf(response.setCookies));
    }

    private Cookie[] duplicates() {
        return duplicates(SESSION, CSRF);
    }

    /** 저장소에 있는 세션 둘(값 = base64 세션 ID)의 쿠키, 같은 이름의 CSRF 쿠키 둘, 다른 쿠키 하나. */
    private Cookie[] duplicates(String sessionName, String csrfName) {
        List<Cookie> cookies = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            MapSession session = sessions.createSession();
            sessions.save(session);
            cookies.add(new Cookie(sessionName,
                    Base64.getEncoder().encodeToString(session.getId().getBytes(StandardCharsets.US_ASCII))));
        }
        cookies.add(new Cookie(csrfName, "planted"));
        cookies.add(new Cookie(csrfName, "victim"));
        cookies.add(new Cookie("other", "kept"));
        return cookies.toArray(Cookie[]::new);
    }

    private static List<String> sessionIds(Cookie[] cookies) {
        return sessionIds(SESSION, cookies);
    }

    private static List<String> sessionIds(String sessionName, Cookie[] cookies) {
        return Arrays.stream(cookies).filter(cookie -> cookie.getName().equals(sessionName))
                .map(cookie -> new String(Base64.getDecoder().decode(cookie.getValue()), StandardCharsets.US_ASCII)).toList();
    }

    private static String path(String setCookie) {
        return Arrays.stream(setCookie.split("; ")).filter(part -> part.startsWith("Path=")).findFirst().orElseThrow()
                .substring("Path=".length());
    }

    /**
     * {@code Set-Cookie} 원문을 그대로 모은다 — {@link MockHttpServletResponse} 는 그 머리를 쿠키로 해석해 다시 쓰므로(속성 순서·
     * {@code Expires} 추가) 바이트를 셀 수 없다.
     */
    private static final class RecordingResponse extends MockHttpServletResponse {

        private final List<String> setCookies = new ArrayList<>();

        @Override
        public void addHeader(String name, String value) {
            if (HttpHeaders.SET_COOKIE.equalsIgnoreCase(name)) {
                setCookies.add(value);
                return;
            }
            super.addHeader(name, value);
        }
    }
}
