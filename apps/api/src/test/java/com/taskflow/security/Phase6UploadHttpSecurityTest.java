package com.taskflow.security;

import static com.taskflow.security.RealHttpBrowser.closing;
import static com.taskflow.security.RealHttpBrowser.filePartHead;
import static com.taskflow.security.RealHttpBrowser.partEnd;
import static com.taskflow.security.RealHttpBrowser.partHead;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.web.TestSupportController;
import jakarta.servlet.ServletContext;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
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
 * P6-T06 — 실제 HTTP(무작위 포트의 내장 Tomcat)로만 보이는 업로드 공격 면(테스트 전략 E-10, U-08·U-09·U-10·U-16, D-052·D-076). 구현 작업자의
 * {@code attachment.AttachmentUploadLimitHttpIntegrationTest} 가 크기 경계·순서를 "없는 Task" 로 고정했으므로, 여기서는 <b>있지만 읽을 수 없는
 * Task</b> 와의 응답 동일성(413·깨진 multipart 가 존재를 드러내지 않음), <b>모든 결과 경로의 임시 파일 정리</b>(Tomcat 임시 디렉터리 +
 * 저장소 {@code .staging}), 컨테이너의 파트 헤더 해석, 이상한 URL, 쿼리 {@code _csrf} 를 친다. 컨텍스트는 다른 실제 HTTP 테스트와 같은
 * 구성(RANDOM_PORT + test-support 프로필)이라 공유된다. 로그인은 MockMvc 세션을 옮겨 쓴다({@link RealHttpBrowser} — 127.0.0.1 레이트 리밋을
 * 쓰지 않는다).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase6UploadHttpSecurityTest extends IntegrationTest {

    private static final int MAX = 20 * 1024 * 1024;

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ServletContext servletContext;

    private SecurityWorld world;
    private RealHttpBrowser member;
    private RealHttpBrowser viewer;
    private RealHttpBrowser outsider;
    private String task;
    private String foreignTask;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "p6http");
        member = RealHttpBrowser.sameSessionAs(port, world.member.browser());
        viewer = RealHttpBrowser.sameSessionAs(port, world.viewer.browser());
        outsider = RealHttpBrowser.sameSessionAs(port, world.outsider.browser());
        task = TaskApi.createTask(world.member, world.project, "실제 HTTP");
        foreignTask = world.outsiderTask; // W2 의 Task — member 는 읽을 수 없다
    }

    // ── 413·400 이 존재를 드러내지 않음 (D-052·D-076) ──────────────────────────────────────

    /**
     * multipart 의 크기 초과 413·구조 오류 400 은 핸들러를 고르기 전에 나오므로 대상과 무관하다 — 그래서 <b>읽을 수 있는 Task·있지만 읽을 수
     * 없는 Task(다른 워크스페이스)·없는 Task·UUID 가 아닌 경로</b>가 problem 필드 단위로 같은 답이다(크기·구조로 존재를 캐지 못한다). 핸들러
     * 안의 본문 판정(형식 415·{@code file} 파트 없음 400)도 리소스 판정보다 먼저라 읽을 수 없는 Task 와 없는 Task 가 같고, 본문이 멀쩡할 때만
     * 읽을 수 있는 Task(201)와 나머지(404 = 무작위)가 갈린다.
     */
    @Test
    @Tag("U-09")
    void sizeAndStructureErrorsAnswerTheSameWhetherTheTaskIsReadableUnreadableOrMissing() {
        byte[] oversized = filled(MAX + 1, Samples.png());
        byte[] png = Samples.png();
        Map<String, String> paths = new LinkedHashMap<>();
        paths.put("읽을 수 있는 Task", path(task));
        paths.put("읽을 수 없는 Task", path(foreignTask));
        paths.put("없는 Task", path(UUID.randomUUID().toString()));
        paths.put("UUID 가 아닌 경로", "/api/v1/tasks/not-a-uuid/attachments");
        int rowsBefore = rows(task) + rows(foreignTask);

        Map<String, List<RealHttpBrowser.Response>> answers = new LinkedHashMap<>();
        paths.forEach((label, path) -> answers.put(label, List.of(
                member.postMultipart(path, filePartHead("a.png"), oversized, closing()),
                member.postMultipart(path, filePartHead("a.png"), png))));
        SoftAssertions softly = new SoftAssertions();
        List<RealHttpBrowser.Response> reference = answers.get("읽을 수 있는 Task");
        softly.assertThat(reference.get(0).code()).isEqualTo("PAYLOAD_TOO_LARGE");
        softly.assertThat(reference.get(1).code()).isEqualTo("MALFORMED_REQUEST");
        answers.forEach((label, responses) -> {
            for (int i = 0; i < responses.size(); i++) {
                softly.assertThat(responses.get(i).problemWithoutTraceAndInstance()).as("%s — 응답 %d", label, i)
                        .isEqualTo(reference.get(i).problemWithoutTraceAndInstance());
            }
        });

        // 핸들러 안의 본문 판정 — 읽을 수 없는 Task 와 없는 Task 가 같다(경로 형식 404 는 그보다 먼저 — README §2.2)
        for (String label : List.of("읽을 수 없는 Task", "없는 Task")) {
            String path = paths.get(label);
            softly.assertThat(member.postMultipart(path, filePartHead("a.exe"), png, closing()).problemWithoutTraceAndInstance())
                    .as("%s — 415", label).isEqualTo(member.postMultipart(path(task), filePartHead("a.exe"), png, closing())
                            .problemWithoutTraceAndInstance());
            softly.assertThat(member.postMultipart(path, partHead("name=\"other\"; filename=\"a.png\"", "image/png"), png,
                    closing()).code()).as("%s — 다른 이름의 파일 파트", label).isEqualTo("VALIDATION_FAILED");
            softly.assertThat(member.postMultipart(path, filePartHead("a.png"), png, closing()).problemWithoutTraceAndInstance())
                    .as("%s — 본문이 멀쩡하면 404 = 무작위", label).isEqualTo(member.postMultipart(path(UUID.randomUUID()
                            .toString()), filePartHead("a.png"), png, closing()).problemWithoutTraceAndInstance());
        }
        softly.assertThat(rows(task) + rows(foreignTask)).as("아무것도 저장되지 않았다").isEqualTo(rowsBefore);
        softly.assertAll();
    }

    // ── 임시 파일 정리 (U-16, D-073·D-076) ─────────────────────────────────────────────

    /**
     * 파트는 모두 디스크 임시 파일로 받는다({@code file-size-threshold: 0}) — 그 임시 파일(Tomcat 임시 디렉터리)과 저장소 {@code .staging} 은
     * <b>어떤 결과로 끝나든</b> 요청이 끝나면 남지 않는다: 201·413(파일 20MB + 1·텍스트 파트 합계 2MB 초과·파트 51개 이상)·깨진 multipart 400·
     * {@code file} 없음 400·빈 파일 400·415·404·403(VIEWER)·409(보관 Task)·CSRF 403·비인증 401. 저장소에는 201 의 파일 하나만 늘어난다.
     */
    @Test
    @Tag("U-16")
    void containerTemporaryFilesAndStagingNeverOutliveTheRequest() {
        String archived = TaskApi.createTask(world.member, world.project, "보관 Task");
        TaskApi.archive(world.member, archived).expectStatus(200);
        byte[] png = Samples.png();
        RealHttpBrowser anonymous = RealHttpBrowser.anonymous(port);
        Map<String, Supplier<RealHttpBrowser.Response>> requests = new LinkedHashMap<>();
        requests.put("201", () -> member.postMultipart(path(task), filePartHead("ok.png"), png, closing()));
        requests.put("413 파일 20MB + 1", () -> member.postMultipart(path(task), filePartHead("big.png"), filled(MAX + 1, png),
                closing()));
        requests.put("413 텍스트 파트 2MB 초과", () -> member.postMultipart(path(task), partHead("name=\"note\"", "text/plain"),
                filled(2 * 1024 * 1024 + 1, "x".getBytes(StandardCharsets.US_ASCII)), partEnd(), filePartHead("a.png"), png,
                closing()));
        requests.put("413 파트 52개", () -> member.postMultipart(path(task), manyParts(51, png)));
        requests.put("400 깨진 multipart", () -> member.postMultipart(path(task), filePartHead("a.png"), png));
        requests.put("400 file 없음", () -> member.postMultipart(path(task), partHead("name=\"note\"", "text/plain"),
                "x".getBytes(StandardCharsets.US_ASCII), closing()));
        requests.put("400 빈 파일", () -> member.postMultipart(path(task), filePartHead("empty.png"), new byte[0], closing()));
        requests.put("415", () -> member.postMultipart(path(task), filePartHead("a.exe"), png, closing()));
        requests.put("404", () -> member.postMultipart(path(foreignTask), filePartHead("a.png"), png, closing()));
        requests.put("403 VIEWER", () -> viewer.postMultipart(path(task), filePartHead("a.png"), png, closing()));
        requests.put("409 보관 Task", () -> member.postMultipart(path(archived), filePartHead("a.png"), png, closing()));
        requests.put("403 CSRF", () -> member.post(path(task), "multipart/form-data; boundary=" + RealHttpBrowser.BOUNDARY,
                false, filePartHead("a.png"), png, closing()));
        requests.put("401", () -> anonymous.postMultipart(path(task), filePartHead("a.png"), png, closing()));
        Map<String, Integer> expected = Map.ofEntries(Map.entry("201", 201), Map.entry("413 파일 20MB + 1", 413),
                Map.entry("413 텍스트 파트 2MB 초과", 413), Map.entry("413 파트 52개", 413), Map.entry("400 깨진 multipart", 400),
                Map.entry("400 file 없음", 400), Map.entry("400 빈 파일", 400), Map.entry("415", 415), Map.entry("404", 404),
                Map.entry("403 VIEWER", 403), Map.entry("409 보관 Task", 409), Map.entry("403 CSRF", 403),
                Map.entry("401", 401));

        SoftAssertions softly = new SoftAssertions();
        requests.forEach((label, request) -> {
            Set<String> tempBefore = containerTemp();
            int storedBefore = Phase6AttachmentAccessSecurityTest.storedFiles();
            RealHttpBrowser.Response response = request.get();
            softly.assertThat(response.status()).as("%s — %s", label, response.abbreviated()).isEqualTo(expected.get(label));
            softly.assertThat(containerTemp()).as("%s — Tomcat 임시 파일이 남지 않는다", label).isEqualTo(tempBefore);
            softly.assertThat(staging()).as("%s — 저장소 임시 영역이 비어 있다", label).isEmpty();
            softly.assertThat(Phase6AttachmentAccessSecurityTest.storedFiles()).as("%s — 저장소 파일 수", label)
                    .isEqualTo(storedBefore + (response.status() == 201 ? 1 : 0));
        });
        softly.assertAll();
    }

    /**
     * 관찰(결함 아님 — ADR-008 §3.9 의 확인 항목 기록): {@code Content-Length} 가 요청 상한(21MB)을 넘는 요청, 그리고 인증·CSRF 에서 거부되는
     * 큰 요청은 <b>본문을 끝까지 읽지 않는다</b> — Tomcat 이 응답을 쓴 뒤 남은 본문을 {@code max-swallow-size}(2MB)만큼만 읽고 연결을 닫아
     * 클라이언트가 413·401 problem 을 받지 못할 수 있다(JDK 클라이언트는 쓰기 중 끊김). 서버 쪽 결과는 같다: 저장 없음·임시 파일 없음.
     * 화면은 20MB 를 넘는 파일을 보내기 전에 막는다(D-075) — 정상 사용자는 이 경로에 오지 않는다.
     */
    @Test
    void observationOversizedOrRejectedLargeBodiesAreNotReadToTheEnd() {
        int storedBefore = Phase6AttachmentAccessSecurityTest.storedFiles();
        Set<String> tempBefore = containerTemp();
        byte[] png = Samples.png();
        String overRequestLimit = outcome(() -> member.postMultipart(path(task), partHead("name=\"note\"", "text/plain"),
                filled(1_500_000, "x".getBytes(StandardCharsets.US_ASCII)), partEnd(), filePartHead("a.png"),
                filled(MAX, png), closing()));
        String anonymousLarge = outcome(() -> RealHttpBrowser.anonymous(port).postMultipart(path(task),
                filePartHead("a.png"), filled(MAX, png), closing()));
        assertThat(overRequestLimit).as("요청 상한 초과 — 413 이거나 연결 종료").matches("413|연결 종료");
        assertThat(anonymousLarge).as("비인증 큰 요청 — 401 이거나 연결 종료").matches("401|연결 종료");
        assertThat(Phase6AttachmentAccessSecurityTest.storedFiles()).isEqualTo(storedBefore);
        assertThat(containerTemp()).isEqualTo(tempBefore);
        assertThat(staging()).isEmpty();
    }

    // ── 컨테이너의 파트 헤더 해석 (U-06·U-07·U-10) ────────────────────────────────────────

    /**
     * 실제 Tomcat 이 파트 헤더를 해석한다(이름·파일명). 어떤 모양이든 500 이 아니고, 받아들이면 저장된 이름은 정규화돼 있다(경로 구분자·CR·LF·
     * NUL·서식 문자 없음, 판별 형식의 확장자). 이름 없는 파트·빈 이름은 {@code file} 파트가 아니라 400, 따옴표 안 NUL 은 파트 헤더 해석 실패 400,
     * RTLO 로 감춘 {@code .exe} 는 415, 깨진 퍼센트 인코딩은 400.
     */
    @Test
    @Tag("U-06")
    void partHeaderShapesInTheRealContainerNeverAnswer500AndNeverStoreAnUnsafeName() {
        Map<String, Integer> shapes = new LinkedHashMap<>();
        shapes.put("filename=\"a.png\"", 400);
        shapes.put("name=\"\"; filename=\"a.png\"", 400);
        shapes.put("name=file; filename=a.png", 201);
        shapes.put("NAME=\"file\"; FILENAME=\"a.png\"", 201);
        shapes.put(";;;; name=\"file\"; filename=\"a.png\"", 201);
        shapes.put("name=\"file\"; filename=\"a\rb.png\"", 201);
        shapes.put("name=\"file\"; filename=\"..\\..\\a.png\"", 201);
        shapes.put("name=\"file\"; filename=\"a\u0000b.png\"", 400);
        shapes.put("name=\"file\"; filename*=UTF-8''%E2%80%AEgnp.exe", 415);
        shapes.put("name=\"file\"; filename*=UTF-8''a%ZZ.png", 400);
        SoftAssertions softly = new SoftAssertions();
        shapes.forEach((shape, status) -> {
            RealHttpBrowser.Response response = member.postMultipart(path(task), partHead(shape, "image/png"), Samples.png(),
                    closing());
            softly.assertThat(response.status()).as("[%s] — %s", shape, response.abbreviated()).isEqualTo(status);
            softly.assertThat(response.isProblem() || response.status() == 201).as("[%s] problem 형식", shape).isTrue();
            if (response.status() == 201) {
                String stored = response.json("$.fileName");
                softly.assertThat(stored).as("[%s] 정규화된 이름", shape).endsWith(".png")
                        .doesNotContain("/", "\\", "\r", "\n", "\u0000", "‮");
            }
        });
        softly.assertThat(staging()).isEmpty();
        softly.assertAll();
    }

    // ── 이상한 URL (경로 정규화·인코딩) ────────────────────────────────────────────────────

    /**
     * 경로 매개변수·이중 슬래시·인코딩된 점·인코딩된 슬래시·NUL·대문자 UUID 로 첨부 경로를 비튼다 — 어느 것도 500 이 아니고 읽을 수 없는
     * 사람에게 200 이 되지 않는다(방화벽·Tomcat 이 400 으로 막거나 매핑되지 않아 404). 대문자 UUID 는 같은 첨부로 해석돼 판정도 같다(D-049 —
     * 대소문자 무시). 다운로드의 {@code Range} 여러 개·조건부 요청 헤더는 무시되고 늘 200 전체다(206·304 없음).
     */
    @Test
    void oddUrlsNeverReach500OrBypassTheReadCheck() {
        String id = AttachmentApi.uploadToTask(world.member, task, "url.png", Samples.png());
        List<String> odd = List.of("/api/v1/attachments/" + id.toUpperCase() + "/download",
                "/api/v1/attachments/" + id + ";x=y/download", "/api/v1/attachments/" + id + "/download;jsessionid=abc",
                "/api/v1//attachments/" + id + "/download", "/api/v1/attachments/%2e%2e/download",
                "/api/v1/attachments/" + id + "/%2e%2e/" + id + "/download", "/api/v1/attachments/" + id + "%2Fdownload",
                "/api/v1/attachments/" + id + "%00/download", "/api/v1/attachments/" + id + "/download/",
                "/api/v1/attachments/" + id + "/DOWNLOAD", "/api/v1/attachments/" + id + "/download%20");
        SoftAssertions softly = new SoftAssertions();
        for (String path : odd) {
            RealHttpBrowser.Response stranger = outsider.get(path);
            softly.assertThat(stranger.status()).as("외부인 %s — %s", path, stranger.abbreviated()).isIn(400, 404);
            RealHttpBrowser.Response reader = member.get(path);
            softly.assertThat(reader.status()).as("구성원 %s", path).isLessThan(500);
            if (reader.status() == 200) {
                softly.assertThat(path).as("200 은 대문자 UUID 로 같은 첨부를 가리킬 때뿐").contains(id.toUpperCase());
            }
        }
        RealHttpBrowser.Response ranges = member.get("/api/v1/attachments/" + id + "/download",
                Map.of("Range", "bytes=0-0,1-1,2-2,3-3,4-4,5-5,6-6,7-7"));
        softly.assertThat(ranges.status()).as("Range 무시").isEqualTo(200);
        softly.assertThat(ranges.body()).isEqualTo(Samples.png());
        RealHttpBrowser.Response conditional = member.get("/api/v1/attachments/" + id + "/download",
                Map.of("If-None-Match", "*", "If-Modified-Since", "Sat, 01 Jan 2050 00:00:00 GMT"));
        softly.assertThat(conditional.status()).as("조건부 요청 무시(검증자 없음)").isEqualTo(200);
        softly.assertThat(conditional.first("ETag")).isNull();
        softly.assertThat(conditional.first("Last-Modified")).isNull();
        RealHttpBrowser.Response head = outsider.head("/api/v1/attachments/" + id + "/download");
        softly.assertThat(head.status()).as("실제 HEAD — 외부인").isEqualTo(404);
        softly.assertThat(head.first("Content-Disposition")).isNull();
        softly.assertAll();
    }

    // ── CSRF (D-012a — 실제 컨테이너) ───────────────────────────────────────────────────

    /**
     * 실제 컨테이너에서도 토큰은 헤더로만 — 쿠키 값을 쿼리 {@code ?_csrf=} 로만 보낸 업로드·삭제, 다른 세션의 토큰을 헤더에 실은 업로드는 403
     * {@code CSRF_INVALID}(multipart {@code _csrf} 필드는 구현 작업자의 실제 HTTP 테스트가 고정). 아무것도 바뀌지 않는다.
     */
    @Test
    @Tag("C-06")
    void csrfTokenInTheQueryOrFromAnotherSessionNeverPassesOverRealHttp() {
        String victim = AttachmentApi.uploadToTask(world.member, task, "지킴.png", Samples.png());
        int rowsBefore = rows(task);
        String multipart = "multipart/form-data; boundary=" + RealHttpBrowser.BOUNDARY;
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(member.post(path(task) + "?_csrf=" + member.csrfToken(), multipart, false, filePartHead("a.png"),
                Samples.png(), closing()).code()).isEqualTo("CSRF_INVALID");
        softly.assertThat(member.send("POST", path(task), Map.of("Content-Type", multipart, "X-XSRF-TOKEN",
                viewer.csrfToken()), RealHttpBrowser.concat(filePartHead("a.png"), Samples.png(), closing()), false)
                .code()).isEqualTo("CSRF_INVALID");
        softly.assertThat(member.delete("/api/v1/attachments/" + victim + "?_csrf=" + member.csrfToken(), false).code())
                .isEqualTo("CSRF_INVALID");
        softly.assertThat(rows(task)).isEqualTo(rowsBefore);
        softly.assertThat(AttachmentApi.download(world.member.browser(), victim).status()).as("지울 대상은 그대로")
                .isEqualTo(200);
        softly.assertAll();
    }

    // ── 도구 ──────────────────────────────────────────────────────────────────────

    private static String path(String taskId) {
        return "/api/v1/tasks/" + taskId + "/attachments";
    }

    private int rows(String taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM attachments WHERE task_id = ?").param(taskId).query(Integer.class).single();
    }

    /** 413 이면 "413", 401 이면 "401", 쓰기·읽기 중 연결이 끊기면 "연결 종료". */
    private static String outcome(Supplier<RealHttpBrowser.Response> request) {
        try {
            return Integer.toString(request.get().status());
        } catch (UncheckedIOException e) {
            return "연결 종료";
        }
    }

    /** Tomcat 의 multipart 임시 디렉터리(위치 미지정 → 컨텍스트 임시 디렉터리)의 일반 파일. */
    private Set<String> containerTemp() {
        File directory = (File) servletContext.getAttribute(ServletContext.TEMPDIR);
        try (Stream<Path> paths = Files.walk(directory.toPath())) {
            Set<String> files = new TreeSet<>();
            paths.filter(Files::isRegularFile).forEach(path -> files.add(directory.toPath().relativize(path).toString()));
            return files;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<Path> staging() {
        Path staging = attachmentStorageRoot().resolve(".staging");
        if (!Files.isDirectory(staging)) {
            return List.of();
        }
        try (Stream<Path> paths = Files.list(staging)) {
            return paths.toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 텍스트 파트 {@code count} 개 + 파일 파트 하나. */
    private static byte[] manyParts(int count, byte[] file) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (int i = 0; i < count; i++) {
            body.writeBytes(partHead("name=\"t" + i + "\"", "text/plain"));
            body.writeBytes("v".getBytes(StandardCharsets.US_ASCII));
            body.writeBytes(partEnd());
        }
        body.writeBytes(filePartHead("a.png"));
        body.writeBytes(file);
        body.writeBytes(closing());
        return body.toByteArray();
    }

    private static byte[] filled(int size, byte[] head) {
        byte[] bytes = new byte[size];
        Arrays.fill(bytes, (byte) 0x2A);
        System.arraycopy(head, 0, bytes, 0, Math.min(head.length, size));
        return bytes;
    }
}
