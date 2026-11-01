package com.taskflow.notification.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** 마감 알림 판정 (ADR-012 §3.6, D-026a·D-073) — 후보 창과 지연 회수 창 7일의 경계. */
class DueReminderPolicyTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 10, 25);

    @Test
    void candidateWindowCoversEveryTimeZonesTodayPlusTheDueSoonAndOverdueWindows() {
        LocalDate utc = LocalDate.of(2026, 10, 25);

        // [U − 8, U + N + 1]: UTC−12 의 오늘(U − 1)에서 7일 전까지, UTC+14 의 오늘(U + 1)에서 N 일 뒤까지
        assertThat(DueReminderPolicy.candidateFrom(utc)).isEqualTo(LocalDate.of(2026, 10, 17));
        assertThat(DueReminderPolicy.candidateTo(utc, 3)).isEqualTo(LocalDate.of(2026, 10, 29));
        assertThat(DueReminderPolicy.candidateTo(utc, 0)).isEqualTo(LocalDate.of(2026, 10, 26));
        assertThatThrownBy(() -> DueReminderPolicy.candidateTo(utc, -1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void dueSoonWinsAndOverdueIsLimitedToSevenDaysAfterTheDueDate() {
        assertThat(DueReminderPolicy.decide(true, false, TODAY, TODAY)).contains(NotificationType.TASK_DUE_SOON);
        assertThat(DueReminderPolicy.decide(true, false, TODAY.plusDays(3), TODAY))
                .contains(NotificationType.TASK_DUE_SOON);

        assertThat(DueReminderPolicy.decide(false, true, TODAY.minusDays(1), TODAY))
                .as("어제 마감").contains(NotificationType.TASK_OVERDUE);
        assertThat(DueReminderPolicy.decide(false, true, TODAY.minusDays(7), TODAY))
                .as("마감 후 7일째 — 창 안(경계 포함)").contains(NotificationType.TASK_OVERDUE);
        assertThat(DueReminderPolicy.decide(false, true, TODAY.minusDays(8), TODAY))
                .as("마감 후 8일 — 오래된 지연에는 만들지 않는다").isEmpty();

        assertThat(DueReminderPolicy.decide(false, false, TODAY.plusDays(4), TODAY)).as("임박 창 밖").isEmpty();
        assertThatThrownBy(() -> DueReminderPolicy.decide(true, true, TODAY, TODAY))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
