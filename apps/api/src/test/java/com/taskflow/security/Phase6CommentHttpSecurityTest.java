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
import java.util.ArrayList;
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
 * 크기 상한(D-080 — P6-FIX-B2 가 재현을 회귀 테스트로 뒤집었다). 컨텍스트는 다른 실제 HTTP 테스트와 같은 구성(RANDOM_PORT + test-support
 * 프로필)이라 공유된다.
 * 로그인은 MockMvc 세션을 옮겨 쓴다({@link RealHttpBrowser}).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase6CommentHttpSecurityTest extends IntegrationTest {

    private static final int MAX = 20 * 1024 * 1024;
    private static final int REPLIES = 500;
    private static final int BODY = 10_000;
    /** 목록이 스레드마다 싣는 대댓글 수 — {@code taskflow.collaboration.reply-preview-size} 기본값(D-080). */
    private static final int PREVIEW = 5;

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
     * <b>P6-S-04 (MEDIUM) 회귀 — 응답 상한(D-080, P6-FIX-B2 가 재현을 뒤집었다 — 옛 이름
     * {@code p6s04OneListPageCarriesEveryReplyInFullSoItsSizeHasNoBound}).</b> 재현과 같은 데이터 — 최상위 댓글 하나 × 대댓글 500 × 한글
     * 10,000자(앱이 그대로 만들 수 있는 모양: 10,000자 답글은 API 가 받고 501번째는 422) — 에서 고치기 전에는 {@code size=1} 한 번의 GET 이
     * 답글 500 개를 본문째 모두 실어 약 15 MB 였다(최상위 K 개면 K × 15 MB — 화면 기본 {@code size=20} 이면 약 290 MB). 이제 목록은 스레드마다
     * 대댓글 앞쪽 {@value #PREVIEW} 건(작성순)과 전체 수 {@code replyCount} 500 만 실어 미리보기 분량(약 0.2 MB)을 넘지 않고, 나머지는
     * {@code listCommentReplies}(최대 100 건씩 — 한 페이지 ≤ 100 × 10,000자)로 작성순·중복 없이 빠짐없이 받는다. 목록 한 페이지의 최악은
     * 최상위 100 × (1 + {@value #PREVIEW}) × 10,000자(약 18 MB)로 묶인다 — 대댓글 수와 무관하다.
     */
    @Test
    @Tag("P6-S-04")
    void p6s04OneListPageCarriesOnlyAReplyPreviewAndTheRestPagesThroughListCommentReplies() {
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
        List<String> writingOrder = jdbc.sql("""
                SELECT CAST(id AS CHAR) FROM task_comments WHERE parent_comment_id = :p ORDER BY created_at, id
                """).param("p", UUID.fromString(top)).query(String.class).list();

        RealHttpBrowser viewer = RealHttpBrowser.sameSessionAs(port, world.viewer.browser());
        RealHttpBrowser.Response page = viewer.get(CommentApi.commentsPath(task) + "?size=1");

        assertThat(page.status()).isEqualTo(200);
        assertThat(page.body().length).as("P6-S-04 — 목록 한 번은 미리보기 분량(최상위 + 대댓글 %d × 10,000자)까지만", PREVIEW)
                .isLessThan((1 + PREVIEW) * BODY * 3 + 64 * 1024);
        String text = page.text();
        Matcher replies = Pattern.compile("\"parentCommentId\":\"" + top + "\"").matcher(text);
        int count = 0;
        while (replies.find()) {
            count++;
        }
        assertThat(count).as("실린 답글은 미리보기만").isEqualTo(PREVIEW);
        assertThat(text.split(fullBody, -1).length - 1).as("본문도 미리보기 행만").isEqualTo(PREVIEW);
        assertThat(page.<Integer>json("$.items[0].replyCount")).as("전체 수는 그대로 알린다").isEqualTo(REPLIES);
        assertThat(page.<List<String>>json("$.items[0].replies[*].id")).as("미리보기 = 작성순 앞쪽")
                .containsExactlyElementsOf(writingOrder.subList(0, PREVIEW));

        List<String> paged = new ArrayList<>();
        int largestPage = 0;
        for (int index = 0; index * 100 < REPLIES; index++) {
            RealHttpBrowser.Response replyPage = viewer.get(CommentApi.repliesPath(top) + "?size=100&page=" + index);
            assertThat(replyPage.status()).as("대댓글 페이지 %d", index).isEqualTo(200);
            assertThat(replyPage.<Integer>json("$.totalElements")).isEqualTo(REPLIES);
            largestPage = Math.max(largestPage, replyPage.body().length);
            paged.addAll(replyPage.json("$.items[*].id"));
        }
        assertThat(paged).as("나머지는 대댓글 목록으로 빠짐없이 — 작성순, 중복 없음").doesNotHaveDuplicates()
                .containsExactlyElementsOf(writingOrder);
        assertThat(largestPage).as("대댓글 한 페이지도 상한(100 × 10,000자)").isLessThan(100 * BODY * 3 + 256 * 1024);
        assertThat(viewer.get(CommentApi.repliesPath(top) + "?size=100&page=5").<List<Object>>json("$.items"))
                .as("마지막 페이지 뒤").isEmpty();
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
