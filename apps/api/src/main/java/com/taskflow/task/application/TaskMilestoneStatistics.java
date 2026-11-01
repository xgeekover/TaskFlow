package com.taskflow.task.application;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Task ID 묶음별 {@code TaskCounts} — task 의 공개 application API (D-064: {@code Milestone.taskCounts} 는 task 가 센다). milestone
 * 은 마일스톤마다 연결된 Task ID 를 넘기고, 이 서비스가 {@code Project.taskCounts}·{@code Timeline.milestones[].taskCounts} 와 <b>같은
 * 판정식</b>({@link TaskCounting} — 집계 SQL 조각 하나)으로 센다 — 보관된 Task 제외(D-018), 완료 판정은 카테고리만(D-015), 지연·임박은
 * DONE·CANCELLED 제외이고 "오늘"은 <b>요청자의 시간대</b>(D-007·D-026a). milestone 은 identity 에 의존할 수 없으므로(AR-07 — milestone
 * → task·project·shared) 요청자 ID 를 받아 task 가 오늘을 정한다.
 *
 * <p>SQL 은 묶음 수와 무관하게 한 번(묶음의 합집합) + 시간대 조회 한 번이다(N+1 없음 — NFR-124, 셀 Task 가 없으면 둘 다 없다). 권한은
 * 호출자가 이미 확인했다 — 그래도 그 프로젝트의 Task 만 센다(다른 프로젝트의 ID 는 빠진다).
 */
@Service
public class TaskMilestoneStatistics {

    private final TaskCounting counting;

    TaskMilestoneStatistics(TaskCounting counting) {
        this.counting = counting;
    }

    /**
     * 묶음마다 집계한다.
     *
     * @param viewerId  요청한 사용자 — 지연·임박의 "오늘"을 그 사람의 시간대로 정한다
     * @param projectId 묶음의 Task 가 속한 프로젝트(호출자가 접근을 확인했다)
     * @param groups    묶음 키(마일스톤 ID 등) → Task ID. 한 Task 가 여러 묶음에 있어도 각 묶음에서 센다
     * @return {@code groups} 의 모든 키에 값이 있다(Task 가 없거나 전부 보관이면 {@link TaskMilestoneCounts#NONE})
     */
    @Transactional(readOnly = true)
    public Map<UUID, TaskMilestoneCounts> countsByGroup(UUID viewerId, UUID projectId,
            Map<UUID, ? extends Collection<UUID>> groups) {
        return counting.byGroup(projectId, groups, () -> counting.today(viewerId));
    }

    /** 묶음 하나 — {@link #countsByGroup} 의 단건 형태. */
    @Transactional(readOnly = true)
    public TaskMilestoneCounts counts(UUID viewerId, UUID projectId, Collection<UUID> taskIds) {
        UUID key = new UUID(0, 0);
        return countsByGroup(viewerId, projectId, Map.of(key, taskIds)).get(key);
    }
}
