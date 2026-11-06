package com.taskflow.task.application;

import com.taskflow.identity.application.UserQueryService;
import com.taskflow.identity.application.UserSummary;
import com.taskflow.project.application.spi.ProjectTaskCounts;
import com.taskflow.task.application.port.TaskQueryRepository;
import com.taskflow.task.application.port.TaskQueryRepository.TaskCountsRow;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * task 안에서 <b>지연·임박의 "오늘"과 Task 집계(계약 {@code TaskCounts})를 정하는 한 곳</b>(D-064, D-065 가 2단계로 남긴 두 벌 정리).
 *
 * <ul>
 *   <li>{@link #today}: 요청한 사용자의 시간대로 본 오늘(D-007) — {@code TaskSummary.overdue}·{@code dueSoon},
 *       {@code Timeline.today}, {@code Milestone.taskCounts}·{@code Timeline.milestones[].taskCounts} 가 같은 값을 쓴다.
 *       {@code Project.taskCounts} 의 오늘은 project 가 정해 SPI 로 넘긴다(같은 규칙 — {@code ProjectTaskCountsReader}).</li>
 *   <li>임박 범위의 끝 = 오늘 + {@code dueSoonDays}(D-026a — {@link TaskSettings})도 여기서만 만든다.</li>
 *   <li>판정식(보관 제외·카테고리·지연·임박)은 집계 SQL 조각 하나다({@code JdbcTaskQueryRepository} — {@link #byProject} 는 프로젝트로,
 *       {@link #byGroup} 은 Task 로 묶어 읽고 여기서 묶음별로 더한다). {@code total}·{@code progress} 는
 *       {@link TaskMilestoneCounts#of} 가 계산한다.</li>
 * </ul>
 * 권한은 호출자가 이미 확인했다. 자체 트랜잭션이 없다(호출자 트랜잭션 — 쓰기 직후의 응답은 같은 트랜잭션의 값을 센다).
 */
@Component
class TaskCounting {

    /** 사용자 시간대를 읽지 못할 때(정상 경로에서는 없다 — 저장 전에 검증된다)의 기본값(D-007 — project 의 것과 같다). */
    static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Seoul");

    private final TaskQueryRepository queries;
    private final UserQueryService users;
    private final TaskSettings settings;
    private final Clock clock;

    TaskCounting(TaskQueryRepository queries, UserQueryService users, TaskSettings settings, Clock clock) {
        this.queries = queries;
        this.users = users;
        this.settings = settings;
        this.clock = clock;
    }

    /** 그 사용자의 시간대로 본 오늘(D-007) — 시계는 주입된 {@link Clock}. */
    LocalDate today(UUID userId) {
        ZoneId zone = users.findById(userId).map(UserSummary::timeZone).map(TaskCounting::zoneOrDefault)
                .orElse(DEFAULT_ZONE);
        return LocalDate.now(clock.withZone(zone));
    }

    /**
     * 프로젝트별 보관되지 않은 Task 집계(계약 {@code Project.taskCounts} — SPI {@code ProjectTaskStatistics} 의 결과). Task 가 없는
     * 프로젝트는 빠진다. 한 문장.
     *
     * @param today 요청자 시간대의 오늘(project 가 정했다)
     */
    Map<UUID, ProjectTaskCounts> byProject(Collection<UUID> projectIds, LocalDate today) {
        Map<UUID, ProjectTaskCounts> counts = new HashMap<>();
        if (projectIds.isEmpty()) {
            return counts;
        }
        queries.countsByProject(projectIds, today, dueSoonUntil(today)).forEach((projectId, row) -> counts.put(projectId,
                new ProjectTaskCounts(row.notStarted(), row.inProgress(), row.done(), row.cancelled(), row.overdue(),
                        row.dueSoon())));
        return counts;
    }

    /**
     * Task ID 묶음(마일스톤의 연결 Task 등)별 보관되지 않은 Task 집계 — {@link #byProject} 와 같은 판정식이다. 한 Task 가 여러 묶음에
     * 있으면 묶음마다 센다. 그 프로젝트의 Task 만 센다(다른 프로젝트·없는 ID·보관된 Task 는 빠진다). SQL 은 묶음 수와 무관하게 한
     * 문장(묶음의 합집합)이고, 셀 Task 가 하나도 없으면 문장도 오늘 계산도 없다.
     *
     * @param today 오늘을 정하는 법 — 셀 Task 가 있을 때만 부른다(요청자 시간대 조회를 아끼려고 지연시킨다)
     * @return {@code groups} 의 모든 키에 값이 있다(Task 가 없거나 전부 보관이면 {@link TaskMilestoneCounts#NONE})
     */
    <K> Map<K, TaskMilestoneCounts> byGroup(UUID projectId, Map<K, ? extends Collection<UUID>> groups,
            Supplier<LocalDate> today) {
        Set<UUID> all = new LinkedHashSet<>();
        groups.values().forEach(all::addAll);
        Map<UUID, TaskCountsRow> byTask = Map.of();
        if (!all.isEmpty()) {
            LocalDate day = today.get();
            byTask = queries.countsByTask(projectId, all, day, dueSoonUntil(day));
        }
        Map<K, TaskMilestoneCounts> result = new LinkedHashMap<>();
        for (Map.Entry<K, ? extends Collection<UUID>> group : groups.entrySet()) {
            result.put(group.getKey(), sum(group.getValue(), byTask));
        }
        return result;
    }

    /**
     * 임박 범위의 끝(포함) — {@code today ≤ dueDate ≤ today + dueSoonDays}(D-026a). 대시보드의 집계·마감 임박 목록도 이것을 쓴다
     * ({@link TaskDashboardQueries} — 임박 창 하나, D-081).
     */
    LocalDate dueSoonUntil(LocalDate today) {
        return today.plusDays(settings.dueSoonDays());
    }

    /** 묶음 하나의 합 — Task 마다 한 번(묶음 안 중복 ID 는 한 번만), 세지 않는 Task(보관·다른 프로젝트·없음)는 행이 없다. */
    private static TaskMilestoneCounts sum(Collection<UUID> taskIds, Map<UUID, TaskCountsRow> byTask) {
        int notStarted = 0;
        int inProgress = 0;
        int done = 0;
        int cancelled = 0;
        int overdue = 0;
        int dueSoon = 0;
        for (UUID taskId : new LinkedHashSet<>(taskIds)) {
            TaskCountsRow task = byTask.get(taskId);
            if (task == null) {
                continue;
            }
            notStarted += task.notStarted();
            inProgress += task.inProgress();
            done += task.done();
            cancelled += task.cancelled();
            overdue += task.overdue();
            dueSoon += task.dueSoon();
        }
        return TaskMilestoneCounts.of(notStarted, inProgress, done, cancelled, overdue, dueSoon);
    }

    /** IANA 시간대 ID → {@link ZoneId}(읽지 못하면 {@link #DEFAULT_ZONE}) — 마감 알림 후보의 담당자 오늘도 같은 규칙(TaskNotificationQueries). */
    static ZoneId zoneOrDefault(String timeZone) {
        if (timeZone == null) {
            return DEFAULT_ZONE;
        }
        try {
            return ZoneId.of(timeZone);
        } catch (DateTimeException e) {
            return DEFAULT_ZONE;
        }
    }
}
