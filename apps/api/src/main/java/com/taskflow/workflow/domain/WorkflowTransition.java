package com.taskflow.workflow.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * 허용 전환 하나 — (출발 상태 → 도착 상태), 같은 프로젝트의 활성 상태끼리 (D-015, 스키마 명세 §2.15). 자기 자신으로의 전환은 없다
 * ({@code ck_workflow_transitions__not_self}). 대리 키 없이 쌍이 식별자다.
 */
public record WorkflowTransition(UUID fromStatusId, UUID toStatusId) {

    public WorkflowTransition {
        Objects.requireNonNull(fromStatusId, "fromStatusId");
        Objects.requireNonNull(toStatusId, "toStatusId");
        if (fromStatusId.equals(toStatusId)) {
            throw new IllegalArgumentException("자기 자신으로의 전환은 없다 (ck_workflow_transitions__not_self)");
        }
    }

    /** 이 전환이 그 상태를 출발·도착 어느 쪽으로든 쓰는가 — 상태를 보관하면 그런 전환을 지운다(계약 {@code archiveWorkflowStatus}). */
    public boolean involves(UUID statusId) {
        return fromStatusId.equals(statusId) || toStatusId.equals(statusId);
    }
}
