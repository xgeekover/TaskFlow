package com.taskflow.project.application;

import com.taskflow.identity.application.UserQueryService;
import com.taskflow.identity.application.UserSummary;
import com.taskflow.project.application.ProjectViews.TaskCountsView;
import com.taskflow.project.application.spi.ProjectTaskCounts;
import com.taskflow.project.application.spi.ProjectTaskStatistics;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 계약 {@code Project.taskCounts} 를 채운다 — 상향 조회 SPI {@link ProjectTaskStatistics}(task 가 구현, AR-15)로 묶어서 읽고,
 * {@code total}·{@code progress} 를 계산한다({@link TaskCountsView#of}).
 *
 * <ul>
 *   <li>SPI 구현이 아직 없으면(P3-T02 이전) 모든 프로젝트가 "Task 없음"(0, {@code progress = null})이다. 구현은 정확히 하나여야
 *       한다(둘이면 {@code NoUniqueBeanDefinitionException}). 생성 시점이 아니라 호출 시점에 찾아 생성자 순환을 만들지 않는다.</li>
 *   <li>"오늘"은 요청한 사용자의 시간대 기준이다(D-007, 계약 {@code TaskCounts} — overdue·dueSoon). 시계는 주입된 {@link Clock}.</li>
 * </ul>
 */
@Component
public class ProjectTaskCountsReader {

    /** 사용자 시간대를 읽지 못할 때(정상 경로에서는 없다 — 저장 전에 검증된다)의 기본값(D-007). */
    static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Seoul");

    private final ObjectProvider<ProjectTaskStatistics> statistics;
    private final UserQueryService users;
    private final Clock clock;

    public ProjectTaskCountsReader(ObjectProvider<ProjectTaskStatistics> statistics, UserQueryService users,
            Clock clock) {
        this.statistics = statistics;
        this.users = users;
        this.clock = clock;
    }

    /** 프로젝트별 집계 — {@code projectIds} 의 모든 ID 에 값이 있다(Task 가 없으면 0). 호출자가 접근 권한을 이미 확인했다. */
    public Map<UUID, TaskCountsView> read(UUID viewerId, Collection<UUID> projectIds) {
        ProjectTaskStatistics source = statistics.getIfAvailable();
        Map<UUID, ProjectTaskCounts> counts = source == null || projectIds.isEmpty() ? Map.of()
                : source.countsByProject(projectIds, today(viewerId));
        Map<UUID, TaskCountsView> views = new HashMap<>();
        for (UUID projectId : projectIds) {
            views.put(projectId, TaskCountsView.of(counts.getOrDefault(projectId, ProjectTaskCounts.NONE)));
        }
        return views;
    }

    /** 그 사용자의 시간대로 본 오늘. */
    LocalDate today(UUID userId) {
        ZoneId zone = users.findById(userId).map(UserSummary::timeZone).map(ProjectTaskCountsReader::zoneOrDefault)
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
