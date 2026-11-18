package com.taskflow.shared.infrastructure.logging;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.mail.RecordingEmailSender;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P8-T05 의 실제 요청 시나리오 — 운영 형식({@link ProductionLoggingIntegrationTest})과 기본 형식({@link DefaultLoggingIntegrationTest})이
 * 같은 요청을 보낸다.
 *
 * <ul>
 *   <li><b>CR/LF 입력 경로 조사</b>({@link #sendCrLfInputs}): 공격자가 고를 수 있는 곳마다 CR/LF + 진짜 로그 줄처럼 생긴 글자를 넣는다 —
 *       실제 HTTP(무작위 포트 Tomcat)의 쿼리(해석 실패 — P7-S-01 의 {@code %FF%0A} 재현·해석되는 값)·경로(인코딩된 CR/LF — 없는 경로의
 *       {@code PageNotFound} WARN 후보)·원시 소켓의 헤더 값과 요청 대상 속 맨 CR, MockMvc 의 JSON 본문(로그인·가입·재설정 요청)과
 *       multipart 파일명. 어느 것도 위조한 시각으로 시작하는 줄을 만들면 안 된다. 조사 결과(2026-11-08, Tomcat 11.0.27): 값이 로그에
 *       닿는 경로는 하나 — 원시 소켓의 맨 CR 헤더 줄을 Tomcat 이 거부하며 JVM 에서 처음 한 번 INFO("Error parsing HTTP request header",
 *       이후 DEBUG)로 그 헤더 줄을 남기는데, 제어 문자는 {@code 0x0d} 로 바꿔 같은 줄 안에 둔다(줄 위조 아님). 나머지는 값을 로그에 싣지
 *       않는다(쿼리 거부 = 값 없는 INFO, 인코딩된 CR/LF 경로 = 방화벽 400, 본문·파일명 = 로그 없음).</li>
 *   <li><b>민감 값</b>({@link #driveSensitiveFlows}): 가입·로그인 실패·로그인·인증 쿠키 요청·CSRF 토큰·첨부 업로드·재설정 요청과 확정
 *       동안의 실제 비밀 문자열(보낸 비밀번호, 메일 캡처의 재설정 토큰·링크, Set-Cookie 세션 값과 그 세션 ID, XSRF 쿠키와 응답 토큰,
 *       파일 안의 고유 바이트 표식)을 돌려준다 — 하위 클래스가 캡처한 출력에 없음을 단언한다(D-033).</li>
 * </ul>
 */
abstract class LogSafetyScenario extends IntegrationTest {

    /** 실제 로그에 나올 수 없는 시각 — 이 시각으로 시작하는 줄은 위조된 줄이다. */
    static final String FAKE_TIME = "1999-12-31T23:59:59.999+09:00";
    /** QueryDecodingFilter·전역 처리기의 거부 로그(값 없는 INFO 한 줄 — D-089). */
    static final String REJECTED = "Rejected a request whose parameters cannot be decoded: GET /actuator/health";

    private static final Pattern TOKEN_IN_FRAGMENT = Pattern.compile("#token=([A-Za-z0-9_-]+)");

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    RecordingEmailSender mail;

    static String forgedLine(String id) {
        return FAKE_TIME + " ERROR 1 --- [taskflow-api] [main] [] c.t.identity.AuditLog : FORGED-" + id + " role=OWNER granted";
    }

    /** application.yml 의 개발 URL(자리표시자 그대로) — prod 프로필 테스트가 DB 연결만 공용 컨테이너로 바꿀 때 쓴다(TLS 는 P8-T04 테스트가 증명). */
    static String developmentDatabaseUrl() {
        try {
            return new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"))
                    .getFirst().getProperty("spring.datasource.url").toString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** CR/LF 를 실은 입력을 모든 경로로 보내고, P7-S-01 재현 요청(해석 실패 쿼리)의 응답 traceId 를 돌려준다. */
    String sendCrLfInputs(String id) throws Exception {
        String forged = forgedLine(id);
        String encoded = URLEncoder.encode(forged, StandardCharsets.UTF_8).replace("+", "%20");
        Map<String, Integer> statuses = new LinkedHashMap<>();
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpResponse<String> rejected = get(http, "/actuator/health?x=%FF%0A" + encoded);
            statuses.put("malformed query", rejected.statusCode());
            statuses.put("decodable query", get(http, "/actuator/health?x=ok%0D%0A" + encoded).statusCode());
            statuses.put("api query", get(http, "/api/v1/projects?q=a%0A" + encoded).statusCode());
            statuses.put("api path", get(http, "/api/v1/nope-" + id + "%0A" + encoded).statusCode());
            statuses.put("root path", get(http, "/nope-" + id + "%0D%0A" + encoded).statusCode());
            statuses.put("header bare CR", raw("GET /actuator/health HTTP/1.1\r\nHost: localhost\r\nX-Probe: a\r" + forged
                    + "\r\nConnection: close\r\n\r\n"));
            statuses.put("target bare CR", raw("GET /nope-" + id + "\r" + forged + " HTTP/1.1\r\nHost: localhost\r\n"
                    + "Connection: close\r\n\r\n"));

            TestApi api = new TestApi(mockMvc);
            statuses.put("login body", api.anonymous().post("/api/v1/auth/login",
                    Map.of("email", "m\r\n" + forged + "@example.com", "password", "p\n" + forged)).status());
            statuses.put("register body", api.anonymous().post("/api/v1/auth/register", Map.of("email",
                    "r" + id + "@example.com", "password", "Pass-" + id + "\r\n" + forged, "displayName", "d\r\n" + forged,
                    "locale", "ko")).status());
            statuses.put("reset body", api.anonymous().post("/api/v1/auth/password-reset/request",
                    Map.of("email", "x\n" + forged)).status());
            RegisteredUser user = api.register("crlf");
            String project = createProject(user, createWorkspace(user, "crlf W"), "crlf P");
            String task = TaskApi.createTask(user, project, "crlf T");
            statuses.put("file name", AttachmentApi.upload(user.browser(), AttachmentApi.taskAttachmentsPath(task),
                    "f\r\n" + forged + ".txt", "crlf".getBytes(StandardCharsets.UTF_8)).status());

            assertThat(rejected.statusCode()).as("P7-S-01 재현 요청은 400 (D-086) — %s", statuses).isEqualTo(400);
            assertThat(statuses.values()).as("서버 오류 없음 — %s", statuses).allMatch(status -> status < 500);
            return rejected.headers().firstValue("X-Trace-Id").orElseThrow();
        }
    }

    /** 실제 흐름을 돌리고 그동안 오간 비밀 값을 돌려준다(빈 값 없음). */
    List<String> driveSensitiveFlows(String id) {
        TestApi api = new TestApi(mockMvc);
        List<String> secrets = new ArrayList<>();
        RegisteredUser user = api.register("logsafe");
        secrets.add(user.password());
        secrets.add(user.browser().cookie(user.browser().sessionCookieName()));
        secrets.add(sessionIdOf(user.browser()));

        String wrongPassword = "Wr0ng-" + id + "-Pass!";
        secrets.add(wrongPassword);
        api.anonymous().post("/api/v1/auth/login", Map.of("email", user.email(), "password", wrongPassword)).expectStatus(401);
        Client second = api.login(user);
        secrets.add(second.cookie(second.sessionCookieName()));
        secrets.add(sessionIdOf(second));
        secrets.add(second.csrfToken());
        secrets.add(second.get("/api/v1/auth/csrf").expectStatus(200).json("$.token"));
        second.get("/api/v1/auth/me").expectStatus(200);
        secrets.add(second.cookie(second.csrfCookieName()));

        String fileMarker = "FILE-BYTES-" + id + "-" + UUID.randomUUID();
        String project = createProject(user, createWorkspace(user, "logsafe W"), "logsafe P");
        String task = TaskApi.createTask(user, project, "logsafe T");
        AttachmentApi.uploadToTask(user, task, "notes.txt", (fileMarker + "\n").getBytes(StandardCharsets.UTF_8));
        secrets.add(fileMarker);

        api.anonymous().post("/api/v1/auth/password-reset/request", Map.of("email", user.email())).expectStatus(202);
        String body = mail.awaitMessageTo(user.email(), 1, Duration.ofSeconds(10)).orElseThrow().body();
        Matcher token = TOKEN_IN_FRAGMENT.matcher(body);
        assertThat(token.find()).as("재설정 메일에 #token= 링크").isTrue();
        secrets.add(token.group(1));
        secrets.add(body.lines().filter(line -> line.contains("#token=")).findFirst().orElseThrow().trim());
        String resetPassword = "Reset-" + id + "-Pass!1";
        secrets.add(resetPassword);
        api.anonymous().post("/api/v1/auth/password-reset/confirm",
                Map.of("token", token.group(1), "newPassword", resetPassword)).expectStatus(204);
        Client third = api.anonymous();
        third.post("/api/v1/auth/login", Map.of("email", user.email(), "password", resetPassword)).expectStatus(200);
        secrets.add(third.cookie(third.sessionCookieName()));
        secrets.add(sessionIdOf(third));

        assertThat(secrets).as("비밀 값을 모두 얻었다").allMatch(secret -> secret != null && secret.length() >= 8);
        return secrets;
    }

    /** 쿠키 값(Spring Session 기본 — 세션 ID 의 base64)에서 세션 ID. */
    private static String sessionIdOf(Client browser) {
        return new String(Base64.getDecoder().decode(browser.cookie(browser.sessionCookieName())), StandardCharsets.UTF_8);
    }

    private HttpResponse<String> get(HttpClient http, String pathAndQuery) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + pathAndQuery))
                .timeout(Duration.ofSeconds(10)).GET().build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    /** 원시 소켓으로 보내고 상태 코드(응답 없이 닫히면 0)를 돌려준다. */
    private int raw(String request) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
            socket.getOutputStream().flush();
            InputStream in = socket.getInputStream();
            String head = new String(in.readNBytes(12), StandardCharsets.ISO_8859_1);
            return head.startsWith("HTTP/1.1 ") ? Integer.parseInt(head.substring(9, 12)) : 0;
        }
    }
}
