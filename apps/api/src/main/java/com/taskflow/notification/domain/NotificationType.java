package com.taskflow.notification.domain;

/**
 * 알림 유형 (D-026, 계약 {@code NotificationType}). DB 는 이 5값만 받는다({@code ck_notifications__type} — 목록 = 계약,
 * {@code ContractEnumAlignmentTest}). 모두 Task 가 필요하고({@code ck_notifications__task_types_have_task}), 댓글 알림은 댓글도 필요하다
 * ({@code ck_notifications__comment_types_have_comment}).
 */
public enum NotificationType {
    /** 새 담당자에게 — 행위자 본인 제외(ADR-012 §3.3). */
    TASK_ASSIGNED,
    /** 담당자·참여자에게 — 행위자와 이번 사건으로 {@link #COMMENT_REPLIED} 를 받는 사람 제외. */
    TASK_COMMENTED,
    /** 부모 댓글 작성자에게 — 행위자 본인 제외. 같은 사건에서 {@link #TASK_COMMENTED} 보다 우선한다. */
    COMMENT_REPLIED,
    /** 담당자에게 — 그 사람의 오늘 기준 마감 임박(D-026a), 스케줄 작업. */
    TASK_DUE_SOON,
    /** 담당자에게 — 그 사람의 오늘 기준 지연, 마감 후 7일 안만(D-073), 스케줄 작업. */
    TASK_OVERDUE;

    /** 댓글이 반드시 있는 유형인가. */
    public boolean requiresComment() {
        return this == TASK_COMMENTED || this == COMMENT_REPLIED;
    }
}
