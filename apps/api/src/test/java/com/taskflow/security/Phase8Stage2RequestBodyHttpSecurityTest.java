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
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeSet;
import java.util.UUID;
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
 *   <li>현재 동작 고정(P8-S-07 — LOW): 업로드 두 경로 밖에서도 multipart 본문은 핸들러를 고르기 전에 해석된다
 *       ({@code spring.servlet.multipart.resolve-lazily: false} — D-052). 비로그인 사용자가 공개 CSRF 토큰만으로 로그인 경로에
 *       multipart 를 보내면 컨테이너가 해석한다(깨진 multipart → 400 {@code MALFORMED_REQUEST}, 핸들러에 닿지 않아 로그인 IP 한도를
 *       쓰지 않는다). 대조: 같은 경로의 {@code text/plain} 은 415. 고치는 카드가 이 단언을 뒤집는다.</li>
 *   <li>현재 동작 고정(P8-S-07 범위 — 2단계 리뷰 c1 R1): 토큰·쿠키 없는 GET·OPTIONS 로 공개 경로에 보낸 multipart 도, 방화벽이 거부한 URL 의
 *       ERROR 디스패치에서도 해석된다(아래 두 테스트).</li>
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

    @Test
    void currentBehaviourP8S07MultipartIsParsedOnAnAnonymousNonUploadPath() {
        RealHttpBrowser anonymous = RealHttpBrowser.anonymous(port);
        byte[] unterminated = RealHttpBrowser.concat(RealHttpBrowser.filePartHead("p8s2.bin"),
                "p8s2-not-closed".getBytes(StandardCharsets.US_ASCII));
        RealHttpBrowser.Response parsed = anonymous.postMultipart("/api/v1/auth/login", unterminated);
        assertThat(parsed.status()).as("깨진 multipart — 컨테이너가 해석했다").isEqualTo(400);
        assertThat(parsed.code()).isEqualTo("MALFORMED_REQUEST");

        RealHttpBrowser.Response plain = anonymous.post("/api/v1/auth/login", "text/plain", true,
                "p8s2".getBytes(StandardCharsets.US_ASCII));
        assertThat(plain.status()).as("대조 — 해석하지 않는 형식은 핸들러 선택에서 415").isEqualTo(415);
    }

    /**
     * 현재 동작 고정(P8-S-07 범위 — 리뷰 c1 R1 (a)): multipart 해석은 메서드를 보지 않는다({@code StandardServletMultipartResolver.isMultipart}
     * 는 {@code multipart/} 접두사만 본다). CSRF 를 받지 않는 GET 으로 공개 경로에 보내면 쿠키·토큰이 하나도 없어도 해석된다 — 닫히지 않은
     * multipart 의 {@code GET /auth/csrf} 는 200 이 아니라 400 {@code MALFORMED_REQUEST}, 처리기의 multipart DEBUG 줄이 하나. {@code OPTIONS
     * /auth/login} 도 같다. 대조: 본문 없는 같은 GET 은 200(DEBUG 줄 없음). 경계: 인증이 필요한 {@code GET /auth/me} 는 보안 체인의 401 이
     * 먼저라 해석하지 않는다. 모든 응답에 CORP. 로그에 WARN·ERROR·스택이 없다(이름만 모아 단언 — 값은 싣지 않는다). 고치는 카드
     * (P8-FIX-B12)가 이 단언을 415 로 뒤집는다.
     */
    @Test
    void currentBehaviourP8S07MultipartIsParsedOnATokenlessGetToAPublicAuthPath(CapturedOutput output) {
        withHandlerDebug(() -> {
            int start = output.getAll().length();
            Raw control = raw("GET", "/api/v1/auth/csrf", null, null);
            String controlLog = output.getAll().substring(start);
            int parsedStart = output.getAll().length();
            Raw parsed = raw("GET", "/api/v1/auth/csrf", MULTIPART, unterminatedMultipart());
            String parsedLog = output.getAll().substring(parsedStart);
            int optionsStart = output.getAll().length();
            Raw options = raw("OPTIONS", "/api/v1/auth/login", MULTIPART, unterminatedMultipart());
            String optionsLog = output.getAll().substring(optionsStart);
            int protectedStart = output.getAll().length();
            Raw protectedPath = raw("GET", "/api/v1/auth/me", MULTIPART, unterminatedMultipart());
            String protectedLog = output.getAll().substring(protectedStart);

            SoftAssertions softly = new SoftAssertions();
            softly.assertThat(control.status()).as("대조 — 본문 없는 GET /auth/csrf").isEqualTo(200);
            softly.assertThat(count(controlLog, MULTIPART_REJECTED)).as("대조 — 해석 표식 없음").isZero();
            softly.assertThat(parsed.status()).as("토큰 없는 GET + 닫히지 않은 multipart — 컨테이너가 해석했다").isEqualTo(400);
            softly.assertThat(parsed.code()).as("토큰 없는 GET + 닫히지 않은 multipart").isEqualTo("MALFORMED_REQUEST");
            softly.assertThat(count(parsedLog, MULTIPART_REJECTED)).as("해석 표식(처리기 DEBUG 줄)").isEqualTo(1);
            softly.assertThat(options.code()).as("토큰 없는 OPTIONS /auth/login + multipart").isEqualTo("MALFORMED_REQUEST");
            softly.assertThat(count(optionsLog, MULTIPART_REJECTED)).as("OPTIONS 도 해석한다").isEqualTo(1);
            softly.assertThat(protectedPath.status()).as("경계 — 인증 경로는 보안 체인의 401 이 먼저").isEqualTo(401);
            softly.assertThat(count(protectedLog, MULTIPART_REJECTED)).as("경계 — 인증 경로는 해석하지 않는다").isZero();
            softly.assertThat(List.of(control.corp(), parsed.corp(), options.corp(), protectedPath.corp())).as("CORP")
                    .containsOnly("same-origin");
            softly.assertThat(logSummary(controlLog + parsedLog + optionsLog + protectedLog)).as("WARN·ERROR 줄과 예외 이름")
                    .isEmpty();
            softly.assertAll();
        });
    }

    /**
     * 현재 동작 고정(P8-S-07 범위 — 리뷰 c1 R1 (b)): 방화벽({@code StrictHttpFirewall})이 거부한 URL 은 {@code FilterChainProxy} 가
     * {@code sendError(400)} → 컨테이너 ERROR 디스패치({@code /error} — 보안 체인은 permitAll, CSRF 필터는 ERROR 디스패치를 건너뛴다) →
     * {@code DispatcherServlet.checkMultipart}(디스패치 종류를 보지 않는다)가 multipart 를 해석한다. 업로드 모양의 URL 두 가지(nginx 의 21m
     * location {@code ^/api/v1/(tasks|comments)/[^/]+/attachments$} 에도 맞는다 — {@code ;} 는 {@code [^/]+} 안, {@code //} 는 nginx 의
     * {@code merge_slashes} 로 합쳐진 경로가 맞는다)에 쿠키·토큰 없는 POST: 닫히지 않은 multipart → 400 {@code MALFORMED_REQUEST}(방화벽 거부와
     * 같은 응답이라 상태로는 구별되지 않는다) + 처리기의 multipart DEBUG 줄 하나 = 해석했다. 대조: 같은 URL 의 {@code text/plain} 은 같은 400
     * 이고 DEBUG 줄이 없다. 모든 응답에 CORP(ERROR 디스패치의 처리기 응답 포함). 로그에 WARN·ERROR·스택이 없다. 고치는 카드가 이 단언을 뒤집는다.
     */
    @Test
    void currentBehaviourP8S07MultipartIsParsedInTheErrorDispatchOfAFirewallRejectedUploadShapedUrl(CapturedOutput output) {
        String semicolon = "/api/v1/tasks/" + UUID.randomUUID() + ";p8s2/attachments";
        String doubleSlash = "/api/v1/tasks/" + UUID.randomUUID() + "//attachments";
        withHandlerDebug(() -> {
            int start = output.getAll().length();
            Raw control = raw("POST", semicolon, "text/plain", "p8s2".getBytes(StandardCharsets.US_ASCII));
            String controlLog = output.getAll().substring(start);
            int parsedStart = output.getAll().length();
            Raw parsedSemicolon = raw("POST", semicolon, MULTIPART, unterminatedMultipart());
            Raw parsedDoubleSlash = raw("POST", doubleSlash, MULTIPART, unterminatedMultipart());
            String parsedLog = output.getAll().substring(parsedStart);

            SoftAssertions softly = new SoftAssertions();
            softly.assertThat(control.status()).as("대조 — 방화벽 거부(text/plain)").isEqualTo(400);
            softly.assertThat(control.code()).as("대조 — 방화벽 거부(text/plain)").isEqualTo("MALFORMED_REQUEST");
            softly.assertThat(count(controlLog, MULTIPART_REJECTED)).as("대조 — 해석 표식 없음").isZero();
            for (Raw parsed : List.of(parsedSemicolon, parsedDoubleSlash)) {
                softly.assertThat(parsed.status()).as("방화벽 거부 + multipart %s", parsed.shape()).isEqualTo(400);
                softly.assertThat(parsed.code()).as("방화벽 거부 + multipart %s", parsed.shape()).isEqualTo("MALFORMED_REQUEST");
            }
            softly.assertThat(count(parsedLog, MULTIPART_REJECTED)).as("해석 표식 — ERROR 디스패치에서 두 번").isEqualTo(2);
            softly.assertThat(List.of(control.corp(), parsedSemicolon.corp(), parsedDoubleSlash.corp())).as("CORP")
                    .containsOnly("same-origin");
            softly.assertThat(logSummary(controlLog + parsedLog)).as("WARN·ERROR 줄과 예외 이름").isEmpty();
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
            String code = problem ? JsonPath.read(response.body(), "$.code") : null;
            return new Raw(shape, response.statusCode(), code,
                    response.headers().firstValue("Cross-Origin-Resource-Policy").orElse(null));
        } catch (IOException e) {
            throw new UncheckedIOException(shape, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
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
