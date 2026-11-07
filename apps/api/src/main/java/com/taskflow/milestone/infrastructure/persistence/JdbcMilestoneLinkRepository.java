package com.taskflow.milestone.infrastructure.persistence;

import com.taskflow.milestone.application.port.MilestoneLinkRepository;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code milestone_tasks} JDBC 어댑터 (스키마 명세 §2.31, V7). 기본 키 {@code (task_id)} = Task 당 마일스톤 1개(D-023), 같은 프로젝트는
 * 복합 FK 두 개가 강제한다(D-019 — 최후 방어선). 읽기는 {@code ix_milestone_tasks__project_id_milestone_id}·기본 키로 한다. 마일스톤
 * 이름이 필요한 조회는 자기 모듈의 {@code milestones} 와만 조인한다(상위·하위 모듈 테이블을 읽지 않는다).
 */
@Repository
public class JdbcMilestoneLinkRepository implements MilestoneLinkRepository {

    private final JdbcClient jdbc;

    public JdbcMilestoneLinkRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(UUID projectId, UUID milestoneId, UUID taskId, Instant createdAt) {
        try {
            jdbc.sql("""
                    INSERT INTO milestone_tasks (task_id, milestone_id, project_id, created_at)
                    VALUES (:taskId, :milestoneId, :projectId, :createdAt)
                    """)
                    .param("taskId", taskId)
                    .param("milestoneId", milestoneId)
                    .param("projectId", projectId)
                    .param("createdAt", JdbcValues.utc(createdAt))
                    .update();
        } catch (DataIntegrityViolationException e) {
            // 호출자가 Task 행을 잠근 뒤 연결을 다시 읽으므로 정상 경로에서는 오지 않는다 — 잠금을 거치지 않은 경쟁의 최후 방어선
            // (기본 키 = 그 Task 에 이미 연결이 있다, D-064·NFR-043: 500 이 아니라 409). 원인 메시지는 남기지 않는다(값이 들어 있다).
            if (violatesPrimaryKey(e)) {
                throw new DomainException(ErrorCode.TASK_ALREADY_IN_MILESTONE,
                        ErrorCode.TASK_ALREADY_IN_MILESTONE.defaultDetail());
            }
            throw e;
        }
    }

    @Override
    public boolean delete(UUID projectId, UUID milestoneId, UUID taskId) {
        return jdbc.sql("""
                DELETE FROM milestone_tasks WHERE task_id = :taskId AND milestone_id = :milestoneId AND project_id = :projectId
                """)
                .param("taskId", taskId)
                .param("milestoneId", milestoneId)
                .param("projectId", projectId)
                .update() == 1;
    }

    @Override
    public Map<UUID, UUID> milestoneIdsOfTasks(UUID projectId, Collection<UUID> taskIds) {
        Map<UUID, UUID> linked = new HashMap<>();
        if (taskIds.isEmpty()) {
            return linked;
        }
        jdbc.sql("""
                SELECT task_id, milestone_id FROM milestone_tasks
                 WHERE task_id IN (:taskIds) AND project_id = :projectId
                """)
                .param("taskIds", List.copyOf(taskIds))
                .param("projectId", projectId)
                .query((ResultSet rs) -> {
                    linked.put(JdbcValues.getUuid(rs, "task_id"), JdbcValues.getUuid(rs, "milestone_id"));
                });
        return linked;
    }

    @Override
    public Set<UUID> taskIdsOf(UUID projectId, UUID milestoneId) {
        return new LinkedHashSet<>(jdbc.sql("""
                SELECT task_id FROM milestone_tasks
                 WHERE project_id = :projectId AND milestone_id = :milestoneId
                 ORDER BY task_id
                """)
                .param("projectId", projectId)
                .param("milestoneId", milestoneId)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "task_id"))
                .list());
    }

    @Override
    public Map<UUID, Set<UUID>> taskIdsByMilestone(UUID projectId, Collection<UUID> milestoneIds) {
        Map<UUID, Set<UUID>> linked = new LinkedHashMap<>();
        if (milestoneIds.isEmpty()) {
            return linked;
        }
        jdbc.sql("""
                SELECT milestone_id, task_id FROM milestone_tasks
                 WHERE project_id = :projectId AND milestone_id IN (:milestoneIds)
                 ORDER BY milestone_id, task_id
                """)
                .param("projectId", projectId)
                .param("milestoneIds", List.copyOf(milestoneIds))
                .query((ResultSet rs) -> {
                    linked.computeIfAbsent(JdbcValues.getUuid(rs, "milestone_id"), id -> new LinkedHashSet<>())
                            .add(JdbcValues.getUuid(rs, "task_id"));
                });
        return linked;
    }

    /**
     * 기본 키 {@code (task_id)} 로 고정한다(D-069·D-071 "통계에 기대지 않는다"): 묶음이 {@code eq_range_index_dive_limit}(200)을 넘으면
     * 옵티마이저가 통계로 비용을 매겨 {@code milestone_tasks} 인덱스 전체({@code type=index} — 모든 테넌트의 연결)를 훑고 정렬했다
     * (DEF-20261107-02 — 대표 규모 보드·타임라인의 응답 Task 2,000개에서 5,692행). 고정하면 읽는 행 = 묶음의 ID 수이고 {@code task_id}
     * 순이라 정렬도 없다.
     */
    @Override
    public Map<UUID, LinkedMilestone> milestonesOfTasks(Collection<UUID> taskIds) {
        Map<UUID, LinkedMilestone> linked = new LinkedHashMap<>();
        if (taskIds.isEmpty()) {
            return linked;
        }
        jdbc.sql("""
                SELECT mt.task_id, m.id, m.name
                  FROM milestone_tasks mt FORCE INDEX (PRIMARY)
                  JOIN milestones m ON m.project_id = mt.project_id AND m.id = mt.milestone_id
                 WHERE mt.task_id IN (:taskIds)
                 ORDER BY mt.task_id
                """)
                .param("taskIds", List.copyOf(taskIds))
                .query((ResultSet rs) -> {
                    linked.put(JdbcValues.getUuid(rs, "task_id"),
                            new LinkedMilestone(JdbcValues.getUuid(rs, "id"), rs.getString("name")));
                });
        return linked;
    }

    /** MariaDB 1062 "Duplicate entry '…' for key 'PRIMARY'" — {@code milestone_tasks} 의 유일 제약은 기본 키뿐이다. */
    static boolean violatesPrimaryKey(DataIntegrityViolationException e) {
        String message = e.getMostSpecificCause().getMessage();
        return message != null && message.contains("Duplicate entry") && message.contains("PRIMARY");
    }
}
