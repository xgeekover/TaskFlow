package com.taskflow.security;

import static com.taskflow.security.RealHttpBrowser.closing;
import static com.taskflow.security.RealHttpBrowser.filePartHead;
import static com.taskflow.security.RealHttpBrowser.partEnd;
import static com.taskflow.security.RealHttpBrowser.partHead;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.management.ThreadMXBean;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.web.TestSupportController;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.function.Supplier;
import org.apache.catalina.connector.Connector;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P8-T21 ⑥ (P8-FIX-B3 리뷰 R6) — {@code server.tomcat.max-http-form-post-size} 8KB. 계약의 요청 본문은 JSON 과 multipart(파일 파트 하나)뿐이라
 * 폼 파라미터({@code application/x-www-form-urlencoded} 본문·multipart 의 파일 아닌 파트)를 받는 오퍼레이션이 없다. 그래도 컨테이너는 앱이
 * 파라미터를 처음 읽을 때(경로 변수 바인더의 {@code @InitBinder} — {@code QueryBooleanBindingAdvice}) POST 폼 본문을 상한까지 요청 스레드에서
 * 끝까지 읽어 해석한다 — Tomcat 기본 2MB 면 로그인한 사용자의 1.5 MiB 폼 POST 하나가 본문 바이트 배열 + 파라미터 문자열을 만든 뒤 415 였다.
 * 이제 상한을 넘으면 Tomcat 이 본문을 읽지 않고 버리고({@code max-swallow-size} 2MB 안 — 연결 유지) 그 파라미터 해석 실패가 고치기 전 2MB 초과와
 * 같은 400 {@code MALFORMED_REQUEST}(D-086 — 전역 예외 처리기)다. 실제 HTTP(실제 Tomcat 커넥터)로만 증명된다.
 *
 * <p>P8-FIX-B5 ②③ (P8-T21 리뷰 R3·R4): 청크 전송({@code Transfer-Encoding: chunked}) 폼 본문도 상한을 넘으면 같은 400 이고, multipart 의
 * 파일 아닌 파트는 다르다 — 본문을 다 읽은 뒤 413 {@code PAYLOAD_TOO_LARGE}(아래 각 테스트).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FormPostSizeHttpSecurityTest extends IntegrationTest {

    /** 폼 파라미터 상한(8KB — 근거는 {@code application.yml}). 고치기 전 기준에서도 컴파일되게 이 테스트가 따로 적는다. */
    static final int MAX_FORM_POST_BYTES = 8 * 1024;
    /** 상한을 넘는 폼 본문 하나가 작은 폼 본문보다 요청 스레드에 더 할당해도 되는 양 — 읽지 않으면 본문 크기와 무관하다. */
    static final long ALLOCATION_ALLOWANCE = 256L * 1024;
    private static final String FORM = "application/x-www-form-urlencoded";

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    WebServerApplicationContext webServerContext;

    private RegisteredUser member;
    private String task;

    @BeforeAll
    void createWorld() {
        member = new TestApi(mockMvc).register("p8t21-form");
        String workspace = createWorkspace(member, "p8t21f W");
        String project = createProject(member, workspace, "p8t21f P");
        task = TaskApi.createTask(member, project, "p8t21f 대상");
    }

    /** 배선 — 실제 커넥터의 폼 상한. */
    @Test
    void theConnectorCarriesTheFormPostLimit() {
        Connector connector = ((TomcatWebServer) webServerContext.getWebServer()).getTomcat().getConnector();
        assertThat(connector.getMaxPostSize()).isEqualTo(MAX_FORM_POST_BYTES);
    }

    /**
     * 로그인 + CSRF 헤더의 댓글 작성(경로 변수가 있는 JSON 오퍼레이션)에 폼 본문: 작은 본문·상한과 같은 본문은 읽혀 평소 판정(415 — JSON 만
     * 받는다), 상한 + 1 과 1.5 MiB(옛 기본 2MB 안)는 400 {@code MALFORMED_REQUEST} problem 이고, 1.5 MiB 의 요청 스레드 할당이 작은 본문 대비
     * {@link #ALLOCATION_ALLOWANCE} 안이다(본문을 읽지 않는다 — 옛 기본값이면 본문 크기 넘게 할당한다).
     */
    @Test
    void formBodiesOverTheLimitAreRejectedWithoutBeingRead() {
        RealHttpBrowser browser = RealHttpBrowser.sameSessionAs(port, member.browser());
        send(browser, form(64)); // 데우기 — 첫 요청의 일회성 할당(클래스 적재 등)을 기준에서 뺀다
        Measured small = measure(() -> send(browser, form(64)));
        Measured atLimit = measure(() -> send(browser, form(MAX_FORM_POST_BYTES)));
        Measured overByOne = measure(() -> send(browser, form(MAX_FORM_POST_BYTES + 1)));
        Measured large = measure(() -> send(browser, form(3 * 512 * 1024)));
        System.out.printf("P8-T21 ⑥ 요청 스레드 할당 — 작은 본문 %,d B, 상한 %,d B, 상한 + 1 %,d B, 1.5 MiB %,d B%n", small.allocated(),
                atLimit.allocated(), overByOne.allocated(), large.allocated());
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(small.response().status()).as("작은 폼 본문 — %s", small.response().abbreviated()).isEqualTo(415);
        softly.assertThat(atLimit.response().status()).as("상한과 같음 — %s", atLimit.response().abbreviated()).isEqualTo(415);
        for (Map.Entry<String, Measured> over : Map.of("상한 + 1", overByOne, "1.5 MiB", large).entrySet()) {
            RealHttpBrowser.Response response = over.getValue().response();
            softly.assertThat(response.status()).as("%s — %s", over.getKey(), response.abbreviated()).isEqualTo(400);
            softly.assertThat(response.isProblem()).as("%s — problem+json", over.getKey()).isTrue();
            softly.assertThat(response.code()).as(over.getKey()).isEqualTo("MALFORMED_REQUEST");
        }
        softly.assertThat(large.allocated() - small.allocated()).as("1.5 MiB 폼 본문의 요청 스레드 추가 할당(B)")
                .isLessThanOrEqualTo(ALLOCATION_ALLOWANCE);
        softly.assertAll();
    }

    /**
     * P8-FIX-B5 ③ (P8-T21 리뷰 R4) — 길이 없이 청크로 보낸 폼 본문. Tomcat 은 청크 본문을 상한까지 모아 읽다가 넘는 순간 멈추고
     * ({@code Request.readChunkedPostBody}) 파라미터 해석 실패로 둔다 — {@code Content-Length} 본문과 같은 400 {@code MALFORMED_REQUEST}
     * problem 이다(관찰 값 그대로 고정). 상한 안의 청크 본문은 평소 판정(415)이라 청크 경로 자체는 열려 있다.
     */
    @Test
    void chunkedFormBodiesOverTheLimitAreRejectedLikeContentLengthOnes() {
        Map<String, ChunkedResponse> answers = new LinkedHashMap<>();
        answers.put("작은 청크 본문", sendChunked(form(64), 16));
        answers.put("상한 + 1", sendChunked(form(MAX_FORM_POST_BYTES + 1), 1000));
        answers.put("64 KiB", sendChunked(form(64 * 1024), 4096));
        System.out.printf("P8-FIX-B5 ③ 청크 폼 POST — %s%n", answers);
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(answers.get("작은 청크 본문").status()).as("작은 청크 본문 — %s", answers.get("작은 청크 본문"))
                .isEqualTo(415);
        for (String over : List.of("상한 + 1", "64 KiB")) {
            ChunkedResponse response = answers.get(over);
            softly.assertThat(response.status()).as("%s — %s", over, response).isEqualTo(400);
            softly.assertThat(response.head()).as("%s — problem+json", over)
                    .containsIgnoringCase("Content-Type: application/problem+json");
            softly.assertThat(response.body()).as(over).contains("\"code\":\"MALFORMED_REQUEST\"");
        }
        softly.assertAll();
    }

    /**
     * P8-FIX-B5 ② (P8-T21 리뷰 R3) — multipart 의 파일 아닌 파트({@code filename} 없는 파트 — Tomcat 은 폼 파라미터로 센다)도 같은 8KB 를
     * 쓰지만 urlencoded 와 달리 <b>본문을 다 읽은 뒤</b> 413 {@code PAYLOAD_TOO_LARGE} 다: Tomcat 은 파트를 모두 읽고 나서
     * ({@code Request.parseParts}) 파일 아닌 파트의 합계를 세고, 그 실패 메시지를 Spring 이 {@code MaxUploadSizeExceededException} 으로 바꾼다.
     * 증거 — 같은 큰 파트 뒤에 닫는 경계가 없으면 본문 구조 오류(400 {@code MALFORMED_REQUEST})가 이긴다: 크기를 세기 전에 끝까지 읽었다.
     * 그런 파트를 보내는 클라이언트는 없다(SPA 는 file 파트 하나) — 동작 기록으로 고정한다. 작은 파일 아닌 파트는 무시되고 업로드는 201.
     */
    @Test
    void aMultipartNonFilePartOverTheLimitIs413AfterTheWholeBodyIsRead() {
        RealHttpBrowser browser = RealHttpBrowser.sameSessionAs(port, member.browser());
        String path = AttachmentApi.taskAttachmentsPath(task);
        byte[] png = Samples.png();
        byte[] overLimit = "a".repeat(MAX_FORM_POST_BYTES + 1).getBytes(StandardCharsets.US_ASCII);
        RealHttpBrowser.Response small = browser.postMultipart(path, filePartHead("b5-small.png"), png, partEnd(),
                partHead("name=\"note\"", "text/plain"), "a".repeat(64).getBytes(StandardCharsets.US_ASCII), closing());
        RealHttpBrowser.Response over = browser.postMultipart(path, partHead("name=\"note\"", "text/plain"), overLimit,
                partEnd(), filePartHead("b5-over.png"), png, closing());
        RealHttpBrowser.Response overAndTruncated = browser.postMultipart(path, partHead("name=\"note\"", "text/plain"),
                overLimit, partEnd(), filePartHead("b5-cut.png"), png);
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(small.status()).as("작은 파일 아닌 파트 — %s", small.abbreviated()).isEqualTo(201);
        softly.assertThat(over.status()).as("상한 + 1 파일 아닌 파트 — %s", over.abbreviated()).isEqualTo(413);
        softly.assertThat(over.isProblem()).isTrue();
        softly.assertThat(over.code()).isEqualTo("PAYLOAD_TOO_LARGE");
        softly.assertThat(overAndTruncated.status()).as("상한 + 1 + 닫는 경계 없음 — %s", overAndTruncated.abbreviated())
                .isEqualTo(400);
        softly.assertThat(overAndTruncated.code()).isEqualTo("MALFORMED_REQUEST");
        softly.assertAll();
    }

    private RealHttpBrowser.Response send(RealHttpBrowser browser, byte[] body) {
        return browser.send("POST", CommentApi.commentsPath(task), Map.of("Content-Type", FORM), body, true);
    }

    /** 정확히 {@code bytes} 바이트의 폼 본문 {@code body=aaa…}. */
    private static byte[] form(int bytes) {
        return ("body=" + "a".repeat(bytes - 5)).getBytes(StandardCharsets.US_ASCII);
    }

    private record Measured(RealHttpBrowser.Response response, long allocated) {
    }

    private record ChunkedResponse(int status, String head, String body) {

        @Override
        public String toString() {
            return status + " " + (body.length() <= 300 ? body : body.substring(0, 300) + "…");
        }
    }

    /**
     * 같은 세션·CSRF 헤더로 댓글 작성 경로에 {@code Transfer-Encoding: chunked} 폼 본문을 원시 HTTP/1.1 로 보낸다(JDK {@code HttpClient} 는
     * 길이를 아는 본문에 청크를 쓰지 않는다). {@code Connection: close} — 응답은 연결이 닫힐 때까지 읽는다.
     */
    private ChunkedResponse sendChunked(byte[] body, int chunkSize) {
        Client client = member.browser();
        String csrf = client.csrfToken();
        StringJoiner cookies = new StringJoiner("; ");
        client.cookies().forEach((name, value) -> cookies.add(name + "=" + value));
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(30_000);
            String head = "POST " + CommentApi.commentsPath(task) + " HTTP/1.1\r\n"
                    + "Host: localhost:" + port + "\r\n"
                    + "Content-Type: " + FORM + "\r\n"
                    + "Transfer-Encoding: chunked\r\n"
                    + "Cookie: " + cookies + "\r\n"
                    + Client.CSRF_HEADER + ": " + csrf + "\r\n"
                    + "Connection: close\r\n\r\n";
            OutputStream out = socket.getOutputStream();
            out.write(head.getBytes(StandardCharsets.US_ASCII));
            for (int from = 0; from < body.length; from += chunkSize) {
                int length = Math.min(chunkSize, body.length - from);
                out.write((Integer.toHexString(length) + "\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(body, from, length);
                out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
            }
            out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
            String text = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int split = text.indexOf("\r\n\r\n");
            String responseHead = split < 0 ? text : text.substring(0, split);
            int status = Integer.parseInt(responseHead.substring(9, 12));
            return new ChunkedResponse(status, responseHead, split < 0 ? "" : text.substring(split + 4));
        } catch (IOException e) {
            throw new UncheckedIOException("chunked POST " + body.length + " B", e);
        }
    }

    /** 요청을 보내고 Tomcat 요청 스레드({@code -exec-})들의 할당이 멈출 때까지 기다려 그 차이를 잰다(JsonBodyReadLimitsHttpSecurityTest 와 같은 방식). */
    private static Measured measure(Supplier<RealHttpBrowser.Response> request) {
        Map<Long, Long> before = requestThreadAllocations();
        RealHttpBrowser.Response response = request.get();
        long allocated = -1;
        for (int i = 0; i < 100; i++) {
            long now = 0;
            for (Map.Entry<Long, Long> entry : requestThreadAllocations().entrySet()) {
                now += entry.getValue() - before.getOrDefault(entry.getKey(), 0L);
            }
            if (now == allocated) {
                break;
            }
            allocated = now;
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        return new Measured(response, allocated);
    }

    private static Map<Long, Long> requestThreadAllocations() {
        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        Map<Long, Long> allocations = new HashMap<>();
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.getName().contains("-exec-")) {
                long bytes = threads.getThreadAllocatedBytes(thread.threadId());
                if (bytes >= 0) {
                    allocations.put(thread.threadId(), bytes);
                }
            }
        }
        return allocations;
    }
}
