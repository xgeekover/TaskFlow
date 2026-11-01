package com.taskflow.collaboration;

import static com.taskflow.support.api.AttachmentApi.commentAttachmentsPath;
import static com.taskflow.support.api.AttachmentApi.filePart;
import static com.taskflow.support.api.AttachmentApi.uploadToComment;
import static com.taskflow.support.api.CommentApi.createComment;
import static com.taskflow.support.api.CommentApi.reply;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.attachment.application.AttachmentService;
import com.taskflow.attachment.application.UploadedFile;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * 댓글 첨부 (TS-11 의 첨부 부분, M-30·M-31, L-10, 계약 {@code uploadCommentAttachment}, D-044·D-048 A-23·D-073·D-076) — 실제 API 로, 응답은
 * {@code Client} 가 계약으로 검증한다.
 *
 * <ul>
 *   <li>작성자만 올린다 — VIEWER 작성자 201, 남의 댓글은 MANAGER·워크스페이스 OWNER·ADMIN 도 403, 비구성원 404(임의 UUID 와 같은 본문).</li>
 *   <li>판정 순서(D-076): 본문(400·415) → 404·403 → 409({@code PROJECT_ARCHIVED} → {@code TASK_ARCHIVED} → {@code COMMENT_DELETED}) → 422
 *       (댓글 10 → Task 100, Task 100 은 댓글 첨부 포함). 거부된 업로드는 행도 파일도 남기지 않는다.</li>
 *   <li>응답의 {@code attachments}: 목록·수정 응답에 그 댓글의 삭제되지 않은 첨부(업로드 순), 첨부는 그 댓글의 Task 에 묶인다(앱 + 복합 FK).</li>
 * </ul>
 * 삭제 연쇄는 {@code CommentAttachmentCascadeIntegrationTest}, 경쟁·교착은 {@code CommentAttachmentRaceIntegrationTest}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CommentAttachmentIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    AttachmentService attachments;

    private TestApi api;
    private ProjectWorld world;

    @BeforeAll
    void createWorld() {
        api = new TestApi(mockMvc);
        world = ProjectWorld.create(api, "cattach");
    }

    // ── 권한 ─────────────────────────────────────────────────────────────────────

    /**
     * M-30: 자기 댓글에는 VIEWER·MEMBER·MANAGER·워크스페이스 ADMIN·OWNER 모두 201(계약 {@code Attachment} — {@code commentId}·
     * {@code uploadedBy} 채워짐). M-31: 남의 댓글은 VIEWER·MEMBER·MANAGER·ADMIN·OWNER 403, 다른 워크스페이스·비구성원 404(임의 UUID 와 같은
     * problem), 익명 401. 거부된 업로드는 첨부 행도 저장 파일도 남기지 않는다.
     */
    @Test
    @Tag("M-30")
    @Tag("M-31")
    void onlyTheCommentsAuthorAttachesFilesViewerAuthorsIncluded() {
        String task = task("M-30·M-31");
        SoftAssertions softly = new SoftAssertions();
        for (RegisteredUser author : List.of(world.viewer1(), world.pmember1(), world.manager1(), world.admin1(),
                world.owner1())) {
            String own = createComment(author, task, "내 댓글 " + author.displayName());
            ApiResponse created = uploadToComment(author.browser(), own, "보고서 " + author.displayName() + ".txt",
                    Samples.text("내용"));
            softly.assertThat(created.status()).as("자기 댓글 × %s — %s", author.displayName(), created.body())
                    .isEqualTo(201);
            if (created.status() == 201) {
                softly.assertThat(created.jsonMap()).containsEntry("taskId", task).containsEntry("commentId", own)
                        .containsEntry("contentType", "text/plain").containsEntry("sizeBytes", 6)
                        .containsEntry("previewable", false)
                        .containsEntry("fileName", "보고서 " + author.displayName() + ".txt");
                softly.assertThat(created.jsonMap().get("uploadedBy")).isEqualTo(user(author));
            }
        }
        softly.assertAll();

        String target = createComment(world.pmember1(), task, "남의 댓글");
        String viewersComment = createComment(world.viewer1(), task, "VIEWER 의 댓글 — MEMBER 가 남으로 시도");
        Set<String> filesBefore = storedFiles();
        ApiResponse random = uploadToComment(world.outsider().browser(), UUID.randomUUID().toString(), "x.txt",
                Samples.text("x")).expectProblem(404, "RESOURCE_NOT_FOUND");
        for (RegisteredUser stranger : List.of(world.viewer1(), world.manager1(), world.admin1(), world.owner1())) {
            uploadToComment(stranger.browser(), target, "남의 것.txt", Samples.text("x"))
                    .expectProblem(403, "ACCESS_DENIED");
        }
        uploadToComment(world.pmember1().browser(), viewersComment, "남의 것.txt", Samples.text("x"))
                .expectProblem(403, "ACCESS_DENIED");
        for (RegisteredUser outsider : List.of(world.outsider(), world.wsmember2())) {
            ApiResponse hidden = uploadToComment(outsider.browser(), target, "엿보기.txt", Samples.text("x"))
                    .expectProblem(404, "RESOURCE_NOT_FOUND");
            assertThat(hidden.problemWithoutTraceAndInstance()).as("임의 UUID 와 같은 404")
                    .isEqualTo(random.problemWithoutTraceAndInstance());
        }
        uploadToComment(api.anonymous(), target, "익명.txt", Samples.text("x")).expectProblem(401,
                "AUTHENTICATION_REQUIRED");
        assertThat(commentAttachmentCount(target)).isZero();
        assertThat(commentAttachmentCount(viewersComment)).isZero();
        assertThat(storedFiles()).as("거부된 업로드는 파일을 남기지 않는다(임시 파일 포함)").isEqualTo(filesBefore);
    }

    // ── 응답의 attachments ───────────────────────────────────────────────────────────

    /**
     * 목록의 {@code attachments}: 최상위·답글 각자의 삭제되지 않은 첨부(업로드 순 — {@code createdAt} → {@code id}), 첨부 없는 댓글은 빈
     * 배열, Task 첨부는 댓글에 나오지 않는다. 수정 응답에도 그 댓글의 첨부가 실린다. {@code listTaskAttachments} 는 Task·댓글 첨부를 함께
     * 돌려준다({@code commentId} 로 구분). 댓글 첨부는 VIEWER 도 미리보기·다운로드된다.
     */
    @Test
    @Tag("TS-11")
    void attachmentsAppearUnderTheirCommentInListsAndEditResponses() {
        String task = task("응답의 첨부");
        String top = createComment(world.pmember1(), task, "첨부 있는 댓글");
        String first = uploadToComment(world.pmember1(), top, "그림.png", Samples.png());
        String second = uploadToComment(world.pmember1(), top, "메모.txt", Samples.text("메모"));
        String answer = reply(world.viewer1(), task, top, "첨부 있는 답글");
        String onReply = uploadToComment(world.viewer1(), answer, "답글 첨부.pdf", Samples.pdf());
        String plain = createComment(world.manager1(), task, "첨부 없는 댓글");
        String onTask = AttachmentApi.uploadToTask(world.pmember1(), task, "Task 첨부.txt", Samples.text("t"));

        List<Map<String, Object>> threads = CommentApi.threads(world.viewer1(), task);
        assertThat(threads).extracting(thread -> thread.get("id")).containsExactly(top, plain);
        assertThat(ids(threads.get(0).get("attachments"))).containsExactly(first, second);
        assertThat(ids(threads.get(1).get("attachments"))).isEmpty();
        Map<String, Object> answerView = CommentApi.find(world.viewer1(), task, answer);
        assertThat(ids(answerView.get("attachments"))).containsExactly(onReply);
        @SuppressWarnings("unchecked")
        Map<String, Object> png = ((List<Map<String, Object>>) threads.get(0).get("attachments")).getFirst();
        assertThat(png).containsEntry("commentId", top).containsEntry("taskId", task)
                .containsEntry("contentType", "image/png").containsEntry("previewable", true)
                .containsEntry("fileName", "그림.png").containsEntry("uploadedBy", user(world.pmember1()));

        ApiResponse edited = CommentApi.update(world.pmember1(), top, 0, "고친 본문").expectStatus(200);
        assertThat(ids(edited.jsonMap().get("attachments"))).as("수정 응답에도 첨부").containsExactly(first, second);

        assertThat(AttachmentApi.list(world.viewer1(), task)).extracting(item -> item.get("id"))
                .containsExactlyInAnyOrder(first, second, onReply, onTask);
        AttachmentApi.preview(world.viewer1().browser(), first).expectOk();
        AttachmentApi.download(world.viewer1().browser(), second).expectOk();
    }

    // ── 상태 ─────────────────────────────────────────────────────────────────────

    /**
     * 삭제된 댓글의 작성자 → 409 {@code COMMENT_DELETED}, 남은 403(작성자 판정이 상태 판정보다 먼저). 보관된 Task 의 댓글 → 409
     * {@code TASK_ARCHIVED}, 보관된 프로젝트 → 409 {@code PROJECT_ARCHIVED}(바깥부터). 거부 뒤 행·파일 없음.
     */
    @Test
    @Tag("TS-11")
    @Tag("TS-12")
    void deletedCommentsAndArchivedTasksRejectUploads() {
        String task = task("상태");
        String deleted = createComment(world.pmember1(), task, "지운 댓글");
        CommentApi.delete(world.pmember1(), deleted, 0).expectStatus(204);
        String archivedTask = task("보관될 Task");
        String onArchived = createComment(world.pmember1(), archivedTask, "보관 Task 의 댓글");
        TaskApi.archive(world.manager1(), archivedTask).expectStatus(200);
        String closed = ProjectWorld.createProject(world.manager1(), world.w1(), "cattach 보관 프로젝트");
        ProjectWorld.addProjectMember(world.manager1(), closed, world.pmember1(), "MEMBER");
        String closedTask = TaskApi.createTask(world.manager1(), closed, "보관 프로젝트 Task");
        String onClosed = createComment(world.pmember1(), closedTask, "보관 프로젝트의 댓글");
        world.manager1().browser().post("/api/v1/projects/" + closed + "/archive",
                Map.of("version", ProjectWorld.projectVersion(world.manager1(), closed))).expectStatus(200);
        Set<String> filesBefore = storedFiles();

        uploadToComment(world.pmember1().browser(), deleted, "a.txt", Samples.text("a"))
                .expectProblem(409, "COMMENT_DELETED");
        uploadToComment(world.manager1().browser(), deleted, "a.txt", Samples.text("a"))
                .expectProblem(403, "ACCESS_DENIED");
        uploadToComment(world.pmember1().browser(), onArchived, "a.txt", Samples.text("a"))
                .expectProblem(409, "TASK_ARCHIVED");
        uploadToComment(world.viewer1().browser(), onArchived, "a.txt", Samples.text("a"))
                .expectProblem(403, "ACCESS_DENIED");
        uploadToComment(world.pmember1().browser(), onClosed, "a.txt", Samples.text("a"))
                .expectProblem(409, "PROJECT_ARCHIVED");

        for (String comment : List.of(deleted, onArchived, onClosed)) {
            assertThat(commentAttachmentCount(comment)).isZero();
        }
        assertThat(storedFiles()).as("409 로 거부된 업로드의 옮긴 파일도 지워진다").isEqualTo(filesBefore);
    }

    /**
     * 본문 판정이 리소스 판정보다 먼저(README §2.2·D-076): {@code file} 파트 없음·둘·다른 이름 → 400, 빈 파일 400, 막힌 형식 415, multipart
     * 가 아님 415 — 없는 댓글이어도 같은 응답. 올바른 파일이면 없는 댓글은 404({@code /comments/{id}} 의 다른 오퍼레이션과 같은 본문).
     */
    @Test
    @Tag("U-01")
    void theFormIsCheckedBeforeTheComment() {
        String task = task("본문 판정");
        String comment = createComment(world.pmember1(), task, "본문 판정 대상");
        Client browser = world.pmember1().browser();
        for (String target : List.of(comment, UUID.randomUUID().toString())) {
            String path = commentAttachmentsPath(target);
            assertThat(fieldErrors(AttachmentApi.send(browser, path).expectProblem(400, "VALIDATION_FAILED")))
                    .as("파트 없음").containsExactly("file:REQUIRED");
            assertThat(fieldErrors(AttachmentApi.send(browser, path,
                    filePart("file", "a.txt", "text/plain", Samples.text("a")),
                    filePart("file", "b.txt", "text/plain", Samples.text("b"))).expectProblem(400, "VALIDATION_FAILED")))
                    .as("파트 둘").containsExactly("file:INVALID_FORMAT");
            assertThat(fieldErrors(AttachmentApi.send(browser, path,
                    filePart("upload", "a.txt", "text/plain", Samples.text("a"))).expectProblem(400, "VALIDATION_FAILED")))
                    .as("다른 이름").containsExactly("file:REQUIRED", "upload:UNKNOWN_FIELD");
            assertThat(fieldErrors(AttachmentApi.upload(browser, path, "빈.txt", new byte[0])
                    .expectProblem(400, "VALIDATION_FAILED"))).as("빈 파일").containsExactly("file:REQUIRED");
            AttachmentApi.upload(browser, path, "run.exe", Samples.text("MZ")).expectProblem(415,
                    "FILE_TYPE_NOT_ALLOWED");
            browser.perform(HttpMethod.POST, MockMvcRequestBuilders.post(path)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"file\":\"x\"}"))
                    .expectProblem(415, "UNSUPPORTED_MEDIA_TYPE");
        }
        ApiResponse missing = uploadToComment(browser, UUID.randomUUID().toString(), "ok.txt", Samples.text("ok"))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(missing.problemWithoutTraceAndInstance()).as("/comments/{id} 경로의 404 본문 하나")
                .isEqualTo(CommentApi.update(world.pmember1(), UUID.randomUUID().toString(), 0, "x")
                        .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance());
        AttachmentApi.upload(browser, commentAttachmentsPath("not-a-uuid"), "ok.txt", Samples.text("ok"))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(commentAttachmentCount(comment)).isZero();
    }

    // ── 상한 ─────────────────────────────────────────────────────────────────────

    /** 댓글 하나의 삭제되지 않은 첨부 10 — 11번째 422, 하나 지우면 다시 된다(삭제된 첨부는 세지 않는다 — D-048 A-23). */
    @Test
    @Tag("L-10")
    void aCommentHoldsTenAttachments() {
        String task = task("댓글 10");
        String comment = createComment(world.viewer1(), task, "첨부 10개");
        String first = null;
        for (int i = 0; i < 10; i++) {
            String id = uploadToComment(world.viewer1(), comment, "c-" + i + ".txt", Samples.text("c" + i));
            first = first == null ? id : first;
        }
        Set<String> filesBefore = storedFiles();

        ApiResponse over = uploadToComment(world.viewer1().browser(), comment, "c-10.txt", Samples.text("over"))
                .expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(over.<String>json("$.detail")).contains("comment");
        assertThat(storedFiles()).isEqualTo(filesBefore);
        assertThat(commentAttachmentCount(comment)).isEqualTo(10);

        AttachmentApi.delete(world.viewer1().browser(), first).expectStatus(204);
        uploadToComment(world.viewer1(), comment, "again.txt", Samples.text("again"));
        assertThat(commentAttachmentCount(comment)).isEqualTo(10);
        assertThat(ids(CommentApi.find(world.viewer1(), task, comment).get("attachments"))).hasSize(10)
                .doesNotContain(first);
    }

    /** Task 첨부 100 은 댓글 첨부를 포함한다(README §17.4-15): Task 첨부 90 + 댓글 첨부 10 = 100 이면 다른 댓글의 첨부도 422. */
    @Test
    @Tag("L-10")
    void theTaskLimitOfOneHundredCountsCommentAttachments() {
        String task = task("Task 100");
        UUID member = world.pmember1().id();
        for (int i = 0; i < 90; i++) {
            attachments.uploadToTask(member, UUID.fromString(task), file("task-" + i + ".txt"));
        }
        String full = createComment(world.pmember1(), task, "첨부 10개 채울 댓글");
        for (int i = 0; i < 10; i++) {
            uploadToComment(world.pmember1(), full, "c-" + i + ".txt", Samples.text("c"));
        }
        String other = createComment(world.viewer1(), task, "다른 댓글");
        Set<String> filesBefore = storedFiles();

        ApiResponse over = uploadToComment(world.viewer1().browser(), other, "101.txt", Samples.text("101"))
                .expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(over.<String>json("$.detail")).contains("task");
        assertThat(activeAttachments(task)).isEqualTo(100);
        assertThat(storedFiles()).isEqualTo(filesBefore);
    }

    // ── 무결성 ────────────────────────────────────────────────────────────────────

    /** 댓글 첨부의 Task 는 그 댓글의 Task 다(앱) — 다른 Task 를 가리키는 댓글 첨부 행은 DB 복합 FK 가 거부한다(D-025, 최후 방어선). */
    @Test
    @Tag("TS-11")
    void aCommentAttachmentStaysOnItsCommentsTask() {
        String t1 = task("T1");
        String t2 = task("T2");
        String comment = createComment(world.pmember1(), t1, "T1 의 댓글");
        String attachment = uploadToComment(world.pmember1(), comment, "a.txt", Samples.text("a"));

        assertThat(jdbc.sql("SELECT CAST(task_id AS CHAR) FROM attachments WHERE id = :id")
                .param("id", UUID.fromString(attachment)).query(String.class).single()).isEqualTo(t1);
        Instant now = Instant.now();
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO attachments (id, task_id, comment_id, uploaded_by, file_name, storage_key, content_type,
                                         size_bytes, sha256, created_at)
                VALUES (:id, :task, :comment, :user, 'x.txt', :key, 'text/plain', 1, :sha, :now)
                """).param("id", UUID.randomUUID()).param("task", UUID.fromString(t2))
                .param("comment", UUID.fromString(comment)).param("user", world.pmember1().id())
                .param("key", "zz/zz/" + UUID.randomUUID()).param("sha", new byte[32])
                .param("now", JdbcValues.utc(now)).update())
                .as("복합 FK (task_id, comment_id) → task_comments(task_id, id)")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_attachments__task_comments");
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    private String task(String title) {
        return TaskApi.createTask(world.manager1(), world.p1(), title);
    }

    private static UploadedFile file(String name) {
        byte[] content = Samples.text(name);
        return new UploadedFile(name, content.length, new ByteArrayResource(content));
    }

    private static Map<String, Object> user(RegisteredUser user) {
        return Map.of("id", user.id().toString(), "displayName", user.displayName());
    }

    @SuppressWarnings("unchecked")
    private static List<String> ids(Object attachmentList) {
        return ((List<Map<String, Object>>) attachmentList).stream().map(item -> (String) item.get("id")).toList();
    }

    private static List<String> fieldErrors(ApiResponse response) {
        return CommentThreadIntegrationTest.fieldErrors(response);
    }

    private long commentAttachmentCount(String commentId) {
        return jdbc.sql("SELECT COUNT(*) FROM attachments WHERE comment_id = :c AND deleted_at IS NULL")
                .param("c", UUID.fromString(commentId)).query(Long.class).single();
    }

    private long activeAttachments(String taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM attachments WHERE task_id = :t AND deleted_at IS NULL")
                .param("t", UUID.fromString(taskId)).query(Long.class).single();
    }

    /** 첨부 저장소의 모든 파일(임시 영역 포함) — 거부된 업로드가 아무것도 남기지 않았는지 비교한다(통합 테스트는 차례로 돈다). */
    static Set<String> storedFiles() {
        Path root = IntegrationTest.attachmentStorageRoot();
        try (Stream<Path> paths = Files.walk(root)) {
            Set<String> files = new TreeSet<>();
            paths.filter(Files::isRegularFile).forEach(path -> files.add(root.relativize(path).toString()));
            return files;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
