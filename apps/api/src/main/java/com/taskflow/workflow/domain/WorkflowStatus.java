package com.taskflow.workflow.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 프로젝트별 워크플로 상태 (스키마 명세 §2.14, D-015). 표시 이름은 한·영 둘 다(공백 불가), 완료 판정은 {@code category} 만 본다.
 * 기본 상태는 활성이고 NOT_STARTED/IN_PROGRESS 카테고리다(DB CHECK 도 강제). {@code version} 은 낙관적 잠금(D-009).
 * {@code category} 는 만든 뒤 바뀌지 않는다(D-015a) — 바꾸는 메서드가 없다.
 *
 * @param position 활성 상태 사이의 순서(0부터, 조밀 — 보드 열 순서). 보관된 상태의 값은 의미가 없다(계약 {@code WorkflowStatus})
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

    /** 이름 — 앞뒤 공백 정리·비지 않음은 호출자가 먼저 한다. */
    public WorkflowStatus withNames(String newNameKo, String newNameEn) {
        return new WorkflowStatus(id, projectId, category, newNameKo, newNameEn, position, color, isDefault, archivedAt,
                version, createdAt, updatedAt);
    }

    /** 색(null = 기본 색). */
    public WorkflowStatus withColor(String newColor) {
        return new WorkflowStatus(id, projectId, category, nameKo, nameEn, position, newColor, isDefault, archivedAt,
                version, createdAt, updatedAt);
    }

    public WorkflowStatus withPosition(int newPosition) {
        return new WorkflowStatus(id, projectId, category, nameKo, nameEn, newPosition, color, isDefault, archivedAt,
                version, createdAt, updatedAt);
    }

    /** 기본 상태 지정·해제 — 지정은 활성 NOT_STARTED/IN_PROGRESS 만(생성자가 강제, 판정은 {@link WorkflowPolicies}). */
    public WorkflowStatus withDefault(boolean newIsDefault) {
        return new WorkflowStatus(id, projectId, category, nameKo, nameEn, position, color, newIsDefault, archivedAt,
                version, createdAt, updatedAt);
    }

    /** 보관 — 기본 상태는 보관할 수 없다(먼저 다른 상태를 기본으로 — 판정은 {@link WorkflowPolicies#requireArchivable}). */
    public WorkflowStatus archive(Instant at) {
        return new WorkflowStatus(id, projectId, category, nameKo, nameEn, position, color, isDefault,
                Objects.requireNonNull(at, "at"), version, createdAt, updatedAt);
    }

    /** 사용자가 바꿀 수 있는 내용(이름·색·위치·기본 여부·보관)이 같은가 — 같은 값의 수정은 {@code version} 을 올리지 않는다(D-055). */
    public boolean sameContentAs(WorkflowStatus other) {
        return nameKo.equals(other.nameKo) && nameEn.equals(other.nameEn) && Objects.equals(color, other.color)
                && position == other.position && isDefault == other.isDefault
                && Objects.equals(archivedAt, other.archivedAt);
    }
}
