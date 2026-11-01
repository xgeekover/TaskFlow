package com.taskflow.collaboration.infrastructure.persistence;

import com.taskflow.collaboration.application.port.CommentRepository;
import com.taskflow.collaboration.domain.Comment;
import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code task_comments} JDBC 어댑터 (스키마 명세 §2.32, V8 — 이 테이블의 유일한 쓰기 경로, overview §3.4 W1).
 *
 * <ul>
 *   <li>잠금: 댓글 행은 기본 키로 그 행만({@code FORCE INDEX (PRIMARY)} — ADR-011 §3.4 ④, D-071 "통계에 기대지 않는다").</li>
 *   <li>목록: 최상위 페이지·대댓글·개수 모두 {@code ix_task_comments__task_id_parent_comment_id_created_at}(끝에 기본 키 — filesort 없이
 *       {@code created_at} → {@code id}). 작성자 이름은 {@code users} 를 읽기 전용으로 조인한다(R1 — D-074 와 같은 방식).</li>
 *   <li>삭제: 한 UPDATE 로 {@code body = NULL}·{@code deleted_at}·{@code deleted_by} — 행은 남아 대댓글 구조를 지킨다(D-024·D-046).
 *       CHECK {@code ck_task_comments__body_matches_deleted} 가 "삭제됨 ⇔ 본문 NULL" 을 최후 방어선으로 강제한다.</li>
 *   <li>본문은 바인딩 값으로만 보낸다 — SQL 문자열·예외 메시지에 넣지 않는다(D-046).</li>
 * </ul>
 */
@Repository
public class JdbcCommentRepository implements CommentRepository {

    private static final String COLUMNS = """
            c.id, c.task_id, c.parent_comment_id, c.author_id, c.body, c.edited_at, c.deleted_at, c.deleted_by,
            c.version, c.created_at, c.updated_at""";

    private static final String ROW_COLUMNS = COLUMNS + ", u.display_name AS author_name";

    private final JdbcClient jdbc;

    public JdbcCommentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(Comment comment) {
        jdbc.sql("""
                INSERT INTO task_comments (id, task_id, parent_comment_id, author_id, body, edited_at, deleted_at,
                                           deleted_by, version, created_at, updated_at)
                VALUES (:id, :taskId, :parentId, :authorId, :body, :editedAt, :deletedAt, :deletedBy, :version,
                        :createdAt, :updatedAt)
                """)
                .param("id", comment.id())
                .param("taskId", comment.taskId())
                .param("parentId", comment.parentCommentId())
                .param("authorId", comment.authorId())
                .param("body", comment.body())
                .param("editedAt", JdbcValues.utc(comment.editedAt()))
                .param("deletedAt", JdbcValues.utc(comment.deletedAt()))
                .param("deletedBy", comment.deletedBy())
                .param("version", comment.version())
                .param("createdAt", JdbcValues.utc(comment.createdAt()))
                .param("updatedAt", JdbcValues.utc(comment.updatedAt()))
                .update();
    }

    /** 댓글의 프로젝트는 그 Task 의 것 — {@code tasks} 를 읽기 전용으로 조인한다(R1). */
    @Override
    public Optional<CommentLocation> locate(UUID commentId) {
        return jdbc.sql("""
                SELECT c.id, c.task_id, c.author_id, t.project_id
                  FROM task_comments c
                  JOIN tasks t ON t.id = c.task_id
                 WHERE c.id = :id
                """)
                .param("id", commentId)
                .query((rs, rowNum) -> new CommentLocation(JdbcValues.getUuid(rs, "id"),
                        JdbcValues.getUuid(rs, "task_id"), JdbcValues.getUuid(rs, "project_id"),
                        JdbcValues.getUuid(rs, "author_id")))
                .optional();
    }

    @Override
    public Optional<Comment> findById(UUID commentId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM task_comments c WHERE c.id = :id")
                .param("id", commentId)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public Optional<Comment> lockById(UUID taskId, UUID commentId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM task_comments c FORCE INDEX (PRIMARY)
                 WHERE c.id = :id AND c.task_id = :taskId
                 FOR UPDATE
                """)
                .param("id", commentId)
                .param("taskId", taskId)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public int countReplies(UUID taskId, UUID parentCommentId) {
        return jdbc.sql("SELECT COUNT(*) FROM task_comments WHERE task_id = :taskId AND parent_comment_id = :parentId")
                .param("taskId", taskId)
                .param("parentId", parentCommentId)
                .query(Integer.class)
                .single();
    }

    @Override
    public boolean updateBody(Comment edited, long expectedVersion) {
        return jdbc.sql("""
                UPDATE task_comments
                   SET body = :body, edited_at = :editedAt, updated_at = :updatedAt, version = version + 1
                 WHERE id = :id AND task_id = :taskId AND version = :version AND deleted_at IS NULL
                """)
                .param("body", edited.body())
                .param("editedAt", JdbcValues.utc(edited.editedAt()))
                .param("updatedAt", JdbcValues.utc(edited.updatedAt()))
                .param("id", edited.id())
                .param("taskId", edited.taskId())
                .param("version", expectedVersion)
                .update() == 1;
    }

    @Override
    public boolean softDelete(Comment deleted, long expectedVersion) {
        if (!deleted.deleted()) {
            throw new IllegalArgumentException("삭제 상태가 아닌 댓글이다: " + deleted.id());
        }
        return jdbc.sql("""
                UPDATE task_comments
                   SET body = NULL, deleted_at = :deletedAt, deleted_by = :deletedBy, updated_at = :updatedAt,
                       version = version + 1
                 WHERE id = :id AND task_id = :taskId AND version = :version AND deleted_at IS NULL
                """)
                .param("deletedAt", JdbcValues.utc(deleted.deletedAt()))
                .param("deletedBy", deleted.deletedBy())
                .param("updatedAt", JdbcValues.utc(deleted.updatedAt()))
                .param("id", deleted.id())
                .param("taskId", deleted.taskId())
                .param("version", expectedVersion)
                .update() == 1;
    }

    @Override
    public long countTopLevel(UUID taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM task_comments WHERE task_id = :taskId AND parent_comment_id IS NULL")
                .param("taskId", taskId)
                .query(Long.class)
                .single();
    }

    @Override
    public List<CommentRow> pageTopLevel(UUID taskId, int page, int size, SortDirection direction) {
        String order = direction == SortDirection.DESC ? "DESC" : "ASC";
        return jdbc.sql("SELECT " + ROW_COLUMNS + """

                  FROM task_comments c
                  JOIN users u ON u.id = c.author_id
                 WHERE c.task_id = :taskId AND c.parent_comment_id IS NULL
                """ + " ORDER BY c.created_at " + order + ", c.id " + order + """

                 LIMIT :limit OFFSET :offset
                """)
                .param("taskId", taskId)
                .param("limit", size)
                .param("offset", PageResult.offset(page, size))
                .query((rs, rowNum) -> mapRow(rs))
                .list();
    }

    @Override
    public List<CommentRow> repliesOf(UUID taskId, Collection<UUID> parentCommentIds) {
        if (parentCommentIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT " + ROW_COLUMNS + """

                  FROM task_comments c
                  JOIN users u ON u.id = c.author_id
                 WHERE c.task_id = :taskId AND c.parent_comment_id IN (:parentIds)
                 ORDER BY c.parent_comment_id, c.created_at, c.id
                """)
                .param("taskId", taskId)
                .param("parentIds", List.copyOf(parentCommentIds))
                .query((rs, rowNum) -> mapRow(rs))
                .list();
    }

    @Override
    public Optional<CommentRow> findRow(UUID commentId) {
        return jdbc.sql("SELECT " + ROW_COLUMNS + """

                  FROM task_comments c
                  JOIN users u ON u.id = c.author_id
                 WHERE c.id = :id
                """)
                .param("id", commentId)
                .query((rs, rowNum) -> mapRow(rs))
                .optional();
    }

    private static CommentRow mapRow(ResultSet rs) throws SQLException {
        return new CommentRow(map(rs), rs.getString("author_name"));
    }

    private static Comment map(ResultSet rs) throws SQLException {
        return new Comment(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "task_id"),
                JdbcValues.getUuid(rs, "parent_comment_id"), JdbcValues.getUuid(rs, "author_id"), rs.getString("body"),
                JdbcValues.getInstant(rs, "edited_at"), JdbcValues.getInstant(rs, "deleted_at"),
                JdbcValues.getUuid(rs, "deleted_by"), rs.getLong("version"), JdbcValues.getInstant(rs, "created_at"),
                JdbcValues.getInstant(rs, "updated_at"));
    }
}
