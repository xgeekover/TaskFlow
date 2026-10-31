package com.taskflow.customfield.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 선택형 필드의 옵션 한 개 (스키마 명세 §2.21, D-021). 보관된 옵션은 새로 선택할 수 없지만 이미 저장된 값의 표시(라벨)에는 그대로
 * 쓰이고, 라벨·색은 계속 고칠 수 있다(계약 {@code updateCustomFieldOption}).
 *
 * @param position 같은 필드의 활성 옵션 사이 표시 순서(0부터, 서버가 빈틈 없이 매긴다)
 */
public record CustomFieldOption(UUID id, UUID fieldId, String label, String color, int position, Instant archivedAt,
        long version, Instant createdAt, Instant updatedAt) {

    public CustomFieldOption {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(fieldId, "fieldId");
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (position < 0) {
            throw new IllegalArgumentException("position ≥ 0: " + position);
        }
    }

    public boolean archived() {
        return archivedAt != null;
    }

    public CustomFieldOption withLabel(String newLabel) {
        return new CustomFieldOption(id, fieldId, newLabel, color, position, archivedAt, version, createdAt, updatedAt);
    }

    public CustomFieldOption withColor(String newColor) {
        return new CustomFieldOption(id, fieldId, label, newColor, position, archivedAt, version, createdAt, updatedAt);
    }

    public CustomFieldOption withPosition(int newPosition) {
        return new CustomFieldOption(id, fieldId, label, color, newPosition, archivedAt, version, createdAt, updatedAt);
    }

    public CustomFieldOption withArchivedAt(Instant newArchivedAt) {
        return new CustomFieldOption(id, fieldId, label, color, position, newArchivedAt, version, createdAt,
                updatedAt);
    }
}
