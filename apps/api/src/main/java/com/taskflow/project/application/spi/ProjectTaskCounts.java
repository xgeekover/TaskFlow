package com.taskflow.project.application.spi;

/**
 * {@link ProjectTaskStatistics} 의 결과 — 한 프로젝트의 보관되지 않은 Task 를 상태 카테고리별로 센 값(D-015 — 완료 판정은 카테고리만
 * 본다). {@code total}·{@code progress} 는 project 가 이 값으로 계산한다(계약 {@code TaskCounts}: {@code total} = 네 카테고리의 합,
 * {@code progress = done ÷ (total − cancelled)}, 분모 0 이면 null).
 */
public record ProjectTaskCounts(int notStarted, int inProgress, int done, int cancelled, int overdue, int dueSoon) {

    /** Task 가 없는 프로젝트. */
    public static final ProjectTaskCounts NONE = new ProjectTaskCounts(0, 0, 0, 0, 0, 0);

    public ProjectTaskCounts {
        if (notStarted < 0 || inProgress < 0 || done < 0 || cancelled < 0 || overdue < 0 || dueSoon < 0) {
            throw new IllegalArgumentException("Task 수는 음수가 아니다");
        }
    }
}
