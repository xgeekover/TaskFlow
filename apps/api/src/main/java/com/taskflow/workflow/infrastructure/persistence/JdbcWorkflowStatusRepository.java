package com.taskflow.workflow.infrastructure.persistence;

import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.workflow.application.port.WorkflowStatusRepository;
import com.taskflow.workflow.domain.StatusCategory;
import com.taskflow.workflow.domain.WorkflowStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code workflow_statuses} JDBC 어댑터 (스키마 명세 §2.14). 생성 컬럼 {@code default_marker} 는 쓰지 않고(DB 가 계산) 부분 유니크로
 * "기본 최대 1개"를 DB 가 강제한다. 공유 잠금은 {@code LOCK IN SHARE MODE}(MariaDB 12.3 은 {@code FOR SHARE} 를 거부 — D-052).
 *
 * <p>잠그는 문장은 <b>잠글 행만 읽는 계획</b>이어야 한다(ADR-011 §3.4 ④) — 프로젝트의 상태 행을 {@code project_id} 접두로 훑으며 잠그는
 * 계획은 무관한 상태 행의 배타 잠금(다른 상태의 수정·보관)을 기다린다(D-059). 그래서 단건 잠금은 기본 키({@code id}) 또는 유일 키
 * ({@code (project_id, default_marker)}) 의 전체 값으로 찾는다.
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
    public Optional<UUID> findProjectId(UUID statusId) {
        return jdbc.sql("SELECT project_id FROM workflow_statuses WHERE id = :id")
                .param("id", statusId)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "project_id"))
                .optional();
    }

    @Override
    public Optional<WorkflowStatus> lockById(UUID projectId, UUID statusId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM workflow_statuses FORCE INDEX (PRIMARY)
                 WHERE id = :id AND project_id = :projectId
                 FOR UPDATE
                """)
                .param("id", statusId)
                .param("projectId", projectId)
                .query(JdbcWorkflowStatusRepository::map)
                .optional();
    }

    /**
     * 기본 키 한 행만 공유 잠금한다({@code FORCE INDEX (PRIMARY)} — {@link #lockById} 와 같은 이유로 잠금 집합을 비용 계산에 맡기지 않는다,
     * D-061). 잠근 뒤에 {@code project_id}·{@code archived_at} 으로 거르므로 호출자가 소속을 먼저 확인한다(포트 설명 — D-071).
     */
    @Override
    public Optional<WorkflowStatus> findActiveForShare(UUID projectId, UUID statusId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM workflow_statuses FORCE INDEX (PRIMARY)
                 WHERE id = :id AND project_id = :projectId AND archived_at IS NULL
                 LOCK IN SHARE MODE
                """)
                .param("projectId", projectId)
                .param("id", statusId)
                .query(JdbcWorkflowStatusRepository::map)
                .optional();
    }

    /**
     * D-059: 유일 키 {@code uq_workflow_statuses__project_id_default_marker} 의 전체 값({@code project_id}, {@code default_marker = 1})
     * 으로 찾아 <b>기본 상태 한 행만</b> 공유 잠금한다. 옛 조건 {@code is_default = 1} 은 그 인덱스를 쓸 수 없어 {@code project_id} 접두로
     * 프로젝트의 상태 행을 모두 공유 잠금하며 훑었고, 다른 상태 행이 배타 잠금된 동안(상태 수정·보관) 기다렸다
     * ({@code StatusArchiveRaceIntegrationTest#taskWritesLockOnlyTheStatusRowsTheyNameNotOtherStatusRows}). {@code default_marker} 는
     * {@code IF(is_default = 1, 1, NULL)} 생성 컬럼이라 뜻은 같다.
     */
    @Override
    public Optional<WorkflowStatus> findDefaultForShare(UUID projectId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM workflow_statuses FORCE INDEX (uq_workflow_statuses__project_id_default_marker)
                 WHERE project_id = :projectId AND default_marker = 1 AND archived_at IS NULL
                 LOCK IN SHARE MODE
                """)
                .param("projectId", projectId)
                .query(JdbcWorkflowStatusRepository::map)
                .optional();
    }

    @Override
    public boolean update(WorkflowStatus status, long expectedVersion, Instant updatedAt) {
        return jdbc.sql("""
                UPDATE workflow_statuses
                   SET name_ko = :nameKo, name_en = :nameEn, color = :color, position = :position,
                       is_default = :isDefault, archived_at = :archivedAt, version = version + 1,
                       updated_at = :updatedAt
                 WHERE id = :id AND project_id = :projectId AND version = :version
                """)
                .param("nameKo", status.nameKo())
                .param("nameEn", status.nameEn())
                .param("color", status.color())
                .param("position", status.position())
                .param("isDefault", status.isDefault())
                .param("archivedAt", JdbcValues.utc(status.archivedAt()))
                .param("updatedAt", JdbcValues.utc(updatedAt))
                .param("id", status.id())
                .param("projectId", status.projectId())
                .param("version", expectedVersion)
                .update() == 1;
    }

    @Override
    public void updatePositions(UUID projectId, Map<UUID, Integer> positions) {
        positions.forEach((id, position) -> jdbc.sql("""
                        UPDATE workflow_statuses SET position = :position WHERE id = :id AND project_id = :projectId
                        """)
                .param("position", position)
                .param("id", id)
                .param("projectId", projectId)
                .update());
    }

    private static WorkflowStatus map(ResultSet rs, int rowNum) throws SQLException {
        return new WorkflowStatus(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "project_id"),
                StatusCategory.valueOf(rs.getString("category")), rs.getString("name_ko"), rs.getString("name_en"),
                rs.getInt("position"), rs.getString("color"), rs.getBoolean("is_default"),
                JdbcValues.getInstant(rs, "archived_at"), rs.getLong("version"), JdbcValues.getInstant(rs, "created_at"),
                JdbcValues.getInstant(rs, "updated_at"));
    }
}
