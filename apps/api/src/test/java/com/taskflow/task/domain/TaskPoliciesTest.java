package com.taskflow.task.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.task.domain.TaskPolicies.DateRange;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * 요약 Task 의 날짜 구간 계산 (D-129 — {@link TaskPolicies#summaryRange}): 시작 = 자식 구간의 최솟값, 마감 = 최댓값, 날짜 하나뿐인 자식은
 * 그날 하루, 날짜 없는 자식은 무시, 날짜 있는 자식이 없으면 둘 다 null(AC-383 — 잎이 날짜 없는 첫 자식을 얻으면 null).
 */
class TaskPoliciesTest {

    private static LocalDate d(int day) {
        return LocalDate.of(2026, 12, day);
    }

    private static DateRange range(Integer start, Integer due) {
        return new DateRange(start == null ? null : d(start), due == null ? null : d(due));
    }

    @Test
    void summaryRangeIsTheMinimumStartAndTheMaximumDueOfTheChildren() {
        assertThat(TaskPolicies.summaryRange(List.of(range(3, 10), range(5, 20), range(1, 4))))
                .isEqualTo(range(1, 20));
    }

    @Test
    void aChildWithOnlyOneDateCountsAsThatSingleDay() {
        assertThat(TaskPolicies.summaryRange(List.of(range(null, 7)))).as("마감만 — 그날 하루").isEqualTo(range(7, 7));
        assertThat(TaskPolicies.summaryRange(List.of(range(9, null)))).as("시작만 — 그날 하루").isEqualTo(range(9, 9));
        // 시작만 있는 자식이 가장 늦으면 마감이 그날, 마감만 있는 자식이 가장 이르면 시작이 그날
        assertThat(TaskPolicies.summaryRange(List.of(range(5, 10), range(25, null), range(null, 2))))
                .isEqualTo(range(2, 25));
    }

    @Test
    void childrenWithoutDatesAreIgnored() {
        assertThat(TaskPolicies.summaryRange(List.of(range(null, null), range(4, 6), range(null, null))))
                .isEqualTo(range(4, 6));
    }

    @Test
    void noDatedChildMeansNoDates() {
        assertThat(TaskPolicies.summaryRange(List.of(range(null, null)))).as("날짜 없는 첫 자식 — 잎이 요약이 됨")
                .isEqualTo(DateRange.NONE);
        assertThat(TaskPolicies.summaryRange(List.of())).as("자식 없음").isEqualTo(DateRange.NONE);
        assertThat(DateRange.NONE.start()).isNull();
        assertThat(DateRange.NONE.due()).isNull();
    }

    @Test
    void theAggregateFormEqualsThePerChildDefinitionForValidSchedules() {
        // SQL 집계 한 문장의 네 값(MIN/MAX start·due)으로 만든 구간 = 자식마다 [COALESCE(s, d), COALESCE(d, s)] 의 최소·최대
        Random random = new Random(20261206L);
        for (int round = 0; round < 2_000; round++) {
            List<DateRange> children = new ArrayList<>();
            int count = random.nextInt(6);
            for (int i = 0; i < count; i++) {
                Integer start = random.nextInt(3) == 0 ? null : 1 + random.nextInt(28);
                Integer due = random.nextInt(3) == 0 ? null : 1 + random.nextInt(28);
                if (start != null && due != null && start > due) { // ck_tasks__schedule — 저장된 자식은 시작 ≤ 마감
                    Integer swap = start;
                    start = due;
                    due = swap;
                }
                children.add(range(start, due));
            }
            LocalDate expectedStart = null;
            LocalDate expectedDue = null;
            for (DateRange child : children) {
                LocalDate from = child.start() != null ? child.start() : child.due();
                LocalDate to = child.due() != null ? child.due() : child.start();
                if (from != null && (expectedStart == null || from.isBefore(expectedStart))) {
                    expectedStart = from;
                }
                if (to != null && (expectedDue == null || to.isAfter(expectedDue))) {
                    expectedDue = to;
                }
            }
            DateRange actual = TaskPolicies.summaryRange(children);
            assertThat(actual).as("자식 %s", children).isEqualTo(new DateRange(expectedStart, expectedDue));
            assertThat(TaskPolicies.isValidSchedule(actual.start(), actual.due())).as("결과도 시작 ≤ 마감 — %s", children)
                    .isTrue();
        }
    }

    @Test
    void theAggregateFormTreatsMissingAggregatesAsNoDates() {
        assertThat(TaskPolicies.summaryRange(null, null, null, null)).isEqualTo(DateRange.NONE);
        assertThat(TaskPolicies.summaryRange(null, null, d(3), d(8))).as("마감만 있는 자식들").isEqualTo(range(3, 8));
        assertThat(TaskPolicies.summaryRange(d(2), d(9), null, null)).as("시작만 있는 자식들").isEqualTo(range(2, 9));
    }
}
