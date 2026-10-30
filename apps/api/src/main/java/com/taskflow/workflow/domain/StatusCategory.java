package com.taskflow.workflow.domain;

/**
 * 상태 카테고리 — 안정 코드 (D-015, 계약 {@code StatusCategory}). <b>완료 판정은 카테고리만 본다</b>: {@code DONE} = 완료,
 * {@code CANCELLED} = 종료됐지만 완료 아님. 진행률 = DONE ÷ (전체 − CANCELLED). 지연·마감 임박 판정에서 DONE·CANCELLED 는 제외한다.
 * 상태를 만든 뒤 카테고리는 바뀌지 않는다(D-015a).
 */
public enum StatusCategory {
    NOT_STARTED,
    IN_PROGRESS,
    DONE,
    CANCELLED;

    /** 기본 상태가 될 수 있는 카테고리인가 — NOT_STARTED·IN_PROGRESS 만(D-015, {@code ck_workflow_statuses__default_active_open}). */
    public boolean canBeDefault() {
        return this == NOT_STARTED || this == IN_PROGRESS;
    }
}
