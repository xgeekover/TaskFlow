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
 *   <li>목록: 최상위 페이지·대댓글 미리보기·대댓글 페이지·개수 모두 {@code ix_task_comments__task_id_parent_comment_id_created_at}(끝에
 *       기본 키 — filesort 없이 {@code created_at} → {@code id}). 작성자 이름은 {@code users} 를 읽기 전용으로 조인한다(R1 — D-074 와 같은
 *       방식). 목록 문장은 그 인덱스와 {@code users} 기본 키를 {@code FORCE INDEX} 로 고정한다(P6-FIX-B2 실측 — D-071 원칙): 힌트가
 *       없으면 통계에 따라 (a) 작은 팀·낡은 통계에서 {@code users} 를 먼저 훑고 작성자 인덱스로 <b>그 사람들의 모든 Task 의 댓글</b>(본문
 *       포함)을 읽은 뒤 정렬했고 — 사용자 7·댓글 11만 행에서 최상위 페이지·대댓글 페이지가 요청마다 0.7 ~ 1.3 s, 고정하면 1 ms 미만 — (b) 새
 *       통계에서도 최상위 댓글이 많은 Task 의 최상위 페이지를 {@code uq_task_comments__task_id_id} 로 읽어 그 Task 의 댓글 전부를 정렬했다.
 *       회귀는 {@code CommentListPlanIntegrationTest}.</li>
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

    /** 목록 문장이 고정하는 인덱스 — 이름을 바꾸는 마이그레이션은 이 문장들도 함께 고친다(계획 테스트가 잡는다). */
    static final String LIST_INDEX = "ix_task_comments__task_id_parent_comment_id_created_at";

    /**
     * 대댓글 미리보기(D-080) — 안쪽 파생 테이블은 인덱스만 읽어(본문 없음 — {@code id}·부모·{@code created_at}) 부모마다 작성순 번호와 전체 수를
     * 창 함수로 매기고, 바깥은 번호가 {@code :limit} 이하인 행만 기본 키로 다시 읽는다 — 본문은 실리는 행(부모 100 × 5)만 읽는다. 실측(부모
     * 100 × 대댓글 500 = 5만 행): 파생 5만 행(인덱스만)·바깥 500 행, 약 24 ms.
     */
    static final String REPLY_PREVIEWS_SQL = """
            SELECT %s, r.reply_count
              FROM (SELECT p.id,
                           ROW_NUMBER() OVER (PARTITION BY p.parent_comment_id ORDER BY p.created_at, p.id) AS position,
                           COUNT(*) OVER (PARTITION BY p.parent_comment_id) AS reply_count
                      FROM task_comments p FORCE INDEX (%s)
                     WHERE p.task_id = :taskId AND p.parent_comment_id IN (:parentIds)) r
              JOIN task_comments c FORCE INDEX (PRIMARY) ON c.id = r.id
              JOIN users u FORCE INDEX (PRIMARY) ON u.id = c.author_id
             WHERE r.position <= :limit
             ORDER BY c.parent_comment_id, c.created_at, c.id
            """.formatted(ROW_COLUMNS, LIST_INDEX);

    /** 대댓글 한 페이지 — 인덱스 순서 그대로({@code created_at} → {@code id}) 앞에서 {@code OFFSET + LIMIT} 행만 읽는다(스레드당 ≤ 500). */
    static final String REPLY_PAGE_SQL = """
            SELECT %s
              FROM task_comments c FORCE INDEX (%s)
              JOIN users u FORCE INDEX (PRIMARY) ON u.id = c.author_id
             WHERE c.task_id = :taskId AND c.parent_comment_id = :parentId
             ORDER BY c.created_at, c.id
             LIMIT :limit OFFSET :offset
            """.formatted(ROW_COLUMNS, LIST_INDEX);

    /** 최상위 댓글 한 페이지 — {@code created_at} → {@code id}, 둘 다 {@code direction}(D-048 A-22). */
    static String topLevelPageSql(SortDirection direction) {
        String order = direction == SortDirection.DESC ? "DESC" : "ASC";
        return """
                SELECT %s
                  FROM task_comments c FORCE INDEX (%s)
                  JOIN users u FORCE INDEX (PRIMARY) ON u.id = c.author_id
                 WHERE c.task_id = :taskId AND c.parent_comment_id IS NULL
                 ORDER BY c.created_at %s, c.id %s
                 LIMIT :limit OFFSET :offset
                """.formatted(ROW_COLUMNS, LIST_INDEX, order, order);
    }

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
        return jdbc.sql(topLevelPageSql(direction))
                .param("taskId", taskId)
                .param("limit", size)
                .param("offset", PageResult.offset(page, size))
                .query((rs, rowNum) -> mapRow(rs))
                .list();
    }

    @Override
    public List<PreviewedReply> replyPreviews(UUID taskId, Collection<UUID> parentCommentIds, int limit) {
        if (parentCommentIds.isEmpty()) {
            return List.of();
        }
        if (limit < 1) {
            throw new IllegalArgumentException("limit ≥ 1: " + limit);
        }
        return jdbc.sql(REPLY_PREVIEWS_SQL)
                .param("taskId", taskId)
                .param("parentIds", List.copyOf(parentCommentIds))
                .param("limit", limit)
                .query((rs, rowNum) -> new PreviewedReply(mapRow(rs), rs.getInt("reply_count")))
                .list();
    }

    @Override
    public List<CommentRow> pageReplies(UUID taskId, UUID parentCommentId, int page, int size) {
        return jdbc.sql(REPLY_PAGE_SQL)
                .param("taskId", taskId)
                .param("parentId", parentCommentId)
                .param("limit", size)
                .param("offset", PageResult.offset(page, size))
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
