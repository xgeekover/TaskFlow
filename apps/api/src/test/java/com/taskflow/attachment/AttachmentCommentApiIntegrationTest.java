package com.taskflow.attachment;

import static com.taskflow.support.api.AttachmentApi.uploadToTask;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.attachment.application.AttachmentQueryService;
import com.taskflow.attachment.application.AttachmentService;
import com.taskflow.attachment.application.AttachmentViews.AttachmentView;
import com.taskflow.attachment.application.CommentAttachmentTarget;
import com.taskflow.attachment.application.UploadedFile;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * collaboration(P6-T02)이 쓸 attachment 공개 API (D-073, ADR-008 §3.8, overview T8) — {@code storeForComment}(댓글 첨부 저장: 호출 순서·
 * 잠금 순서 Task → 댓글, 작성자 판정은 대상의 몫, 삭제된 댓글 409·보관 409, 같은 Task 보장 = DB 복합 FK — U-13),
 * {@code listByComments}(댓글별 묶음 — N+1 없음, 같은 Task 범위), {@code softDeleteByComment}(연쇄 소프트 삭제 — 활동 이력, 감사 없음,
 * 호출자 트랜잭션 필수). 댓글 판정은 {@link SqlCommentTarget}(collaboration 이 구현할 계약을 SQL 로 흉내 — 댓글 API 가 아직 없다).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AttachmentCommentApiIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    AttachmentService attachments;

    @Autowired
    AttachmentQueryService queries;

    @Autowired
    ProjectAccessService projectAccess;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    IdGenerator ids;

    @Autowired
    Clock clock;

    private ProjectWorld world;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "att-comment");
    }

    // ── storeForComment ──────────────────────────────────────────────────────────

    @Test
    void storesACommentAttachmentResolvingOutsideAndLockingInsideTheTransaction() {
        UUID task = task("댓글 첨부");
        UUID comment = comment(task, world.pmember1());
        SqlCommentTarget target = target(world.pmember1(), comment);

        AttachmentView view = attachments.storeForComment(world.pmember1().id(), file("댓글.png", Samples.png()), target);

        assertThat(target.calls).containsExactly("resolve(tx=false)", "lock(tx=true)");
        assertThat(view.commentId()).isEqualTo(comment);
        assertThat(view.taskId()).isEqualTo(task);
        assertThat(view.previewable()).isTrue();
        assertThat(view.uploadedBy().id()).isEqualTo(world.pmember1().id());
        assertThat(AttachmentApi.list(world.viewer1(), task.toString())).singleElement()
                .satisfies(item -> assertThat(item.get("commentId")).isEqualTo(comment.toString()));
        Map<String, Object> activity = JsonPath.read(jdbc.sql("SELECT new_value FROM task_activities WHERE task_id = ?"
                + " AND type = 'ATTACHMENT_ADDED'").param(task).query(String.class).single(), "$");
        assertThat(activity).containsEntry("attachmentId", view.id().toString()).containsEntry("fileName", "댓글.png");
    }

    @Test
    void theTaskRowIsAlreadyLockedWhenTheCommentRowIsLocked() {
        UUID task = task("잠금 순서");
        UUID comment = comment(task, world.pmember1());
        AtomicReference<String> probe = new AtomicReference<>();
        SqlCommentTarget target = target(world.pmember1(), comment).whileLocking(() -> probe.set(tryLock(task)));

        attachments.storeForComment(world.pmember1().id(), file("a.txt", Samples.text("x")), target);

        assertThat(probe.get()).as("댓글 행을 잠그는 시점에 Task 행은 이 트랜잭션이 이미 배타 잠금 중이다(tasks → task_comments)")
                .isEqualTo("locked-by-another");
    }

    @Test
    void viewerAuthorMayAttachToTheirOwnCommentOthersMayNot() {
        UUID task = task("작성자");
        UUID viewersComment = comment(task, world.viewer1());
        Set<String> before = StorageFiles.all();

        AttachmentView mine = attachments.storeForComment(world.viewer1().id(), file("뷰어.png", Samples.png()),
                target(world.viewer1(), viewersComment));
        assertThat(mine.uploadedBy().id()).as("VIEWER 작성자 포함(D-044, M-30)").isEqualTo(world.viewer1().id());

        assertThatThrownBy(() -> attachments.storeForComment(world.manager1().id(), file("남의 것.png", Samples.png()),
                target(world.manager1(), viewersComment)))
                .as("작성자가 아니면 MANAGER 도 403(M-31)").isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));
        assertThatThrownBy(() -> attachments.storeForComment(world.outsider().id(), file("밖.png", Samples.png()),
                target(world.outsider(), viewersComment))).isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThatThrownBy(() -> attachments.storeForComment(world.viewer1().id(), file("없음.png", Samples.png()),
                target(world.viewer1(), UUID.randomUUID()))).isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.detail()).isEqualTo("Comment was not found."));
        Set<String> created = new java.util.TreeSet<>(StorageFiles.all());
        created.removeAll(before);
        assertThat(created).as("거부된 업로드는 파일을 남기지 않는다 — 허용된 하나만").hasSize(1);
        assertThat(StorageFiles.staging()).isEmpty();
    }

    @Test
    void deletedCommentArchivedTaskAndArchivedProjectAre409InThatOrderOfPrecedence() {
        UUID task = task("상태 충돌");
        UUID deleted = comment(task, world.pmember1());
        SqlCommentTarget.deleteComment(jdbc, clock, deleted, world.pmember1().id());
        Set<String> before = StorageFiles.all();

        assertThatThrownBy(() -> attachments.storeForComment(world.pmember1().id(), file("a.png", Samples.png()),
                target(world.pmember1(), deleted))).isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.COMMENT_DELETED));
        assertThat(StorageFiles.all()).as("잠근 뒤 거부 — 옮긴 파일을 지운다").isEqualTo(before);

        UUID archivedTask = task("보관될 업무");
        UUID onArchived = comment(archivedTask, world.pmember1());
        SqlCommentTarget.deleteComment(jdbc, clock, onArchived, world.pmember1().id());
        TaskApi.archive(world.pmember1(), archivedTask.toString()).expectStatus(200);
        SqlCommentTarget targetOnArchived = target(world.pmember1(), onArchived);
        assertThatThrownBy(() -> attachments.storeForComment(world.pmember1().id(), file("a.png", Samples.png()),
                targetOnArchived)).as("TASK_ARCHIVED 가 COMMENT_DELETED 보다 먼저(바깥부터)")
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.TASK_ARCHIVED));
        assertThat(targetOnArchived.calls).as("Task 판정에서 끝나 댓글 행은 잠그지 않는다").containsExactly("resolve(tx=false)");
        assertThat(rows(archivedTask)).isZero();
    }

    /** U-13: 다른 Task 의 댓글에 첨부하려는 조작 — 앱 판정을 빠져나가도 DB 복합 FK {@code (task_id, comment_id)} 가 거부한다. */
    @Test
    void aCommentOfAnotherTaskIsRejectedByTheCompositeForeignKeyAndLeavesNothing() {
        UUID task = task("경로 Task");
        UUID otherTask = task("다른 Task");
        UUID commentOfOther = comment(otherTask, world.pmember1());
        CommentAttachmentTarget mismatched = new CommentAttachmentTarget() {
            @Override
            public UUID commentId() {
                return commentOfOther;
            }

            @Override
            public UUID resolveTaskId() {
                return task; // 일부러 틀린 Task
            }

            @Override
            public void lockForUpload() {
            }

            @Override
            public DomainException notFound() {
                return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Comment was not found.");
            }
        };
        Set<String> before = StorageFiles.all();

        assertThatThrownBy(() -> attachments.storeForComment(world.pmember1().id(), file("a.png", Samples.png()),
                mismatched)).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(rows(task) + rows(otherTask)).isZero();
        assertThat(StorageFiles.all()).isEqualTo(before);
    }

    // ── listByComments ───────────────────────────────────────────────────────────

    @Test
    void listByCommentsGroupsPerCommentInUploadOrderWithAConstantNumberOfStatements() throws Exception {
        UUID task = task("댓글 목록");
        UUID first = comment(task, world.pmember1());
        UUID second = comment(task, world.manager1());
        UUID empty = comment(task, world.pmember1());
        UUID a1 = store(world.pmember1(), first, "a1.txt");
        UUID removed = store(world.pmember1(), first, "removed.txt");
        UUID a2 = store(world.pmember1(), first, "a2.txt");
        UUID b1 = store(world.manager1(), second, "b1.txt");
        world.pmember1().browser().delete(AttachmentApi.attachmentPath(removed.toString())).expectStatus(204);
        uploadToTask(world.pmember1(), task.toString(), "task-level.txt", Samples.text("x"));
        UUID foreignTask = task("남의 Task");
        UUID foreignComment = comment(foreignTask, world.pmember1());
        store(world.pmember1(), foreignComment, "foreign.txt");

        Map<UUID, List<AttachmentView>> grouped = queries.listByComments(task,
                List.of(second, first, empty, foreignComment));

        assertThat(grouped.keySet()).as("요청 순서·요청한 ID 모두").containsExactly(second, first, empty, foreignComment);
        assertThat(grouped.get(first)).extracting(AttachmentView::id).as("업로드 순(createdAt → id), 삭제된 것 빼고")
                .containsExactly(a1, a2);
        assertThat(grouped.get(second)).extracting(AttachmentView::id).containsExactly(b1);
        assertThat(grouped.get(second).getFirst().uploadedBy().displayName()).isEqualTo(world.manager1().displayName());
        assertThat(grouped.get(empty)).isEmpty();
        assertThat(grouped.get(foreignComment)).as("다른 Task 의 댓글은 이 Task 범위로 읽지 않는다").isEmpty();

        int one = SqlStatementCounter.measure(() -> queries.listByComments(task, List.of(first))).count();
        int three = SqlStatementCounter.measure(() -> queries.listByComments(task, List.of(first, second, empty)))
                .count();
        assertThat(three).as("댓글 수와 상관없이 같은 문장 수(N+1 없음)").isEqualTo(one);
        assertThat(SqlStatementCounter.measure(() -> queries.listByComments(task, List.of())).count()).isZero();
    }

    // ── softDeleteByComment ────────────────────────────────────────────────────────

    @Test
    void softDeleteByCommentRemovesOnlyThatCommentsAttachmentsWithActivityButNoAudit() {
        UUID task = task("연쇄 삭제");
        UUID doomed = comment(task, world.pmember1());
        UUID kept = comment(task, world.pmember1());
        UUID d1 = store(world.pmember1(), doomed, "d1.png");
        UUID d2 = store(world.pmember1(), doomed, "d2.pdf");
        UUID k1 = store(world.pmember1(), kept, "k1.png");

        List<UUID> deleted = transactions.execute(
                status -> attachments.softDeleteByComment(world.manager1().id(), task, doomed));

        assertThat(deleted).containsExactly(d1, d2);
        assertThat(AttachmentApi.list(world.viewer1(), task.toString())).extracting(item -> item.get("id"))
                .containsExactly(k1.toString());
        assertThat(AttachmentApi.preview(world.viewer1().browser(), d1.toString()).code()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(AttachmentApi.download(world.viewer1().browser(), d2.toString()).code())
                .isEqualTo("RESOURCE_NOT_FOUND");
        List<String> oldValues = jdbc.sql("SELECT old_value FROM task_activities WHERE task_id = ?"
                + " AND type = 'ATTACHMENT_DELETED' ORDER BY created_at, id").param(task).query(String.class).list();
        assertThat(oldValues).extracting(value -> JsonPath.<String>read(value, "$.attachmentId"))
                .containsExactly(d1.toString(), d2.toString());
        assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE target_id IN (?, ?)").params(d1, d2)
                .query(Integer.class).single()).as("감사는 호출자의 COMMENT_DELETED 가 맡는다").isZero();
        List<UUID> again = transactions.execute(
                status -> attachments.softDeleteByComment(world.manager1().id(), task, doomed));
        assertThat(again).as("두 번째는 지울 것이 없다").isEmpty();
    }

    @Test
    void storeForCommentRefusesToRunInsideACallersTransaction() {
        UUID task = task("트랜잭션 안 호출");
        UUID comment = comment(task, world.pmember1());
        Set<String> before = StorageFiles.all();

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> attachments.storeForComment(
                world.pmember1().id(), file("a.png", Samples.png()), target(world.pmember1(), comment))))
                .as("파일 I/O 는 트랜잭션 밖(D-073) — 바깥 롤백을 모르는 정리를 막는다").isInstanceOf(IllegalStateException.class);
        assertThat(rows(task)).isZero();
        assertThat(StorageFiles.all()).isEqualTo(before);
    }

    @Test
    void softDeleteByCommentRequiresTheCallersTransaction() {
        UUID task = task("트랜잭션 필수");
        UUID comment = comment(task, world.pmember1());
        assertThatThrownBy(() -> attachments.softDeleteByComment(world.pmember1().id(), task, comment))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    // ── 도구 ──────────────────────────────────────────────────────────────────────

    private UUID task(String title) {
        return UUID.fromString(TaskApi.createTask(world.pmember1(), world.p1(), title));
    }

    private UUID comment(UUID task, RegisteredUser author) {
        return SqlCommentTarget.insertComment(jdbc, ids, clock, task, author.id());
    }

    private SqlCommentTarget target(RegisteredUser actor, UUID comment) {
        return new SqlCommentTarget(jdbc, projectAccess, actor.id(), comment);
    }

    private UUID store(RegisteredUser author, UUID comment, String name) {
        byte[] content = name.endsWith(".png") ? Samples.png() : name.endsWith(".pdf") ? Samples.pdf()
                : Samples.text(name);
        return attachments.storeForComment(author.id(), file(name, content), target(author, comment)).id();
    }

    private static UploadedFile file(String name, byte[] content) {
        return new UploadedFile(name, content.length, new ByteArrayResource(content));
    }

    private int rows(UUID task) {
        return jdbc.sql("SELECT COUNT(*) FROM attachments WHERE task_id = ?").param(task).query(Integer.class).single();
    }

    /** 다른 연결에서 Task 행을 기다리지 않고 잠가 본다 — 이미 잠겨 있으면 "locked-by-another". */
    private String tryLock(UUID task) {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT id FROM tasks WHERE id = ? FOR UPDATE NOWAIT")) {
                statement.setString(1, task.toString());
                statement.executeQuery().close();
                return "free";
            } catch (SQLException e) {
                if (e.getErrorCode() != 1205) { // NOWAIT 의 "잠금을 얻지 못함"(ER_LOCK_WAIT_TIMEOUT) 만
                    throw e;
                }
                return "locked-by-another";
            } finally {
                connection.rollback();
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
