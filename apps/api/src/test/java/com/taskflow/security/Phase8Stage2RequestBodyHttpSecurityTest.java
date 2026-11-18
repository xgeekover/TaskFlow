package com.taskflow.security;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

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
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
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
 *       (머리를 무시한다 — 그래서 상한은 받은 바이트에 걸린다).</li>
 *   <li>현재 동작 고정(P8-S-07 — LOW): 업로드 두 경로 밖에서도 multipart 본문은 핸들러를 고르기 전에 해석된다
 *       ({@code spring.servlet.multipart.resolve-lazily: false} — D-052). 비로그인 사용자가 공개 CSRF 토큰만으로 로그인 경로에
 *       multipart 를 보내면 컨테이너가 해석한다(깨진 multipart → 400 {@code MALFORMED_REQUEST}, 핸들러에 닿지 않아 로그인 IP 한도를
 *       쓰지 않는다). 대조: 같은 경로의 {@code text/plain} 은 415. 고치는 카드가 이 단언을 뒤집는다.</li>
 * </ol>
 *
 * <p>상한 값은 이 테스트가 따로 적는다(근거 {@code JsonInputConfiguration} — 2 MiB). 본문 값은 단언 메시지에 싣지 않는다.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase8Stage2RequestBodyHttpSecurityTest extends IntegrationTest {

    private static final int MAX_DOCUMENT_BYTES = 2 * 1024 * 1024;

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

        // 폭탄 모양: 풀면 64 MiB 인 작은 본문 — 풀지 않으니 받은 바이트(수십 KB)만 읽고 400
        byte[] bomb = gzip(paddedTitlePatch(64 * 1024 * 1024));
        assertThat(bomb.length).as("압축 본문 크기").isLessThan(MAX_DOCUMENT_BYTES);
        Result bombed = patch(missingTaskPath, Map.of("Content-Encoding", "gzip"), bomb);
        assertThat(bombed.code()).isEqualTo("MALFORMED_REQUEST");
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

    // ── 도우미 ───────────────────────────────────────────────────────────────────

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
}
