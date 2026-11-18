package com.taskflow.attachment.infrastructure.persistence;

import com.taskflow.attachment.application.port.ActiveStorageKeys;
import com.taskflow.attachment.application.port.AttachmentRepository;
import com.taskflow.attachment.domain.Attachment;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code attachments} JDBC 어댑터 (스키마 명세 §2.33, V8). 목록·개수는 {@code ix_attachments__task_id_comment_id_created_at}
 * ({@code task_id} 앞부분)으로 그 Task 의 행만 읽는다 — 삭제된 행도 남지만(소프트 삭제) Task 하나의 행 수라 작다. 시각은
 * {@link JdbcValues#utc} 로 바인딩한다(D-007a).
 *
 * <p>고아 파일 정리의 활성 키 조회({@link ActiveStorageKeys}, P8-T22)는 {@code uq_attachments__storage_key} 로 키 묶음당 쿼리 하나다 —
 * 저장 키만 읽고 파일명은 읽지 않는다.
 */
@Repository
public class JdbcAttachmentRepository implements AttachmentRepository, ActiveStorageKeys {

    private static final String COLUMNS = "id, task_id, comment_id, uploaded_by, file_name, storage_key, content_type, "
            + "size_bytes, sha256, deleted_at, deleted_by, created_at";

    private final JdbcClient jdbc;

    public JdbcAttachmentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(Attachment attachment) {
        jdbc.sql("""
                INSERT INTO attachments (id, task_id, comment_id, uploaded_by, file_name, storage_key, content_type,
                                         size_bytes, sha256, deleted_at, deleted_by, created_at)
                VALUES (:id, :taskId, :commentId, :uploadedBy, :fileName, :storageKey, :contentType, :sizeBytes, :sha256,
                        :deletedAt, :deletedBy, :createdAt)
                """)
                .param("id", attachment.id())
                .param("taskId", attachment.taskId())
                .param("commentId", attachment.commentId())
                .param("uploadedBy", attachment.uploadedBy())
                .param("fileName", attachment.fileName())
                .param("storageKey", attachment.storageKey())
                .param("contentType", attachment.contentType())
                .param("sizeBytes", attachment.sizeBytes())
                .param("sha256", attachment.sha256())
                .param("deletedAt", JdbcValues.utc(attachment.deletedAt()))
                .param("deletedBy", attachment.deletedBy())
                .param("createdAt", JdbcValues.utc(attachment.createdAt()))
                .update();
    }

    @Override
    public Optional<Attachment> findActive(UUID attachmentId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM attachments WHERE id = :id AND deleted_at IS NULL")
                .param("id", attachmentId)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public List<Attachment> listActiveByTask(UUID taskId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM attachments WHERE task_id = :taskId AND deleted_at IS NULL"
                        + " ORDER BY created_at DESC, id DESC")
                .param("taskId", taskId)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public List<Attachment> listActiveCommentAttachments(UUID taskId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM attachments"
                        + " WHERE task_id = :taskId AND comment_id IS NOT NULL AND deleted_at IS NULL"
                        + " ORDER BY created_at, id")
                .param("taskId", taskId)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public int countActiveByTask(UUID taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM attachments WHERE task_id = :taskId AND deleted_at IS NULL")
                .param("taskId", taskId)
                .query(Integer.class)
                .single();
    }

    @Override
    public int countActiveByComment(UUID taskId, UUID commentId) {
        return jdbc.sql("SELECT COUNT(*) FROM attachments"
                        + " WHERE task_id = :taskId AND comment_id = :commentId AND deleted_at IS NULL")
                .param("taskId", taskId)
                .param("commentId", commentId)
                .query(Integer.class)
                .single();
    }

    /**
     * 두 문장 — 잠그지 않는 {@code projects} 읽기(한 문장 JOIN 의 {@code FOR UPDATE} 는 프로젝트 행까지 배타 잠금해 같은 프로젝트의 모든
     * Task 쓰기(프로젝트 행 공유 잠금)와 직렬화된다) → {@code workspaces} 기본 키 한 행 {@code FOR UPDATE}(잠글 행만 읽는 계획 —
     * ADR-011 §3.4 ④).
     */
    @Override
    public Optional<UUID> lockWorkspaceOfProject(UUID projectId) {
        Optional<UUID> workspaceId = jdbc.sql("SELECT workspace_id FROM projects WHERE id = :projectId")
                .param("projectId", projectId)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "workspace_id"))
                .optional();
        return workspaceId.filter(id -> jdbc.sql("SELECT id FROM workspaces WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "id"))
                .optional()
                .isPresent());
    }

    /**
     * {@code projects}(접두 {@code workspace_id} 인덱스) → {@code tasks}(접두 {@code project_id}) → {@code attachments}
     * ({@code ix_attachments__task_id_comment_id_created_at}) — 계획과 시간은 {@code AttachmentWorkspaceUsagePerformanceTest} 기록.
     */
    @Override
    public long sumActiveSizeByWorkspace(UUID workspaceId) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(a.size_bytes), 0)
                  FROM projects p
                  JOIN tasks t ON t.project_id = p.id
                  JOIN attachments a ON a.task_id = t.id
                 WHERE p.workspace_id = :workspaceId
                   AND a.deleted_at IS NULL
                """)
                .param("workspaceId", workspaceId)
                .query(Long.class)
                .single();
    }

    @Override
    public boolean softDelete(UUID attachmentId, UUID deletedBy, Instant deletedAt) {
        return jdbc.sql("UPDATE attachments SET deleted_at = :deletedAt, deleted_by = :deletedBy"
                        + " WHERE id = :id AND deleted_at IS NULL")
                .param("deletedAt", JdbcValues.utc(deletedAt))
                .param("deletedBy", deletedBy)
                .param("id", attachmentId)
                .update() == 1;
    }

    @Override
    public List<Attachment> softDeleteByComment(UUID taskId, UUID commentId, UUID deletedBy, Instant deletedAt) {
        List<Attachment> active = jdbc.sql("SELECT " + COLUMNS + " FROM attachments"
                        + " WHERE task_id = :taskId AND comment_id = :commentId AND deleted_at IS NULL"
                        + " ORDER BY created_at, id FOR UPDATE")
                .param("taskId", taskId)
                .param("commentId", commentId)
                .query((rs, rowNum) -> map(rs))
                .list();
        if (active.isEmpty()) {
            return List.of();
        }
        int updated = jdbc.sql("UPDATE attachments SET deleted_at = :deletedAt, deleted_by = :deletedBy"
                        + " WHERE id IN (:ids) AND deleted_at IS NULL")
                .param("deletedAt", JdbcValues.utc(deletedAt))
                .param("deletedBy", deletedBy)
                .param("ids", active.stream().map(Attachment::id).toList())
                .update();
        if (updated != active.size()) {
            throw new IllegalStateException("잠근 첨부의 삭제 수가 다르다: " + updated + " / " + active.size());
        }
        return active;
    }

    @Override
    public Set<String> activeAmong(Collection<String> storageKeys) {
        if (storageKeys.size() > MAX_BATCH) {
            throw new IllegalArgumentException("한 번에 묻는 저장 키는 " + MAX_BATCH + "개까지: " + storageKeys.size());
        }
        if (storageKeys.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("SELECT storage_key FROM attachments"
                        + " WHERE storage_key IN (:keys) AND deleted_at IS NULL")
                .param("keys", List.copyOf(new HashSet<>(storageKeys)))
                .query(String.class)
                .list());
    }

    @Override
    public boolean hasAnyRow() {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM attachments)").query(Boolean.class).single();
    }

    private static Attachment map(ResultSet rs) throws SQLException {
        return new Attachment(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "task_id"),
                JdbcValues.getUuid(rs, "comment_id"), JdbcValues.getUuid(rs, "uploaded_by"), rs.getString("file_name"),
                rs.getString("storage_key"), rs.getString("content_type"), rs.getLong("size_bytes"),
                rs.getBytes("sha256"), JdbcValues.getInstant(rs, "deleted_at"), JdbcValues.getUuid(rs, "deleted_by"),
                JdbcValues.getInstant(rs, "created_at"));
    }
}
