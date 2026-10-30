package com.taskflow.task.application;

/**
 * task 설정값 (application 이 쓰는 값 — 설정 바인딩은 infrastructure 가 한다).
 *
 * @param dueSoonDays 마감 임박 범위 — "오늘부터 N일 이내"(D-026a, 기본 3): {@code 오늘 ≤ dueDate ≤ 오늘 + N}. 계약
 *                    {@code TaskSummary.dueSoon}·{@code TaskCounts.dueSoon}·{@code DashboardOverview.dueSoonDays} 가 같은 값을 쓴다
 */
public record TaskSettings(int dueSoonDays) {

    public static final int DEFAULT_DUE_SOON_DAYS = 3;

    public TaskSettings {
        if (dueSoonDays < 0) {
            throw new IllegalArgumentException("dueSoonDays ≥ 0: " + dueSoonDays);
        }
    }

    public static TaskSettings defaults() {
        return new TaskSettings(DEFAULT_DUE_SOON_DAYS);
    }
}
