package com.taskflow.security;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.web.TestSupportController;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P8-T20 2단계 — 영역 (h): 1단계 HIGH(P8-S-01)의 수정(P8-FIX-B3 — JSON 팩토리 읽기 제약, 문서 2 MiB)이 전송 방식을 바꿔도 버티는가.
 * 실제 Tomcat(무작위 포트)만 증명한다 — 청크 전송·{@code Content-Encoding}·multipart 해석은 서블릿 컨테이너가 한다(테스트 전략 E-10).
 *
 * <ol>
 *   <li>가설: {@code Content-Length} 없는 청크 본문은 문서 길이 상한을 비켜 간다. 반증: 상한에서 읽기를 멈추고 400
 *       {@code MALFORMED_REQUEST} — 같은 전송의 작은 본문은 JSON 으로 읽힌다(404 — 없는 Task).</li>
 *   <li>가설: 요청 {@code Content-Encoding: gzip} 을 서버가 풀면 작은 압축 본문이 상한 검사 뒤에 커진다(압축 폭탄). 반증: 서버는
 *       요청 본문을 풀지 않는다 — gzip 바이트는 JSON 이 아니라 400 {@code MALFORMED_REQUEST}, 같은 머리에 평문 JSON 은 그대로 읽힌다
 *       (머리를 무시한다 — 그래서 상한은 받은 바이트에 걸린다). 풀면 상한을 넘는 본문의 400 은 일관성 확인일 뿐이다(문서 상한도 같은 400).</li>
 *   <li>P8-S-07(LOW)을 고친 뒤(P8-FIX-B12 — D-052 를 업로드 경로 밖에서 바꾼 사용자 승인 2026-11-20): multipart 는 업로드 두 경로의 REQUEST
 *       디스패치 {@code POST} 에서만 해석한다. 그 밖의 경로·메서드는 보안 체인 뒤, 본문을 읽기 전에 415 {@code UNSUPPORTED_MEDIA_TYPE}
 *       (비로그인·토큰 없는 GET·OPTIONS·HEAD, 공개 액추에이터 포함), 방화벽이 거부한 요청은 방화벽의 400 그대로이고 ERROR 디스패치에서 해석하지
 *       않는다. 해석 표식(처리기의 multipart DEBUG 줄)은 같은 창의 양성 대조(업로드 경로)로 살아 있음을 보인다</li>
 * </ol>
 *
 * <p>상한 값은 이 테스트가 따로 적는다(근거 {@code JsonInputConfiguration} — 2 MiB). 본문 값은 단언 메시지에 싣지 않는다.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class Phase8Stage2RequestBodyHttpSecurityTest extends IntegrationTest {

    private static final int MAX_DOCUMENT_BYTES = 2 * 1024 * 1024;
    private static final String MULTIPART = "multipart/form-data; boundary=" + RealHttpBrowser.BOUNDARY;
    private static final String EXCEPTION_HANDLER_LOGGER = "com.taskflow.shared.presentation.rest.GlobalExceptionHandler";
    /** {@code GlobalExceptionHandler.handleMultipartException} 의 DEBUG 줄 — 해석이 일어났다는 표식(값 없음). */
    private static final String MULTIPART_REJECTED = "Malformed multipart request rejected";
    private static final Pattern QUALIFIED_THROWABLE =
            Pattern.compile("\\b(?:[a-z][\\w$]*\\.)+[A-Z][\\w$]*(?:Exception|Error)\\b");
    private static final Pattern PROBLEM_CODE = Pattern.compile("\"code\"\\s*:\\s*\"([A-Z_]+)\"");
    private static final Pattern CORP_HEADER = Pattern.compile("(?im)^Cross-Origin-Resource-Policy:[ \\t]*(\\S+)");
    /** 415 problem 의 {@code type}({@code ErrorCode.type()} — 접두사 + 코드 이름 소문자, {@code _} → {@code -}). */
    private static final String UNSUPPORTED_MEDIA_TYPE_PROBLEM = "urn:taskflow:problem:unsupported-media-type";

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mockMvc;

    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private RegisteredUser lead;
    private String task;
    private String missingTaskPath;

    @BeforeAll
    void createWorld() {
        TestApi api = new TestApi(mockMvc);
        lead = api.register("p8s2-body");
        String workspace = createWorkspace(lead, "p8s2 본문 W");
        String project = createProject(lead, workspace, "p8s2 본문 P");
        task = TaskApi.createTask(lead, project, "p8s2 원래 제목");
        missingTaskPath = "/api/v1/tasks/" + UUID.randomUUID();
    }

    @Test
    void aChunkedJsonBodyWithoutContentLengthStopsAtTheDocumentLimit() {
        long versionBefore = TaskApi.version(lead, task);
        Result small = patchChunked(missingTaskPath, paddedTitlePatch(16));
        assertThat(small.chunked()).as("요청은 청크 전송(길이 없음)").isTrue();
        assertThat(small.status()).as("작은 청크 본문 — JSON 으로 읽혀 없는 Task 404").isEqualTo(404);

        Result over = patchChunked(missingTaskPath, paddedTitlePatch(MAX_DOCUMENT_BYTES + 64 * 1024));
        assertThat(over.status()).as("상한을 넘는 청크 본문").isEqualTo(400);
        assertThat(over.code()).isEqualTo("MALFORMED_REQUEST");

        Result overOnRealTask = patchChunked("/api/v1/tasks/" + task, paddedTitlePatch(MAX_DOCUMENT_BYTES + 64 * 1024));
        assertThat(overOnRealTask.code()).as("실재 Task — 상한을 넘는 청크 본문").isEqualTo("MALFORMED_REQUEST");
        assertThat(TaskApi.version(lead, task)).as("Task 가 바뀌지 않는다").isEqualTo(versionBefore);
    }

    @Test
    void aGzipContentEncodedRequestBodyIsNotInflated() {
        byte[] json = paddedTitlePatch(16);
        Result gzipped = patch(missingTaskPath, Map.of("Content-Encoding", "gzip"), gzip(json));
        assertThat(gzipped.status()).as("gzip 본문 — 풀지 않으므로 JSON 이 아니다").isEqualTo(400);
        assertThat(gzipped.code()).isEqualTo("MALFORMED_REQUEST");

        Result plainWithHeader = patch(missingTaskPath, Map.of("Content-Encoding", "gzip"), json);
        assertThat(plainWithHeader.status()).as("같은 머리 + 평문 JSON — 머리를 무시하고 그대로 읽는다(404)").isEqualTo(404);

        // 일관성 확인일 뿐 판별하지 않는다(리뷰 c1 R4): 풀면 상한을 조금 넘는 작은 본문 — 풀지 않으니 400 이고, 누가 요청을 푸는 필터를 넣어도
        // 문서 상한이 같은 400 을 낸다. 풀지 않는다는 증거는 위의 작은 본문 대조(400 ↔ 같은 머리 + 평문 404)다.
        byte[] overLimitWhenInflated = gzip(paddedTitlePatch(MAX_DOCUMENT_BYTES + 64 * 1024));
        assertThat(overLimitWhenInflated.length).as("압축 본문 크기").isLessThan(64 * 1024);
        Result inflatedOverLimit = patch(missingTaskPath, Map.of("Content-Encoding", "gzip"), overLimitWhenInflated);
        assertThat(inflatedOverLimit.code()).isEqualTo("MALFORMED_REQUEST");
    }

    /**
     * P8-FIX-B12(P8-S-07 고친 뒤 — 고정 ① 을 뒤집음): 업로드 두 경로 밖의 multipart 는 보안 체인 <b>뒤</b>, 본문을 읽기 전에 415
     * {@code UNSUPPORTED_MEDIA_TYPE} 이다 — 비로그인 사용자가 공개 CSRF 토큰으로 로그인 경로에 보낸 닫히지 않은 multipart 는 400(해석)이 아니라
     * 415 이고 처리기의 해석 표식이 없다. 같은 판정: 대소문자 변종({@code Multipart/Form-Data}·{@code MULTIPART/mixed}), 공개 경로의 PUT·PATCH·
     * DELETE, 로그인한 사용자의 업로드 아닌 경로(댓글 작성), 업로드 경로의 GET·PUT. 자리: 토큰 없는 쓰기는 CSRF 403 이 먼저다. 대조:
     * {@code text/plain} 은 핸들러 선택의 415(같은 코드). 모든 응답에 CORP. 로그에 WARN·ERROR·스택이 없다.
     */
    @Test
    void multipartOutsideTheUploadPathsIsRefusedWith415AfterTheSecurityChainAndBeforeParsing(CapturedOutput output) {
        RealHttpBrowser anonymous = RealHttpBrowser.anonymous(port);
        RealHttpBrowser member = RealHttpBrowser.sameSessionAs(port, lead.browser());
        byte[] body = unterminatedMultipart();
        Map<String, String> multipart = Map.of("Content-Type", MULTIPART);
        String attachments = "/api/v1/tasks/" + task + "/attachments";
        withHandlerDebug(() -> {
            int start = output.getAll().length();
            List<RealHttpBrowser.Response> refused = List.of(
                    anonymous.postMultipart("/api/v1/auth/login", body),
                    anonymous.post("/api/v1/auth/login", "Multipart/Form-Data; boundary=" + RealHttpBrowser.BOUNDARY, true, body),
                    anonymous.post("/api/v1/auth/register", "MULTIPART/mixed; boundary=" + RealHttpBrowser.BOUNDARY, true, body),
                    anonymous.send("PUT", "/api/v1/auth/login", multipart, body, true),
                    anonymous.send("PATCH", "/api/v1/auth/register", multipart, body, true),
                    anonymous.send("DELETE", "/api/v1/auth/logout", multipart, body, true),
                    member.postMultipart("/api/v1/tasks/" + task + "/comments", body),
                    member.send("GET", attachments, multipart, body, false),
                    member.send("PUT", attachments, multipart, body, true));
            RealHttpBrowser.Response csrfFirst = anonymous.post("/api/v1/auth/login", MULTIPART, false, body);
            RealHttpBrowser.Response plain = anonymous.post("/api/v1/auth/login", "text/plain", true,
                    "p8s2".getBytes(StandardCharsets.US_ASCII));
            String log = output.getAll().substring(start);

            SoftAssertions softly = new SoftAssertions();
            List<String> corp = new ArrayList<>();
            for (RealHttpBrowser.Response response : refused) {
                softly.assertThat(response.status()).as("%s — 업로드 경로 밖 multipart", response.request()).isEqualTo(415);
                softly.assertThat(response.code()).as(response.request()).isEqualTo("UNSUPPORTED_MEDIA_TYPE");
                corp.add(response.first("Cross-Origin-Resource-Policy"));
            }
            // 게이트가 쓴 problem 도 공용 작성기의 본문이다(P8-FIX-B14 ② — 리뷰 B12 R4): 거부된 요청 하나로 traceId = X-Trace-Id 머리,
            // instance = 요청 경로, type. 게이트의 415 에는 Accept 머리가 없다 — 게이트의 예외에 지원 미디어 타입이 없어서다(핸들러 선택의
            // 415 는 지원 타입을 Accept 로 싣는다). 지금 동작을 단언으로 고정한다(P8-FIX-B15 ④ — 리뷰 B14 R4: Accept 를 더하지 않는다 —
            // 게이트 예외에 지원 타입을 넣으면 빨강).
            RealHttpBrowser.Response gateProblem = refused.getFirst();
            softly.assertThat(gateProblem.first("Accept")).as("게이트 415 — Accept 머리 없음 (지원 타입 없는 예외 — 지금 동작)")
                    .isNull();
            softly.assertThat(gateProblem.<String>json("$.traceId")).as("게이트 415 — traceId = X-Trace-Id 머리")
                    .isNotBlank().isEqualTo(gateProblem.first("X-Trace-Id"));
            softly.assertThat(gateProblem.<String>json("$.instance")).as("게이트 415 — instance = 요청 경로")
                    .isEqualTo("/api/v1/auth/login");
            softly.assertThat(gateProblem.<String>json("$.type")).as("게이트 415 — type")
                    .isEqualTo(UNSUPPORTED_MEDIA_TYPE_PROBLEM);
            softly.assertThat(csrfFirst.status()).as("자리 — 토큰 없는 쓰기는 보안 체인의 CSRF 403 이 먼저").isEqualTo(403);
            softly.assertThat(csrfFirst.code()).isEqualTo("CSRF_INVALID");
            softly.assertThat(plain.status()).as("대조 — text/plain 은 핸들러 선택의 415").isEqualTo(415);
            softly.assertThat(plain.code()).isEqualTo("UNSUPPORTED_MEDIA_TYPE");
            corp.add(csrfFirst.first("Cross-Origin-Resource-Policy"));
            corp.add(plain.first("Cross-Origin-Resource-Policy"));
            softly.assertThat(corp).as("CORP").containsOnly("same-origin");
            softly.assertThat(count(log, MULTIPART_REJECTED)).as("해석 표식 없음").isZero();
            softly.assertThat(logSummary(log)).as("WARN·ERROR 줄과 예외 이름").isEmpty();
            softly.assertAll();
        });
    }

    /**
     * P8-FIX-B12(고정 ② 를 뒤집음 — 리뷰 c1 R1 (a)·c2 R5): 쿠키·토큰이 하나도 없는 GET·OPTIONS·HEAD 로 공개 경로에 보낸 닫히지 않은 multipart 는
     * 415 {@code UNSUPPORTED_MEDIA_TYPE} 이고 해석 표식이 없다 — {@code GET /auth/csrf}, {@code OPTIONS /auth/login}, {@code HEAD /auth/csrf}
     * (본문 없는 응답 — 상태만), 공개 액추에이터 {@code /actuator/health}·{@code /actuator/health/**}·{@code /actuator/info}(모든 메서드
     * permitAll — 컨테이너 HEALTHCHECK 는 multipart 없는 GET 이라 영향 없다). 대조: 본문 없는 같은 GET 은 200. 경계: 인증이 필요한
     * {@code GET /auth/me} 는 보안 체인의 401 이 먼저다. 모든 응답에 CORP. 로그에 WARN·ERROR·스택이 없다.
     */
    @Test
    void multipartOnATokenlessGetOptionsOrHeadToAPublicPathIsRefusedWith415WithoutParsing(CapturedOutput output) {
        withHandlerDebug(() -> {
            int start = output.getAll().length();
            Raw control = raw("GET", "/api/v1/auth/csrf", null, null);
            List<Raw> refused = List.of(
                    raw("GET", "/api/v1/auth/csrf", MULTIPART, unterminatedMultipart()),
                    raw("OPTIONS", "/api/v1/auth/login", MULTIPART, unterminatedMultipart()),
                    raw("GET", "/actuator/health", MULTIPART, unterminatedMultipart()),
                    raw("GET", "/actuator/health/liveness", MULTIPART, unterminatedMultipart()),
                    raw("OPTIONS", "/actuator/info", MULTIPART, unterminatedMultipart()),
                    raw("GET", "/actuator/info", MULTIPART, unterminatedMultipart()));
            Raw head = raw("HEAD", "/api/v1/auth/csrf", MULTIPART, unterminatedMultipart());
            Raw protectedPath = raw("GET", "/api/v1/auth/me", MULTIPART, unterminatedMultipart());
            String log = output.getAll().substring(start);

            SoftAssertions softly = new SoftAssertions();
            softly.assertThat(control.status()).as("대조 — 본문 없는 GET /auth/csrf").isEqualTo(200);
            for (Raw response : refused) {
                softly.assertThat(response.status()).as("%s — 토큰 없는 multipart", response.shape()).isEqualTo(415);
                softly.assertThat(response.code()).as(response.shape()).isEqualTo("UNSUPPORTED_MEDIA_TYPE");
            }
            softly.assertThat(head.status()).as("HEAD /auth/csrf + multipart (본문 없는 응답)").isEqualTo(415);
            softly.assertThat(protectedPath.status()).as("경계 — 인증 경로는 보안 체인의 401 이 먼저").isEqualTo(401);
            softly.assertThat(count(log, MULTIPART_REJECTED)).as("해석 표식 없음").isZero();
            List<String> corp = new ArrayList<>(Arrays.asList(control.corp(), head.corp(), protectedPath.corp()));
            refused.forEach(response -> corp.add(response.corp()));
            softly.assertThat(corp).as("CORP").containsOnly("same-origin");
            softly.assertThat(logSummary(log)).as("WARN·ERROR 줄과 예외 이름").isEmpty();
            softly.assertAll();
        });
    }

    /**
     * P8-FIX-B12(고정 ③ 을 뒤집음 — 리뷰 c1 R1 (b)·c2 R3·c3 R3): 방화벽({@code StrictHttpFirewall})이 거부한 요청은 방화벽의 400
     * {@code MALFORMED_REQUEST} 그대로이고({@code FilterChainProxy} 의 {@code sendError(400)} → ERROR 디스패치), 그 ERROR 디스패치는 multipart 를
     * 해석하지 않는다 — 업로드 모양의 URL 두 가지({@code ;}·{@code //} — nginx 의 21m 업로드 location 에도 맞는 모양)와 <b>경로 아닌 거부</b>
     * 하나: 공개 {@code POST /auth/login} 의 {@code X-XSRF-TOKEN} 머리 값에 C1 제어 문자(U+0085 — Tomcat 은 obs-text 로 받고, 방화벽은 CSRF 필터가
     * 머리를 읽을 때 거부한다; ERROR 디스패치에서는 CSRF 필터가 돌지 않아 다시 거부되지 않는다). 허용 목록 밖의 메서드(예 PROPFIND)는 고르지
     * 않았다 — ERROR 디스패치도 같은 메서드라 방화벽이 DispatcherServlet 전에 다시 거부해 고치기 전에도 해석하지 않는다(코드 읽기, 실행하지 않음);
     * TRACE 는 Tomcat 이 직접 답한다. <b>양성 대조</b>(같은 캡처 창, 먼저): 로그인한 사용자의 닫히지 않은 multipart {@code POST} 를 실제 업로드 경로에
     * — REQUEST 디스패치에서 해석해(D-052 그대로) 400 + 표식 1. 그래서 표식이 사라져(로그 수준·문구·로거 이름이 바뀌어) 0 으로 녹색이 되는 일이 없다.
     * 대조: 같은 {@code ;} URL 의 {@code text/plain} 도 400·표식 0. 모든 응답에 CORP. 로그에 WARN·ERROR·스택이 없다.
     */
    @Test
    void aFirewallRejectedRequestKeepsTheFirewall400AndIsNotParsedInTheErrorDispatch(CapturedOutput output) {
        String semicolon = "/api/v1/tasks/" + UUID.randomUUID() + ";p8s2/attachments";
        String doubleSlash = "/api/v1/tasks/" + UUID.randomUUID() + "//attachments";
        RealHttpBrowser member = RealHttpBrowser.sameSessionAs(port, lead.browser());
        withHandlerDebug(() -> {
            int positiveStart = output.getAll().length();
            RealHttpBrowser.Response positive = member.postMultipart("/api/v1/tasks/" + task + "/attachments",
                    unterminatedMultipart());
            String positiveLog = output.getAll().substring(positiveStart);
            int start = output.getAll().length();
            Raw control = raw("POST", semicolon, "text/plain", "p8s2".getBytes(StandardCharsets.US_ASCII));
            Map<Raw, String> rejected = new LinkedHashMap<>(); // 응답 → 그 요청만의 로그 창
            for (Supplier<Raw> request : List.<Supplier<Raw>>of(
                    () -> raw("POST", semicolon, MULTIPART, unterminatedMultipart()),
                    () -> raw("POST", doubleSlash, MULTIPART, unterminatedMultipart()),
                    () -> rawSocket("POST", "/api/v1/auth/login", MULTIPART, unterminatedMultipart(),
                            "X-XSRF-TOKEN: p8b12" + (char) 0x85))) {
                int from = output.getAll().length();
                Raw response = request.get();
                rejected.put(response, output.getAll().substring(from));
            }
            String errorDispatchLog = output.getAll().substring(start);

            SoftAssertions softly = new SoftAssertions();
            softly.assertThat(positive.status()).as("양성 대조 — 업로드 경로는 REQUEST 디스패치에서 해석한다").isEqualTo(400);
            softly.assertThat(positive.code()).as("양성 대조").isEqualTo("MALFORMED_REQUEST");
            softly.assertThat(count(positiveLog, MULTIPART_REJECTED)).as("양성 대조 — 해석 표식이 살아 있다").isEqualTo(1);
            softly.assertThat(control.status()).as("대조 — 방화벽 거부(text/plain)").isEqualTo(400);
            softly.assertThat(control.code()).as("대조 — 방화벽 거부(text/plain)").isEqualTo("MALFORMED_REQUEST");
            rejected.forEach((response, log) -> {
                softly.assertThat(response.status()).as("방화벽 거부 + multipart %s", response.shape()).isEqualTo(400);
                softly.assertThat(response.code()).as("방화벽 거부 + multipart %s", response.shape()).isEqualTo("MALFORMED_REQUEST");
                softly.assertThat(count(log, MULTIPART_REJECTED)).as("ERROR 디스패치는 해석하지 않는다 — %s", response.shape()).isZero();
            });
            softly.assertThat(rejected).as("세 거부의 응답 모양이 서로 다르다").hasSize(3);
            softly.assertThat(count(errorDispatchLog, MULTIPART_REJECTED)).as("대조와 거부 전체 — 표식 0").isZero();
            List<String> corp = new ArrayList<>(Arrays.asList(positive.first("Cross-Origin-Resource-Policy"), control.corp()));
            rejected.keySet().forEach(response -> corp.add(response.corp()));
            softly.assertThat(corp).as("CORP").containsOnly("same-origin");
            softly.assertThat(logSummary(positiveLog + errorDispatchLog)).as("WARN·ERROR 줄과 예외 이름").isEmpty();
            softly.assertAll();
        });
    }

    // ── 도우미 ───────────────────────────────────────────────────────────────────

    /** 닫는 경계가 없는 multipart 본문(파일 파트 머리 + 몇 바이트) — 해석하면 반드시 실패한다. */
    private static byte[] unterminatedMultipart() {
        return RealHttpBrowser.concat(RealHttpBrowser.filePartHead("p8s2.bin"),
                "p8s2-not-closed".getBytes(StandardCharsets.US_ASCII));
    }

    private static void withHandlerDebug(Runnable body) {
        Logger handler = (Logger) LoggerFactory.getLogger(EXCEPTION_HANDLER_LOGGER);
        Level before = handler.getLevel();
        handler.setLevel(Level.DEBUG);
        try {
            body.run();
        } finally {
            handler.setLevel(before);
        }
    }

    private static long count(String log, String marker) {
        return log.lines().filter(line -> line.contains(marker)).count();
    }

    /** WARN·ERROR 줄의 수준, 패키지까지 적힌 예외·오류 이름, 스택 줄의 수 — 메시지·값은 싣지 않는다. */
    private static List<String> logSummary(String log) {
        TreeSet<String> summary = new TreeSet<>();
        log.lines().forEach(line -> {
            if (line.contains(" WARN ") || line.contains(" ERROR ")) {
                summary.add(line.contains(" WARN ") ? "WARN line" : "ERROR line");
            }
            Matcher throwable = QUALIFIED_THROWABLE.matcher(line);
            while (throwable.find()) {
                summary.add(throwable.group());
            }
        });
        long stack = log.lines().filter(line -> line.startsWith("\tat ")).count();
        if (stack > 0) {
            summary.add("stack lines: " + stack);
        }
        return List.copyOf(summary);
    }

    /** 쿠키·CSRF 헤더 없는 요청 하나(토큰 없는 클라이언트). */
    private Raw raw(String method, String path, String contentType, byte[] body) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofMinutes(2))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
        if (contentType != null) {
            builder.header("Content-Type", contentType);
        }
        String shape = method + " " + path.replaceAll("[0-9a-f-]{36}", "{id}") + (contentType == null ? "" : " " + contentType.split(";")[0]);
        try {
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            boolean problem = response.headers().firstValue("Content-Type")
                    .map(type -> type.startsWith("application/problem+json")).orElse(false);
            String code = problem && !response.body().isEmpty() ? JsonPath.read(response.body(), "$.code") : null;
            return new Raw(shape, response.statusCode(), code,
                    response.headers().firstValue("Cross-Origin-Resource-Policy").orElse(null));
        } catch (IOException e) {
            throw new UncheckedIOException(shape, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /**
     * 원시 소켓 요청 하나(쿠키 없음) — HTTP 클라이언트가 보내지 않는 머리 바이트(ISO-8859-1 — 예: C1 제어 문자)를 그대로 보낸다. 응답에서 상태,
     * problem 코드, CORP 값만 읽는다.
     */
    private Raw rawSocket(String method, String path, String contentType, byte[] body, String extraHeader) {
        String shape = "socket " + method + " " + path + " " + contentType.split(";")[0] + " + rejected header value";
        String head = method + " " + path + " HTTP/1.1\r\nHost: localhost:" + port + "\r\nContent-Type: " + contentType
                + "\r\nContent-Length: " + body.length + "\r\n" + extraHeader + "\r\nConnection: close\r\n\r\n";
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(30_000);
            OutputStream out = socket.getOutputStream();
            out.write(head.getBytes(StandardCharsets.ISO_8859_1));
            out.write(body);
            out.flush();
            String answer = new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
            Matcher code = PROBLEM_CODE.matcher(answer);
            Matcher corp = CORP_HEADER.matcher(answer);
            return new Raw(shape, Integer.parseInt(answer.substring(9, 12)), code.find() ? code.group(1) : null,
                    corp.find() ? corp.group(1) : null);
        } catch (IOException e) {
            throw new UncheckedIOException(shape, e);
        }
    }

    /** {@code {"title":"p8s2","version":0, <공백 padding>}} — 공백은 토큰·문자열이 아니라 문서 길이만 키운다. */
    private static byte[] paddedTitlePatch(int padding) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(padding + 64);
        bytes.writeBytes("{\"title\":\"p8s2\",\"version\":0".getBytes(StandardCharsets.US_ASCII));
        bytes.writeBytes(" ".repeat(padding).getBytes(StandardCharsets.US_ASCII));
        bytes.writeBytes("}".getBytes(StandardCharsets.US_ASCII));
        return bytes.toByteArray();
    }

    private static byte[] gzip(byte[] raw) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(bytes)) {
            out.write(raw);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private Result patchChunked(String path, byte[] body) {
        return send(path, Map.of(), HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body)));
    }

    private Result patch(String path, Map<String, String> headers, byte[] body) {
        return send(path, headers, HttpRequest.BodyPublishers.ofByteArray(body));
    }

    private Result send(String path, Map<String, String> headers, HttpRequest.BodyPublisher publisher) {
        lead.browser().csrfToken(); // 토큰 쿠키가 없으면 먼저 받아 둔다
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofMinutes(2))
                .header("Content-Type", "application/json")
                .method("PATCH", publisher);
        headers.forEach(builder::header);
        StringJoiner cookieHeader = new StringJoiner("; ");
        lead.browser().cookies().forEach((name, value) -> cookieHeader.add(name + "=" + value));
        builder.header("Cookie", cookieHeader.toString());
        builder.header(Client.CSRF_HEADER, lead.browser().cookies().get(Client.CSRF_COOKIE));
        HttpRequest request = builder.build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            boolean problem = response.headers().firstValue("Content-Type")
                    .map(type -> type.startsWith("application/problem+json")).orElse(false);
            String code = problem ? JsonPath.read(response.body(), "$.code") : null;
            return new Result(response.statusCode(), code, request.bodyPublisher().orElseThrow().contentLength() < 0);
        } catch (IOException e) {
            throw new UncheckedIOException("PATCH " + path, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** 응답 요약 — 본문 값은 싣지 않는다. */
    private record Result(int status, String code, boolean chunked) {
    }

    /** 토큰 없는 요청의 응답 요약 — 모양(메서드·ID 를 가린 경로·형식), 상태, problem 코드, CORP 값만. */
    private record Raw(String shape, int status, String code, String corp) {
    }
}
