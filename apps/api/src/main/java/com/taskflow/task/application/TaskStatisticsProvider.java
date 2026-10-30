package com.taskflow.task.application;

import com.taskflow.project.application.spi.ProjectTaskCounts;
import com.taskflow.project.application.spi.ProjectTaskStatistics;
import com.taskflow.task.application.port.TaskQueryRepository;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * 상향 조회 SPI {@link ProjectTaskStatistics} 의 구현(정확히 하나 — overview §3.3 T11·§4.2 E8) → 계약 {@code Project.taskCounts}.
 * 보관되지 않은 Task 를 프로젝트별·카테고리별로 센다(D-015 — 완료 판정은 카테고리만), 지연 = {@code dueDate < today}, 마감 임박 =
 * {@code today ≤ dueDate ≤ today + dueSoonDays}(D-026a, 설정 — 기본 3) — 둘 다 DONE·CANCELLED 제외, 동시에 참이 되지 않는다.
 *
 * <p>AR-15a: project 를 {@code spi} 패키지 밖으로 되부르지 않는다(자기 포트만 읽는다). 조회만, 호출자 트랜잭션 안에서.
 */
@Component
public class TaskStatisticsProvider implements ProjectTaskStatistics {

    private final TaskQueryRepository queries;
    private final TaskSettings settings;

    public TaskStatisticsProvider(TaskQueryRepository queries, TaskSettings settings) {
        this.queries = queries;
        this.settings = settings;
    }

    @Override
    public Map<UUID, ProjectTaskCounts> countsByProject(Collection<UUID> projectIds, LocalDate today) {
        if (projectIds.isEmpty()) {
            return Map.of();
        }
        return queries.countsByProject(projectIds, today, today.plusDays(settings.dueSoonDays()));
    }
}
