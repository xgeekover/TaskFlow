package com.taskflow.milestone.infrastructure.persistence;

import com.taskflow.milestone.application.port.MilestoneRepository;
import com.taskflow.milestone.domain.Milestone;
import com.taskflow.milestone.domain.MilestoneStatus;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code milestones} JDBC 어댑터 (스키마 명세 §2.30, V7). 잠그는 문장은 기본 키로 그 행만 읽는다(ADR-011 §3.4 ④ — 프로젝트의 다른
 * 마일스톤 행을 훑으며 잠그지 않는다). 개수는 {@code uq_milestones__project_id_id} 접두로 센다(§1.13).
 */
@Repository
public class JdbcMilestoneRepository implements MilestoneRepository {

    private static final String COLUMNS = """
            id, project_id, name, description, due_date, status, archived_at, version, created_at, updated_at""";

    private final JdbcClient jdbc;

    public JdbcMilestoneRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(Milestone milestone) {
        jdbc.sql("""
                INSERT INTO milestones (id, project_id, name, description, due_date, status, archived_at, version,
                                        created_at, updated_at)
                VALUES (:id, :projectId, :name, :description, :dueDate, :status, :archivedAt, :version, :createdAt,
                        :updatedAt)
                """)
                .param("id", milestone.id())
                .param("projectId", milestone.projectId())
                .param("name", milestone.name())
                .param("description", milestone.description())
                .param("dueDate", milestone.dueDate())
                .param("status", milestone.status().name())
                .param("archivedAt", JdbcValues.utc(milestone.archivedAt()))
                .param("version", milestone.version())
                .param("createdAt", JdbcValues.utc(milestone.createdAt()))
                .param("updatedAt", JdbcValues.utc(milestone.updatedAt()))
                .update();
    }

    @Override
    public Optional<UUID> findProjectId(UUID milestoneId) {
        return jdbc.sql("SELECT project_id FROM milestones WHERE id = :id")
                .param("id", milestoneId)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "project_id"))
                .optional();
    }

    @Override
    public Optional<Milestone> lockById(UUID projectId, UUID milestoneId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM milestones FORCE INDEX (PRIMARY)
                 WHERE id = :id AND project_id = :projectId
                 FOR UPDATE
                """)
                .param("id", milestoneId)
                .param("projectId", projectId)
                .query(JdbcMilestoneRepository::map)
                .optional();
    }

    @Override
    public List<Milestone> list(UUID projectId, boolean archived) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM milestones WHERE project_id = :projectId AND archived_at IS "
                        + (archived ? "NOT NULL" : "NULL") + " ORDER BY due_date, id")
                .param("projectId", projectId)
                .query(JdbcMilestoneRepository::map)
                .list();
    }

    @Override
    public int countActive(UUID projectId) {
        return jdbc.sql("SELECT COUNT(*) FROM milestones WHERE project_id = :projectId AND archived_at IS NULL")
                .param("projectId", projectId)
                .query(Integer.class)
                .single();
    }

    @Override
    public boolean update(Milestone milestone, long expectedVersion, Instant updatedAt) {
        return jdbc.sql("""
                UPDATE milestones
                   SET name = :name, description = :description, due_date = :dueDate, status = :status,
                       archived_at = :archivedAt, version = version + 1, updated_at = :updatedAt
                 WHERE id = :id AND project_id = :projectId AND version = :version
                """)
                .param("name", milestone.name())
                .param("description", milestone.description())
                .param("dueDate", milestone.dueDate())
                .param("status", milestone.status().name())
                .param("archivedAt", JdbcValues.utc(milestone.archivedAt()))
                .param("updatedAt", JdbcValues.utc(updatedAt))
                .param("id", milestone.id())
                .param("projectId", milestone.projectId())
                .param("version", expectedVersion)
                .update() == 1;
    }

    private static Milestone map(ResultSet rs, int rowNum) throws SQLException {
        return new Milestone(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "project_id"), rs.getString("name"),
                rs.getString("description"), JdbcValues.getLocalDate(rs, "due_date"),
                MilestoneStatus.valueOf(rs.getString("status")), JdbcValues.getInstant(rs, "archived_at"),
                rs.getLong("version"), JdbcValues.getInstant(rs, "created_at"),
                JdbcValues.getInstant(rs, "updated_at"));
    }
}
