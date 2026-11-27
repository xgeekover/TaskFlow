package com.taskflow.support.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.taskflow.support.contract.ContractValidator;
import jakarta.servlet.http.Cookie;
import java.net.HttpCookie;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/**
 * 브라우저 한 개(테스트 전략 E-8): 쿠키 보관(세션 {@code TASKFLOW_SESSION}·{@code XSRF-TOKEN}), 실제 {@code GET /api/v1/auth/csrf}
 * 로 받은 토큰을 {@code X-XSRF-TOKEN} 헤더로 보내고(SPA 와 같음 — spring-security-test 의 {@code csrf()} 를 쓰지 않는다),
 * 행위자마다 고유한 원격 주소를 쓴다(레이트 리밋 IP 키를 나눈다 — DI-7, 문서용 IPv6 대역 2001:db8::/32).
 *
 * <p>모든 응답은 계약 검증({@link ContractValidator} — 게이트 ③·P-20)을 통과해야 한다. 계약에 없는 요청을 보내면 실패한다.
 */
public final class Client {

    public static final String SESSION_COOKIE = "TASKFLOW_SESSION";
    public static final String CSRF_COOKIE = "XSRF-TOKEN";
    public static final String CSRF_HEADER = "X-XSRF-TOKEN";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final MockMvc mockMvc;
    private final ContractValidator contract;
    private final Map<String, String> cookies;
    private String remoteAddress;
    private boolean sendCsrfHeader = true;

    Client(MockMvc mockMvc, ContractValidator contract, String remoteAddress) {
        this(mockMvc, contract, remoteAddress, new LinkedHashMap<>());
    }

    private Client(MockMvc mockMvc, ContractValidator contract, String remoteAddress, Map<String, String> cookies) {
        this.mockMvc = mockMvc;
        this.contract = contract;
        this.remoteAddress = remoteAddress;
        this.cookies = cookies;
    }

    // ── 요청 ─────────────────────────────────────────────────────────────────────

    public ApiResponse get(String path) {
        return perform(HttpMethod.GET, path, null);
    }

    public ApiResponse post(String path, Object body) {
        return perform(HttpMethod.POST, path, body);
    }

    public ApiResponse post(String path) {
        return perform(HttpMethod.POST, path, null);
    }

    public ApiResponse patch(String path, Object body) {
        return perform(HttpMethod.PATCH, path, body);
    }

    public ApiResponse put(String path, Object body) {
        return perform(HttpMethod.PUT, path, body);
    }

    public ApiResponse delete(String path) {
        return perform(HttpMethod.DELETE, path, null);
    }

    /**
     * @param body null(본문 없음), {@link String}(그대로 보내는 JSON 원문 — 깨진 JSON 시험용) 또는 직렬화할 객체(Map 등)
     */
    public ApiResponse perform(HttpMethod method, String path, Object body) {
        MockHttpServletRequestBuilder builder = request(method, path);
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON)
                    .content(body instanceof String raw ? raw : JSON.writeValueAsString(body));
        }
        return perform(method, builder);
    }

    /**
     * 임의 요청(헤더·본문·Content-Type 직접 구성) — 쿠키·원격 주소·CSRF 헤더(GET 류 제외)를 붙이고 응답을 계약으로 검증한다.
     *
     * @param method {@code builder} 의 메서드(CSRF 헤더를 붙일지 정한다)
     */
    public ApiResponse perform(HttpMethod method, MockHttpServletRequestBuilder builder) {
        try {
            if (sendCsrfHeader && !SAFE_METHODS.contains(method.name())) {
                builder.header(CSRF_HEADER, csrfToken());
            }
            return execute(builder);
        } catch (Exception e) {
            throw e instanceof RuntimeException runtime ? runtime : new IllegalStateException(e);
        }
    }

    /**
     * 계약에 <b>없는</b> 메서드·경로를 일부러 보낼 때(예: 경로는 있지만 메서드가 없는 405 확인) — 쿠키·주소·CSRF 는 같지만 오퍼레이션
     * 응답 정의 검증은 하지 않는다(오퍼레이션이 없으므로). 응답이 problem 이면 계약 {@code Problem} 스키마로 검증하고 {@code code} 를
     * P-21 보고서에 모은다({@link ContractValidator#assertProblemConforms}). 그 밖의 단언은 호출한 테스트가 직접 한다.
     */
    public MvcResult performOutsideContract(HttpMethod method, MockHttpServletRequestBuilder builder) {
        try {
            if (sendCsrfHeader && !SAFE_METHODS.contains(method.name())) {
                builder.header(CSRF_HEADER, csrfToken());
            }
            if (!cookies.isEmpty()) {
                builder.cookie(cookies.entrySet().stream()
                        .map(entry -> new Cookie(entry.getKey(), entry.getValue()))
                        .toArray(Cookie[]::new));
            }
            String address = remoteAddress;
            builder.with(request -> {
                request.setRemoteAddr(address);
                return request;
            });
            MvcResult result = mockMvc.perform(builder).andReturn();
            absorbCookies(result.getResponse());
            MockHttpServletResponse raw = result.getResponse();
            contract.assertProblemConforms(result.getRequest().getMethod(), result.getRequest().getRequestURI(),
                    raw.getStatus(), raw.getContentType(), raw.getContentAsString(StandardCharsets.UTF_8));
            return result;
        } catch (Exception e) {
            throw e instanceof RuntimeException runtime ? runtime : new IllegalStateException(e);
        }
    }

    private ApiResponse execute(MockHttpServletRequestBuilder builder) throws Exception {
        if (!cookies.isEmpty()) {
            builder.cookie(cookies.entrySet().stream()
                    .map(entry -> new Cookie(entry.getKey(), entry.getValue()))
                    .toArray(Cookie[]::new));
        }
        String address = remoteAddress;
        builder.with(request -> {
            request.setRemoteAddr(address);
            return request;
        });
        MvcResult result = mockMvc.perform(builder).andReturn();
        absorbCookies(result.getResponse());
        ApiResponse response = new ApiResponse(result);
        MockHttpServletResponse raw = result.getResponse();
        contract.assertConforms(result.getRequest().getMethod(), result.getRequest().getRequestURI(), raw.getStatus(),
                raw.getContentType(), response.body(), raw::getHeader);
        return response;
    }

    /** 응답의 Set-Cookie 를 순서대로 반영한다 — 같은 이름이 여러 번 오면(삭제 후 새 값) 마지막이 남는다. */
    private void absorbCookies(MockHttpServletResponse response) {
        for (String header : response.getHeaders("Set-Cookie")) {
            for (HttpCookie cookie : HttpCookie.parse(header)) {
                if (cookie.getMaxAge() == 0 || cookie.getValue().isEmpty()) {
                    cookies.remove(cookie.getName());
                } else {
                    cookies.put(cookie.getName(), cookie.getValue());
                }
            }
        }
    }

    // ── CSRF ─────────────────────────────────────────────────────────────────────

    /** 지금 쿠키의 CSRF 토큰 — 쿠키가 없으면 {@code GET /api/v1/auth/csrf} 로 받는다(앱 시작과 같음). */
    public String csrfToken() {
        String token = cookies.get(csrfCookieName());
        if (token == null) {
            try {
                ApiResponse response = execute(request(HttpMethod.GET, "/api/v1/auth/csrf"));
                token = response.json("$.token");
            } catch (Exception e) {
                throw e instanceof RuntimeException runtime ? runtime : new IllegalStateException(e);
            }
        }
        return token;
    }

    /** CSRF 헤더 없이 보내는 같은 브라우저(쿠키는 공유) — 위조 요청 흉내. */
    public Client withoutCsrfHeader() {
        Client copy = new Client(mockMvc, contract, remoteAddress, cookies);
        copy.sendCsrfHeader = false;
        return copy;
    }

    // ── 쿠키·주소 ─────────────────────────────────────────────────────────────────

    /**
     * 이 브라우저가 붙은 앱의 세션 쿠키 이름 — 프로필을 따른다(개발·테스트 {@link #SESSION_COOKIE}, 운영 {@code __Host-TASKFLOW_SESSION} —
     * P8-T26). 앱이 실제로 쓰는 설정 값을 읽는다(두 이름 중 아무거나가 아니다).
     */
    public String sessionCookieName() {
        return applicationProperty("server.servlet.session.cookie.name");
    }

    /** 이 브라우저가 붙은 앱의 CSRF 쿠키 이름 — 개발·테스트 {@link #CSRF_COOKIE}, 운영 {@code __Host-XSRF-TOKEN}(P8-T26). */
    public String csrfCookieName() {
        return applicationProperty("taskflow.security.csrf-cookie-name");
    }

    private String applicationProperty(String name) {
        return mockMvc.getDispatcherServlet().getWebApplicationContext().getEnvironment().getRequiredProperty(name);
    }

    public String cookie(String name) {
        return cookies.get(name);
    }

    public void setCookie(String name, String value) {
        if (value == null) {
            cookies.remove(name);
        } else {
            cookies.put(name, value);
        }
    }

    public Map<String, String> cookies() {
        return Map.copyOf(cookies);
    }

    /** 쿠키를 복사한 다른 브라우저(같은 세션을 다른 곳에서 재생 — 무효화 확인용). 주소는 같다. */
    public Client cloneBrowser() {
        return new Client(mockMvc, contract, remoteAddress, new LinkedHashMap<>(cookies));
    }

    public String remoteAddress() {
        return remoteAddress;
    }

    /** 이 브라우저의 원격 주소를 바꾼다(같은 IP 에서 여러 계정 — IP 레이트 리밋 시험). */
    public Client from(String address) {
        this.remoteAddress = address;
        return this;
    }
}
