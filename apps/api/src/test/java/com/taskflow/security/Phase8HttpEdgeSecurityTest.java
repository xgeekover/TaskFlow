package com.taskflow.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.security.RealHttpBrowser.Response;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.web.TestSupportController;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.catalina.connector.Connector;
import org.apache.coyote.AbstractProtocol;
import org.apache.tomcat.util.threads.ThreadPoolExecutor;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P8-T20 1단계 — 실제 Tomcat 11.0.27 에서만 보이는 미룬 항목(security-review "Phase 8 — 1단계"). 컨텍스트는 다른 실제 HTTP 보안
 * 테스트({@code ContainerPathRejectionHttpSecurityTest})와 같은 구성이라 공유한다.
 *
 * <ul>
 *   <li><b>slowloris·스레드 고갈</b>(P6-8 — 앞단 없이 미측정): 커넥터는 Tomcat 기본값 그대로(연결 시간 제한 60 s·스레드 200·연결
 *       8192)이고, 머리를 끝내지 않은 연결은 요청 스레드를 쥐지 않지만(NIO 폴러가 기다린다) 머리를 끝내고 본문을 흘리는 연결은 본문을
 *       읽는 동안 요청 스레드 하나를 쥔다 — 현재 동작. 앞단 nginx 는 요청 본문을 기본으로 버퍼링해 API 까지 느린 본문이 오지 않는다(설정
 *       읽기 — 측정은 P8-T15 풀스택).</li>
 *   <li><b>D-095 입력</b>: 방화벽이 거부한 요청(이중 슬래시)의 400 problem 도 보통 API 응답과 같은 보안 헤더(캐시 금지·nosniff·
 *       프레임 금지·CORP)를 단다(P8-S-05 — P8-T21 ⑤ 로 고침, 전에는 없었다). 같은 거부는 세션 쿠키가 있으면 세션의 마지막 접근 시각을
 *       바꾼다 — 받아들여진 요청과 같다(현재 동작), 쿠키가 없으면 세션을 만들지 않는다.</li>
 * </ul>
 * 재현은 <b>현재 동작을 단언한 녹색</b>이다 — 고치는 카드가 단언을 뒤집는다.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase8HttpEdgeSecurityTest extends IntegrationTest {

    private static final String ME = "/api/v1/auth/me";
    /** Spring Security 방화벽이 거부하는 경로(이중 슬래시) — D-095 의 "방화벽 400". */
    private static final String FIREWALL_REJECTED = "/api/v1//auth/me";
    /** 보안 체인이 보통 응답에 붙이는 헤더(HTTPS 에서만 붙는 HSTS 제외 — P8-T21 ② 의 CORP 포함). */
    private static final List<String> SECURITY_HEADERS = List.of("Cache-Control", "Pragma", "Expires",
            "X-Content-Type-Options", "X-Frame-Options", "X-XSS-Protection", "Cross-Origin-Resource-Policy");
    /** 느린 연결 수 — 스레드 수 차이가 다른 요청의 잡음보다 확실히 크게. */
    private static final int SLOW_CONNECTIONS = 3;

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    WebServerApplicationContext webServerContext;

    private RegisteredUser member;

    @BeforeAll
    void createWorld() {
        member = new TestApi(mockMvc).register("p8t20-http");
    }

    // ── slowloris·스레드 고갈 ───────────────────────────────────────────────────────────

    /**
     * 커넥터 한도는 Tomcat·Boot 기본값 그대로다({@code application.yml} 의 {@code server.tomcat} 은 multipart 파트 머리 상한뿐) — 연결
     * 시간 제한·유지 시간 60 s, 요청 스레드 200, 연결 8192, 대기열 100. 값을 바꾸는 카드(앞단 방어)는 이 단언을 고친다.
     */
    @Test
    void slowlorisConnectorLimitsAreTheContainerDefaults() {
        AbstractProtocol<?> protocol = protocol();
        System.out.printf("P8-T20 slowloris 커넥터 — %s connectionTimeout=%d keepAliveTimeout=%d maxThreads=%d "
                + "maxConnections=%d acceptCount=%d executor=%s%n", protocol.getClass().getSimpleName(),
                protocol.getConnectionTimeout(), protocol.getKeepAliveTimeout(), protocol.getMaxThreads(),
                protocol.getMaxConnections(), protocol.getAcceptCount(), protocol.getExecutor().getClass().getName());
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(protocol.getClass().getSimpleName()).isEqualTo("Http11NioProtocol");
        softly.assertThat(protocol.getConnectionTimeout()).as("connectionTimeout ms").isEqualTo(60_000);
        softly.assertThat(protocol.getKeepAliveTimeout()).as("keepAliveTimeout ms").isEqualTo(60_000);
        softly.assertThat(protocol.getMaxThreads()).as("maxThreads").isEqualTo(200);
        softly.assertThat(protocol.getMaxConnections()).as("maxConnections").isEqualTo(8_192);
        softly.assertThat(protocol.getAcceptCount()).as("acceptCount").isEqualTo(100);
        softly.assertThat(protocol.getExecutor()).as("플랫폼 스레드 풀(가상 스레드 아님)").isInstanceOf(ThreadPoolExecutor.class);
        softly.assertAll();
    }

    /**
     * 비로그인 클라이언트가 (a) 요청 머리를 끝내지 않은 연결 {@value #SLOW_CONNECTIONS}개를 열어 두면 요청 스레드는 늘지 않고, (b) 공개
     * {@code /auth/csrf} 의 토큰으로 로그인 머리를 끝내고 본문 몇 바이트만 보낸 연결 {@value #SLOW_CONNECTIONS}개는 1.5 s 뒤에도 요청 스레드를
     * 하나씩 쥐고 있다(Jackson 이 본문을 막힌 채 읽는다 — 읽기 시간 제한 = 연결 시간 제한 60 s, 바이트가 올 때마다 다시 센다). 스레드 200 =
     * 이런 연결 200개면 API 전체가 멈춘다는 뜻이다 — 앞단(nginx 의 요청 본문 버퍼링)이 막는 부류. 연결을 닫으면 스레드는 돌아온다.
     */
    @Test
    void slowlorisASlowBodyHoldsARequestThreadWhileSlowHeadersDoNot() throws Exception {
        ThreadPoolExecutor executor = (ThreadPoolExecutor) protocol().getExecutor();
        int idle = awaitActive(executor, 0);
        RealHttpBrowser anonymous = RealHttpBrowser.anonymous(port);
        String token = anonymous.csrfToken();
        assertThat(token).as("공개 /auth/csrf 의 토큰").isNotBlank();
        List<Socket> sockets = new ArrayList<>();
        try {
            for (int i = 0; i < SLOW_CONNECTIONS; i++) {
                sockets.add(open("GET /api/v1/auth/csrf HTTP/1.1\r\nHost: localhost:" + port + "\r\nX-P8T20-Slow: a"));
            }
            Thread.sleep(1_500);
            int afterHeaders = executor.getActiveCount();
            for (int i = 0; i < SLOW_CONNECTIONS; i++) {
                sockets.add(open("POST /api/v1/auth/login HTTP/1.1\r\nHost: localhost:" + port + "\r\n"
                        + "Content-Type: application/json\r\nContent-Length: 4096\r\n"
                        + "Cookie: " + Client.CSRF_COOKIE + "=" + token + "\r\n" + Client.CSRF_HEADER + ": " + token + "\r\n"
                        + "\r\n{\"email\":\"p8t20-slow"));
            }
            // 부하가 큰 기계에서도 세 요청이 본문 읽기에 닿을 때까지 기다린 뒤(최대 10 s), 1.5 s 를 더 쥐고 있는지 본다.
            long reached = System.nanoTime() + 10_000_000_000L;
            while (executor.getActiveCount() < afterHeaders + SLOW_CONNECTIONS && System.nanoTime() < reached) {
                Thread.sleep(50);
            }
            Thread.sleep(1_500);
            int afterBodies = executor.getActiveCount();
            System.out.printf("P8-T20 slowloris — 쉬는 스레드 기준 %d, 머리 미완 %d개 뒤 %d, 본문 흘림 %d개 뒤 %d (풀 %d/%d)%n", idle,
                    SLOW_CONNECTIONS, afterHeaders, SLOW_CONNECTIONS, afterBodies, executor.getPoolSize(),
                    executor.getMaximumPoolSize());
            SoftAssertions softly = new SoftAssertions();
            softly.assertThat(afterHeaders - idle).as("머리를 끝내지 않은 연결은 요청 스레드를 쥐지 않는다").isZero();
            softly.assertThat(afterBodies - afterHeaders).as("본문을 흘리는 연결은 1.5 s 뒤에도 스레드를 하나씩 쥔다(현재 동작)")
                    .isGreaterThanOrEqualTo(SLOW_CONNECTIONS);
            softly.assertAll();
        } finally {
            for (Socket socket : sockets) {
                socket.close();
            }
        }
        assertThat(awaitActive(executor, idle)).as("연결을 닫으면 스레드가 돌아온다").isLessThanOrEqualTo(idle);
    }

    private AbstractProtocol<?> protocol() {
        Connector connector = ((TomcatWebServer) webServerContext.getWebServer()).getTomcat().getConnector();
        return (AbstractProtocol<?>) connector.getProtocolHandler();
    }

    /** 활성 스레드 수가 {@code target} 이하가 될 때까지(최대 10 s) 기다린 뒤의 값. */
    private static int awaitActive(ThreadPoolExecutor executor, int target) throws InterruptedException {
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (executor.getActiveCount() > target && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        return executor.getActiveCount();
    }

    private Socket open(String partialRequest) throws IOException {
        Socket socket = new Socket("127.0.0.1", port);
        socket.setSoTimeout(30_000);
        OutputStream out = socket.getOutputStream();
        out.write(partialRequest.getBytes(StandardCharsets.US_ASCII));
        out.flush();
        return socket;
    }

    // ── D-095: 방화벽 거부 400 의 헤더·세션 ───────────────────────────────────────────────

    /**
     * P8-S-05(D-095 — P8-T21 ⑤ 로 고침) — 방화벽이 거부한 이중 슬래시 요청의 400 {@code MALFORMED_REQUEST} problem 도 401·404 와 같은 보안
     * 헤더를 단다(비로그인·로그인 모두 — 그 ERROR 디스패치에서 보안 체인의 헤더 작성기가 일한다). 고치기 전에는 하나도 없었다(이 테스트가 그
     * 현재 동작을 고정했다). 대조: 같은 클라이언트의 401·404 problem 은 전부 가진다(헤더를 읽는 방식이 맞다).
     */
    @Test
    void p8s05FirewallRejectionsCarryTheSecurityHeadersOtherApiResponsesHave() {
        RealHttpBrowser anonymous = RealHttpBrowser.anonymous(port);
        RealHttpBrowser session = RealHttpBrowser.sameSessionAs(port, member.browser());
        Map<String, Response> controls = new LinkedHashMap<>();
        controls.put("비로그인 401", anonymous.get(ME));
        controls.put("로그인 404", session.get("/api/v1/projects/" + UUID.randomUUID()));
        Map<String, Response> rejected = new LinkedHashMap<>();
        rejected.put("비로그인 방화벽 400", anonymous.get(FIREWALL_REJECTED));
        rejected.put("로그인 방화벽 400", session.get(FIREWALL_REJECTED));
        SoftAssertions softly = new SoftAssertions();
        controls.forEach((label, response) -> {
            System.out.printf("P8-T20 D-095 %s — %s%n", label, securityHeaders(response));
            softly.assertThat(response.isProblem()).as(label).isTrue();
            for (String header : SECURITY_HEADERS) {
                softly.assertThat(response.all(header)).as("대조 %s — %s 있음", label, header).isNotEmpty();
            }
        });
        softly.assertThat(controls.get("비로그인 401").status()).isEqualTo(401);
        softly.assertThat(controls.get("로그인 404").status()).isEqualTo(404);
        rejected.forEach((label, response) -> {
            System.out.printf("P8-T20 D-095 %s — %s%n", label, securityHeaders(response));
            softly.assertThat(response.status()).as(label).isEqualTo(400);
            softly.assertThat(response.code()).as(label).isEqualTo("MALFORMED_REQUEST");
            softly.assertThat(response.first("Content-Type")).as(label).startsWith("application/problem+json");
            for (String header : SECURITY_HEADERS) {
                softly.assertThat(response.all(header)).as("%s — %s 는 401 과 같다(P8-S-05)", label, header).isNotEmpty()
                        .isEqualTo(controls.get("비로그인 401").all(header));
            }
        });
        softly.assertAll();
    }

    /**
     * D-095(현재 동작) — 세션 쿠키를 실은 방화벽 거부는 그 세션의 마지막 접근 시각을 바꾼다(유휴 만료가 늦춰진다) — 받아들여진 요청과
     * 같아서 쿠키 주인(또는 SameSite=Lax 가 쿠키를 싣는 최상위 이동)이 보통 요청으로도 하는 일이다. 쿠키가 없는 거부는 세션을 만들지
     * 않고 세션 쿠키를 내리지 않는다.
     */
    @Test
    void d095AFirewallRejectionTouchesTheSessionLikeAnAcceptedRequestButNeverCreatesOne() throws InterruptedException {
        RealHttpBrowser session = RealHttpBrowser.sameSessionAs(port, member.browser());
        assertThat(session.get(ME).status()).as("대조 — 같은 세션이 실제 HTTP 로 열린다").isEqualTo(200);
        long before = lastAccessTime();
        Thread.sleep(20);
        Response rejected = session.get(FIREWALL_REJECTED);
        long afterRejected = lastAccessTime();
        Thread.sleep(20);
        Response accepted = session.get(ME);
        long afterAccepted = lastAccessTime();

        long sessionsBefore = sessions();
        RealHttpBrowser stranger = RealHttpBrowser.anonymous(port);
        Response anonymousRejected = stranger.get(FIREWALL_REJECTED);
        System.out.printf("P8-T20 D-095 LAST_ACCESS_TIME — 전 %d, 방화벽 거부 뒤 %d, 받아들여진 요청 뒤 %d%n", before, afterRejected,
                afterAccepted);
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(rejected.status()).isEqualTo(400);
        softly.assertThat(afterRejected).as("방화벽 거부가 마지막 접근 시각을 바꾼다(D-095 현재 동작)").isGreaterThan(before);
        softly.assertThat(accepted.status()).isEqualTo(200);
        softly.assertThat(afterAccepted).as("대조 — 받아들여진 요청도 바꾼다").isGreaterThan(afterRejected);
        softly.assertThat(anonymousRejected.status()).isEqualTo(400);
        softly.assertThat(sessions()).as("쿠키 없는 거부는 세션을 만들지 않는다(만료 정리로 줄 수는 있다)")
                .isLessThanOrEqualTo(sessionsBefore);
        softly.assertThat(anonymousRejected.all("Set-Cookie")).as("세션 쿠키를 내리지 않는다")
                .noneMatch(cookie -> cookie.startsWith(Client.SESSION_COOKIE + "="));
        softly.assertAll();
    }

    private static Map<String, List<String>> securityHeaders(Response response) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        for (String header : SECURITY_HEADERS) {
            headers.put(header, response.all(header));
        }
        return headers;
    }

    /** 이 사용자 세션의 마지막 접근 시각(Spring Session JDBC — 쿠키 값은 세션 ID 의 base64). */
    private long lastAccessTime() {
        String sessionId = new String(Base64.getDecoder().decode(member.browser().cookies().get(Client.SESSION_COOKIE)),
                StandardCharsets.US_ASCII);
        return jdbc.sql("SELECT LAST_ACCESS_TIME FROM SPRING_SESSION WHERE SESSION_ID = :id").param("id", sessionId)
                .query(Long.class).single();
    }

    private long sessions() {
        return jdbc.sql("SELECT COUNT(*) FROM SPRING_SESSION").query(Long.class).single();
    }
}
