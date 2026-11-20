package com.taskflow.identity.infrastructure.security;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.session.SessionRepository;
import org.springframework.session.web.http.DefaultCookieSerializer;

/**
 * 세션 쿠키 심기(계정 혼동) 방어 (P8-T06 — D-012a 가 Phase 8 로 미룬 것, ADR-005 §6 후보 ①).
 *
 * <p>같은 사이트(형제 서브도메인이 {@code Domain=<부모>} 로, 같은 호스트의 다른 포트가 다른 {@code Path} 로)는 {@code TASKFLOW_SESSION}·
 * {@code XSRF-TOKEN} 을 우리 쿠키와 다른 좌표에 심을 수 있고, 브라우저는 둘을 <b>같은 이름으로 함께</b> 보낸다(Path 가 긴 쪽이 먼저 —
 * RFC 6265 §5.4). 이 필터가 없으면 Spring Session({@code DefaultCookieSerializer.readCookieValues} → 저장소에 있는 첫 값)과
 * {@code CookieCsrfTokenRepository}({@code WebUtils.getCookie} → 첫 값)가 앞의 값을 쓴다 — 공격자가 먼저면 피해자는 공격자 계정으로
 * 일한다(spring-session-core 4.1.1·spring-security-web 7.1.2 바이트코드로 확인). 요청의 {@code Cookie} 에는 Path·Domain 이 없어 어느 값이
 * 우리 것인지 알 수 없으므로, 두 이름 중 하나라도 둘 이상이면 그 이름에 대해:
 * <ol>
 *   <li><b>어느 값도 쓰지 않는다</b> — 그 이름을 뺀 요청으로 넘긴다. 세션이 없는 요청(보호 경로 401 {@code AUTHENTICATION_REQUIRED},
 *       공개 경로·로그인은 그대로)·토큰이 없는 요청(상태 변경 403 {@code CSRF_INVALID}, CSRF 저장소가 새 정본 토큰을 심는다)과 같다 —
 *       새 오류 코드·응답 형식이 없다(계약 그대로).</li>
 *   <li>세션 쿠키면 제시된 세션 값을 <b>모두 끝낸다</b>({@link SessionRepository#deleteById} — 자체 트랜잭션이라 뒤의 예외가 되돌리지
 *       않는다). 어느 쪽이 피해자 것인지 모르니 둘 다다: 로그아웃이 피해자 세션을 남기지 않고, 여러 피해자에게 심은 공격자 세션 하나가 첫
 *       감지에서 죽는다. 피해자는 다시 로그인한다(로그인 요청도 같은 규칙으로 세션 없이 처리돼 새 정본 세션을 받는다).</li>
 *   <li>정본 좌표(host-only·{@code Path=/} — 이 서버가 심는 유일한 좌표)가 <b>아닌</b> 변종을 {@code Max-Age=0} 으로 지운다: 이 요청에 올 수
 *       있었던 좌표 = 요청 경로의 RFC 6265 경로 접두사(짧은 것부터) × (부모 도메인 ≤ {@value #MAX_PARENT_DOMAINS}개, host-only), 이름당
 *       {@value #MAX_EXPIRED_VARIANTS}개. 경로(와 호스트)는 요청을 보낸 쪽이 정하므로 지우는 머리는 <b>바이트로도</b> 막는다:
 *       {@value #MAX_EXPIRY_PATH_LENGTH}자보다 긴 경로 후보는 지우지 않고, 이름당 지우는 줄({@code Set-Cookie: …\r\n})의 합은
 *       {@value #MAX_EXPIRY_BYTES_PER_NAME} B 이하다(넘칠 좌표는 건너뛴다). 둘 다 중복이어도 2 KB 이하라 다른 응답 머리와 합쳐 앞단(nginx 기본
 *       {@code proxy_buffer_size} 4 KB)·Tomcat 응답 머리 상한 아래다 — 상한이 없으면 인증 없이 중복 쿠키 둘과 긴 경로 하나로 502·500 을
 *       낼 수 있었다(리뷰 R1). <b>정본은 지우지 않는다</b> — 정본만 지워지고 공격자 것이 남으면 공격자 쿠키 하나만 남아 더는 감지할 수 없다.
 *       못 지운 변종(깊은 경로·긴 경로·예산 밖)이 남으면 다음 요청도 같은 규칙으로 버려진다(실패는 닫힌 쪽).
 *       {@code Domain=<요청 호스트>}·IP 호스트의 도메인 변종은 지우지 않는다 — 같은 호스트만 심을 수 있는 좌표이고, 같은 호스트는 정본
 *       자체를 덮어쓸 수 있어(감지 불가) 운영 배치 규칙으로 막는다(ADR-005 §6).
 *       <br><b>{@code __Host-} 이름(운영 프로필 — P8-T26)</b>: 지우는 줄은 모두 {@code Path} 가 {@code /} 가 아니거나 {@code Domain} 이 있어,
 *       {@code __Host-} 접두사 규칙을 지키는 브라우저는 그 줄을 <b>모두 버린다</b>(아무것도 지우지 않는다 — RFC 6265bis 의 접두사 규칙, 스펙
 *       읽기). 그런 브라우저는 그런 변종을 애초에 저장하지 않으므로 같은 {@code __Host-} 이름 둘을 보내지도 않는다 — 운영에서 둘이 오는 것은
 *       접두사 규칙을 지키지 않는 클라이언트(그 줄이 실제로 변종을 지운다)나 손으로 만든 요청(줄이 상관없다)이다. 세 번째 출처(P8-FIX-B11 ⑪ —
 *       P8-FIX-B10 리뷰 R3, 스펙 지식이고 실행으로 확인하지 않았다): 이름 없는 쿠키 — 형제 도메인이 {@code Set-Cookie: =__Host-XSRF-TOKEN=v} 를
 *       심으면, 값이 {@code __Host-} 로 시작하는 이름 없는 쿠키를 거부하는 RFC 6265bis 규칙 이전의 브라우저는 그것을 Cookie 헤더에
 *       {@code __Host-XSRF-TOKEN=v} 로 보낸다. 이름 붙은 지우는 줄은 그 쿠키를 지우지 못하지만, 중복 판정(값을 쓰지 않음·세션 끝냄)은 그대로
 *       걸린다(fail-closed). 그래서 줄은 그대로 보낸다
 *       (P8-FIX-B10 선택 (b), 리뷰 R2 — 바이트 상한은 같다). 로그는 "보낸 지우는 줄" 수를 남기고, {@code __Host-} 이름이 있으면 접두사
 *       규칙을 지키는 브라우저가 그 줄을 버린다고 덧붙인다 — 변종이 지워졌다고 하지 않는다.</li>
 *   <li>INFO 한 줄 — 이름과 개수만(끝낸 세션 수·보낸 지우는 줄 수). 쿠키 값·세션 ID·토큰·경로는 남기지 않는다.</li>
 * </ol>
 * 이름은 대소문자를 구분해 센다(두 소비자도 {@code String#equals} 로 찾는다). 원본 {@code Cookie} 머리는 그대로 두지만 두 이름을 읽는
 * 곳은 모두 {@link HttpServletRequest#getCookies()} 를 쓴다.
 *
 * <p>순서: traceId·쿼리 판정 필터 뒤, Spring Session {@code SessionRepositoryFilter}({@code Integer.MIN_VALUE + 50}) 앞 — 세션 필터가 이
 * 필터가 감싼 요청을 다시 감싸야 그 쿠키 목록으로 세션을 찾는다. 모든 디스패치에 등록한다: 컨테이너의 ERROR 디스패치는 감싸지 않은 원래
 * 요청으로 필터를 다시 지나고 세션 필터도 다시 감싼다. 세션 정리·지우는 머리·로그는 요청당 한 번(요청 속성으로 표시)이다.
 */
final class DuplicateCookieFilter implements Filter {

    /** traceId({@code MIN+10})·쿼리 판정({@code MIN+20}) 뒤, Spring Session({@code MIN+50})·보안 체인(-100) 앞. */
    static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 30;
    /** 이름당 지우는 비정본 변종 수 상한 — 바이트 상한은 {@link #MAX_EXPIRY_PATH_LENGTH}·{@link #MAX_EXPIRY_BYTES_PER_NAME}. */
    static final int MAX_EXPIRED_VARIANTS = 12;
    /** 지우는 경로 후보의 길이 상한(문자 = 바이트, 검사한 ASCII 만) — 이보다 긴 접두사는 지우지 않는다(쿠키는 그래도 버린다). */
    static final int MAX_EXPIRY_PATH_LENGTH = 128;
    /**
     * 이름당 지우는 줄({@code Set-Cookie: } + 값 + CRLF, 이름·{@code ; Secure} 포함)의 바이트 합 상한. 형제 호스트의
     * {@code /api/v1/auth/me} 12개는 운영(Secure)에서도 이 안이다(세션 924 B·CSRF 852 B).
     */
    static final int MAX_EXPIRY_BYTES_PER_NAME = 1024;
    /** 요청 호스트 위로 지우는 부모 도메인 수(가까운 것부터, 한 이름표 도메인은 제외). */
    static final int MAX_PARENT_DOMAINS = 2;
    /** 한 요청에서 끝내는 세션 값 상한 — 쿠키를 많이 붙인 요청이 DB 쓰기를 키우지 못하게(브라우저·공격자 하나면 2개). */
    static final int MAX_ENDED_SESSIONS = 8;

    /** 지우는 줄의 값 밖 바이트 — {@code Set-Cookie: } 와 CRLF(앞단 버퍼가 세는 것). */
    private static final int SET_COOKIE_LINE_OVERHEAD = HttpHeaders.SET_COOKIE.length() + ": ".length() + "\r\n".length();
    private static final String HANDLED = DuplicateCookieFilter.class.getName() + ".HANDLED";
    private static final String HOST_PREFIX = "__Host-";
    private static final Logger log = LoggerFactory.getLogger(DuplicateCookieFilter.class);

    private final String sessionCookieName;
    private final String csrfCookieName;
    private final DefaultCookieSerializer sessionCookieSerializer;
    private final SessionRepository<?> sessionRepository;
    private final boolean secureCookies;

    DuplicateCookieFilter(String sessionCookieName, String csrfCookieName, DefaultCookieSerializer sessionCookieSerializer,
            SessionRepository<?> sessionRepository, boolean secureCookies) {
        this.sessionCookieName = sessionCookieName;
        this.csrfCookieName = csrfCookieName;
        this.sessionCookieSerializer = sessionCookieSerializer;
        this.sessionRepository = sessionRepository;
        this.secureCookies = secureCookies;
    }

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain chain)
            throws IOException, ServletException {
        if (!(servletRequest instanceof HttpServletRequest request)
                || !(servletResponse instanceof HttpServletResponse response)) {
            chain.doFilter(servletRequest, servletResponse);
            return;
        }
        Map<String, Integer> duplicated = duplicatedNames(request.getCookies());
        if (duplicated.isEmpty()) {
            chain.doFilter(request, response);
            return;
        }
        if (request.getAttribute(HANDLED) == null) {
            request.setAttribute(HANDLED, Boolean.TRUE);
            clean(request, response, duplicated);
        }
        chain.doFilter(new WithoutCookies(request, duplicated.keySet()), response);
    }

    /** 두 이름 중 두 번 이상 온 것과 그 개수(세션 → CSRF 순). */
    private Map<String, Integer> duplicatedNames(Cookie[] cookies) {
        Map<String, Integer> duplicated = new LinkedHashMap<>();
        if (cookies == null) {
            return duplicated;
        }
        for (String name : List.of(sessionCookieName, csrfCookieName)) {
            int count = 0;
            for (Cookie cookie : cookies) {
                if (name.equals(cookie.getName())) {
                    count++;
                }
            }
            if (count > 1) {
                duplicated.put(name, count);
            }
        }
        return duplicated;
    }

    private void clean(HttpServletRequest request, HttpServletResponse response, Map<String, Integer> duplicated) {
        int ended = 0;
        if (duplicated.containsKey(sessionCookieName)) {
            // 세션 필터와 같은 디코딩(base64 → SESSION_ID). 디코딩할 수 없는 값은 목록에 없다.
            for (String sessionId : new LinkedHashSet<>(sessionCookieSerializer.readCookieValues(request))) {
                if (ended == MAX_ENDED_SESSIONS) {
                    break;
                }
                sessionRepository.deleteById(sessionId);
                ended++;
            }
        }
        int expired = 0;
        if (!response.isCommitted()) {
            List<Coordinates> variants = expiryCoordinates(request.getRequestURI(), request.getServerName());
            for (String name : duplicated.keySet()) {
                for (String header : expiryHeaders(name, variants)) {
                    response.addHeader(HttpHeaders.SET_COOKIE, header);
                    expired++;
                }
            }
        }
        StringJoiner names = new StringJoiner(", ");
        duplicated.forEach((name, count) -> names.add(name + " x" + count));
        String hostPrefixNote = duplicated.keySet().stream().anyMatch(DuplicateCookieFilter::isHostPrefixed)
                ? " (browsers that enforce the __Host- prefix ignore those for __Host- names)" : "";
        log.info("Duplicate cookie names in one request; values ignored, {} presented session id(s) deleted if present, "
                + "{} expiry header(s) sent for non-canonical variants{}: {}", ended, expired, hostPrefixNote, names);
    }

    /** {@code __Host-} 접두사(브라우저처럼 대소문자 무시 — RFC 6265bis). */
    static boolean isHostPrefixed(String name) {
        return name.regionMatches(true, 0, HOST_PREFIX, 0, HOST_PREFIX.length());
    }

    /**
     * 그 이름을 지우는 머리(좌표 순서) — 줄 바이트 합이 {@value #MAX_EXPIRY_BYTES_PER_NAME} B 를 넘게 할 좌표는 건너뛴다(뒤의 짧은 좌표는
     * 계속 본다 — 큰 좌표 하나가 나머지를 막지 않게).
     */
    List<String> expiryHeaders(String name, List<Coordinates> variants) {
        List<String> headers = new ArrayList<>();
        int bytes = 0;
        for (Coordinates variant : variants) {
            String header = expiry(name, variant);
            int line = SET_COOKIE_LINE_OVERHEAD + header.length();
            if (bytes + line <= MAX_EXPIRY_BYTES_PER_NAME) {
                headers.add(header);
                bytes += line;
            }
        }
        return headers;
    }

    /** {@code <name>=; Max-Age=0; Path=…[; Domain=…][; Secure]} — 경로·도메인은 {@link #expiryCoordinates} 가 검사한 문자만. */
    private String expiry(String name, Coordinates variant) {
        StringBuilder header = new StringBuilder(name).append("=; Max-Age=0; Path=").append(variant.path());
        if (variant.domain() != null) {
            header.append("; Domain=").append(variant.domain());
        }
        if (secureCookies) {
            header.append("; Secure");
        }
        return header.toString();
    }

    /**
     * 이 요청에 같은 이름으로 올 수 있었던 비정본 좌표(지우는 순서) — 경로마다 부모 도메인 변종, 그다음 host-only 변종({@code Path=/} 의
     * host-only = 정본은 뺀다). 상한 {@value #MAX_EXPIRED_VARIANTS}.
     */
    static List<Coordinates> expiryCoordinates(String requestUri, String serverName) {
        List<String> parents = parentDomains(serverName);
        List<Coordinates> variants = new ArrayList<>();
        for (String path : cookiePaths(requestUri)) {
            for (String parent : parents) {
                variants.add(new Coordinates(path, parent));
            }
            if (!path.equals("/")) {
                variants.add(new Coordinates(path, null));
            }
            if (variants.size() >= MAX_EXPIRED_VARIANTS) {
                return List.copyOf(variants.subList(0, MAX_EXPIRED_VARIANTS));
            }
        }
        return List.copyOf(variants);
    }

    /**
     * 요청 경로와 RFC 6265 §5.1.4 로 맞는 쿠키 경로(짧은 것부터): {@code /}, 각 {@code /} 앞까지와 그 {@code /} 까지, 경로 전체. 경로 매개변수
     * ({@code ;…})부터는 쿠키 경로가 될 수 없다. 앞의 {@value #MAX_EXPIRED_VARIANTS} + 1개면 충분하므로 거기서 멈춘다(긴 경로에서 일을 키우지
     * 않게). {@value #MAX_EXPIRY_PATH_LENGTH}자보다 긴 후보(요청 경로는 보낸 쪽이 정한다 — 리뷰 R1)와 쿠키 경로에 쓸 수 없는 문자가 든 후보는
     * 뺀다. 접두사는 짧은 것부터라 그 길이에 닿으면 더 보지 않는다.
     */
    static List<String> cookiePaths(String requestUri) {
        String path = requestUri == null || !requestUri.startsWith("/") ? "/" : requestUri;
        int parameters = path.indexOf(';');
        if (parameters >= 0) {
            path = path.substring(0, parameters);
        }
        Set<String> candidates = new LinkedHashSet<>();
        candidates.add("/");
        for (int i = 1; i < path.length() && i <= MAX_EXPIRY_PATH_LENGTH && candidates.size() <= MAX_EXPIRED_VARIANTS;
                i++) {
            if (path.charAt(i) == '/') {
                candidates.add(path.substring(0, i));
                candidates.add(path.substring(0, i + 1));
            }
        }
        candidates.add(path);
        return candidates.stream().filter(candidate -> candidate.length() <= MAX_EXPIRY_PATH_LENGTH)
                .filter(DuplicateCookieFilter::isCookiePath).limit(MAX_EXPIRED_VARIANTS + 1L).toList();
    }

    private static boolean isCookiePath(String path) {
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c <= 0x20 || c >= 0x7F || c == ';' || c == ',') {
                return false;
            }
        }
        return true;
    }

    /**
     * 요청 호스트 위의 부모 도메인(가까운 것부터, 이름표 둘 이상만 — {@code app.taskflow.test} → {@code taskflow.test}). IP·이름표 하나
     * ({@code localhost})·DNS 이름 문자 밖이면 없다. 공개 접미사({@code co.uk} 등)는 브라우저가 받지 않으므로 지우는 머리가 무해하다.
     */
    static List<String> parentDomains(String serverName) {
        if (serverName == null || serverName.isEmpty()) {
            return List.of();
        }
        String host = serverName.toLowerCase(Locale.ROOT);
        boolean digitsAndDots = true;
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            boolean letter = c >= 'a' && c <= 'z';
            boolean digit = c >= '0' && c <= '9';
            if (!letter && !digit && c != '.' && c != '-') {
                return List.of();
            }
            digitsAndDots &= digit || c == '.';
        }
        if (digitsAndDots) {
            return List.of();
        }
        String[] labels = host.split("\\.", -1);
        if (Arrays.stream(labels).anyMatch(String::isEmpty)) {
            return List.of();
        }
        List<String> parents = new ArrayList<>();
        for (int i = 1; i <= labels.length - 2 && parents.size() < MAX_PARENT_DOMAINS; i++) {
            parents.add(String.join(".", Arrays.copyOfRange(labels, i, labels.length)));
        }
        return parents;
    }

    /** 쿠키 좌표 — {@code domain == null} 이면 host-only. */
    record Coordinates(String path, String domain) {
    }

    /** 중복된 이름의 쿠키를 모두 뺀 요청 — 세션 필터·CSRF 저장소는 {@link #getCookies()} 로 읽는다. */
    private static final class WithoutCookies extends HttpServletRequestWrapper {

        private final Set<String> dropped;

        WithoutCookies(HttpServletRequest request, Set<String> dropped) {
            super(request);
            this.dropped = Set.copyOf(dropped);
        }

        @Override
        public Cookie[] getCookies() {
            Cookie[] cookies = super.getCookies();
            if (cookies == null) {
                return null;
            }
            Cookie[] kept = Arrays.stream(cookies).filter(cookie -> !dropped.contains(cookie.getName()))
                    .toArray(Cookie[]::new);
            return kept.length == 0 ? null : kept;
        }
    }
}
