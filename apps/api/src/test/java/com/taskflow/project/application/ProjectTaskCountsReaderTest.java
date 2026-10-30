package com.taskflow.project.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskflow.identity.application.UserQueryService;
import com.taskflow.identity.application.UserSummary;
import com.taskflow.identity.domain.Language;
import com.taskflow.project.application.ProjectViews.TaskCountsView;
import com.taskflow.project.application.spi.ProjectTaskCounts;
import com.taskflow.project.application.spi.ProjectTaskStatistics;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/**
 * {@code Project.taskCounts} 조립 — 상향 조회 SPI(task 구현, AR-15)가 없을 때와 있을 때, 그리고 "오늘"이 요청자 시간대 기준인지(D-007).
 * 시계는 UTC 2026-10-25T16:00Z = 서울 10-26 01:00 = 뉴욕 10-25 12:00 으로 고정해 날짜가 갈리게 한다.
 */
class ProjectTaskCountsReaderTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-25T16:00:00Z"), ZoneOffset.UTC);

    private final UserQueryService users = mock(UserQueryService.class);
    private final UUID viewer = UUID.randomUUID();
    private final UUID p1 = UUID.randomUUID();
    private final UUID p2 = UUID.randomUUID();

    @Test
    void withoutAnImplementationEveryProjectHasNoTasks() {
        ProjectTaskCountsReader reader = new ProjectTaskCountsReader(provider(null), users, CLOCK);

        Map<UUID, TaskCountsView> counts = reader.read(viewer, List.of(p1, p2));

        assertThat(counts).containsOnlyKeys(p1, p2);
        assertThat(counts.get(p1).total()).isZero();
        assertThat(counts.get(p1).progress()).isNull();
        verifyNoInteractions(users);
    }

    @Test
    void theImplementationIsAskedOnceWithTheViewersLocalDate() {
        ProjectTaskStatistics statistics = mock(ProjectTaskStatistics.class);
        when(statistics.countsByProject(any(), any())).thenReturn(Map.of(p1, new ProjectTaskCounts(1, 0, 1, 0, 1, 0)));
        when(users.findById(viewer)).thenReturn(Optional.of(
                new UserSummary(viewer, "v@example.com", "V", Language.KO, "Asia/Seoul")));
        ProjectTaskCountsReader reader = new ProjectTaskCountsReader(provider(statistics), users, CLOCK);

        Map<UUID, TaskCountsView> counts = reader.read(viewer, List.of(p1, p2));

        verify(statistics).countsByProject(List.of(p1, p2), LocalDate.of(2026, 10, 26));
        assertThat(counts.get(p1).total()).isEqualTo(2);
        assertThat(counts.get(p1).progress()).isEqualTo(0.5);
        assertThat(counts.get(p2).total()).as("결과에 없는 프로젝트 = Task 없음").isZero();
    }

    @Test
    void todayFollowsTheViewersTimeZone() {
        when(users.findById(viewer)).thenReturn(Optional.of(
                new UserSummary(viewer, "v@example.com", "V", Language.EN, "America/New_York")));
        ProjectTaskCountsReader reader = new ProjectTaskCountsReader(provider(null), users, CLOCK);
        assertThat(reader.today(viewer)).isEqualTo(LocalDate.of(2026, 10, 25));

        when(users.findById(viewer)).thenReturn(Optional.empty());
        assertThat(reader.today(viewer)).as("사용자를 못 찾으면 기본 Asia/Seoul").isEqualTo(LocalDate.of(2026, 10, 26));
    }

    private static ObjectProvider<ProjectTaskStatistics> provider(ProjectTaskStatistics statistics) {
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        if (statistics != null) {
            factory.addBean("projectTaskStatistics", statistics);
        }
        return factory.getBeanProvider(ProjectTaskStatistics.class);
    }
}
