package com.taskflow.customfield.presentation.rest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.taskflow.customfield.application.CustomFieldViews.CustomFieldDefinitionView;
import com.taskflow.customfield.application.CustomFieldViews.CustomFieldOptionView;
import com.taskflow.customfield.domain.CustomFieldType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** customfield 응답 본문 — 계약 스키마와 필드명·nullable 이 같다(필드는 항상 존재, 값이 없으면 null — D-028). */
final class CustomFieldResponses {

    private CustomFieldResponses() {
    }

    /** 계약 {@code CustomFieldSettings} — 해당 유형이 아닌 키는 null. */
    @JsonPropertyOrder({"multiline", "decimalPlaces"})
    record SettingsResponse(Boolean multiline, Integer decimalPlaces) {
    }

    /** 계약 {@code CustomFieldOption}. */
    @JsonPropertyOrder({"id", "fieldId", "label", "color", "position", "archived", "archivedAt", "version"})
    record OptionResponse(UUID id, UUID fieldId, String label, String color, int position, boolean archived,
            Instant archivedAt, long version) {

        static OptionResponse from(CustomFieldOptionView view) {
            return new OptionResponse(view.id(), view.fieldId(), view.label(), view.color(), view.position(),
                    view.archived(), view.archivedAt(), view.version());
        }
    }

    /** 계약 {@code CustomFieldDefinition}. */
    @JsonPropertyOrder({"id", "projectId", "fieldKey", "name", "fieldType", "required", "position", "settings",
            "options", "archived", "archivedAt", "version", "createdAt", "updatedAt"})
    record CustomFieldResponse(UUID id, UUID projectId, String fieldKey, String name, CustomFieldType fieldType,
            boolean required, int position, SettingsResponse settings, List<OptionResponse> options, boolean archived,
            Instant archivedAt, long version, Instant createdAt, Instant updatedAt) {

        static CustomFieldResponse from(CustomFieldDefinitionView view) {
            return new CustomFieldResponse(view.id(), view.projectId(), view.fieldKey(), view.name(), view.fieldType(),
                    view.required(), view.position(),
                    new SettingsResponse(view.settings().multiline(), view.settings().decimalPlaces()),
                    view.options().stream().map(OptionResponse::from).toList(), view.archived(), view.archivedAt(),
                    view.version(), view.createdAt(), view.updatedAt());
        }
    }

    /** 계약 {@code CustomFieldDefinitionList} — 페이지 없이 {@code items}(활성 필드는 프로젝트당 최대 50). */
    record CustomFieldListResponse(List<CustomFieldResponse> items) {
    }
}
