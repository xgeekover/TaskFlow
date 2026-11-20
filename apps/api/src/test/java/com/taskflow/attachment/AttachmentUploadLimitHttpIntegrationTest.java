package com.taskflow.attachment;

import static com.taskflow.attachment.AttachmentHttp.closing;
import static com.taskflow.attachment.AttachmentHttp.filePartHead;
import static com.taskflow.attachment.AttachmentHttp.partEnd;
import static com.taskflow.attachment.AttachmentHttp.partHead;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.web.TestSupportController;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 실제 HTTP(무작위 포트의 내장 Tomcat) 로만 증명되는 업로드 동작 — multipart 크기 상한·본문 해석은 서블릿 컨테이너가 하므로 MockMvc 로는
 * 보이지 않는다(테스트 전략 E-10, U-08·U-09·U-10·U-12·U-17, D-025·D-049·D-052·D-073). 컨텍스트는 {@code ServletContainerBehaviorTest}
 * 와 같은 구성(RANDOM_PORT + test-support 프로필)이라 공유된다.
 *
 * <p><b>D-052 실측 — 413·깨진 multipart 와 경로 404 의 순서</b>: 업로드 두 경로({@code POST /api/v1/tasks/{id}/attachments}·
 * {@code /api/v1/comments/{id}/attachments} — {@code {id}} 는 비어 있지 않은 경로 조각 하나, UUID 검사 없음)의 multipart 본문은 DispatcherServlet 이
 * 핸들러를 고르기 <b>전에</b> 해석한다({@code spring.servlet.multipart.resolve-lazily=false}). 그래서 그 두 경로에서 크기 초과 413·구조 오류 400
 * {@code MALFORMED_REQUEST} 는 UUID 가 아닌 경로 ID(404)보다 먼저다. <b>업로드 경로 밖</b>의 multipart(매핑이 없는 경로 포함)는 해석하지 않고 415
 * {@code UNSUPPORTED_MEDIA_TYPE} 이다(P8-FIX-B12 — D-052 를 업로드 경로 밖에서 바꾼 사용자 승인 2026-11-20, {@code MultipartGateFilter}). 보안 필터는
 * 그보다 먼저라 CSRF 403·인증 401 이 가장 앞이다. 그 밖의 본문 판정(파트 400·빈 파일·파일명·형식 415)은 핸들러 안이라 README §2.2 의 일반 순서
 * (경로 404 → 본문 → 리소스 404) 그대로다.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AttachmentUploadLimitHttpIntegrationTest extends IntegrationTest {

    private static final int MAX = 20 * 1024 * 1024;
    private static final String RANDOM_TASK = "0192f1a0-0000-7000-8000-000000000000";
    private static final Pattern PROBLEM_CODE = Pattern.compile("\"code\"\\s*:\\s*\"([A-Z_]+)\"");

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;
    private AttachmentHttp member;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "att-http");
        member = AttachmentHttp.loggedIn(port, world.pmember1().email(), world.pmember1().password());
    }

    // ── 크기 경계 (U-08·U-09) ──────────────────────────────────────────────────────────

    @Test
    void exactlyTwentyMegabytesIsAcceptedOverRealHttp() throws Exception {
        String task = task("정확히 20MB");
        byte[] content = filled(MAX, Samples.png());

        AttachmentHttp.Response response = member.postMultipart(path(task), filePartHead("경계.png"), content, closing());

        response.expect(201);
        assertThat(response.<Integer>json("$.sizeBytes")).isEqualTo(MAX);
        String key = jdbc.sql("SELECT storage_key FROM attachments WHERE id = ?").param(response.<String>json("$.id"))
                .query(String.class).single();
        assertThat(Files.size(StorageFiles.of(key))).as("파일 전체가 저장됐다(봉투 때문에 413 이 아니다)").isEqualTo(MAX);
        assertThat(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(StorageFiles.of(key))))
                .isEqualTo(MessageDigest.getInstance("SHA-256").digest(content));
        assertThat(StorageFiles.staging()).as("임시 파일이 남지 않는다").isEmpty();
    }

    @Test
    void oneByteOverTwentyMegabytesIs413ProblemAndLeavesNothingBehind() {
        String task = task("20MB + 1");
        Set<String> before = StorageFiles.all();

        AttachmentHttp.Response response = member.postMultipart(path(task), filePartHead("넘침.png"),
                filled(MAX + 1, Samples.png()), closing());

        response.expect(413);
        assertThat(response.code()).isEqualTo("PAYLOAD_TOO_LARGE");
        assertThat(response.<String>json("$.type")).isEqualTo("urn:taskflow:problem:payload-too-large");
        assertThat(response.<String>json("$.instance")).isEqualTo(path(task));
        assertThat(response.<String>json("$.traceId")).isEqualTo(response.first("X-Trace-Id"));
        assertThat(rows(task)).isZero();
        assertThat(StorageFiles.all()).as("저장소에 아무것도 생기지 않는다").isEqualTo(before);
    }

    // ── 판정 순서 (D-052 — 실측 고정) ─────────────────────────────────────────────────────

    @Test
    void multipartSizeAndStructureErrorsComeBeforePathErrors() {
        byte[] oversized = filled(MAX + 1, Samples.png());
        byte[] png = Samples.png();

        assertProblem(member.postMultipart("/api/v1/tasks/not-a-uuid/attachments", filePartHead("a.png"), oversized,
                closing()), 413, "PAYLOAD_TOO_LARGE");
        assertProblem(member.postMultipart(path(RANDOM_TASK), filePartHead("a.png"), oversized, closing()), 413,
                "PAYLOAD_TOO_LARGE");
        // 업로드 경로 밖(매핑이 없는 경로)은 해석하지 않는다 — 크기와 무관하게 415(P8-FIX-B12, 고치기 전에는 큰 본문이 413). 본문을 읽기 전에
        // 답하므로 상한을 넘는 길이를 선언하고 본문 앞부분만 보낸 요청에도 나머지를 기다리지 않고 답한다(원시 소켓 — earlyAnswer 주석)
        EarlyAnswer early = earlyAnswer("/api/v1/no-such-endpoint", oversized.length + 512L, filePartHead("a.png"));
        assertThat(early.status()).as("업로드 경로 밖 — 상한 초과 길이의 multipart").isEqualTo(415);
        assertThat(early.code()).isEqualTo("UNSUPPORTED_MEDIA_TYPE");
        assertProblem(member.postMultipart("/api/v1/no-such-endpoint", filePartHead("a.png"), png, closing()), 415,
                "UNSUPPORTED_MEDIA_TYPE");
        // 끝 경계 없는 본문 — 경로가 UUID 가 아니어도 구조 오류가 먼저
        assertProblem(member.postMultipart("/api/v1/tasks/not-a-uuid/attachments", filePartHead("a.png"), png), 400,
                "MALFORMED_REQUEST");

        // 본문이 멀쩡하면 일반 순서: 경로 형식 404 → 본문(415) → 리소스 404
        assertProblem(member.postMultipart("/api/v1/tasks/not-a-uuid/attachments", filePartHead("a.exe"), png,
                closing()), 404, "RESOURCE_NOT_FOUND");
        assertProblem(member.postMultipart(path(RANDOM_TASK), filePartHead("a.exe"), png, closing()), 415,
                "FILE_TYPE_NOT_ALLOWED");
        assertProblem(member.postMultipart(path(RANDOM_TASK), filePartHead("a.png"), png, closing()), 404,
                "RESOURCE_NOT_FOUND");
    }

    @Test
    void csrfAndAuthenticationComeBeforeTheMultipartBody() {
        String task = task("CSRF");
        // D-012a: 쿠키와 같은 값을 multipart 의 _csrf 필드로만 보낸다(헤더 없음) — 실제 컨테이너가 파트를 해석해도 읽지 않는다
        String token = csrfCookie();
        AttachmentHttp.Response tossed = member.postMultipart(path(task),
                "multipart/form-data; boundary=" + AttachmentHttp.BOUNDARY, false,
                partHead("name=\"_csrf\"", "text/plain"), token.getBytes(StandardCharsets.US_ASCII), partEnd(),
                filePartHead("a.png"), Samples.png(), closing());
        assertProblem(tossed, 403, "CSRF_INVALID");

        AttachmentHttp anonymous = AttachmentHttp.anonymous(port);
        assertProblem(anonymous.postMultipart(path(task), filePartHead("a.png"), Samples.png(), closing()), 401,
                "AUTHENTICATION_REQUIRED");
        assertThat(rows(task)).isZero();
    }

    /**
     * ADR-008 체크리스트 #8 — CSRF·인증 판정은 <b>본문 판정보다도</b> 먼저다(보안 필터가 multipart 해석·핸들러보다 앞 — D-076): 그 자체로
     * 본문 오류인 작은 요청(막힌 형식 {@code a.exe}·빈 파일·{@code file} 파트 없음·깨진 multipart·JSON 본문)도 CSRF 헤더가 없으면 403
     * {@code CSRF_INVALID}, 익명이면 401 {@code AUTHENTICATION_REQUIRED} 다 — 415·400 이 아니다. 대조: 로그인 + CSRF 헤더면 같은 요청이
     * 각자의 본문 오류다. Task 첨부·댓글 첨부 두 경로. 위 테스트는 정상 본문만 쓴다. 큰 본문은 쓰지 않는다(거부 뒤 Tomcat 이 남은 본문을
     * 끝까지 읽지 않고 연결을 끊을 수 있다 — 보안 검토 P6 관찰 2).
     */
    @Test
    void csrfAndAuthenticationAlsoComeBeforeBodyErrors() {
        String task = task("CSRF·인증 먼저");
        String comment = CommentApi.createComment(world.pmember1(), task, "CSRF·인증 먼저");
        String multipart = "multipart/form-data; boundary=" + AttachmentHttp.BOUNDARY;
        record Case(String label, String contentType, byte[][] body, String bodyOutcome) {
        }
        List<Case> cases = List.of(
                new Case("막힌 형식 a.exe", multipart, new byte[][] {filePartHead("a.exe"), Samples.pdf(), closing()},
                        "415 FILE_TYPE_NOT_ALLOWED"),
                new Case("빈 파일", multipart, new byte[][] {filePartHead("a.png"), new byte[0], closing()},
                        "400 VALIDATION_FAILED"),
                new Case("file 파트 없음", multipart, new byte[][] {partHead("name=\"note\"", "text/plain"),
                    "x".getBytes(StandardCharsets.US_ASCII), closing()}, "400 VALIDATION_FAILED"),
                new Case("깨진 multipart", multipart, new byte[][] {filePartHead("a.png"), Samples.png()},
                        "400 MALFORMED_REQUEST"),
                new Case("JSON 본문", "application/json",
                        new byte[][] {"{\"file\":\"x\"}".getBytes(StandardCharsets.UTF_8)}, "415 UNSUPPORTED_MEDIA_TYPE"));
        AttachmentHttp anonymous = AttachmentHttp.anonymous(port);

        SoftAssertions softly = new SoftAssertions();
        for (String path : List.of(path(task), "/api/v1/comments/" + comment + "/attachments")) {
            for (Case c : cases) {
                String label = path + " — " + c.label();
                softly.assertThat(outcome(member.postMultipart(path, c.contentType(), false, c.body())))
                        .as("CSRF 헤더 없음: %s", label).isEqualTo("403 CSRF_INVALID");
                softly.assertThat(outcome(anonymous.postMultipart(path, c.contentType(), true, c.body())))
                        .as("익명: %s", label).isEqualTo("401 AUTHENTICATION_REQUIRED");
                softly.assertThat(outcome(member.postMultipart(path, c.contentType(), true, c.body())))
                        .as("대조(로그인 + CSRF 헤더): %s", label).isEqualTo(c.bodyOutcome());
            }
        }
        softly.assertAll();
        assertThat(rows(task)).isZero();
    }

    private static String outcome(AttachmentHttp.Response response) {
        return response.status() + " " + response.code();
    }

    // ── 본문 해석 (U-10·U-17, D-049) ────────────────────────────────────────────────────

    @Test
    void brokenMultipartIs400MalformedRequestNot500() {
        String task = task("깨진 multipart");
        byte[] png = Samples.png();
        Set<String> before = StorageFiles.all();

        assertProblem(member.postMultipart(path(task), filePartHead("a.png"), png), 400, "MALFORMED_REQUEST");
        assertProblem(member.postMultipart(path(task), "multipart/form-data", true, filePartHead("a.png"), png,
                closing()), 400, "MALFORMED_REQUEST");
        assertProblem(member.postMultipart(path(task), ("--" + AttachmentHttp.BOUNDARY
                + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.png\"\r\n")
                .getBytes(StandardCharsets.US_ASCII), png, closing()), 400, "MALFORMED_REQUEST");
        // 경계가 한 번도 없는 본문은 컨테이너가 "파트 0개"로 해석한다 → file 파트 없음(400 REQUIRED) — 어느 쪽이든 400 이다
        AttachmentHttp.Response noBoundary = member.postMultipart(path(task),
                "no boundary anywhere".getBytes(StandardCharsets.US_ASCII));
        assertProblem(noBoundary, 400, "VALIDATION_FAILED");
        assertThat(noBoundary.<String>json("$.fieldErrors[0].field")).isEqualTo("file");
        assertThat(noBoundary.<String>json("$.fieldErrors[0].code")).isEqualTo("REQUIRED");

        assertThat(rows(task)).isZero();
        assertThat(StorageFiles.all()).isEqualTo(before);
    }

    @Test
    void requestThatIsNotMultipartIs415UnsupportedMediaType() {
        String task = task("JSON");
        assertProblem(member.postMultipart(path(task), "application/json", true,
                "{\"file\":\"x\"}".getBytes(StandardCharsets.UTF_8)), 415, "UNSUPPORTED_MEDIA_TYPE");
    }

    // ── 파일명 (U-12·U-18 — 실제 컨테이너의 헤더 해석) ───────────────────────────────────────────

    @Test
    void koreanAndRfc5987FileNamesSurviveTheRealContainerAndTheDownloadHeader() {
        String task = task("한글 파일명");
        AttachmentHttp.Response raw = member.postMultipart(path(task), filePartHead("보고서 최종.pdf"), Samples.pdf(),
                closing()).expect(201);
        assertThat(raw.<String>json("$.fileName")).isEqualTo("보고서 최종.pdf");

        AttachmentHttp.Response download = member.get("/api/v1/attachments/" + raw.json("$.id") + "/download")
                .expect(200);
        String disposition = download.first("Content-Disposition");
        assertThat(disposition).startsWith("attachment; filename*=UTF-8''");
        assertThat(URLDecoder.decode(disposition.substring("attachment; filename*=UTF-8''".length()),
                StandardCharsets.UTF_8)).isEqualTo("보고서 최종.pdf");

        AttachmentHttp.Response encoded = member.postMultipart(path(task),
                partHead("name=\"file\"; filename*=UTF-8''%EB%B3%B4%EA%B3%A0%EC%84%9C.pdf", "application/pdf"),
                Samples.pdf(), closing()).expect(201);
        assertThat(encoded.<String>json("$.fileName")).isEqualTo("보고서.pdf");
    }

    @Test
    void longFileNameWithinThePartHeaderLimitIsTruncatedKeepingTheExtension() {
        String task = task("긴 파일명");
        AttachmentHttp.Response response = member.postMultipart(path(task), filePartHead("a".repeat(300) + ".pdf"),
                Samples.pdf(), closing()).expect(201);
        String fileName = response.json("$.fileName");
        assertThat(fileName.codePointCount(0, fileName.length())).isEqualTo(255);
        assertThat(fileName).isEqualTo("a".repeat(251) + ".pdf");
    }

    /**
     * Tomcat 의 파트 헤더 상한({@code server.tomcat.max-part-header-size})을 4KB 로 올렸다 — Boot 4.1.2 기본 512B 는 3바이트 한글 약
     * 140자부터(헤더 상용구 약 100바이트 + 파일명) 413 으로 거부해 계약(255자까지 받고 넘으면 확장자를 보존해 자름)과 달랐다(P6-T01 실측,
     * Queen 승인 — D-076). 이제 한글 파일명도 다른 이름처럼 받고 255자로 자른다.
     */
    @Test
    void koreanFileNamesAreAcceptedAndTruncatedLikeAnyOtherNameOverRealHttp() {
        String task = task("한글 긴 파일명");
        AttachmentHttp.Response beyondTheOldLimit = member.postMultipart(path(task), filePartHead("가".repeat(150) + ".pdf"),
                Samples.pdf(), closing()).expect(201);
        assertThat(beyondTheOldLimit.<String>json("$.fileName")).isEqualTo("가".repeat(150) + ".pdf");

        AttachmentHttp.Response truncated = member.postMultipart(path(task), filePartHead("가".repeat(300) + ".pdf"),
                Samples.pdf(), closing()).expect(201);
        String fileName = truncated.json("$.fileName");
        assertThat(fileName.codePointCount(0, fileName.length())).isEqualTo(255);
        assertThat(fileName).isEqualTo("가".repeat(251) + ".pdf");
    }

    // ── 응답 헤더 (TS-10 — 실제 컨테이너 + Spring Security 헤더와 겹치지 않음) ─────────────────────────

    @Test
    void contentResponsesCarryTheContractHeadersExactlyOnceOverRealHttp() {
        String task = task("헤더");
        byte[] png = Samples.png();
        String image = member.postMultipart(path(task), filePartHead("그림.png"), png, closing()).expect(201)
                .json("$.id");
        String text = member.postMultipart(path(task), filePartHead("메모.txt"),
                "줄 하나\n".getBytes(StandardCharsets.UTF_8), closing()).expect(201).json("$.id");

        AttachmentHttp.Response preview = member.get("/api/v1/attachments/" + image + "/preview").expect(200);
        assertThat(preview.all("Content-Disposition")).containsExactly("inline; filename*=UTF-8''%EA%B7%B8%EB%A6%BC.png");
        assertContentHeaders(preview, "image/png", png.length);
        assertThat(preview.body()).isEqualTo(png);

        AttachmentHttp.Response download = member.get("/api/v1/attachments/" + image + "/download").expect(200);
        assertThat(download.all("Content-Disposition"))
                .containsExactly("attachment; filename*=UTF-8''%EA%B7%B8%EB%A6%BC.png");
        assertContentHeaders(download, "image/png", png.length);

        // Range 를 보내도 부분 응답(206 — 계약에 없음)이 아니라 전체 200
        AttachmentHttp.Response ranged = member.get("/api/v1/attachments/" + image + "/download", "Range",
                "bytes=0-3").expect(200);
        assertThat(ranged.body()).isEqualTo(png);
        assertThat(ranged.all("Accept-Ranges")).isEmpty();

        AttachmentHttp.Response textDownload = member.get("/api/v1/attachments/" + text + "/download").expect(200);
        assertThat(textDownload.first("Content-Type")).isEqualToIgnoringCase("text/plain;charset=UTF-8");
    }

    // ── 도구 ──────────────────────────────────────────────────────────────────────

    private static void assertContentHeaders(AttachmentHttp.Response response, String contentType, int length) {
        assertThat(response.all("Content-Type")).containsExactly(contentType);
        assertThat(response.all("X-Content-Type-Options")).containsExactly("nosniff");
        assertThat(response.all("Content-Security-Policy")).containsExactly("sandbox; default-src 'none'");
        assertThat(response.all("Cache-Control")).containsExactly("private, no-store");
        assertThat(response.all("Content-Length")).containsExactly(Integer.toString(length));
        assertThat(response.all("Pragma")).as("Spring Security 캐시 헤더가 덧붙지 않는다").isEmpty();
        assertThat(response.all("Expires")).isEmpty();
    }

    /**
     * 로그인한 pmember1 의 세션·CSRF 로 머리(선언 {@code Content-Length})와 본문 앞부분만 원시 소켓에 쓰고 응답을 읽는다. 본문을 다 보내지
     * 않는 이유: 본문을 읽기 전에 답하는 응답(415)은 Tomcat 이 안 읽은 나머지가 {@code max-swallow-size}(2MB)를 넘으면 버리지 않고 연결을 닫아,
     * 20MB 를 보내는 중인 HTTP 클라이언트에는 응답이 연결 재설정에 묻힐 수 있다(보안 체인의 이른 401·403 도 같다). 해석했다면 나머지 본문을
     * 기다리다 소켓 시간 제한에 걸린다. 응답은 끝까지 읽지 않는다 — Tomcat 은 응답을 보낸 뒤 선언된 나머지 본문을 버리려고 기다리므로 연결이
     * 닫히지 않는다. 값(쿠키·토큰)은 어디에도 쓰지 않는다 — 응답에서 상태와 problem 코드만 읽는다.
     */
    private EarlyAnswer earlyAnswer(String path, long declaredLength, byte[] start) {
        Client browser = world.pmember1().browser();
        browser.csrfToken(); // 토큰 쿠키가 없으면 먼저 받아 둔다
        StringJoiner cookies = new StringJoiner("; ");
        browser.cookies().forEach((name, value) -> cookies.add(name + "=" + value));
        String head = "POST " + path + " HTTP/1.1\r\nHost: localhost:" + port + "\r\nContent-Type: multipart/form-data; boundary="
                + AttachmentHttp.BOUNDARY + "\r\nContent-Length: " + declaredLength + "\r\nCookie: " + cookies + "\r\n"
                + Client.CSRF_HEADER + ": " + browser.cookies().get(Client.CSRF_COOKIE) + "\r\nConnection: close\r\n\r\n";
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(30_000);
            OutputStream out = socket.getOutputStream();
            out.write(head.getBytes(StandardCharsets.ISO_8859_1));
            out.write(start);
            out.flush();
            // 끝(EOF)까지 읽지 않는다 — Tomcat 은 응답 본문을 보낸 뒤 선언된 나머지 본문을 버리려고 기다린다. problem 코드가 보이면 멈춘다.
            InputStream in = socket.getInputStream();
            ByteArrayOutputStream received = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n = in.read(buffer); n > 0; n = in.read(buffer)) {
                received.write(buffer, 0, n);
                Matcher code = PROBLEM_CODE.matcher(received.toString(StandardCharsets.ISO_8859_1));
                if (code.find()) {
                    String answer = received.toString(StandardCharsets.ISO_8859_1);
                    return new EarlyAnswer(Integer.parseInt(answer.substring(9, 12)), code.group(1));
                }
            }
            String answer = received.toString(StandardCharsets.ISO_8859_1);
            return new EarlyAnswer(answer.length() < 12 ? -1 : Integer.parseInt(answer.substring(9, 12)), null);
        } catch (IOException e) {
            throw new UncheckedIOException("POST " + path, e);
        }
    }

    /** 원시 소켓 응답의 상태와 problem 코드. */
    private record EarlyAnswer(int status, String code) {
    }

    private static void assertProblem(AttachmentHttp.Response response, int status, String code) {
        assertThat(response.status()).as("%s — %s", response.request(), response.abbreviated()).isEqualTo(status);
        assertThat(response.code()).as("%s — %s", response.request(), response.abbreviated()).isEqualTo(code);
    }

    private String task(String title) {
        return TaskApi.createTask(world.pmember1(), world.p1(), title);
    }

    private static String path(String taskId) {
        return "/api/v1/tasks/" + taskId + "/attachments";
    }

    private int rows(String task) {
        return jdbc.sql("SELECT COUNT(*) FROM attachments WHERE task_id = ?").param(task).query(Integer.class).single();
    }

    /** 이 브라우저의 지금 CSRF 쿠키 값(새로 받는다). */
    private String csrfCookie() {
        return member.get("/api/v1/auth/csrf").expect(200).json("$.token");
    }

    /** {@code size} 바이트 — 앞은 {@code head}(시그니처), 나머지는 같은 바이트. */
    private static byte[] filled(int size, byte[] head) {
        byte[] bytes = new byte[size];
        Arrays.fill(bytes, (byte) 0x2A);
        System.arraycopy(head, 0, bytes, 0, head.length);
        return bytes;
    }
}
