package com.taskflow.attachment;

import com.taskflow.attachment.application.CommentAttachmentTarget;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 테스트용 댓글 판정 — collaboration(P6-T02)이 구현할 {@link CommentAttachmentTarget} 의 계약(존재·읽기 → 404, 작성자 → 403, 잠근 뒤 삭제
 * 여부 → 409 {@code COMMENT_DELETED})을 SQL 로 흉내 낸다. 댓글을 만드는 API 가 아직 없어(P6-T02) 댓글 행은 {@link #insertComment} 가 앱이
 * 만들 수 있는 값으로 SQL 로 넣는다(DI-4 의 예외 — 공개 경로가 생기면 그것으로 바꾼다). 호출 순서·시점(트랜잭션 안/밖)을 {@link #calls}
 * 에 남긴다.
 */
final class SqlCommentTarget implements CommentAttachmentTarget {

    private final JdbcClient jdbc;
    private final ProjectAccessService projectAccess;
    private final UUID actorId;
    private final UUID commentId;
    final List<String> calls = new ArrayList<>();
    private Runnable whileLocking = () -> { };

    SqlCommentTarget(JdbcClient jdbc, ProjectAccessService projectAccess, UUID actorId, UUID commentId) {
        this.jdbc = jdbc;
        this.projectAccess = projectAccess;
        this.actorId = actorId;
        this.commentId = commentId;
    }

    /** 댓글 행을 잠근 직후(같은 트랜잭션 안) 할 일 — 잠금 순서 확인용. */
    SqlCommentTarget whileLocking(Runnable action) {
        this.whileLocking = action;
        return this;
    }

    @Override
    public UUID commentId() {
        return commentId;
    }

    @Override
    public UUID resolveTaskId() {
        calls.add("resolve(tx=" + TransactionSynchronizationManager.isActualTransactionActive() + ")");
        List<Map<String, Object>> rows = jdbc.sql("SELECT CAST(task_id AS CHAR) AS task_id,"
                        + " CAST(author_id AS CHAR) AS author_id FROM task_comments WHERE id = ?")
                .param(commentId).query().listOfRows();
        if (rows.isEmpty()) {
            throw notFound();
        }
        Map<String, Object> comment = rows.getFirst();
        UUID taskId = UUID.fromString((String) comment.get("task_id"));
        UUID projectId = jdbc.sql("SELECT project_id FROM tasks WHERE id = ?").param(taskId).query(UUID.class)
                .single();
        if (projectAccess.access(actorId, projectId).isEmpty()) {
            throw notFound();
        }
        if (!actorId.toString().equals(comment.get("author_id"))) {
            throw new DomainException(ErrorCode.ACCESS_DENIED, ErrorCode.ACCESS_DENIED.defaultDetail());
        }
        return taskId;
    }

    @Override
    public void lockForUpload() {
        calls.add("lock(tx=" + TransactionSynchronizationManager.isActualTransactionActive() + ")");
        Boolean deleted = jdbc.sql("SELECT deleted_at IS NOT NULL FROM task_comments WHERE id = ? FOR UPDATE")
                .param(commentId).query(Boolean.class).single();
        whileLocking.run();
        if (deleted) {
            throw new DomainException(ErrorCode.COMMENT_DELETED, ErrorCode.COMMENT_DELETED.defaultDetail());
        }
    }

    @Override
    public DomainException notFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Comment was not found.");
    }

    // ── 댓글 행 (SQL — P6-T02 전까지) ─────────────────────────────────────────────────────

    /** 최상위 댓글 하나 — 앱이 만들 수 있는 값(본문 1~10,000자, 삭제 안 됨, version 0). */
    static UUID insertComment(JdbcClient jdbc, IdGenerator ids, Clock clock, UUID taskId, UUID authorId) {
        UUID id = ids.newId();
        Instant now = clock.instant();
        jdbc.sql("INSERT INTO task_comments (id, task_id, parent_comment_id, author_id, body, version, created_at,"
                        + " updated_at) VALUES (?, ?, NULL, ?, ?, 0, ?, ?)")
                .params(id, taskId, authorId, "테스트 댓글", JdbcValues.utc(now), JdbcValues.utc(now)).update();
        return id;
    }

    /** 댓글 소프트 삭제(D-046 — 본문을 지운다). */
    static void deleteComment(JdbcClient jdbc, Clock clock, UUID commentId, UUID deletedBy) {
        jdbc.sql("UPDATE task_comments SET body = NULL, deleted_at = ?, deleted_by = ?, version = version + 1"
                        + " WHERE id = ?")
                .params(JdbcValues.utc(clock.instant()), deletedBy, commentId).update();
    }
}
