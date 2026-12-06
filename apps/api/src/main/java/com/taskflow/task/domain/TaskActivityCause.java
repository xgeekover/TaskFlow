package com.taskflow.task.domain;

/**
 * 활동의 원인 (D-044·D-048 A-02, 계약 {@code TaskActivityCause}) — 사용자가 이 Task 를 직접 바꿨는지, 다른 동작의 연쇄로 시스템이
 * 바꿨는지. 연쇄 변경의 행위자는 그 연쇄를 일으킨 사용자다. DB 는 이 7값만 받는다({@code ck_task_activities__cause} — V11 이
 * {@code SUBTASK_ROLLUP} 을 더했다, D-129).
 */
public enum TaskActivityCause {
    /** 행위자가 이 Task 를 직접 바꿈. */
    USER,
    /** 프로젝트·워크스페이스 구성원 제거에 따른 담당 해제·참여 삭제·USER 필드 값 삭제(D-019a·D-041 P-03). */
    MEMBER_REMOVED,
    /** 구성원 역할이 VIEWER 로 바뀌어 담당 해제(D-044). */
    ROLE_CHANGED,
    /** 상태 보관에 따른 대체 상태 이동, 또는 복원 때 보관된 상태를 기본 상태로 옮김(D-015·D-046). */
    STATUS_ARCHIVED,
    /** 부모 Task 보관에 따라 함께 보관됨(D-018). */
    PARENT_ARCHIVED,
    /** 부모 Task 복원에 따라 함께 복원됨(D-018). */
    PARENT_RESTORED,
    /** 요약 Task 의 시작·마감이 자식에서 다시 집계됨(D-129 — 쓰는 곳은 카드 WBS-06 의 날짜 집계). */
    SUBTASK_ROLLUP
}
