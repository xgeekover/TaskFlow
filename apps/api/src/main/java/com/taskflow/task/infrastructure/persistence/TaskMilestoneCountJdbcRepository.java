package com.taskflow.task.infrastructure.persistence;

import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.task.application.port.TaskMilestoneCountRepository;
import com.taskflow.workflow.domain.StatusCategory;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@link TaskMilestoneCountRepository} JDBC 어댑터 — {@code tasks} 만 읽는다(task 소유 테이블, 상위 모듈 테이블 조인 없음 — overview
 * §3.4 R1). 지연·임박 식은 {@code JdbcTaskQueryRepository.countsByProject} 의 {@code SUM(...)} 안의 식과 글자 그대로 같다 — 이 문장은
 * 그 식을 Task 마다 내고, 묶음별 합은 application 이 한다(묶음 = 마일스톤의 연결 Task — task 는 {@code milestone_tasks} 를 조인할 수
 * 없다, D-064). {@code due_date} 가 NULL 이면 식이 NULL 이고 false 로 읽힌다({@code SUM} 이 NULL 을 건너뛰는 것과 같은 결과).
 *
 * <p>이름이 {@code Jdbc…} 가 아니라 {@code TaskMilestone…} 로 시작하는 것은 P5-T01 과의 파일 소유 구분 때문이다(P5-T02 작업 지시) —
 * 2단계에서 {@code JdbcTaskQueryRepository} 로 합치거나 이름을 맞춘다.
 */
@Repository
public class TaskMilestoneCountJdbcRepository implements TaskMilestoneCountRepository {

    private final JdbcClient jdbc;

    public TaskMilestoneCountJdbcRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<UUID, CountFlags> countFlags(UUID projectId, Collection<UUID> taskIds, LocalDate today,
            LocalDate dueSoonUntil) {
        Map<UUID, CountFlags> flags = new HashMap<>();
        if (taskIds.isEmpty()) {
            return flags;
        }
        jdbc.sql("""
                SELECT id, status_category,
                       (status_category IN ('NOT_STARTED', 'IN_PROGRESS') AND due_date < :today) AS overdue,
                       (status_category IN ('NOT_STARTED', 'IN_PROGRESS')
                           AND due_date BETWEEN :today AND :dueSoonUntil) AS due_soon
                  FROM tasks
                 WHERE project_id = :projectId AND id IN (:ids) AND archived_at IS NULL
                """)
                .param("projectId", projectId)
                .param("ids", List.copyOf(taskIds))
                .param("today", today)
                .param("dueSoonUntil", dueSoonUntil)
                .query((ResultSet rs) -> {
                    flags.put(JdbcValues.getUuid(rs, "id"), new CountFlags(
                            StatusCategory.valueOf(rs.getString("status_category")), rs.getBoolean("overdue"),
                            rs.getBoolean("due_soon")));
                });
        return flags;
    }
}
