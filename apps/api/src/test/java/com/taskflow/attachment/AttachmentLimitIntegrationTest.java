package com.taskflow.attachment;

import static com.taskflow.support.api.AttachmentApi.commentAttachmentsPath;
import static com.taskflow.support.api.AttachmentApi.taskAttachmentsPath;
import static com.taskflow.support.api.AttachmentApi.upload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.attachment.application.AttachmentService;
import com.taskflow.attachment.application.UploadedFile;
import com.taskflow.attachment.domain.AttachmentPolicies;
import com.taskflow.attachment.domain.StorageKeys;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 첨부 개수 상한 (테스트 전략 §6.10 L-10·U-19, D-048 A-23·D-049, README §4.1): Task 첨부 100 은 <b>그 Task 의 댓글 첨부를 포함해</b>, 댓글
 * 첨부 10, 둘 다 삭제되지 않은 것만 센다. 거부 뒤 행·파일 증가 없음, 하나를 지우면 다시 된다. 동시 업로드 경쟁에서도 넘지 않는다 — Task 행
 * {@code FOR UPDATE} 로 직렬화(ADR-011 §3.4) — 결정적으로: 다른 연결이 Task 행을 <b>공유</b> 잠금한 채 두 업로드가 그 행의 배타 잠금을
 * 기다리는 것을 {@link LockWaits} 로 확인한 뒤 놓는다(공유 blocker 인 이유: 메타데이터 INSERT 의 FK 검사도 Task 행 공유 잠금을 잡으므로
 * 배타 blocker 면 업로드의 배타 잠금을 빼도 기다려 초록이 된다 — D-062 실측 교훈과 같은 이유). 준비(Given)는 application API 로(DI-4).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AttachmentLimitIntegrationTest extends IntegrationTest {

    private static final int RESPONSE_TIMEOUT_SECONDS = 60;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    AttachmentService attachments;

    @Autowired
    ProjectAccessService projectAccess;

    @Autowired
    IdGenerator ids;

    @Autowired
    Clock clock;

    private ProjectWorld world;
    private ExecutorService pool;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "att-limit");
    }

    @BeforeEach
    void startPool() {
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    @Test
    void taskLimitOfOneHundredCountsCommentAttachmentsToo() {
        String task = task("Task 100");
        UUID taskId = UUID.fromString(task);
        UUID member = world.pmember1().id();
        UUID comment = SqlCommentTarget.insertComment(jdbc, ids, clock, taskId, member);
        for (int i = 0; i < 90; i++) {
            attachments.uploadToTask(member, taskId, file("task-" + i + ".txt"));
        }
        for (int i = 0; i < 9; i++) {
            attachments.storeForComment(member, file("comment-" + i + ".txt"), target(member, comment));
        }
        assertThat(active(task)).isEqualTo(99);

        String hundredth = upload(world.pmember1().browser(), taskAttachmentsPath(task), "100.txt",
                Samples.text("100")).expectStatus(201).json("$.id");
        Set<String> before = StorageFiles.all();

        ApiResponse overTask = upload(world.pmember1().browser(), taskAttachmentsPath(task), "101.txt",
                Samples.text("101")).expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(overTask.<List<Object>>json("$.fieldErrors")).isEmpty();
        assertThatThrownBy(() -> attachments.storeForComment(member, file("101.txt"), target(member, comment)))
                .as("댓글 첨부도 Task 100 에 걸린다").isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.LIMIT_EXCEEDED));
        assertThat(active(task)).isEqualTo(100);
        assertThat(StorageFiles.all()).as("거부된 업로드의 파일은 지워진다").isEqualTo(before);

        assertThat(AttachmentApi.list(world.viewer1(), task)).as("목록은 최대 100건(댓글 첨부 포함)").hasSize(100);
        world.pmember1().browser().delete(AttachmentApi.attachmentPath(hundredth)).expectStatus(204);
        upload(world.pmember1().browser(), taskAttachmentsPath(task), "again.txt", Samples.text("x")).expectStatus(201);
        assertThat(active(task)).as("삭제된 첨부는 세지 않는다").isEqualTo(100);
    }

    @Test
    void commentLimitOfTenIsCheckedSeparately() {
        String task = task("댓글 10");
        UUID member = world.pmember1().id();
        UUID comment = SqlCommentTarget.insertComment(jdbc, ids, clock, UUID.fromString(task), member);
        String first = null;
        for (int i = 0; i < 10; i++) {
            String id = attachments.storeForComment(member, file("c-" + i + ".txt"), target(member, comment)).id()
                    .toString();
            first = first == null ? id : first;
        }

        assertThatThrownBy(() -> attachments.storeForComment(member, file("c-10.txt"), target(member, comment)))
                .isInstanceOfSatisfying(DomainException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(ErrorCode.LIMIT_EXCEEDED);
                    assertThat(e.detail()).contains("comment");
                });
        // Task 첨부는 아직 된다(11 ≤ 100) — 댓글 상한만 찼다
        upload(world.pmember1().browser(), taskAttachmentsPath(task), "task.txt", Samples.text("x")).expectStatus(201);
        assertThat(active(task)).isEqualTo(11);

        world.pmember1().browser().delete(AttachmentApi.attachmentPath(first)).expectStatus(204);
        attachments.storeForComment(member, file("c-again.txt"), target(member, comment));
        assertThat(commentAttachments(comment)).isEqualTo(10);
    }

    @Test
    void twoConcurrentUploadsAtNinetyNineLetExactlyOneIn() throws Exception {
        String task = task("경쟁");
        UUID member = world.pmember1().id();
        for (int i = 0; i < 99; i++) {
            attachments.uploadToTask(member, UUID.fromString(task), file("given-" + i + ".txt"));
        }
        Set<String> before = StorageFiles.all();

        List<ApiResponse> responses;
        try (Blocker blocker = Blocker.shareTaskRow(dataSource, task)) {
            Future<ApiResponse> first = pool.submit(() -> upload(world.pmember1().browser(), taskAttachmentsPath(task),
                    "first.txt", Samples.text("1")));
            Future<ApiResponse> second = pool.submit(() -> upload(world.manager1().browser(), taskAttachmentsPath(task),
                    "second.txt", Samples.text("2")));
            LockWaits.awaitAtLeast(2, "두 업로드가 Task 행 배타 잠금(개수 판정 전)을 기다려야 한다(ADR-011 §3.4)");
            assertThat(first.isDone() || second.isDone()).as("Task 행 잠금을 놓기 전에는 끝나지 않는다").isFalse();
            blocker.release();
            responses = List.of(first.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    second.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        }

        assertThat(responses).extracting(ApiResponse::status).containsExactlyInAnyOrder(201, 422);
        assertThat(responses).filteredOn(response -> response.status() == 422).singleElement()
                .satisfies(response -> assertThat(response.code()).isEqualTo("LIMIT_EXCEEDED"));
        assertThat(active(task)).isEqualTo(100);
        Set<String> created = new TreeSet<>(StorageFiles.all());
        created.removeAll(before);
        assertThat(created).as("진 쪽이 옮긴 파일은 지워지고 이긴 쪽 하나만 남는다").hasSize(1);
        assertThat(StorageFiles.staging()).isEmpty();
    }

    /**
     * ADR-008 체크리스트 #8 — 상태 충돌(409)이 개수 상한(422)보다 먼저다(README §2.2·D-076·D-077): 첨부가 이미 100개인 <b>보관 Task</b>·
     * <b>보관 프로젝트</b>의 Task 에 올리면 409 {@code TASK_ARCHIVED}·{@code PROJECT_ARCHIVED}, 살아 있는 첨부 10개를 가진 <b>삭제된 댓글</b>
     * (SQL 로만 만들 수 있는 상태 — API 의 댓글 삭제는 첨부를 함께 지운다)과 첨부 100개인 Task 의 삭제된 댓글(API 로 만들 수 있는 상태)에
     * 올리면 409 {@code COMMENT_DELETED} — 어느 것도 422 {@code LIMIT_EXCEEDED} 가 아니다. 거부 뒤 행·파일 증가 없음. 대조: 상태가 정상이면
     * 같은 개수에서 422. 가득 찬 첨부 행은 SQL 픽스처(앱이 만들 수 있는 값 — 파일 없이: 판정은 다른 첨부의 파일을 읽지 않는다).
     */
    @Test
    void stateConflictsAreJudgedBeforeTheCountLimits() {
        UUID member = world.pmember1().id();
        String archivedTask = task("보관 Task 100");
        insertAttachments(archivedTask, null, member, AttachmentPolicies.MAX_PER_TASK);
        TaskApi.archive(world.manager1(), archivedTask).expectStatus(200);

        String closed = ProjectWorld.createProject(world.manager1(), world.w1(), "att-limit 보관 프로젝트");
        ProjectWorld.addProjectMember(world.manager1(), closed, world.pmember1(), "MEMBER");
        String closedTask = TaskApi.createTask(world.manager1(), closed, "보관 프로젝트의 Task 100");
        insertAttachments(closedTask, null, member, AttachmentPolicies.MAX_PER_TASK);
        world.manager1().browser().post("/api/v1/projects/" + closed + "/archive",
                Map.of("version", ProjectWorld.projectVersion(world.manager1(), closed))).expectStatus(200);

        String commentTask = task("삭제 댓글 10");
        String fullComment = CommentApi.createComment(world.pmember1(), commentTask, "첨부 10개를 가진 댓글");
        insertAttachments(commentTask, UUID.fromString(fullComment), member, AttachmentPolicies.MAX_PER_COMMENT);
        markCommentDeleted(fullComment, member);

        String fullTask = task("Task 100 의 삭제 댓글");
        String deletedComment = CommentApi.createComment(world.pmember1(), fullTask, "지운 댓글");
        CommentApi.delete(world.pmember1(), deletedComment, 0).expectStatus(204);
        insertAttachments(fullTask, null, member, AttachmentPolicies.MAX_PER_TASK);

        List<String> tasks = List.of(archivedTask, closedTask, commentTask, fullTask);
        Map<String, Integer> rowsBefore = rowsOf(tasks);
        Set<String> filesBefore = StorageFiles.all();

        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(outcome(taskAttachmentsPath(archivedTask))).as("보관 Task(첨부 100)")
                .isEqualTo("409 TASK_ARCHIVED");
        softly.assertThat(outcome(taskAttachmentsPath(closedTask))).as("보관 프로젝트의 Task(첨부 100)")
                .isEqualTo("409 PROJECT_ARCHIVED");
        softly.assertThat(outcome(commentAttachmentsPath(fullComment))).as("삭제된 댓글(살아 있는 첨부 10)")
                .isEqualTo("409 COMMENT_DELETED");
        softly.assertThat(outcome(commentAttachmentsPath(deletedComment))).as("첨부 100 인 Task 의 삭제된 댓글")
                .isEqualTo("409 COMMENT_DELETED");
        softly.assertAll();

        assertThat(rowsOf(tasks)).as("거부 뒤 행 증가 없음").isEqualTo(rowsBefore);
        assertThat(StorageFiles.all()).as("거부 뒤 파일 증가 없음(옮긴 파일도 지운다)").isEqualTo(filesBefore);

        String liveComment = CommentApi.createComment(world.pmember1(), commentTask, "대조 — 살아 있는 댓글");
        insertAttachments(commentTask, UUID.fromString(liveComment), member, AttachmentPolicies.MAX_PER_COMMENT);
        upload(world.pmember1().browser(), commentAttachmentsPath(liveComment), "a.txt", Samples.text("a"))
                .expectProblem(422, "LIMIT_EXCEEDED");
        upload(world.pmember1().browser(), taskAttachmentsPath(fullTask), "a.txt", Samples.text("a"))
                .expectProblem(422, "LIMIT_EXCEEDED");
    }

    // ── 도구 ──────────────────────────────────────────────────────────────────────

    private String task(String title) {
        return TaskApi.createTask(world.pmember1(), world.p1(), title);
    }

    /** 삭제되지 않은 첨부 행 {@code count} 개(앱이 만들 수 있는 값 — 파일 없이; 업로드 판정은 다른 첨부의 파일을 읽지 않는다). */
    private void insertAttachments(String taskId, UUID commentId, UUID uploader, int count) {
        for (int i = 0; i < count; i++) {
            UUID id = ids.newId();
            jdbc.sql("""
                    INSERT INTO attachments (id, task_id, comment_id, uploaded_by, file_name, storage_key, content_type,
                                             size_bytes, sha256, created_at)
                    VALUES (:id, :taskId, :commentId, :uploader, :fileName, :storageKey, 'text/plain', 1, :sha256,
                            :createdAt)
                    """)
                    .param("id", id)
                    .param("taskId", UUID.fromString(taskId))
                    .param("commentId", commentId)
                    .param("uploader", uploader)
                    .param("fileName", "fixture-" + i + ".txt")
                    .param("storageKey", StorageKeys.forAttachment(id))
                    .param("sha256", new byte[32])
                    .param("createdAt", JdbcValues.utc(clock.instant()))
                    .update();
        }
    }

    /** 댓글만 삭제 표시(첨부는 그대로) — API 로는 만들 수 없는 상태(삭제 연쇄가 첨부도 지운다), 판정 순서를 가르려고. */
    private void markCommentDeleted(String commentId, UUID deletedBy) {
        assertThat(jdbc.sql("""
                UPDATE task_comments SET deleted_at = :at, deleted_by = :by, body = NULL, version = version + 1
                 WHERE id = :id AND deleted_at IS NULL
                """).param("at", JdbcValues.utc(clock.instant())).param("by", deletedBy)
                .param("id", UUID.fromString(commentId)).update()).isEqualTo(1);
    }

    /** pmember1 이 작은 텍스트 파일 하나를 올린 결과 — "상태 코드" 문자열(problem 이면 + {@code code}). */
    private String outcome(String path) {
        ApiResponse response = upload(world.pmember1().browser(), path, "a.txt", Samples.text("a"));
        return response.status() + (response.code() == null ? "" : " " + response.code());
    }

    private Map<String, Integer> rowsOf(List<String> taskIds) {
        Map<String, Integer> rows = new java.util.LinkedHashMap<>();
        taskIds.forEach(task -> rows.put(task, jdbc.sql("SELECT COUNT(*) FROM attachments WHERE task_id = ?")
                .param(task).query(Integer.class).single()));
        return rows;
    }

    private SqlCommentTarget target(UUID actor, UUID comment) {
        return new SqlCommentTarget(jdbc, projectAccess, actor, comment);
    }

    private static UploadedFile file(String name) {
        byte[] content = Samples.text(name);
        return new UploadedFile(name, content.length, new ByteArrayResource(content));
    }

    private int active(String task) {
        return jdbc.sql("SELECT COUNT(*) FROM attachments WHERE task_id = ? AND deleted_at IS NULL").param(task)
                .query(Integer.class).single();
    }

    private int commentAttachments(UUID comment) {
        return jdbc.sql("SELECT COUNT(*) FROM attachments WHERE comment_id = ? AND deleted_at IS NULL").param(comment)
                .query(Integer.class).single();
    }

    /** 다른 연결이 Task 행을 공유 잠금한 채 쥐고 있는다(놓을 때까지). */
    private static final class Blocker implements AutoCloseable {

        private final Connection connection;

        private Blocker(Connection connection) {
            this.connection = connection;
        }

        static Blocker shareTaskRow(DataSource dataSource, String taskId) throws SQLException {
            Connection connection = dataSource.getConnection();
            connection.setAutoCommit(false);
            Blocker blocker = new Blocker(connection);
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT id FROM tasks WHERE id = ? LOCK IN SHARE MODE")) {
                statement.setString(1, taskId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    assertThat(resultSet.next()).as("blocker 가 잠근 Task 행").isTrue();
                }
            } catch (SQLException | RuntimeException e) {
                blocker.close();
                throw e;
            }
            return blocker;
        }

        void release() throws SQLException {
            connection.commit();
        }

        @Override
        public void close() throws SQLException {
            try {
                connection.rollback();
            } finally {
                connection.close();
            }
        }
    }
}
