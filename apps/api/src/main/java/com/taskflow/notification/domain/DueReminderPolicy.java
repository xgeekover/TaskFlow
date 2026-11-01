package com.taskflow.notification.domain;

import java.time.LocalDate;
import java.util.Optional;

/**
 * 마감 임박·지연 알림의 판정 (ADR-012 §3.6, D-026a·D-007·D-073). 순수 Java.
 *
 * <ul>
 *   <li><b>임박·지연 여부</b>는 Task 요약과 같은 규칙이고 task 가 정한다(담당자 시간대의 오늘 기준 — {@code TaskNotificationQueries}):
 *       임박 = {@code 오늘 ≤ dueDate ≤ 오늘 + dueSoonDays}, 지연 = {@code dueDate < 오늘}, 둘 다 끝나지 않은 Task 만.</li>
 *   <li>여기서 더하는 것은 <b>지연 회수 창</b>: 지연 알림은 마감 후 {@value #OVERDUE_WINDOW_DAYS}일 안({@code 오늘 − 7 ≤ dueDate ≤ 오늘
 *       − 1})에만 만든다 — 키가 마감일 기준이라 Task·마감일당 한 번이고, 오래 멈췄던 작업이 재개될 때 아주 오래된 지연에 알림을 몰아
 *       만들지 않는다.</li>
 *   <li><b>후보 창</b>(UTC 날짜 U 기준 {@code [U − 8, U + dueSoonDays + 1]}): 시간대가 UTC−12 ~ UTC+14 이므로 어떤 사용자의 오늘도
 *       {@code [U − 1, U + 1]} 안이다 → 임박 창의 합집합 {@code [U − 1, U + N + 1]}, 지연 회수 창의 합집합 {@code [U − 8, U]}.</li>
 * </ul>
 */
public final class DueReminderPolicy {

    /** 지연 알림 회수 창(일) — 마감 후 이 일수 안에만(D-073). */
    public static final int OVERDUE_WINDOW_DAYS = 7;

    /** 어떤 시간대의 오늘도 UTC 날짜에서 이만큼 안이다(UTC−12 ~ UTC+14 → 앞뒤 하루). */
    static final int MAX_ZONE_DAY_OFFSET = 1;

    private DueReminderPolicy() {
    }

    /** 후보 창의 시작(포함) — {@code U − (7 + 1)}. */
    public static LocalDate candidateFrom(LocalDate utcToday) {
        return utcToday.minusDays(OVERDUE_WINDOW_DAYS + MAX_ZONE_DAY_OFFSET);
    }

    /** 후보 창의 끝(포함) — {@code U + dueSoonDays + 1}. */
    public static LocalDate candidateTo(LocalDate utcToday, int dueSoonDays) {
        if (dueSoonDays < 0) {
            throw new IllegalArgumentException("dueSoonDays ≥ 0: " + dueSoonDays);
        }
        return utcToday.plusDays((long) dueSoonDays + MAX_ZONE_DAY_OFFSET);
    }

    /**
     * 후보 하나의 알림 유형 — 임박이면 {@code TASK_DUE_SOON}, 지연이고 회수 창 안이면 {@code TASK_OVERDUE}, 아니면 없음.
     *
     * @param dueSoon  task 가 판정한 임박 여부(담당자의 오늘 기준)
     * @param overdue  task 가 판정한 지연 여부(담당자의 오늘 기준)
     * @param dueDate  마감일
     * @param today    담당자 시간대의 오늘
     */
    public static Optional<NotificationType> decide(boolean dueSoon, boolean overdue, LocalDate dueDate,
            LocalDate today) {
        if (dueSoon && overdue) {
            throw new IllegalArgumentException("임박과 지연은 동시에 참이 아니다");
        }
        if (dueSoon) {
            return Optional.of(NotificationType.TASK_DUE_SOON);
        }
        if (overdue && !dueDate.isBefore(today.minusDays(OVERDUE_WINDOW_DAYS))) {
            return Optional.of(NotificationType.TASK_OVERDUE);
        }
        return Optional.empty();
    }
}
