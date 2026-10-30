package com.taskflow.workflow.infrastructure.persistence;

import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.workflow.application.port.WorkflowStatusRepository;
import com.taskflow.workflow.domain.StatusCategory;
import com.taskflow.workflow.domain.WorkflowStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code workflow_statuses} JDBC 어댑터 (스키마 명세 §2.14). 생성 컬럼 {@code default_marker} 는 쓰지 않고(DB 가 계산) 부분 유니크로
 * "기본 최대 1개"를 DB 가 강제한다. 공유 잠금은 {@code LOCK IN SHARE MODE}(MariaDB 12.3 은 {@code FOR SHARE} 를 거부 — D-052).
 */
@Repository
public class JdbcWorkflowStatusRepository implements WorkflowStatusRepository {

    private static final String COLUMNS = """
            id, project_id, category, name_ko, name_en, position, color, is_default, archived_at, version, created_at,
            updated_at""";

    private final JdbcClient jdbc;

    public JdbcWorkflowStatusRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(WorkflowStatus status) {
        jdbc.sql("""
                INSERT INTO workflow_statuses (id, project_id, category, name_ko, name_en, position, color, is_default,
                                               archived_at, version, created_at, updated_at)
                VALUES (:id, :projectId, :category, :nameKo, :nameEn, :position, :color, :isDefault, :archivedAt,
                        :version, :createdAt, :updatedAt)
                """)
                .param("id", status.id())
                .param("projectId", status.projectId())
                .param("category", status.category().name())
                .param("nameKo", status.nameKo())
                .param("nameEn", status.nameEn())
                .param("position", status.position())
                .param("color", status.color())
                .param("isDefault", status.isDefault())
                .param("archivedAt", JdbcValues.utc(status.archivedAt()))
                .param("version", status.version())
                .param("createdAt", JdbcValues.utc(status.createdAt()))
                .param("updatedAt", JdbcValues.utc(status.updatedAt()))
                .update();
    }

    @Override
    public List<WorkflowStatus> list(UUID projectId, boolean includeArchived) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM workflow_statuses WHERE project_id = :projectId"
                        + (includeArchived ? "" : " AND archived_at IS NULL")
                        + " ORDER BY archived_at IS NOT NULL, position, id")
                .param("projectId", projectId)
                .query(JdbcWorkflowStatusRepository::map)
                .list();
    }

    @Override
    public Optional<WorkflowStatus> findActiveForShare(UUID projectId, UUID statusId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM workflow_statuses
                 WHERE project_id = :projectId AND id = :id AND archived_at IS NULL
                 LOCK IN SHARE MODE
                """)
                .param("projectId", projectId)
                .param("id", statusId)
                .query(JdbcWorkflowStatusRepository::map)
                .optional();
    }

    @Override
    public Optional<WorkflowStatus> findDefaultForShare(UUID projectId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM workflow_statuses
                 WHERE project_id = :projectId AND is_default = 1 AND archived_at IS NULL
                 LOCK IN SHARE MODE
                """)
                .param("projectId", projectId)
                .query(JdbcWorkflowStatusRepository::map)
                .optional();
    }

    private static WorkflowStatus map(ResultSet rs, int rowNum) throws SQLException {
        return new WorkflowStatus(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "project_id"),
                StatusCategory.valueOf(rs.getString("category")), rs.getString("name_ko"), rs.getString("name_en"),
                rs.getInt("position"), rs.getString("color"), rs.getBoolean("is_default"),
                JdbcValues.getInstant(rs, "archived_at"), rs.getLong("version"), JdbcValues.getInstant(rs, "created_at"),
                JdbcValues.getInstant(rs, "updated_at"));
    }
}
