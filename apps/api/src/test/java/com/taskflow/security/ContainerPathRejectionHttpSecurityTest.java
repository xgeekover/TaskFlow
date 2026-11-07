package com.taskflow.security;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.shared.infrastructure.config.RejectedPathErrorPageValve;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TaskApi;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.UUID;
import org.apache.catalina.Pipeline;
import org.apache.catalina.Valve;
import org.apache.catalina.startup.Tomcat;
import org.apache.catalina.valves.ErrorReportValve;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P8-T07 — 경로를 서블릿 컨테이너가 앱보다 먼저 거부하는 요청의 응답 형식(security-review P6-3 관찰 3·P7-3 관찰 6, D-089 가 남긴 것).
 * 경로의 디코딩·정규화는 실제 Tomcat 11.0.27 만 하므로 실제 HTTP 로 친다(테스트 전략 E-10 — MockMvc 는 이 단계를 거치지 않는다). 컨텍스트는
 * 다른 실제 HTTP 보안 테스트와 같은 구성이라 공유한다.
 *
 * <p>Tomcat 은 경로의 인코딩된 슬래시({@code %2F}·{@code %2f})·역슬래시({@code %5C}·{@code %5c})·NUL({@code %00})·잘못된 UTF-8·루트 위로
 * 올라가는 {@code ..} 를 {@code CoyoteAdapter} 에서 400 으로 거부하고, 그 경로를 매퍼에 넘기지 않아 앱 컨텍스트를 고르지 않는다. 그래서
 * 고치기 전에는 호스트의 {@code ErrorReportValve} 가 HTML 400 을 썼다({@code X-Trace-Id} 없음 — 이 클래스의 첫 실행이 그것을 빨강으로
 * 고정했다). 이제 {@code shared.infrastructure.config.RejectedPathErrorPageValve} 가 그 요청을 앱 컨텍스트에 붙여 컨테이너가 <b>앱의 오류
 * 페이지로만</b> 보내고(이미 오류인 요청은 앱 파이프라인·핸들러에 넘기지 않는다 — {@code StandardHostValve}), 방화벽이 거부한 {@code //} 와
 * 같은 ERROR 디스패치({@code ProblemErrorController})가 400 {@code MALFORMED_REQUEST} problem 을 쓴다 — 본문·헤더가 방화벽 거부와 같다.
 * 밸브는 그 전에 요청의 쿠키를 지워 거부된 요청이 세션 저장소에 닿지 않게 한다. 요청 줄이 온전한 헤더 단계의 컨테이너 400(헤더 8 KB 초과,
 * {@code Host} 없음)도 같은 밸브가 같은 problem 으로 바꾼다({@link #headerLevelRejectionsWithAnIntactRequestLineGetTheSameProblem}).
 *
 * <p>경로를 읽을 수조차 없는 요청 — 요청 줄 문법 오류(리터럴 {@code \}·{@code {}·비 ASCII 바이트 — {@code Http11Processor} 가 요청 줄을 다
 * 읽기 전에 거부)와 퍼센트 이스케이프의 문법 오류({@code %}·{@code %ZZ}·{@code %2})는 이 변경에 들지 않는다 — 컨테이너의 400 그대로
 * ({@link #requestsWhosePathCannotBeReadStayTheContainersOwn400}).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@ExtendWith(OutputCaptureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ContainerPathRejectionHttpSecurityTest extends IntegrationTest {

    private static final String ME = "/api/v1/auth/me";
    /** Spring Security 방화벽이 거부하는 경로(이중 슬래시) — 비교 기준. */
    private static final String FIREWALL_REJECTED = "/api/v1//auth/me";
    /** 응답마다 달라도 되는 헤더(전송·시각·요청마다 새 traceId) — 나머지 헤더는 이름과 값이 방화벽 거부와 같아야 한다. */
    private static final Set<String> PER_RESPONSE_HEADERS = Set.of("date", "connection", "keep-alive",
            "transfer-encoding", "content-length", "x-trace-id");
    /** 보안 체인이 붙이는 헤더 — 방화벽 거부와 같아야 한다(MalformedQueryHttpSecurityTest 와 같은 목록). */
    private static final List<String> SECURITY_HEADERS = List.of("Cache-Control", "Pragma", "Expires",
            "X-Content-Type-Options", "X-Frame-Options", "X-XSS-Protection", "Strict-Transport-Security");

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    WebServerApplicationContext webServerContext;

    private RegisteredUser member;
    private String attachment;

    @BeforeAll
    void createWorld() {
        TestApi api = new TestApi(mockMvc);
        member = api.register("p8t07-member");
        String workspace = createWorkspace(member, "p8t07 W");
        String project = createProject(member, workspace, "p8t07 P");
        String task = TaskApi.createTask(member, project, "p8t07 첨부 대상");
        attachment = AttachmentApi.uploadToTask(member, task, "p8t07.png", Samples.png());
    }

    /**
     * 컨테이너가 경로 디코딩·정규화에서 거부하는 변종(Tomcat 11.0.27 실측 — 찾은 것 전부)마다, 비로그인·로그인 모두: 400, problem+json,
     * {@code code} = {@code MALFORMED_REQUEST}, {@code status} = 400, {@code fieldErrors} 없음, 비어 있지 않은 {@code traceId}(= 응답 헤더
     * {@code X-Trace-Id}), {@code instance} = 쿼리를 뺀 원래 경로, 내부 정보 없음, {@code Set-Cookie} 없음, 그리고 방화벽이 거부한 {@code //}
     * 와 <b>같은 헤더</b>(요청마다 다른 전송·시각·traceId 헤더 말고는 이름·값이 같다 — 보안 헤더 목록 포함). 본문은 traceId·instance 말고는
     * 로그인·비로그인이 바이트 단위로 같고(존재·인증 정보 차이 없음), 방화벽 거부의 본문과도 같다.
     */
    @Test
    void everyContainerRejectedPathAnswersTheFirewallsMalformedRequestProblem() {
        RealHttpBrowser anonymous = RealHttpBrowser.anonymous(port);
        RealHttpBrowser session = RealHttpBrowser.sameSessionAs(port, member.browser());
        Answer anonymousFirewall = Answer.of(anonymous.get(FIREWALL_REJECTED));
        Answer sessionFirewall = Answer.of(session.get(FIREWALL_REJECTED));
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(anonymousFirewall.code()).as("기준 — 방화벽 // (비로그인) %s", anonymousFirewall)
                .isEqualTo("MALFORMED_REQUEST");
        softly.assertThat(sessionFirewall.code()).as("기준 — 방화벽 // (로그인) %s", sessionFirewall)
                .isEqualTo("MALFORMED_REQUEST");
        softly.assertThat(Answer.of(session.get(ME)).status()).as("기준 — 세션이 유효하다").isEqualTo(200);

        for (Variant variant : containerRejected()) {
            Answer anonymousAnswer = Answer.of(anonymous.get(variant.target()));
            Answer sessionAnswer = Answer.of(session.get(variant.target()));
            assertFirewallShapedProblem(softly, "비로그인 " + variant, anonymousAnswer, variant.path(), anonymousFirewall);
            assertFirewallShapedProblem(softly, "로그인 " + variant, sessionAnswer, variant.path(), sessionFirewall);
            softly.assertThat(sessionAnswer.bodyWithoutTraceAndInstance())
                    .as("%s — 로그인·비로그인의 본문이 traceId·instance 말고는 바이트 단위로 같다", variant)
                    .isEqualTo(anonymousAnswer.bodyWithoutTraceAndInstance());
            softly.assertThat(anonymousAnswer.bodyWithoutTraceAndInstance())
                    .as("%s — 방화벽 // 거부의 본문과 같다", variant)
                    .isEqualTo(anonymousFirewall.bodyWithoutTraceAndInstance());
        }
        softly.assertAll();
    }

    /**
     * 거부는 약해지지 않는다: 디코딩하면 그 사용자에게 열리는 경로({@code /api/v1/auth/me} 200, 자기 첨부 다운로드 200 — 대조)를 인코딩된
     * 슬래시·역슬래시·NUL 로 비틀면 로그인한 사용자에게도 400 {@code MALFORMED_REQUEST} 이고 핸들러가 쓴 내용(이메일·PNG 바이트)이 없다.
     * CSRF 토큰까지 갖춘 쓰기(워크스페이스 생성·첨부 삭제)도 400 이고 아무것도 만들거나 지우지 않는다. 거부된 요청은 세션 저장소도 건드리지
     * 않는다 — 세션의 마지막 접근 시각이 그대로다(대조: 받아들여진 요청은 그 시각을 바꾼다).
     */
    @Test
    void anEncodedSlashBackslashOrNulNeverReachesAHandlerOrTheSessionStore() {
        RealHttpBrowser session = RealHttpBrowser.sameSessionAs(port, member.browser());
        String download = "/api/v1/attachments/" + attachment + "/download";
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(session.get(ME).status()).as("대조 — 디코딩한 경로는 열린다(내 정보)").isEqualTo(200);
        softly.assertThat(session.get(download).body()).as("대조 — 디코딩한 경로는 열린다(첨부)").isEqualTo(Samples.png());
        long membershipsBefore = memberships();
        long lastAccessBefore = lastAccessTime();

        List<String> reads = List.of("/api/v1/auth%2Fme", "/api/v1/auth%2fme", "/api/v1%2Fauth%2Fme", "/api/v1/auth%5Cme",
                "/api/v1/auth%5cme", ME + "%00", "/api/v1/attachments/" + attachment + "%2Fdownload",
                "/api/v1/attachments/" + attachment + "%2fdownload", download + "%00");
        List<Answer> rejected = new ArrayList<>();
        for (String target : reads) {
            rejected.add(Answer.of(session.get(target)));
        }
        Map<String, String> json = Map.of("Content-Type", "application/json");
        byte[] workspace = "{\"name\":\"p8t07 만들어지면 안 됨\"}".getBytes(StandardCharsets.UTF_8);
        rejected.add(Answer.of(session.send("POST", "/api/v1%2Fworkspaces", json, workspace, true)));
        rejected.add(Answer.of(session.send("POST", "/api/v1/workspaces%00", json, workspace, true)));
        rejected.add(Answer.of(session.send("POST", "/api/v1/workspaces%5C", json, workspace, true)));
        rejected.add(Answer.of(session.send("DELETE", "/api/v1%2Fattachments/" + attachment, Map.of(), null, true)));
        rejected.add(Answer.of(session.send("DELETE", "/api/v1/attachments/" + attachment + "%00", Map.of(), null, true)));
        for (Answer answer : rejected) {
            softly.assertThat(answer.status()).as("%s", answer).isEqualTo(400);
            softly.assertThat(answer.code()).as("%s", answer).isEqualTo("MALFORMED_REQUEST");
            softly.assertThat(answer.body()).as("%s — 핸들러의 응답이 아니다", answer.request())
                    .doesNotContain(member.email()).doesNotContain("PNG");
        }
        softly.assertThat(memberships()).as("워크스페이스가 생기지 않는다").isEqualTo(membershipsBefore);
        softly.assertThat(lastAccessTime()).as("거부된 요청은 세션 저장소를 읽거나 쓰지 않는다").isEqualTo(lastAccessBefore);

        softly.assertThat(session.get(download).body()).as("첨부가 지워지지 않는다").isEqualTo(Samples.png());
        softly.assertThat(lastAccessTime()).as("대조 — 받아들여진 요청은 세션의 마지막 접근 시각을 바꾼다")
                .isGreaterThan(lastAccessBefore);
        softly.assertAll();
    }

    /**
     * 로그: 거부는 값·스택·경고를 남기지 않는다 — 거부된 경로(표식 문자열)가 출력 어디에도 없고, 거부된 요청의 traceId 를 단 줄은 많아야
     * 하나(INFO)이며, 이 요청들 동안 WARN·ERROR·스택 줄이 생기지 않는다(오류 페이지 처리의 실패도 없다).
     */
    @Test
    void theRejectionLogsNoValueNoStackAndNoWarning(CapturedOutput output) {
        String marker = "p8t07-" + UUID.randomUUID().toString().substring(0, 8);
        int start = output.getAll().length();
        RealHttpBrowser anonymous = RealHttpBrowser.anonymous(port);
        RealHttpBrowser session = RealHttpBrowser.sameSessionAs(port, member.browser());
        List<Answer> answers = List.of(Answer.of(anonymous.get("/api/v1/" + marker + "%2Fx")),
                Answer.of(anonymous.get("/api/v1/" + marker + "%00")),
                Answer.of(session.get("/api/v1/" + marker + "%5Cx")),
                Answer.of(session.get("/" + marker + "/%ED%A0%80")),
                Answer.of(session.get("/api/v1/../../" + marker)),
                raw("GET", "/api/v1/" + marker + "%2F", null, null),
                raw("GET", "/api/v1/" + marker + "%00", sessionCookies(), null));
        String logged = output.getAll().substring(start);
        SoftAssertions softly = new SoftAssertions();
        for (Answer answer : answers) {
            softly.assertThat(answer.code()).as("%s", answer).isEqualTo("MALFORMED_REQUEST");
            String traceId = answer.first("X-Trace-Id");
            if (traceId != null) {
                List<String> lines = logged.lines().filter(line -> line.contains(traceId)).toList();
                softly.assertThat(lines).as("%s — traceId 를 단 로그 줄은 많아야 하나", answer.request()).hasSizeLessThanOrEqualTo(1);
                softly.assertThat(lines).as("%s — INFO 만", answer.request()).allMatch(line -> line.contains(" INFO "));
            }
        }
        softly.assertThat(logged).as("거부한 경로의 값은 로그 어디에도 없다").doesNotContain(marker);
        softly.assertThat(logged.lines().filter(line -> line.contains(" WARN ") || line.contains(" ERROR ")))
                .as("WARN·ERROR 없음").isEmpty();
        softly.assertThat(logged).as("스택 없음").doesNotContain("Exception").doesNotContain("\tat ");
        softly.assertAll();
    }

    /**
     * 범위 밖(기록용) — 경로를 읽을 수조차 없는 요청은 이 변경이 앱으로 보내지 않는다: 요청 줄 문법 오류(리터럴 {@code \}·{@code {}·UTF-8
     * 바이트 그대로 — {@code Http11Processor} 가 요청 줄을 다 읽기 전에 거부해 메서드·경로가 없을 수 있다)와 퍼센트 이스케이프의 문법 오류
     * ({@code %}·{@code %ZZ}·{@code %2} — {@code instance} 가 {@code uri-reference} 가 될 수 없고, 앱으로 보내면 Spring MVC 의 RFD 검사가
     * 원래 경로를 디코딩하다 실패해 500 이 된다). 컨테이너의 400 그대로이고(500 아님) 서버 정보·스택이 응답에 없으며 WARN·ERROR 로그가 없다.
     * 메서드 토큰 오류·8 KB 를 넘는 요청 줄도 400 그대로, 400 이 아닌 컨테이너 거부({@code CONNECT} 501)도 그대로다. 이 부류도 problem 으로
     * 바꾸려면 따로 판단한다(P8-T07 보고).
     */
    @Test
    void requestsWhosePathCannotBeReadStayTheContainersOwn400(CapturedOutput output) {
        int start = output.getAll().length();
        SoftAssertions softly = new SoftAssertions();
        for (String target : List.of("/api/v1/auth\\me", ME + "{", "/api/v1/auth/mé", ME + "%", ME + "%ZZ", ME + "%2",
                "/api/v1/auth%ZZ/me", "/api/v1/attachments/" + attachment + "%G0/download")) {
            for (String cookies : new String[] {null, sessionCookies()}) {
                Answer answer = raw("GET", target, cookies, null);
                softly.assertThat(answer.status()).as("%s", answer).isEqualTo(400);
                softly.assertThat(answer.body()).as("%s — 서버 정보·스택 없음", target).doesNotContainIgnoringCase("tomcat")
                        .doesNotContain("Exception").doesNotContain("at org.");
                softly.assertThat(answer.all("Set-Cookie")).as("%s — 쿠키 없음", target).isEmpty();
            }
        }
        Answer badMethod = rawRequest("메서드 토큰 오류", "G{T " + ME + " HTTP/1.0\r\n" + hostHeader() + "\r\n", null);
        softly.assertThat(badMethod.status()).as("%s", badMethod).isEqualTo(400);
        Answer longLine = rawRequest("요청 줄 8 KB 초과",
                "GET " + ME + "?" + "a=1&".repeat(2_800) + " HTTP/1.0\r\n" + hostHeader() + "\r\n", null);
        softly.assertThat(longLine.status()).as("%s", longLine).isEqualTo(400);
        Answer connect = rawRequest("CONNECT", "CONNECT localhost:443 HTTP/1.0\r\n" + hostHeader() + "\r\n", null);
        softly.assertThat(connect.status()).as("400 이 아닌 컨테이너 거부는 그대로 — %s", connect).isEqualTo(501);
        softly.assertThat(output.getAll().substring(start).lines()
                .filter(line -> line.contains(" WARN ") || line.contains(" ERROR "))).as("WARN·ERROR 없음").isEmpty();
        softly.assertAll();
    }

    /**
     * 같은 밸브가 덮는 이웃 — 요청 줄은 온전하지만 컨테이너가 헤더 단계에서 400 으로 거부한 요청(헤더가 상한 8 KB 를 넘음, HTTP/1.1 인데
     * {@code Host} 없음)도 방화벽 거부와 같은 400 {@code MALFORMED_REQUEST} problem 이다({@code instance} = 요청 경로). 세션 쿠키를 실어도
     * 세션 저장소에 닿지 않는다.
     */
    @Test
    void headerLevelRejectionsWithAnIntactRequestLineGetTheSameProblem() {
        Answer firewall = raw("GET", FIREWALL_REJECTED, null, null);
        long lastAccessBefore = lastAccessTime();
        Answer tooLarge = rawRequest("헤더 8 KB 초과", "GET " + ME + " HTTP/1.0\r\n" + hostHeader() + "Cookie: "
                + sessionCookies() + "\r\nX-Padding: " + "a".repeat(9_000) + "\r\n\r\n", null);
        Answer noHost = rawRequest("HTTP/1.1 Host 없음", "GET " + ME + " HTTP/1.1\r\nCookie: " + sessionCookies()
                + "\r\nConnection: close\r\n\r\n", null);
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(firewall.code()).as("기준 — 방화벽 // %s", firewall).isEqualTo("MALFORMED_REQUEST");
        assertFirewallShapedProblem(softly, "헤더 8 KB 초과", tooLarge, ME, firewall);
        assertFirewallShapedProblem(softly, "HTTP/1.1 Host 없음", noHost, ME, firewall);
        softly.assertThat(lastAccessTime()).as("세션 저장소에 닿지 않는다").isEqualTo(lastAccessBefore);
        softly.assertAll();
    }

    /**
     * 밸브의 자리: 앱 컨텍스트의 호스트 파이프라인에 하나 있고, 호스트 파이프라인은 여전히 비동기를 지원한다(밸브 하나라도 지원하지 않으면
     * Tomcat 이 그 호스트의 모든 요청을 비동기 불가로 표시한다). 그 밖의 컨테이너 오류를 쓰는 Spring Boot 의 {@code ErrorReportValve} 는
     * 그대로 있다.
     */
    @Test
    void theValveSitsOnceOnTheApplicationsHostAndKeepsItAsyncCapable() {
        Tomcat tomcat = ((TomcatWebServer) webServerContext.getWebServer()).getTomcat();
        Pipeline pipeline = tomcat.getHost().getPipeline();
        List<Valve> valves = List.of(pipeline.getValves());
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(valves).as("호스트 파이프라인 %s", valves)
                .filteredOn(RejectedPathErrorPageValve.class::isInstance).hasSize(1);
        softly.assertThat(valves).as("Boot 의 ErrorReportValve 는 그대로").anyMatch(ErrorReportValve.class::isInstance);
        softly.assertThat(pipeline.isAsyncSupported()).as("호스트 파이프라인의 비동기 지원").isTrue();
        softly.assertAll();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────────

    /** 컨테이너가 경로의 뜻(슬래시·역슬래시·NUL·UTF-8·루트 위 {@code ..})을 이유로 거부하는 변종 — Tomcat 11.0.27 실측. */
    private List<Variant> containerRejected() {
        String download = "/api/v1/attachments/" + attachment;
        return List.of(
                new Variant("인코딩된 슬래시 %2F", download + "%2Fdownload"),
                new Variant("인코딩된 슬래시 %2f", download + "%2fdownload"),
                new Variant("NUL %00 (가운데)", download + "%00/download"),
                new Variant("NUL %00 (끝)", ME + "%00"),
                new Variant("인코딩된 역슬래시 %5C", "/api/v1/auth%5Cme"),
                new Variant("인코딩된 역슬래시 %5c", "/api/v1/auth%5cme"),
                new Variant("잘못된 UTF-8 %FF", "/api/v1/dashboard/projects/%FF"),
                new Variant("짝 없는 서로게이트 %ED%A0%80", "/api/v1/dashboard/projects/%ED%A0%80"),
                new Variant("초과 길이 UTF-8 %C0%AF", "/api/v1/dashboard/projects/%C0%AF"),
                new Variant("끊긴 UTF-8 %E2%82", "/api/v1/dashboard/projects/%E2%82"),
                new Variant("루트 위로 %2e%2e", "/%2e%2e/api/v1/auth/me"),
                new Variant("루트 위로 ../", "/api/v1/../../../x"),
                new Variant("쿼리가 붙은 %2F", "/api/v1/auth%2Fme?x=1"),
                new Variant("/api 밖 %2F", "/anything%2Fx"));
    }

    /** 방화벽 거부와 같은 모양의 400 {@code MALFORMED_REQUEST} problem 인가(AC1). */
    private static void assertFirewallShapedProblem(SoftAssertions softly, String label, Answer answer, String path,
            Answer firewall) {
        softly.assertThat(answer.status()).as("%s — %s", label, answer).isEqualTo(400);
        softly.assertThat(answer.isProblem()).as("%s — problem+json (%s)", label, answer.first("Content-Type")).isTrue();
        softly.assertThat(answer.all("Set-Cookie")).as("%s — 쿠키를 심지 않는다", label).isEmpty();
        softly.assertThat(answer.stableHeaders()).as("%s — 방화벽 // 거부와 같은 헤더", label)
                .isEqualTo(firewall.stableHeaders());
        for (String header : SECURITY_HEADERS) {
            softly.assertThat(answer.all(header)).as("%s — 보안 헤더 %s 는 방화벽 // 거부와 같다", label, header)
                    .isEqualTo(firewall.all(header));
        }
        if (!answer.isProblem()) {
            return;
        }
        softly.assertThat(answer.code()).as(label).isEqualTo("MALFORMED_REQUEST");
        softly.assertThat(answer.<Integer>json("$.status")).as(label).isEqualTo(400);
        softly.assertThat(answer.<List<Object>>json("$.fieldErrors")).as(label).isEmpty();
        softly.assertThat(answer.<String>json("$.traceId")).as("%s — traceId", label).isNotBlank()
                .isEqualTo(answer.first("X-Trace-Id"));
        softly.assertThat(answer.<String>json("$.instance")).as("%s — instance = 쿼리를 뺀 원래 경로", label).isEqualTo(path);
        softly.assertThat(answer.body()).as("%s — 내부 정보 없음", label).doesNotContain("Exception")
                .doesNotContainIgnoringCase("tomcat").doesNotContain("Invalid URI").doesNotContain("<");
    }

    /** 원시 소켓으로 보낼 세션 쿠키(세션·CSRF) — MockMvc 로 가입한 사용자의 것({@link RealHttpBrowser} 와 같은 세션). */
    private String sessionCookies() {
        member.browser().csrfToken();
        StringJoiner cookies = new StringJoiner("; ");
        member.browser().cookies().forEach((name, value) -> cookies.add(name + "=" + value));
        return cookies.toString();
    }

    private long memberships() {
        return jdbc.sql("SELECT COUNT(*) FROM workspace_members WHERE user_id = :user").param("user", member.id())
                .query(Long.class).single();
    }

    /** 이 사용자 세션의 마지막 접근 시각(Spring Session JDBC — 쿠키 값은 세션 ID 의 base64). */
    private long lastAccessTime() {
        String sessionId = new String(Base64.getDecoder().decode(member.browser().cookies().get(Client.SESSION_COOKIE)),
                StandardCharsets.US_ASCII);
        return jdbc.sql("SELECT LAST_ACCESS_TIME FROM SPRING_SESSION WHERE SESSION_ID = :id").param("id", sessionId)
                .query(Long.class).single();
    }

    /**
     * 원시 HTTP/1.0 요청 — 요청 줄을 바이트 그대로(UTF-8) 보낸다. JDK {@code HttpClient} 는 {@code URI} 가 거부하는 깨진 이스케이프·리터럴
     * 역슬래시를 보내지 못한다. HTTP/1.0 이라 본문은 연결이 닫힐 때까지다.
     */
    private Answer raw(String method, String target, String cookies, byte[] body) {
        StringBuilder head = new StringBuilder(method).append(' ').append(target).append(" HTTP/1.0\r\n")
                .append(hostHeader());
        if (cookies != null) {
            head.append("Cookie: ").append(cookies).append("\r\n");
        }
        if (body != null) {
            head.append("Content-Length: ").append(body.length).append("\r\n");
        }
        head.append("\r\n");
        return rawRequest("원시 " + method + " " + target, head.toString(), body);
    }

    private String hostHeader() {
        return "Host: localhost:" + port + "\r\n";
    }

    /** 요청 머리 전체(요청 줄·헤더·빈 줄)를 바이트 그대로(UTF-8) 보낸다 — 응답은 연결이 닫힐 때까지 읽는다. */
    private Answer rawRequest(String label, String head, byte[] body) {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(30_000);
            OutputStream out = socket.getOutputStream();
            out.write(head.getBytes(StandardCharsets.UTF_8));
            if (body != null) {
                out.write(body);
            }
            out.flush();
            return Answer.parse(label, socket.getInputStream().readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(label, e);
        }
    }

    /** 경로 변종 하나 — {@code path} 는 쿼리를 뺀 요청 경로(problem {@code instance} 의 기대값). */
    private record Variant(String label, String target) {

        String path() {
            int query = target.indexOf('?');
            return query < 0 ? target : target.substring(0, query);
        }

        @Override
        public String toString() {
            return label + " " + target;
        }
    }

    /** 응답 하나(실제 HTTP 브라우저 또는 원시 소켓) — 헤더 이름은 대소문자를 가리지 않는다. */
    private record Answer(String request, int status, Map<String, List<String>> headers, String body) {

        static Answer of(RealHttpBrowser.Response response) {
            Map<String, List<String>> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            response.headers().map().forEach((name, values) -> headers.put(name, List.copyOf(values)));
            return new Answer(response.request(), response.status(), headers, response.text());
        }

        static Answer parse(String request, byte[] bytes) {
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
            return new Answer(request, Integer.parseInt(lines[0].split(" ")[1]), headers,
                    chunked ? dechunk(body) : body);
        }

        /** HTTP/1.1 청크 본문을 잇는다(확장·트레일러 없음 — 이 서버의 응답). 길이는 바이트 수지만 problem 본문은 ASCII 다. */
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

        List<String> all(String name) {
            return headers.getOrDefault(name, List.of());
        }

        String first(String name) {
            List<String> values = all(name);
            return values.isEmpty() ? null : values.get(0);
        }

        boolean isProblem() {
            String type = first("Content-Type");
            return type != null && type.startsWith("application/problem+json");
        }

        String code() {
            return isProblem() ? JsonPath.read(body, "$.code") : null;
        }

        <T> T json(String path) {
            return JsonPath.read(body, path);
        }

        /** 요청마다 달라도 되는 헤더(전송·시각·traceId)를 뺀 나머지 — 이름(소문자) → 값. */
        Map<String, List<String>> stableHeaders() {
            Map<String, List<String>> stable = new TreeMap<>();
            headers.forEach((name, values) -> {
                String lower = name.toLowerCase(Locale.ROOT);
                if (!PER_RESPONSE_HEADERS.contains(lower)) {
                    stable.put(lower, values);
                }
            });
            return stable;
        }

        /** 본문에서 {@code traceId}·{@code instance} 값만 비운 것 — 나머지는 바이트 그대로 비교한다(AC2). */
        String bodyWithoutTraceAndInstance() {
            return body.replaceAll("\"traceId\":\"[^\"]*\"", "\"traceId\":\"\"")
                    .replaceAll("\"instance\":\"(?:[^\"\\\\]|\\\\.)*\"", "\"instance\":\"\"");
        }

        @Override
        public String toString() {
            String text = body.length() <= 300 ? body : body.substring(0, 300) + "…";
            return request + " → " + status + " " + first("Content-Type") + " " + text.replace('\n', ' ');
        }
    }
}
