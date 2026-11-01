package com.taskflow.task.infrastructure.persistence;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.task.application.port.TaskDependencyRepository;
import com.taskflow.task.domain.DependencyType;
import com.taskflow.task.domain.TaskDependency;
import com.taskflow.workflow.domain.StatusCategory;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code task_dependencies} JDBC 어댑터 (스키마 명세 §2.18) — 쓰기는 이 테이블만(W1). 두 Task 의 표시 정보는 같은 모듈의
 * {@code tasks} 를 조인해 한 문장으로 읽는다(N+1 없음). 잠그지 않는다 — 추가의 직렬화는 서비스의 프로젝트 행 배타 잠금이 맡는다.
 *
 * <p>Task 하나의 의존성은 선행 쪽·후행 쪽 인덱스({@code ix_task_dependencies__project_id_predecessor_task_id}·
 * {@code …_successor_task_id})를 각각 타도록 {@code UNION ALL} 로 읽는다(자기 참조는 CHECK 로 없으니 겹치지 않는다).
 */
@Repository
public class JdbcTaskDependencyRepository implements TaskDependencyRepository {

    /** 같은 쌍 — 서비스가 잠금 뒤 먼저 판정하므로 정상 경로에서는 걸리지 않는 최후 방어선(ADR-009 §3.2 ⑦). */
    static final String PAIR_UNIQUE = "uq_task_dependencies__predecessor_task_id_successor_task_id";

    private static final String COLUMNS = "id, project_id, predecessor_task_id, successor_task_id, type, created_by, created_at";

    private static final String ROW_SELECT = """
            SELECT d.id, d.type, d.created_at,
                   p.id AS p_id, p.title AS p_title, p.status_category AS p_category, p.archived_at AS p_archived_at,
                   p.start_date AS p_start_date, p.due_date AS p_due_date,
                   s.id AS s_id, s.title AS s_title, s.status_category AS s_category, s.archived_at AS s_archived_at,
                   s.start_date AS s_start_date, s.due_date AS s_due_date
              FROM task_dependencies d
              JOIN tasks p ON p.project_id = d.project_id AND p.id = d.predecessor_task_id
              JOIN tasks s ON s.project_id = d.project_id AND s.id = d.successor_task_id
            """;

    private final JdbcClient jdbc;

    public JdbcTaskDependencyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<TaskDependency> listByProject(UUID projectId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM task_dependencies WHERE project_id = :projectId ORDER BY id")
                .param("projectId", projectId)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public List<DependencyRow> listByTask(UUID projectId, UUID taskId) {
        return jdbc.sql(ROW_SELECT + " WHERE d.project_id = :projectId AND d.predecessor_task_id = :taskId"
                        + " UNION ALL "
                        + ROW_SELECT + " WHERE d.project_id = :projectId AND d.successor_task_id = :taskId"
                        + " ORDER BY id")
                .param("projectId", projectId)
                .param("taskId", taskId)
                .query((rs, rowNum) -> mapRow(rs))
                .list();
    }

    @Override
    public Optional<DependencyRow> findForTask(UUID projectId, UUID taskId, UUID dependencyId) {
        return jdbc.sql(ROW_SELECT + """
                 WHERE d.id = :id AND d.project_id = :projectId
                   AND (d.predecessor_task_id = :taskId OR d.successor_task_id = :taskId)
                """)
                .param("id", dependencyId)
                .param("projectId", projectId)
                .param("taskId", taskId)
                .query((rs, rowNum) -> mapRow(rs))
                .optional();
    }

    @Override
    public void insert(TaskDependency dependency) {
        try {
            jdbc.sql("INSERT INTO task_dependencies (" + COLUMNS + """
                    ) VALUES (:id, :projectId, :predecessorTaskId, :successorTaskId, :type, :createdBy, :createdAt)
                    """)
                    .param("id", dependency.id())
                    .param("projectId", dependency.projectId())
                    .param("predecessorTaskId", dependency.predecessorTaskId())
                    .param("successorTaskId", dependency.successorTaskId())
                    .param("type", dependency.type().name())
                    .param("createdBy", dependency.createdBy())
                    .param("createdAt", JdbcValues.utc(dependency.createdAt()))
                    .update();
        } catch (DataIntegrityViolationException e) {
            String message = e.getMostSpecificCause().getMessage();
            if (message != null && message.contains(PAIR_UNIQUE)) {
                throw new DomainException(ErrorCode.DEPENDENCY_ALREADY_EXISTS,
                        ErrorCode.DEPENDENCY_ALREADY_EXISTS.defaultDetail());
            }
            throw e;
        }
    }

    @Override
    public boolean delete(UUID projectId, UUID dependencyId) {
        return jdbc.sql("DELETE FROM task_dependencies WHERE id = :id AND project_id = :projectId")
                .param("id", dependencyId)
                .param("projectId", projectId)
                .update() == 1;
    }

    private static TaskDependency map(ResultSet rs) throws SQLException {
        return new TaskDependency(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "project_id"),
                JdbcValues.getUuid(rs, "predecessor_task_id"), JdbcValues.getUuid(rs, "successor_task_id"),
                DependencyType.valueOf(rs.getString("type")), JdbcValues.getUuid(rs, "created_by"),
                JdbcValues.getInstant(rs, "created_at"));
    }

    private static DependencyRow mapRow(ResultSet rs) throws SQLException {
        return new DependencyRow(JdbcValues.getUuid(rs, "id"), DependencyType.valueOf(rs.getString("type")),
                end(rs, "p_"), end(rs, "s_"), JdbcValues.getInstant(rs, "created_at"));
    }

    private static End end(ResultSet rs, String prefix) throws SQLException {
        return new End(JdbcValues.getUuid(rs, prefix + "id"), rs.getString(prefix + "title"),
                StatusCategory.valueOf(rs.getString(prefix + "category")), JdbcValues.getInstant(rs, prefix + "archived_at"),
                JdbcValues.getLocalDate(rs, prefix + "start_date"), JdbcValues.getLocalDate(rs, prefix + "due_date"));
    }
}
