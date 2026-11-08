package com.taskflow.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.shared.infrastructure.config.ProductionSettingsInitializer;
import com.taskflow.shared.presentation.web.TraceIdFilter;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.Client;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * P8-T25 — 프록시(nginx) 뒤의 클라이언트 IP 와 IP 기준 레이트 리밋 키 (D-031·D-095, ADR-005 §3.6 R-04). <b>실제 prod 프로필</b>
 * (application.yml + application-prod.yml + ProductionSettingsInitializer)의 무작위 포트 Tomcat 에 실제 HTTP(127.0.0.1)로 보낸다 —
 * {@code RemoteIpValve} 는 서블릿 컨테이너의 engine valve 라 MockMvc 로는 증명할 수 없다.
 *
 * <ul>
 *   <li>신뢰 프록시 경유({@code TASKFLOW_TRUSTED_PROXIES} = 이 테스트의 상대 주소 127.0.0.1/32): {@code X-Forwarded-For} 가 클라이언트 IP 가
 *       되고(감사 로그 {@code ip_address}), {@code login:ip} 버킷이 클라이언트마다 따로다 — A 가 한도(20회 — D-047 기본값 그대로)에 걸려도
 *       B 는 걸리지 않는다. 클라이언트가 보낸 체인은 오른쪽부터 신뢰 밖의 첫 주소다.</li>
 *   <li>{@code Forwarded}(RFC 7239)만 보내면 무시된다 — {@code framework} 전략(Spring {@code ForwardedHeaderFilter})을 쓰지 않는다.</li>
 *   <li>신뢰 대역 밖({@code TASKFLOW_TRUSTED_PROXIES} = 192.0.2.1/32 — 127.0.0.1 은 밖): 매번 바꾼 위조 {@code X-Forwarded-For}·
 *       {@code Forwarded} 가 모두 무시되고 키는 상대 주소다 — 21번째에 429(위조로 리밋을 피할 수 없다).</li>
 * </ul>
 *
 * <p>DB 연결은 공용 테스트 컨테이너(URL = application.yml 의 개발 URL — 운영 TLS 는 {@code ProductionDatabaseTls*IntegrationTest} 가
 * 증명한다), 그 밖의 prod 필수 변수는 쓰이지 않는 자리 값이다. 이 prod 컨텍스트는 JVM 의 로깅을 건드리지 않는다
 * ({@link LoggingSystem#NONE} — {@code ProductionDatabaseTlsSupport} 와 같은 이유: prod 절이 Logback 을 JSON 으로 다시 구성하면 캐시된
 * 다른 컨텍스트의 로그 형식이 바뀐다).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(ProductionSettingsInitializer.PRODUCTION_PROFILE)
class ForwardedClientIpHttpSecurityTest extends IntegrationTest {

    static final String TRUSTED_PROXIES = "TASKFLOW_TRUSTED_PROXIES";
    /** 이 테스트의 HTTP 클라이언트가 붙는 주소 = 서버가 보는 소켓 상대 주소. */
    static final String PEER = "127.0.0.1";
    /** {@code login:ip} 한도 — D-047 기본값(테스트는 한도를 바꾸지 않는다, IntegrationTest). */
    private static final int LOGIN_IP_LIMIT = 20;

    private static final String PREVIOUS_LOGGING_SYSTEM;

    static {
        // 클래스 초기화 = 이 클래스(와 @Nested)의 컨텍스트가 뜨기 전.
        PREVIOUS_LOGGING_SYSTEM = System.setProperty(LoggingSystem.SYSTEM_PROPERTY, LoggingSystem.NONE);
    }

    @AfterAll
    static void restoreTheLoggingSystem() {
        if (PREVIOUS_LOGGING_SYSTEM == null) {
            System.clearProperty(LoggingSystem.SYSTEM_PROPERTY);
        } else {
            System.setProperty(LoggingSystem.SYSTEM_PROPERTY, PREVIOUS_LOGGING_SYSTEM);
        }
    }

    /** prod 필수 변수의 자리 값 — 신뢰 대역은 @Nested 마다, DB 접속 변수는 IntegrationTest 가 공용 컨테이너 값으로 넣는다. */
    @DynamicPropertySource
    static void production(DynamicPropertyRegistry registry) {
        for (String name : ProductionSettingsInitializer.REQUIRED_IN_PRODUCTION) {
            boolean database = name.startsWith("TASKFLOW_DB_") && !name.startsWith("TASKFLOW_DB_SSL_");
            if (!database && !name.equals(TRUSTED_PROXIES)) {
                String value = name.endsWith("_PORT") ? "1025" : "p8t25-placeholder";
                registry.add(name, () -> value);
            }
        }
        registry.add("TASKFLOW_APP_BASE_URL", () -> "https://taskflow.test");
        registry.add("TASKFLOW_MAIL_FROM", () -> "no-reply@taskflow.test");
        registry.add("spring.datasource.url", ForwardedClientIpHttpSecurityTest::developmentDatabaseUrl);
    }

    @Nested
    @TestPropertySource(properties = TRUSTED_PROXIES + "=" + PEER + "/32")
    class ViaTheTrustedProxy {

        @LocalServerPort
        int port;

        @Autowired
        JdbcClient jdbc;

        @Test
        void forwardedForSelectsTheClientIpAndEachForwardedClientHasItsOwnLoginIpBucket() {
            Browser proxy = new Browser(port);
            String clientA = "203.0.113.41";
            String clientB = "203.0.113.42";

            for (int i = 0; i < LOGIN_IP_LIMIT; i++) {
                Answer failed = proxy.failedLogin(Map.of("X-Forwarded-For", clientA));
                assertThat(failed.status()).as("A 의 %d번째 실패", i + 1).isEqualTo(401);
                assertThat(auditedIp(jdbc, failed)).as("감사 IP = X-Forwarded-For").isEqualTo(clientA);
            }
            Answer limited = proxy.failedLogin(Map.of("X-Forwarded-For", clientA));
            assertThat(limited.status()).as("A 의 21번째 — login:ip 한도").isEqualTo(429);
            assertThat(limited.code()).isEqualTo("RATE_LIMITED");

            Answer other = proxy.failedLogin(Map.of("X-Forwarded-For", clientB));
            assertThat(other.status()).as("B 는 A 의 버킷을 나눠 쓰지 않는다").isEqualTo(401);
            assertThat(auditedIp(jdbc, other)).isEqualTo(clientB);

            Answer withoutHeader = proxy.failedLogin(Map.of());
            assertThat(withoutHeader.status()).as("헤더 없는 요청은 프록시 자신의 주소 — A 와 무관").isEqualTo(401);
            assertThat(auditedIp(jdbc, withoutHeader)).isEqualTo(PEER);
        }

        /** 클라이언트가 보낸 체인(nginx 는 덮어쓰지만)은 오른쪽부터 신뢰 밖의 첫 주소 — 왼쪽(위조 가능한) 값이 아니다. */
        @Test
        void aForwardedChainYieldsItsRightMostUntrustedAddress() {
            Answer chained = new Browser(port).failedLogin(Map.of("X-Forwarded-For", "198.51.100.201, 203.0.113.43"));

            assertThat(chained.status()).isEqualTo(401);
            assertThat(auditedIp(jdbc, chained)).isEqualTo("203.0.113.43");
        }

        /** {@code Forwarded} 는 Tomcat RemoteIpValve 가 읽지 않는다 — framework 전략이면 이 값이 클라이언트 IP 가 된다. */
        @Test
        void theForwardedHeaderAloneIsIgnored() {
            Answer answer = new Browser(port).failedLogin(Map.of("Forwarded", "for=198.51.100.44;proto=https"));

            assertThat(answer.status()).isEqualTo(401);
            assertThat(auditedIp(jdbc, answer)).as("Forwarded 무시 — 상대 주소").isEqualTo(PEER);
        }
    }

    @Nested
    @TestPropertySource(properties = TRUSTED_PROXIES + "=192.0.2.1/32")
    class FromOutsideTheTrustedRange {

        @LocalServerPort
        int port;

        @Autowired
        JdbcClient jdbc;

        @Test
        void spoofedForwardedHeadersAreIgnoredAndTheLoginIpLimitHoldsForThePeer() {
            Browser direct = new Browser(port);

            for (int i = 0; i < LOGIN_IP_LIMIT; i++) {
                Map<String, String> spoof = new LinkedHashMap<>();
                spoof.put("X-Forwarded-For", "203.0.113." + (100 + i));
                if (i % 2 == 1) {
                    spoof.put("Forwarded", "for=198.51.100." + (100 + i));
                }
                Answer failed = direct.failedLogin(spoof);
                assertThat(failed.status()).as("%d번째 위조 %s", i + 1, spoof).isEqualTo(401);
                assertThat(auditedIp(jdbc, failed)).as("위조 헤더 무시 — 상대 주소").isEqualTo(PEER);
            }

            Answer limited = direct.failedLogin(Map.of("X-Forwarded-For", "198.51.100.250",
                    "Forwarded", "for=198.51.100.251"));
            assertThat(limited.status()).as("새 위조 값으로도 상대 주소의 한도를 피하지 못한다").isEqualTo(429);
            assertThat(limited.code()).isEqualTo("RATE_LIMITED");
        }
    }

    // ── 도우미 ───────────────────────────────────────────────────────────────────

    /** 그 요청이 남긴 LOGIN_FAILED 감사 행의 IP — 응답의 {@code X-Trace-Id} = 감사 {@code details.traceId}. */
    static String auditedIp(JdbcClient jdbc, Answer answer) {
        return jdbc.sql("SELECT ip_address FROM audit_logs WHERE event_type = 'LOGIN_FAILED' "
                        + "AND JSON_VALUE(details, '$.traceId') = :traceId")
                .param("traceId", answer.traceId()).query(String.class).single();
    }

    static String developmentDatabaseUrl() {
        try {
            return new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"))
                    .getFirst().getProperty("spring.datasource.url").toString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 응답 하나 — 상태, problem {@code code}, {@code X-Trace-Id}. */
    record Answer(int status, String body, String traceId) {

        String code() {
            return JsonPath.read(body, "$.code");
        }
    }

    /** 127.0.0.1 로 붙는 익명 브라우저 — CSRF 쿠키를 받아 쓰기 요청에 헤더로 붙인다(로그인도 CSRF 대상, D-012). */
    static final class Browser {

        private final HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        private final String base;
        private final Map<String, String> cookies = new LinkedHashMap<>();

        Browser(int port) {
            this.base = "http://" + PEER + ":" + port;
        }

        /** 없는 계정(매번 새 이메일 — login:account 키를 나눈다)으로 틀린 로그인 한 번. */
        Answer failedLogin(Map<String, String> forwardingHeaders) {
            if (!cookies.containsKey(Client.CSRF_COOKIE)) {
                send(HttpRequest.newBuilder(URI.create(base + "/api/v1/auth/csrf")).GET());
            }
            String email = "t25-" + UUID.randomUUID() + "@example.com";
            HttpRequest.Builder login = HttpRequest.newBuilder(URI.create(base + "/api/v1/auth/login"))
                    .header("Content-Type", "application/json")
                    .header(Client.CSRF_HEADER, cookies.get(Client.CSRF_COOKIE))
                    .POST(HttpRequest.BodyPublishers.ofString(
                            "{\"email\":\"" + email + "\",\"password\":\"WrongPass1!\"}", StandardCharsets.UTF_8));
            forwardingHeaders.forEach(login::header);
            return send(login);
        }

        private Answer send(HttpRequest.Builder builder) {
            if (!cookies.isEmpty()) {
                StringBuilder header = new StringBuilder();
                cookies.forEach((name, value) -> header.append(header.isEmpty() ? "" : "; ").append(name).append('=')
                        .append(value));
                builder.header("Cookie", header.toString());
            }
            try {
                HttpResponse<String> response = http.send(builder.timeout(Duration.ofMinutes(1)).build(),
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                for (String setCookie : response.headers().allValues("Set-Cookie")) {
                    for (HttpCookie cookie : HttpCookie.parse(setCookie)) {
                        cookies.put(cookie.getName(), cookie.getValue());
                    }
                }
                return new Answer(response.statusCode(), response.body(),
                        response.headers().firstValue(TraceIdFilter.HEADER).orElse(null));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }
}
