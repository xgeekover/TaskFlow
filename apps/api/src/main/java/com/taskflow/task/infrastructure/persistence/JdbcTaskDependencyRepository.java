package com.taskflow.task.infrastructure.persistence;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.task.application.port.TaskDependencyRepository;
import com.taskflow.task.domain.DependencyGraph;
import com.taskflow.task.domain.DependencyType;
import com.taskflow.task.domain.TaskDependency;
import com.taskflow.workflow.domain.StatusCategory;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code task_dependencies} JDBC 어댑터 (스키마 명세 §2.18) — 쓰기는 이 테이블만(W1). 두 Task 의 표시 정보는 같은 모듈의
 * {@code tasks} 를 조인해 한 문장으로 읽는다(N+1 없음). 잠그지 않는다 — 추가·삭제의 직렬화는 서비스의 프로젝트 행 배타 잠금이 맡는다.
 *
 * <p>Task 하나의 의존성은 선행 쪽·후행 쪽 인덱스({@code ix_task_dependencies__project_id_predecessor_task_id}·
 * {@code …_successor_task_id})를 각각 타도록 {@code UNION ALL} 로 읽는다(자기 참조는 CHECK 로 없으니 겹치지 않는다). 여러 Task 에 닿는
 * 간선({@link #edgesTouching})은 한 간선이 두 갈래에 모두 나올 수 있어 {@code UNION}(중복 제거 — 같은 쌍은 UNIQUE 라 간선 하나 = 쌍 하나)
 * 이다. 순환 판정의 한 단계({@link #successorsOf})는 선행 쪽 인덱스로 그 Task 들의 간선만 읽는다 — Task 당 의존성 100(D-049)이 한 키의
 * 행 수를 묶어 인덱스 통계가 뭉개지지 않는다(NULL 묶음이 없다).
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
    public List<DependencyGraph.Edge> edgesTouching(UUID projectId, Collection<UUID> taskIds) {
        if (taskIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT predecessor_task_id, successor_task_id FROM task_dependencies
                 WHERE project_id = :projectId AND predecessor_task_id IN (:ids)
                UNION
                SELECT predecessor_task_id, successor_task_id FROM task_dependencies
                 WHERE project_id = :projectId AND successor_task_id IN (:ids)
                """)
                .param("projectId", projectId)
                .param("ids", List.copyOf(new LinkedHashSet<>(taskIds)))
                .query((rs, rowNum) -> edge(rs))
                .list();
    }

    @Override
    public Set<UUID> successorsOf(UUID projectId, Collection<UUID> predecessorIds) {
        Set<UUID> successors = new LinkedHashSet<>();
        if (predecessorIds.isEmpty()) {
            return successors;
        }
        jdbc.sql("""
                SELECT DISTINCT successor_task_id FROM task_dependencies
                 WHERE project_id = :projectId AND predecessor_task_id IN (:ids)
                """)
                .param("projectId", projectId)
                .param("ids", List.copyOf(predecessorIds))
                .query((ResultSet rs) -> {
                    successors.add(JdbcValues.getUuid(rs, "successor_task_id"));
                });
        return successors;
    }

    @Override
    public List<DependencyGraph.Edge> edgesOf(UUID projectId) {
        return jdbc.sql("SELECT predecessor_task_id, successor_task_id FROM task_dependencies WHERE project_id = :projectId")
                .param("projectId", projectId)
                .query((rs, rowNum) -> edge(rs))
                .list();
    }

    /**
     * 양끝이 응답 Task 묶음 안인 간선을 {@code id} 순으로 {@code limit} 건까지 — 걸러진 행만 앱으로 온다(타임라인 응답 상한, D-069). 같은
     * ID 묶음을 선행·후행 조건에 함께 쓴다. 선행 쪽 인덱스를 {@code FORCE INDEX} 로 고정한다: 힌트가 없으면 옵티마이저가
     * {@code ORDER BY id LIMIT} 을 보고 기본 키 순서로 테이블을 훑다가 {@code limit} 건에서 멈추는 계획을 고를 수 있는데(실측 — 간선이
     * 거의 한 프로젝트 것인 테이블), 여러 프로젝트가 섞인 테이블에서 맞는 간선이 적으면 그 계획은 테이블 전체를 훑는다. 고정하면 일은 그
     * 프로젝트의 응답 Task 가 선행인 간선 수(Task 2,000 × Task 당 100 의 절반 이하)로 묶인다 — 통계와 무관하다.
     */
    @Override
    public List<TaskDependency> listAmong(UUID projectId, Collection<UUID> taskIds, int limit) {
        if (taskIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT " + COLUMNS + """
                  FROM task_dependencies FORCE INDEX (ix_task_dependencies__project_id_predecessor_task_id)
                 WHERE project_id = :projectId AND predecessor_task_id IN (:ids) AND successor_task_id IN (:ids)
                 ORDER BY id
                 LIMIT :limit
                """)
                .param("projectId", projectId)
                .param("ids", List.copyOf(taskIds))
                .param("limit", limit)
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

    private static DependencyGraph.Edge edge(ResultSet rs) throws SQLException {
        return new DependencyGraph.Edge(JdbcValues.getUuid(rs, "predecessor_task_id"),
                JdbcValues.getUuid(rs, "successor_task_id"));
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
