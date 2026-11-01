package com.taskflow.task.application;

/**
 * 계약 {@code TaskCounts} — Task ID 묶음(마일스톤에 연결된 Task 등)의 <b>보관되지 않은</b> Task 집계. {@code Project.taskCounts} 와
 * 같은 규칙이다(D-015·D-026a·D-055, D-064): {@code total = notStarted + inProgress + done + cancelled}, 완료(DONE)와 취소(CANCELLED)를
 * 섞지 않는다, {@code overdue}·{@code dueSoon} 은 요청자 시간대의 "오늘" 기준이고 DONE·CANCELLED 제외, {@code progress = done ÷ (total −
 * cancelled)}(0~1 비율), 분모가 0 이면(Task 없음·전부 CANCELLED) null.
 *
 * <p>task 의 공개 application API — milestone 이 {@code Milestone.taskCounts} 에, task 가 {@code Timeline.milestones[].taskCounts} 에
 * 쓴다(같은 값 — 둘 다 {@link TaskCounting#byGroup} 이 만든다). {@code total}·{@code progress} 를 계산하는 task 안의 한 곳이 {@link #of}
 * 다({@code Project.taskCounts} 는 project 가 같은 식으로 계산한다).
 */
public record TaskMilestoneCounts(int total, int notStarted, int inProgress, int done, int cancelled, int overdue,
        int dueSoon, Double progress) {

    /** 연결된(보관되지 않은) Task 가 없음 — 전부 0, {@code progress = null}. */
    public static final TaskMilestoneCounts NONE = of(0, 0, 0, 0, 0, 0);

    public TaskMilestoneCounts {
        if (notStarted < 0 || inProgress < 0 || done < 0 || cancelled < 0 || overdue < 0 || dueSoon < 0) {
            throw new IllegalArgumentException("Task 수는 음수가 아니다");
        }
        if (total != notStarted + inProgress + done + cancelled) {
            throw new IllegalArgumentException("total = notStarted + inProgress + done + cancelled");
        }
    }

    /** 카테고리별 수로 만든다 — {@code total}·{@code progress} 는 여기서 계산한다(계약 {@code TaskCounts.progress}). */
    public static TaskMilestoneCounts of(int notStarted, int inProgress, int done, int cancelled, int overdue,
            int dueSoon) {
        int total = notStarted + inProgress + done + cancelled;
        int denominator = total - cancelled;
        Double progress = denominator == 0 ? null : (double) done / denominator;
        return new TaskMilestoneCounts(total, notStarted, inProgress, done, cancelled, overdue, dueSoon, progress);
    }
}
