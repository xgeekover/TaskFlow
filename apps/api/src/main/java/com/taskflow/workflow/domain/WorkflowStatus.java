package com.taskflow.workflow.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 프로젝트별 워크플로 상태 (스키마 명세 §2.14, D-015). 표시 이름은 한·영 둘 다(공백 불가), 완료 판정은 {@code category} 만 본다.
 * 기본 상태는 활성이고 NOT_STARTED/IN_PROGRESS 카테고리다(DB CHECK 도 강제). {@code version} 은 낙관적 잠금(D-009).
 */
public record WorkflowStatus(UUID id, UUID projectId, StatusCategory category, String nameKo, String nameEn,
        int position, String color, boolean isDefault, Instant archivedAt, long version, Instant createdAt,
        Instant updatedAt) {

    public WorkflowStatus {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(nameKo, "nameKo");
        Objects.requireNonNull(nameEn, "nameEn");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (position < 0) {
            throw new IllegalArgumentException("position ≥ 0: " + position);
        }
        if (isDefault && (archivedAt != null || !category.canBeDefault())) {
            throw new IllegalArgumentException("기본 상태는 활성 NOT_STARTED/IN_PROGRESS 다 (ck_workflow_statuses__default_active_open)");
        }
    }

    public boolean archived() {
        return archivedAt != null;
    }
}
