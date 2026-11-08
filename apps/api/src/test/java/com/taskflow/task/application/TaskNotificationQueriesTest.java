package com.taskflow.task.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.taskflow.task.application.TaskNotificationQueries.DueCandidate;
import com.taskflow.task.application.port.TaskQueryRepository;
import com.taskflow.task.application.port.TaskQueryRepository.DueCandidateRow;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 마감 알림 후보의 "오늘"과 임박·지연 판정 (ADR-012 §3.6·§8, D-007·D-026a) — 고정 시각. 같은 UTC 시각이라도 담당자 시간대마다 오늘이
 * 다르고(서울·LA·UTC−12·UTC+14), 판정은 Task 요약과 같은 규칙({@code TaskPolicies})·같은 {@code dueSoonDays} 설정이다.
 */
class TaskNotificationQueriesTest {

    /** UTC 2026-10-25 15:30 — 서울(+9) 10-26 00:30, LA(−7, PDT) 10-25 08:30, UTC−12 10-25 03:30, UTC+14 10-26 05:30. */
    private static final Instant NOW = Instant.parse("2026-10-25T15:30:00Z");

    private final TaskQueryRepository repository = mock(TaskQueryRepository.class);

    @Test
    void todayIsTheAssigneesTodayAtTheSameInstant() {
        LocalDate due = LocalDate.of(2026, 10, 25);
        candidates(due.minusDays(8), due.plusDays(4), row("Asia/Seoul", due), row("America/Los_Angeles", due),
                row("Etc/GMT+12", due), row("Pacific/Kiritimati", due));

        List<DueCandidate> result = queries(3).dueCandidates(NOW, due.minusDays(8), due.plusDays(4), null, 500)
                .candidates();

        assertThat(result).extracting(DueCandidate::assigneeToday).containsExactly(LocalDate.of(2026, 10, 26),
                LocalDate.of(2026, 10, 25), LocalDate.of(2026, 10, 25), LocalDate.of(2026, 10, 26));
        // 마감 10-25: 서울·UTC+14 는 어제 마감(지연), LA·UTC−12 는 오늘 마감(임박 — 오늘 마감은 지연이 아니다)
        assertThat(result).extracting(DueCandidate::overdue).containsExactly(true, false, false, true);
        assertThat(result).extracting(DueCandidate::dueSoon).containsExactly(false, true, true, false);
    }

    @Test
    void dueSoonRangeFollowsTheSharedSetting() {
        LocalDate today = LocalDate.of(2026, 10, 26); // 서울
        candidates(today, today.plusDays(5), row("Asia/Seoul", today.plusDays(3)),
                row("Asia/Seoul", today.plusDays(4)), row("Asia/Seoul", today.plusDays(5)));

        assertThat(queries(3).dueCandidates(NOW, today, today.plusDays(5), null, 500).candidates())
                .extracting(DueCandidate::dueSoon).as("기본 3일 — 오늘 + 3 까지").containsExactly(true, false, false);
        assertThat(queries(5).dueCandidates(NOW, today, today.plusDays(5), null, 500).candidates())
                .extracting(DueCandidate::dueSoon).as("설정을 5로 바꾸면 알림도 따른다").containsExactly(true, true, true);
    }

    @Test
    void unknownTimeZoneFallsBackToTheDefaultAndArgumentsAreChecked() {
        candidates(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31),
                row("Mars/Base", LocalDate.of(2026, 10, 26)));

        assertThat(queries(3).dueCandidates(NOW, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), null, 1)
                .candidates())
                .extracting(DueCandidate::assigneeToday).as("Asia/Seoul 기본값(D-007)")
                .containsExactly(LocalDate.of(2026, 10, 26));
        assertThatThrownBy(() -> queries(3).dueCandidates(NOW, LocalDate.of(2026, 10, 2), LocalDate.of(2026, 10, 1),
                null, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> queries(3).dueCandidates(NOW, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 2),
                null, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    private TaskNotificationQueries queries(int dueSoonDays) {
        return new TaskNotificationQueries(repository, new TaskSettings(dueSoonDays));
    }

    /**
     * 행마다 자기 카테고리의 첫 읽기에 돌려준다 — 마감일 순(같은 마감일은 준 순서)으로(포트는 카테고리 하나씩 {@code (due_date, id)} 순으로
     * 읽는다 — 나머지 카테고리는 Mockito 기본값인 빈 목록). 창은 부르는 쪽이 준 {@code [dueFrom, dueTo]} 그대로여야 돌려준다(리뷰 R3 —
     * 공개 API 가 창을 포트에 그대로 넘기는지 본다).
     */
    private void candidates(LocalDate dueFrom, LocalDate dueTo, DueCandidateRow... rows) {
        Map<StatusCategory, List<DueCandidateRow>> byCategory = new LinkedHashMap<>();
        for (DueCandidateRow row : rows) {
            byCategory.computeIfAbsent(row.statusCategory(), category -> new ArrayList<>()).add(row);
        }
        byCategory.forEach((category, categoryRows) -> when(repository.dueCandidates(eq(category), eq(dueFrom),
                eq(dueTo), isNull(), isNull(), anyInt())).thenReturn(categoryRows.stream()
                        .sorted(Comparator.comparing(DueCandidateRow::dueDate)).toList()));
    }

    private static DueCandidateRow row(String zone, LocalDate due) {
        return new DueCandidateRow(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), due,
                StatusCategory.IN_PROGRESS, zone);
    }
}
