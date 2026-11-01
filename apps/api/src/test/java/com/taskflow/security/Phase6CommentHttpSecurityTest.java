package com.taskflow.security;

import static com.taskflow.security.RealHttpBrowser.closing;
import static com.taskflow.security.RealHttpBrowser.filePartHead;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.web.TestSupportController;
import jakarta.servlet.ServletContext;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
 * P6-T06 2단계 — 실제 HTTP(무작위 포트의 내장 Tomcat)로만 보이는 댓글 면: 댓글 첨부 업로드의 413·깨진 multipart 400 은 핸들러를 고르기
 * 전에 나오고(D-076 — 계약 README §2.2 예외) 형식 415 는 댓글 판정보다 먼저라, <b>있지만 읽을 수 없는 댓글</b>·없는 댓글·작성자가 아닌
 * 댓글·지운 댓글이 같은 답이다(크기·구조·형식으로 존재·작성자·삭제 여부를 캐지 못한다). 그리고 <b>P6-S-04</b> — 댓글 목록 한 페이지의 응답
 * 크기에 상한이 없음(재현, 현재 동작). 컨텍스트는 다른 실제 HTTP 테스트와 같은 구성(RANDOM_PORT + test-support 프로필)이라 공유된다.
 * 로그인은 MockMvc 세션을 옮겨 쓴다({@link RealHttpBrowser}).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase6CommentHttpSecurityTest extends IntegrationTest {

    private static final int MAX = 20 * 1024 * 1024;
    private static final int REPLIES = 500;
    private static final int BODY = 10_000;

    @LocalServerPort
    int port;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ServletContext servletContext;

    private SecurityWorld world;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "p6chttp");
    }

    // ── 댓글 첨부: 413·400·415 와 404·403·409 의 순서 (D-076·D-077) ────────────────────────────────────

    /**
     * {@code POST /comments/{id}/attachments} 를 자기 댓글·남의 댓글·지운 자기 댓글·다른 워크스페이스 댓글·없는 댓글·UUID 가 아닌 경로로
     * 보낸다: 크기 초과 413·깨진 multipart 400 은 여섯 경로 모두 필드 단위로 같고, 형식 415(HTML)는 UUID 가 아닌 경로(404 — 경로 형식이
     * 본문보다 먼저)만 빼고 같다. 본문이 멀쩡할 때만 갈린다 — 자기 201, 남의 403(작성자 판정), 지운 자기 409 {@code COMMENT_DELETED},
     * 다른 워크스페이스 = 없는 댓글 = UUID 아님 404(무작위와 같은 problem). 실패한 요청은 첨부 행·저장 파일·Tomcat 임시 파일·{@code .staging}
     * 을 남기지 않는다.
     */
    @Test
    @Tag("U-09")
    @Tag("M-31")
    void commentAttachmentSizeStructureAndTypeErrorsAnswerTheSameForEveryComment() {
        RealHttpBrowser member = RealHttpBrowser.sameSessionAs(port, world.member.browser());
        String task = TaskApi.createTask(world.member, world.project, "secret-댓글 첨부 순서");
        String own = CommentApi.createComment(world.member, task, "secret-내 댓글");
        String others = CommentApi.createComment(world.manager, task, "secret-남의 댓글");
        String deleted = CommentApi.createComment(world.member, task, "secret-지울 내 댓글");
        CommentApi.delete(world.member, deleted, 0).expectStatus(204);
        String foreign = CommentApi.createComment(world.outsider, world.outsiderTask, "secret-외부 댓글");
        Map<String, String> paths = new LinkedHashMap<>();
        paths.put("자기 댓글", path(own));
        paths.put("남의 댓글", path(others));
        paths.put("지운 자기 댓글", path(deleted));
        paths.put("다른 워크스페이스 댓글", path(foreign));
        paths.put("없는 댓글", path(UUID.randomUUID().toString()));
        paths.put("UUID 가 아닌 경로", "/api/v1/comments/not-a-uuid/attachments");
        byte[] oversized = filled(MAX + 1, Samples.png());
        byte[] html = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8);
        long rowsBefore = attachmentRows();
        Set<String> tempBefore = containerTemp();

        Map<String, List<RealHttpBrowser.Response>> bodyErrors = new LinkedHashMap<>();
        paths.forEach((label, path) -> bodyErrors.put(label, List.of(
                member.postMultipart(path, filePartHead("secret-a.png"), oversized, closing()),
                member.postMultipart(path, filePartHead("secret-a.png"), Samples.png()),
                member.postMultipart(path, filePartHead("secret-a.html"), html, closing()))));
        SoftAssertions softly = new SoftAssertions();
        List<RealHttpBrowser.Response> reference = bodyErrors.get("자기 댓글");
        softly.assertThat(reference).extracting(RealHttpBrowser.Response::code)
                .containsExactly("PAYLOAD_TOO_LARGE", "MALFORMED_REQUEST", "FILE_TYPE_NOT_ALLOWED");
        bodyErrors.forEach((label, responses) -> {
            for (int i = 0; i < 2; i++) {
                softly.assertThat(responses.get(i).problemWithoutTraceAndInstance()).as("%s — 413/400 #%d", label, i)
                        .isEqualTo(reference.get(i).problemWithoutTraceAndInstance());
            }
            if (!label.equals("UUID 가 아닌 경로")) {
                softly.assertThat(responses.get(2).problemWithoutTraceAndInstance()).as("%s — 415 가 댓글 판정보다 먼저",
                        label).isEqualTo(reference.get(2).problemWithoutTraceAndInstance());
            } else {
                softly.assertThat(responses.get(2).code()).as("경로 형식 404 가 본문 판정보다 먼저").isEqualTo(
                        "RESOURCE_NOT_FOUND");
            }
            responses.forEach(response -> softly.assertThat(response.text()).as("%s — 이름·본문 없음", label)
                    .doesNotContain("secret-"));
        });
        softly.assertThat(attachmentRows()).as("본문 오류는 첨부 행을 남기지 않는다").isEqualTo(rowsBefore);

        Map<String, RealHttpBrowser.Response> wellFormed = new LinkedHashMap<>();
        paths.forEach((label, path) -> wellFormed.put(label, member.postMultipart(path, filePartHead("secret-b.png"),
                Samples.png(), closing())));
        softly.assertThat(wellFormed.get("자기 댓글").status()).isEqualTo(201);
        softly.assertThat(wellFormed.get("남의 댓글").code()).isEqualTo("ACCESS_DENIED");
        softly.assertThat(wellFormed.get("지운 자기 댓글").code()).isEqualTo("COMMENT_DELETED");
        Map<String, Object> missing = wellFormed.get("없는 댓글").problemWithoutTraceAndInstance();
        softly.assertThat(missing).containsEntry("code", "RESOURCE_NOT_FOUND");
        softly.assertThat(wellFormed.get("다른 워크스페이스 댓글").problemWithoutTraceAndInstance())
                .as("읽을 수 없는 댓글 = 없는 댓글").isEqualTo(missing);
        // UUID 가 아닌 경로는 공통 처리기의 404(D-045 — 같은 상태·코드, detail 은 일반 문장): 요청 자신의 형식만 드러난다
        softly.assertThat(wellFormed.get("UUID 가 아닌 경로").code()).isEqualTo("RESOURCE_NOT_FOUND");
        softly.assertThat(attachmentRows()).as("201 하나만").isEqualTo(rowsBefore + 1);
        softly.assertThat(containerTemp()).as("Tomcat 임시 파일이 남지 않는다").isEqualTo(tempBefore);
        softly.assertThat(staging()).as("저장소 임시 영역이 비어 있다").isEmpty();
        softly.assertAll();
    }

    // ── P6-S-04: 댓글 목록 한 페이지의 크기 ─────────────────────────────────────────────────────────

    /**
     * <b>P6-S-04 (MEDIUM) 재현 — 현재 동작(결함)을 고정한 녹색. 고치면(응답 상한·대댓글 별도 페이지 등) 이 단언을 뒤집는다.</b> 계약은
     * 최상위 댓글을 {@code size} ≤ 100 의 페이지로, 각 최상위 댓글에 대댓글 <b>전부</b>(≤ 500, 본문 ≤ 10,000 코드 포인트)를 붙인다 — 한
     * 응답의 상한이 100 × 501 × 10,000 코드 포인트다. 여기서는 최상위 댓글 하나(앱이 그대로 만들 수 있는 모양 — 10,000자 답글은 API 로도
     * 받아지고 501번째 답글은 API 가 422 로 막는다)로 {@code size=1} 한 번의 GET 이 약 15 MB 를 돌려줌을 고정한다. 실측(스크래치 —
     * 기계에 달려 고정하지 않음): 최상위 K 개 × 501 × 한글 10,000자 → K=1 14.5 MB·할당 86 MB, K=12 174 MB·할당 1,008 MB·힙 정점 +388 MB
     * (512 MB 테스트 JVM) — 선형이라 화면 기본 {@code size=20} 이면 약 290 MB, {@code size=100} 이면 약 1.45 GB.
     */
    @Test
    @Tag("P6-S-04")
    void p6s04OneListPageCarriesEveryReplyInFullSoItsSizeHasNoBound() {
        String task = TaskApi.createTask(world.member, world.project, "응답 크기");
        String top = CommentApi.createComment(world.member, task, "최상위");
        String fullBody = "가".repeat(BODY);
        CommentApi.reply(world.viewer, task, top, fullBody); // 10,000자 답글은 API 가 받는다
        jdbc.sql("""
                INSERT INTO task_comments (id, task_id, parent_comment_id, author_id, body, version, created_at, updated_at)
                SELECT UUID(), :task, :parent, :author, REPEAT('가', 10000), 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)
                  FROM seq_1_to_499
                """).param("task", UUID.fromString(task)).param("parent", UUID.fromString(top))
                .param("author", world.viewer.id()).update();
        CommentApi.createReply(world.viewer, task, top, "501번째").expectProblem(422, "LIMIT_EXCEEDED");

        RealHttpBrowser viewer = RealHttpBrowser.sameSessionAs(port, world.viewer.browser());
        RealHttpBrowser.Response page = viewer.get(CommentApi.commentsPath(task) + "?size=1");

        assertThat(page.status()).isEqualTo(200);
        assertThat(page.body().length).as("P6-S-04 — 요청 한 번(size=1)에 약 15 MB: 답글 500 × 10,000자를 모두 싣는다")
                .isGreaterThan(REPLIES * BODY * 3);
        String text = page.text();
        Matcher replies = Pattern.compile("\"parentCommentId\":\"" + top + "\"").matcher(text);
        int count = 0;
        while (replies.find()) {
            count++;
        }
        assertThat(count).as("답글 전부(잘리지 않음)").isEqualTo(REPLIES);
        assertThat(text.split(fullBody, -1).length - 1).as("본문 전부(잘리지 않음)").isEqualTo(REPLIES);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private static String path(String commentId) {
        return "/api/v1/comments/" + commentId + "/attachments";
    }

    private long attachmentRows() {
        return jdbc.sql("SELECT COUNT(*) FROM attachments").query(Long.class).single();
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

    private static byte[] filled(int size, byte[] head) {
        byte[] bytes = new byte[size];
        Arrays.fill(bytes, (byte) 0x2A);
        System.arraycopy(head, 0, bytes, 0, Math.min(head.length, size));
        return bytes;
    }
}
