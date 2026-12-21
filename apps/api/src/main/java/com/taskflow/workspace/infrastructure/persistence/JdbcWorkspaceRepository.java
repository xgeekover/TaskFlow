package com.taskflow.workspace.infrastructure.persistence;

import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceAttachmentSettings;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceView;
import com.taskflow.workspace.application.port.WorkspaceRepository;
import com.taskflow.workspace.domain.Workspace;
import com.taskflow.workspace.domain.WorkspaceRole;
import com.taskflow.workspace.domain.WorkspaceType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@code workspaces} JDBC 어댑터 (스키마 명세 §2.6). 생성 컬럼 {@code personal_owner_id} 는 쓰지 않고 읽기만 한다. */
@Repository
public class JdbcWorkspaceRepository implements WorkspaceRepository {

    /** 워크스페이스 표현 + 요청자의 역할 + 구성원 수(구성원 수는 PK 접두 인덱스로 센다). */
    private static final String VIEW_SELECT = """
            SELECT w.id, w.type, w.name, w.description, w.attachment_max_file_size_bytes, w.attachment_quota_bytes,
                   w.version, w.created_at, w.updated_at, m.role AS my_role,
                   (SELECT COUNT(*) FROM workspace_members c WHERE c.workspace_id = w.id) AS member_count
              FROM workspace_members m
              JOIN workspaces w ON w.id = m.workspace_id
            """;

    private final JdbcClient jdbc;

    public JdbcWorkspaceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(Workspace workspace) {
        jdbc.sql("""
                INSERT INTO workspaces (id, type, name, description, created_by, archived_at, version, created_at,
                                        updated_at)
                VALUES (:id, :type, :name, :description, :createdBy, NULL, :version, :createdAt, :updatedAt)
                """)
                .param("id", workspace.id())
                .param("type", workspace.type().name())
                .param("name", workspace.name())
                .param("description", workspace.description())
                .param("createdBy", workspace.createdBy())
                .param("version", workspace.version())
                .param("createdAt", JdbcValues.utc(workspace.createdAt()))
                .param("updatedAt", JdbcValues.utc(workspace.updatedAt()))
                .update();
    }

    @Override
    public Optional<Workspace> findById(UUID id) {
        return jdbc.sql("""
                SELECT id, type, name, description, attachment_max_file_size_bytes, attachment_quota_bytes, created_by,
                       version, created_at, updated_at
                  FROM workspaces WHERE id = :id
                """)
                .param("id", id)
                .query((rs, rowNum) -> new Workspace(JdbcValues.getUuid(rs, "id"), WorkspaceType.valueOf(rs.getString("type")),
                        rs.getString("name"), rs.getString("description"), nullableLong(rs, "attachment_max_file_size_bytes"),
                        nullableLong(rs, "attachment_quota_bytes"), JdbcValues.getUuid(rs, "created_by"),
                        rs.getLong("version"), JdbcValues.getInstant(rs, "created_at"),
                        JdbcValues.getInstant(rs, "updated_at")))
                .optional();
    }

    @Override
    public boolean lockById(UUID id) {
        return jdbc.sql("SELECT id FROM workspaces WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "id"))
                .optional()
                .isPresent();
    }

    @Override
    public boolean lockForShareById(UUID id) {
        return jdbc.sql("SELECT id FROM workspaces WHERE id = :id LOCK IN SHARE MODE")
                .param("id", id)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "id"))
                .optional()
                .isPresent();
    }

    @Override
    public boolean update(UUID id, String name, String description, Long attachmentMaxFileSizeBytes,
            Long attachmentQuotaBytes, long expectedVersion, Instant updatedAt) {
        return jdbc.sql("""
                UPDATE workspaces
                   SET name = :name, description = :description,
                       attachment_max_file_size_bytes = :maxFileSize, attachment_quota_bytes = :quota,
                       version = version + 1, updated_at = :updatedAt
                 WHERE id = :id AND version = :version
                """)
                .param("name", name)
                .param("description", description)
                .param("maxFileSize", attachmentMaxFileSizeBytes)
                .param("quota", attachmentQuotaBytes)
                .param("updatedAt", JdbcValues.utc(updatedAt))
                .param("id", id)
                .param("version", expectedVersion)
                .update() == 1;
    }

    @Override
    public OptionalLong findVersion(UUID id) {
        return jdbc.sql("SELECT version FROM workspaces WHERE id = :id")
                .param("id", id)
                .query(Long.class)
                .optional()
                .map(OptionalLong::of)
                .orElse(OptionalLong.empty());
    }

    @Override
    public Optional<WorkspaceAttachmentSettings> findAttachmentSettings(UUID id) {
        return jdbc.sql("SELECT attachment_max_file_size_bytes, attachment_quota_bytes FROM workspaces WHERE id = :id")
                .param("id", id)
                .query((rs, rowNum) -> new WorkspaceAttachmentSettings(nullableLong(rs, "attachment_max_file_size_bytes"),
                        nullableLong(rs, "attachment_quota_bytes")))
                .optional();
    }

    @Override
    public List<WorkspaceView> findAllForMember(UUID userId) {
        return jdbc.sql(VIEW_SELECT + """
                 WHERE m.user_id = :userId
                 ORDER BY CASE WHEN w.type = 'PERSONAL' THEN 0 ELSE 1 END, w.name, w.id
                """)
                .param("userId", userId)
                .query(JdbcWorkspaceRepository::mapView)
                .list();
    }

    @Override
    public Optional<WorkspaceView> findForMember(UUID workspaceId, UUID userId) {
        return jdbc.sql(VIEW_SELECT + " WHERE m.workspace_id = :workspaceId AND m.user_id = :userId")
                .param("workspaceId", workspaceId)
                .param("userId", userId)
                .query(JdbcWorkspaceRepository::mapView)
                .optional();
    }

    @Override
    public Optional<UUID> findPersonalWorkspaceId(UUID userId) {
        return jdbc.sql("SELECT id FROM workspaces WHERE personal_owner_id = :userId")
                .param("userId", userId)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "id"))
                .optional();
    }

    private static WorkspaceView mapView(ResultSet rs, int rowNum) throws SQLException {
        return new WorkspaceView(JdbcValues.getUuid(rs, "id"), WorkspaceType.valueOf(rs.getString("type")),
                rs.getString("name"), rs.getString("description"), WorkspaceRole.valueOf(rs.getString("my_role")),
                rs.getInt("member_count"), nullableLong(rs, "attachment_max_file_size_bytes"),
                nullableLong(rs, "attachment_quota_bytes"), rs.getLong("version"), JdbcValues.getInstant(rs, "created_at"),
                JdbcValues.getInstant(rs, "updated_at"));
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
