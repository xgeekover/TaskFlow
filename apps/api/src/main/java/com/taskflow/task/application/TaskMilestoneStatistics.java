package com.taskflow.task.application;

import com.taskflow.identity.application.UserQueryService;
import com.taskflow.identity.application.UserSummary;
import com.taskflow.task.application.port.TaskMilestoneCountRepository;
import com.taskflow.task.application.port.TaskMilestoneCountRepository.CountFlags;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Task ID 묶음별 {@code TaskCounts} — task 의 공개 application API (D-064: {@code Milestone.taskCounts} 는 task 가 센다). milestone
 * 은 마일스톤마다 연결된 Task ID 를 넘기고, 이 서비스가 {@code Project.taskCounts} 와 같은 판정식으로 센다 — 보관된 Task 제외(D-018),
 * 완료 판정은 카테고리만(D-015), 지연·임박은 DONE·CANCELLED 제외이고 "오늘"은 <b>요청자의 시간대</b>(D-007·D-026a). milestone 은
 * identity 에 의존할 수 없으므로(AR-07 — milestone → task·project·shared) 요청자 ID 를 받아 task 가 오늘을 정한다.
 *
 * <p>SQL 은 묶음 수와 무관하게 한 번(묶음의 합집합) + 시간대 조회 한 번이다(N+1 없음 — NFR-124). 권한은 호출자가 이미 확인했다 —
 * 그래도 그 프로젝트의 Task 만 센다(다른 프로젝트의 ID 는 빠진다).
 */
@Service
public class TaskMilestoneStatistics {

    /** 사용자 시간대를 읽지 못할 때의 기본값(D-007 — {@code TaskViewAssembler}·{@code ProjectTaskCountsReader} 와 같다). */
    static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Seoul");

    private final TaskMilestoneCountRepository counts;
    private final UserQueryService users;
    private final TaskSettings settings;
    private final Clock clock;

    public TaskMilestoneStatistics(TaskMilestoneCountRepository counts, UserQueryService users, TaskSettings settings,
            Clock clock) {
        this.counts = counts;
        this.users = users;
        this.settings = settings;
        this.clock = clock;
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
        Set<UUID> all = new LinkedHashSet<>();
        groups.values().forEach(all::addAll);
        Map<UUID, CountFlags> flags = Map.of();
        if (!all.isEmpty()) {
            LocalDate today = today(viewerId);
            flags = counts.countFlags(projectId, all, today, today.plusDays(settings.dueSoonDays()));
        }
        Map<UUID, TaskMilestoneCounts> result = new LinkedHashMap<>();
        for (Map.Entry<UUID, ? extends Collection<UUID>> group : groups.entrySet()) {
            result.put(group.getKey(), sum(group.getValue(), flags));
        }
        return result;
    }

    /** 묶음 하나 — {@link #countsByGroup} 의 단건 형태. */
    @Transactional(readOnly = true)
    public TaskMilestoneCounts counts(UUID viewerId, UUID projectId, Collection<UUID> taskIds) {
        UUID key = new UUID(0, 0);
        return countsByGroup(viewerId, projectId, Map.of(key, taskIds)).get(key);
    }

    private static TaskMilestoneCounts sum(Collection<UUID> taskIds, Map<UUID, CountFlags> flags) {
        int notStarted = 0;
        int inProgress = 0;
        int done = 0;
        int cancelled = 0;
        int overdue = 0;
        int dueSoon = 0;
        for (UUID taskId : new LinkedHashSet<>(taskIds)) {
            CountFlags task = flags.get(taskId);
            if (task == null) {
                continue; // 보관된 Task·다른 프로젝트·없는 ID — 세지 않는다
            }
            switch (task.category()) {
                case NOT_STARTED -> notStarted++;
                case IN_PROGRESS -> inProgress++;
                case DONE -> done++;
                case CANCELLED -> cancelled++;
            }
            if (task.overdue()) {
                overdue++;
            }
            if (task.dueSoon()) {
                dueSoon++;
            }
        }
        return TaskMilestoneCounts.of(notStarted, inProgress, done, cancelled, overdue, dueSoon);
    }

    /** 그 사용자의 시간대로 본 오늘(D-007) — 시계는 주입된 {@link Clock}. */
    LocalDate today(UUID userId) {
        ZoneId zone = users.findById(userId).map(UserSummary::timeZone).map(TaskMilestoneStatistics::zoneOrDefault)
                .orElse(DEFAULT_ZONE);
        return LocalDate.now(clock.withZone(zone));
    }

    private static ZoneId zoneOrDefault(String timeZone) {
        try {
            return ZoneId.of(timeZone);
        } catch (DateTimeException e) {
            return DEFAULT_ZONE;
        }
    }
}
