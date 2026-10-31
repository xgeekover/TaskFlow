package com.taskflow.customfield.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 프로젝트의 사용자 정의 필드 정의 한 개 (스키마 명세 §2.20, D-021). {@code fieldKey}·{@code fieldType} 은 만든 뒤 바뀌지 않는다 — 이
 * 레코드에도 그것을 바꾸는 메서드가 없다. 보관된 필드는 값이 보존되지만 응답에서 숨고 필수로 보지 않으며 새 값을 받지 않는다.
 *
 * @param position 활성 필드 사이의 표시 순서(0부터, 서버가 빈틈 없이 매긴다). 보관된 필드의 값은 의미가 없다(README §17.4-13)
 */
public record CustomFieldDefinition(UUID id, UUID projectId, String fieldKey, String name, CustomFieldType fieldType,
        boolean required, int position, CustomFieldSettings settings, Instant archivedAt, long version,
        Instant createdAt, Instant updatedAt) {

    public CustomFieldDefinition {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(fieldKey, "fieldKey");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(fieldType, "fieldType");
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (position < 0) {
            throw new IllegalArgumentException("position ≥ 0: " + position);
        }
    }

    public boolean archived() {
        return archivedAt != null;
    }

    /** 활성 필수 필드인가 — 보관된 필드는 필수로 보지 않는다(D-021). */
    public boolean activelyRequired() {
        return required && !archived();
    }

    public CustomFieldDefinition withName(String newName) {
        return new CustomFieldDefinition(id, projectId, fieldKey, newName, fieldType, required, position, settings,
                archivedAt, version, createdAt, updatedAt);
    }

    public CustomFieldDefinition withRequired(boolean newRequired) {
        return new CustomFieldDefinition(id, projectId, fieldKey, name, fieldType, newRequired, position, settings,
                archivedAt, version, createdAt, updatedAt);
    }

    public CustomFieldDefinition withPosition(int newPosition) {
        return new CustomFieldDefinition(id, projectId, fieldKey, name, fieldType, required, newPosition, settings,
                archivedAt, version, createdAt, updatedAt);
    }

    public CustomFieldDefinition withSettings(CustomFieldSettings newSettings) {
        return new CustomFieldDefinition(id, projectId, fieldKey, name, fieldType, required, position, newSettings,
                archivedAt, version, createdAt, updatedAt);
    }

    public CustomFieldDefinition withArchivedAt(Instant newArchivedAt) {
        return new CustomFieldDefinition(id, projectId, fieldKey, name, fieldType, required, position, settings,
                newArchivedAt, version, createdAt, updatedAt);
    }
}
