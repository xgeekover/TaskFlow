package com.taskflow.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.shared.infrastructure.config.ProductionSettingsInitializer;
import com.taskflow.shared.infrastructure.logging.ProductionContextLogging;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.Client;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * P8-T26 (D-100 = A) — <b>실제 prod 프로필</b>(application.yml + application-prod.yml, RANDOM_PORT, 127.0.0.1 실제 HTTP)의 세션·CSRF 쿠키는
 * {@code __Host-TASKFLOW_SESSION}·{@code __Host-XSRF-TOKEN} 이고 {@code __Host-} 규칙의 속성(Secure·{@code Path=/}·Domain 없음)을 갖는다.
 * 그 이름으로 가입·로그인·쓰기(CSRF 이중 제출)가 되고, 개발 이름({@code TASKFLOW_SESSION}·{@code XSRF-TOKEN})으로 보낸 쿠키는 prod 가 읽지 않는다.
 * 같은 {@code __Host-} 이름이 둘이면 P8-T06 의 중복 처리(값을 모두 버림·보낸 세션을 끝냄)가 그대로 걸린다 — {@code DuplicateCookieFilter} 가
 * 설정된 이름을 쓴다. 단언 메시지에는 쿠키 이름·속성만 넣고 값은 넣지 않는다.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(ProductionSettingsInitializer.PRODUCTION_PROFILE)
@ExtendWith(ProductionContextLogging.Extension.class)
class ProductionHostPrefixCookieHttpSecurityTest extends IntegrationTest {

    private static final String SESSION = ProductionSettingsInitializer.PRODUCTION_SESSION_COOKIE_NAME;
    private static final String CSRF = ProductionSettingsInitializer.PRODUCTION_CSRF_COOKIE_NAME;
    private static final String ME = "/api/v1/auth/me";
    /**
     * {@code __Host-XSRF-TOKEN} 지우는 줄의 속성(실행으로 확인 — Spring Security 7.1.2 가 서블릿 {@code Cookie}(maxAge 0)로 넘기고 Tomcat 의
     * {@code Rfc6265CookieProcessor} 가 쓴다: {@code Max-Age} 없이 1970-01-01T00:00:10Z 의 {@code Expires} 만).
     */
    private static final String[] CSRF_DELETION = {"expires=1970-01-01T00:00:10Z", "path=/", "secure", "samesite=lax"};
    /** {@code __Host-TASKFLOW_SESSION} 지우는 줄의 속성(실행으로 확인 — Spring Session 4.1.1 {@code DefaultCookieSerializer} 가 직접 쓴다). */
    private static final String[] SESSION_DELETION = {"max-age=0", "expires=1970-01-01T00:00:00Z", "path=/", "secure", "httponly",
            "samesite=lax"};

    /** prod 필수 변수의 자리 값({@link ForwardedClientIpHttpSecurityTest} 와 같은 값) + 아무도 믿지 않는 신뢰 대역(TEST-NET-1). */
    @DynamicPropertySource
    static void production(DynamicPropertyRegistry registry) {
        ForwardedClientIpHttpSecurityTest.production(registry);
        registry.add(ForwardedClientIpHttpSecurityTest.TRUSTED_PROXIES, () -> "192.0.2.1/32");
    }

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient jdbc;

    @Test
    void hostPrefixedCookiesCarryTheHostRulesAndASignInPlusAWriteWorkWithThem() {
        Jar anonymous = new Jar();
        Raw csrf = anonymous.send("GET", "/api/v1/auth/csrf", null);
        assertThat(csrf.status()).isEqualTo(200);
        assertThat(attributes(csrf, CSRF)).as("%s — 스크립트가 읽음(HttpOnly 아님), Domain 없음", CSRF)
                .containsExactlyInAnyOrder("path=/", "secure", "samesite=lax");
        assertThat(cookieNames(csrf)).as("개발 이름의 쿠키는 만들지 않는다").doesNotContain("XSRF-TOKEN", "TASKFLOW_SESSION");
        assertThat(csrf.<String>json("$.token").equals(anonymous.cookies.get(CSRF))).as("본문 token = %s 쿠키 값", CSRF).isTrue();

        Account account = register("p8t26 host");
        assertThat(attributes(account.registered(), SESSION)).as("%s — 가입", SESSION)
                .containsExactlyInAnyOrder("path=/", "secure", "httponly", "samesite=lax");

        Jar browser = new Jar();
        browser.send("GET", "/api/v1/auth/csrf", null);
        Raw login = browser.send("POST", "/api/v1/auth/login",
                "{\"email\":\"" + account.email() + "\",\"password\":\"" + account.password() + "\"}");
        assertThat(login.status()).as("로그인 — %s", login.code()).isEqualTo(200);
        assertThat(attributes(login, SESSION)).as("%s — 로그인", SESSION)
                .containsExactlyInAnyOrder("path=/", "secure", "httponly", "samesite=lax");
        assertThat(cookieNames(login)).doesNotContain("XSRF-TOKEN", "TASKFLOW_SESSION");

        Raw me = browser.send("GET", ME, null);
        assertThat(me.status()).isEqualTo(200);
        assertThat(me.<String>json("$.id")).isEqualTo(account.id().toString());

        browser.send("GET", "/api/v1/auth/csrf", null);
        Raw patch = browser.send("PATCH", ME, rename("p8t26 written", account.id()));
        assertThat(patch.status()).as("쓰기 — %s 쿠키 + 같은 값의 헤더", CSRF).isEqualTo(200);
        assertThat(displayName(account.id())).isEqualTo("p8t26 written");

        String session = browser.cookies.get(SESSION);
        String token = browser.cookies.get(CSRF);
        Raw withoutHeader = raw("PATCH", ME, SESSION + "=" + session + "; " + CSRF + "=" + token, null,
                rename("p8t26 no header", account.id()));
        assertThat(withoutHeader.status()).as("헤더 없는 쓰기").isEqualTo(403);
        assertThat(withoutHeader.code()).isEqualTo("CSRF_INVALID");

        Raw plainSession = raw("GET", ME, "TASKFLOW_SESSION=" + session, null, null);
        assertThat(plainSession.status()).as("개발 이름 TASKFLOW_SESSION 은 prod 가 읽지 않는다").isEqualTo(401);
        Raw plainCsrf = raw("PATCH", ME, SESSION + "=" + session + "; XSRF-TOKEN=" + token, token,
                rename("p8t26 plain csrf", account.id()));
        assertThat(plainCsrf.status()).as("개발 이름 XSRF-TOKEN 쿠키는 prod 의 이중 제출 짝이 아니다").isEqualTo(403);
        assertThat(plainCsrf.code()).isEqualTo("CSRF_INVALID");
        assertThat(displayName(account.id())).as("거부된 쓰기는 부작용 없음").isEqualTo("p8t26 written");
    }

    /**
     * P8-FIX-B10 (리뷰 R1) — <b>지우는 줄</b>도 {@code __Host-} 규칙의 속성을 갖는다: 그렇지 않으면 브라우저가 그 줄을 버려 쿠키가 남는다.
     * 가입·로그인의 CSRF 회전({@code __Host-XSRF-TOKEN} 지움)과 {@code POST /auth/logout} 의 두 이름 지움 — 속성 정확히
     * {@link #CSRF_DELETION}·{@link #SESSION_DELETION}, Domain 없음. 지우는 줄의 값은 비어 있다.
     */
    @Test
    void deletionHeadersOfTheHostPrefixedCookiesCarryTheHostRulesOnRotationAndLogout() {
        Account account = register("p8fixb10 deletion");
        assertThat(deletionAttributes(account.registered(), CSRF)).as("%s 지움 — 가입의 회전", CSRF)
                .containsExactlyInAnyOrder(CSRF_DELETION);

        Jar browser = new Jar();
        browser.send("GET", "/api/v1/auth/csrf", null);
        Raw login = browser.send("POST", "/api/v1/auth/login",
                "{\"email\":\"" + account.email() + "\",\"password\":\"" + account.password() + "\"}");
        assertThat(login.status()).as("로그인 — %s", login.code()).isEqualTo(200);
        assertThat(deletionAttributes(login, CSRF)).as("%s 지움 — 로그인의 회전", CSRF)
                .containsExactlyInAnyOrder(CSRF_DELETION);
        assertThat(deletionNames(login)).as("로그인은 세션을 지우지 않는다").doesNotContain(SESSION);
        String session = browser.cookies.get(SESSION);

        browser.send("GET", "/api/v1/auth/csrf", null);
        Raw logout = browser.send("POST", "/api/v1/auth/logout", null);
        assertThat(logout.status()).as("로그아웃 — %s", logout.code()).isEqualTo(204);
        assertThat(deletionAttributes(logout, SESSION)).as("%s 지움 — 로그아웃", SESSION)
                .containsExactlyInAnyOrder(SESSION_DELETION);
        assertThat(deletionAttributes(logout, CSRF)).as("%s 지움 — 로그아웃", CSRF)
                .containsExactlyInAnyOrder(CSRF_DELETION);
        assertThat(deletionNames(logout)).as("개발 이름은 지우지도 않는다").doesNotContain("XSRF-TOKEN", "TASKFLOW_SESSION");
        // P8-FIX-B11 ⑥(P8-FIX-B10 리뷰 R1): 이름만 단언한다 — 실패해도 쿠키 값(세션·CSRF 토큰)을 출력하지 않는다.
        assertThat(browser.cookies.keySet()).as("지우는 줄을 받은 쿠키 저장소의 이름").doesNotContain(SESSION, CSRF);
        assertThat(raw("GET", ME, SESSION + "=" + session, null, null).status()).as("로그아웃한 세션").isEqualTo(401);
    }

    /** P8-T06 의 중복 처리가 운영 이름에 걸린다: 같은 {@code __Host-} 세션 쿠키 둘 → 401·두 세션 끝남, 같은 {@code __Host-} CSRF 쿠키 둘 → 403·세션 유지. */
    @Test
    void duplicateHostPrefixedSessionOrCsrfCookiesAreTreatedAsDuplicates() {
        Account victim = register("p8t26 victim");
        Account attacker = register("p8t26 attacker");
        String victimSession = victim.jar().cookies.get(SESSION);
        String attackerSession = attacker.jar().cookies.get(SESSION);
        assertThat(raw("GET", ME, SESSION + "=" + victimSession, null, null).status()).as("대조 — 하나면 200").isEqualTo(200);

        Raw duplicated = raw("GET", ME, SESSION + "=" + attackerSession + "; " + SESSION + "=" + victimSession, null, null);
        assertThat(duplicated.status()).as("%s 둘", SESSION).isEqualTo(401);
        assertThat(duplicated.code()).isEqualTo("AUTHENTICATION_REQUIRED");
        assertThat(raw("GET", ME, SESSION + "=" + victimSession, null, null).status()).as("피해자 세션도 끝났다").isEqualTo(401);
        assertThat(raw("GET", ME, SESSION + "=" + attackerSession, null, null).status()).as("심은 세션도 끝났다").isEqualTo(401);

        Account writer = register("p8t26 writer");
        writer.jar().send("GET", "/api/v1/auth/csrf", null);
        String session = writer.jar().cookies.get(SESSION);
        String token = writer.jar().cookies.get(CSRF);
        String planted = UUID.randomUUID().toString();
        Raw patch = raw("PATCH", ME, SESSION + "=" + session + "; " + CSRF + "=" + planted + "; " + CSRF + "=" + token, token,
                rename("p8t26 duplicated csrf", writer.id()));
        assertThat(patch.status()).as("%s 둘 — 헤더가 진짜 토큰이어도", CSRF).isEqualTo(403);
        assertThat(patch.code()).isEqualTo("CSRF_INVALID");
        assertThat(displayName(writer.id())).as("부작용 없음").isEqualTo("p8t26 writer");
        assertThat(raw("GET", ME, SESSION + "=" + session, null, null).status()).as("세션은 그대로").isEqualTo(200);
    }

    // ── 도우미 ───────────────────────────────────────────────────────────────────

    private record Account(Jar jar, Raw registered, UUID id, String email, String password) {
    }

    /** 새 브라우저로 가입(가입하면 로그인된 세션 — D-012). */
    private Account register(String displayName) {
        Jar jar = new Jar();
        jar.send("GET", "/api/v1/auth/csrf", null);
        String email = "p8t26-" + UUID.randomUUID() + "@example.com";
        String password = "Passw0rd!" + Long.toHexString(System.nanoTime());
        Raw registered = jar.send("POST", "/api/v1/auth/register", "{\"email\":\"" + email + "\",\"password\":\"" + password
                + "\",\"displayName\":\"" + displayName + "\",\"locale\":\"ko\"}");
        assertThat(registered.status()).as("가입 — %s", registered.code()).isEqualTo(201);
        return new Account(jar, registered, UUID.fromString(registered.json("$.id")), email, password);
    }

    private String rename(String displayName, UUID user) {
        long version = jdbc.sql("SELECT version FROM users WHERE id = :id").param("id", user).query(Long.class).single();
        return "{\"displayName\":\"" + displayName + "\",\"version\":" + version + "}";
    }

    private String displayName(UUID user) {
        return jdbc.sql("SELECT display_name FROM users WHERE id = :id").param("id", user).query(String.class).single();
    }

    /** 그 이름의 {@code Set-Cookie} 한 줄의 속성(소문자, 이름=값 제외) — 줄이 정확히 하나여야 한다(값은 단언 메시지에 넣지 않는다). */
    private static List<String> attributes(Raw raw, String name) {
        List<String> lines = raw.setCookies().stream().filter(line -> line.startsWith(name + "=")).toList();
        assertThat(lines.size()).as("Set-Cookie %s 줄 수", name).isEqualTo(1);
        return Arrays.stream(lines.getFirst().split(";")).skip(1).map(String::strip).map(part -> part.toLowerCase(Locale.ROOT))
                .toList();
    }

    /**
     * 그 이름의 <b>지우는</b> {@code Set-Cookie} 줄(값이 빈 줄) 하나의 속성(소문자) — 줄이 정확히 하나여야 한다. {@code Expires} 는 날짜를
     * 읽어 {@code expires=<ISO 순간>} 으로 쓴다(Tomcat·Spring Session 의 날짜 표기가 달라도 같은 순간이면 같게).
     */
    private static List<String> deletionAttributes(Raw raw, String name) {
        List<String> lines = raw.setCookies().stream().filter(line -> line.split(";", 2)[0].equals(name + "=")).toList();
        assertThat(lines.size()).as("지우는 Set-Cookie %s 줄 수", name).isEqualTo(1);
        return Arrays.stream(lines.getFirst().split(";")).skip(1).map(String::strip)
                .map(part -> part.regionMatches(true, 0, "expires=", 0, "expires=".length()) ? expires(part)
                        : part.toLowerCase(Locale.ROOT))
                .toList();
    }

    private static String expires(String attribute) {
        ZonedDateTime date = ZonedDateTime.parse(attribute.substring("expires=".length()), DateTimeFormatter.RFC_1123_DATE_TIME);
        return "expires=" + date.toInstant();
    }

    /** 지우는 줄(값이 빈 줄)의 이름들. */
    private static List<String> deletionNames(Raw raw) {
        return raw.setCookies().stream().map(line -> line.split(";", 2)[0]).filter(pair -> pair.endsWith("="))
                .map(pair -> pair.substring(0, pair.length() - 1)).toList();
    }

    private static List<String> cookieNames(Raw raw) {
        return raw.setCookies().stream().map(line -> line.substring(0, line.indexOf('='))).toList();
    }

    /** 응답 하나 — 상태, 본문, {@code Set-Cookie} 줄. */
    record Raw(int status, String body, List<String> setCookies) {

        <T> T json(String path) {
            return JsonPath.read(body, path);
        }

        /** problem 의 {@code code}, 없으면(성공 본문·빈 본문) null. */
        String code() {
            try {
                return JsonPath.read(body, "$.code");
            } catch (RuntimeException e) {
                return null;
            }
        }
    }

    /** {@code Cookie} 헤더를 그대로 보내는 요청 하나(중복·개발 이름 시험용). {@code csrfHeader} 가 null 이면 헤더 없음. */
    private Raw raw(String method, String path, String cookieHeader, String csrfHeader, String jsonBody) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .method(method, jsonBody == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
        if (jsonBody != null) {
            builder.header("Content-Type", "application/json");
        }
        if (cookieHeader != null) {
            builder.header("Cookie", cookieHeader);
        }
        if (csrfHeader != null) {
            builder.header(Client.CSRF_HEADER, csrfHeader);
        }
        try (HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build()) {
            HttpResponse<String> response = http.send(builder.timeout(Duration.ofMinutes(1)).build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return new Raw(response.statusCode(), response.body(), response.headers().allValues("Set-Cookie"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** 쿠키 저장소 하나(브라우저처럼 Set-Cookie 를 반영) — 쓰기 요청에는 지금 {@code __Host-XSRF-TOKEN} 값을 헤더로 붙인다(이중 제출). */
    private final class Jar {

        private final Map<String, String> cookies = new LinkedHashMap<>();

        Raw send(String method, String path, String jsonBody) {
            StringBuilder header = new StringBuilder();
            cookies.forEach((name, value) -> header.append(header.isEmpty() ? "" : "; ").append(name).append('=').append(value));
            Raw answer = raw(method, path, header.isEmpty() ? null : header.toString(),
                    method.equals("GET") ? null : cookies.get(CSRF), jsonBody);
            for (String line : answer.setCookies()) {
                String pair = line.split(";", 2)[0];
                String name = pair.substring(0, pair.indexOf('='));
                String value = pair.substring(pair.indexOf('=') + 1);
                if (value.isEmpty() || line.toLowerCase(Locale.ROOT).contains("max-age=0")) {
                    cookies.remove(name);
                } else {
                    cookies.put(name, value);
                }
            }
            return answer;
        }
    }
}
