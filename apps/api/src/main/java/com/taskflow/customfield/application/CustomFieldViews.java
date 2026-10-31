package com.taskflow.customfield.application;

import com.taskflow.customfield.domain.CustomFieldSettings;
import com.taskflow.customfield.domain.CustomFieldType;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** customfield 의 공개 조회 결과·요청 재료 (application 공개 API — 계약 {@code CustomFieldDefinition}·{@code CustomFieldValue}). */
public final class CustomFieldViews {

    private CustomFieldViews() {
    }

    /** 계약 {@code UserSummary} — 이메일 없음. */
    public record UserRef(UUID id, String displayName) {
    }

    /** 계약 {@code CustomFieldOption}. */
    public record CustomFieldOptionView(UUID id, UUID fieldId, String label, String color, int position,
            Instant archivedAt, long version) {

        public boolean archived() {
            return archivedAt != null;
        }
    }

    /**
     * 계약 {@code CustomFieldDefinition}.
     *
     * @param options 선택형이면 옵션 전부(보관된 것 포함 — 활성 먼저 → {@code position} → {@code id}), 그 밖에는 빈 목록
     */
    public record CustomFieldDefinitionView(UUID id, UUID projectId, String fieldKey, String name,
            CustomFieldType fieldType, boolean required, int position, CustomFieldSettings settings,
            List<CustomFieldOptionView> options, Instant archivedAt, long version, Instant createdAt,
            Instant updatedAt) {

        public CustomFieldDefinitionView {
            options = List.copyOf(options);
        }

        public boolean archived() {
            return archivedAt != null;
        }
    }

    /**
     * Task 에 저장된 값 하나 — 계약 {@code CustomFieldValue}(값이 있는 <b>활성</b> 필드만 나온다, 그래서 {@code value} 는 null 이
     * 아니다).
     *
     * @param value 유형별 Java 값 — TEXT {@code String}, NUMBER {@code BigDecimal}(끝의 0 없음·지수 없음), DATE {@code LocalDate},
     *              DATETIME {@code Instant}, BOOLEAN {@code Boolean}, SINGLE_SELECT·USER {@code UUID}, MULTI_SELECT
     *              {@code List<UUID>}(옵션 순서 — 활성 먼저 → {@code position} → {@code id})
     * @param user  USER 일 때 표시용 요약(계약 {@code UserCustomFieldValue.user}), 그 밖에는 null
     */
    public record CustomFieldValueView(UUID fieldId, String fieldKey, CustomFieldType fieldType, Object value,
            UserRef user) {

        public CustomFieldValueView {
            Objects.requireNonNull(fieldId, "fieldId");
            Objects.requireNonNull(fieldKey, "fieldKey");
            Objects.requireNonNull(fieldType, "fieldType");
            Objects.requireNonNull(value, "value");
            if ((fieldType == CustomFieldType.USER) != (user != null)) {
                throw new IllegalArgumentException("user 는 USER 값에만 있다: " + fieldType);
            }
        }
    }

    /**
     * 필드 생성 요청(계약 {@code CreateCustomFieldRequest}) — 형식 검사(400)는 끝났다.
     *
     * @param position 목표 위치 또는 null(끝)
     * @param settings 보낸 설정 키(유형과의 조합은 서비스가 400 으로 판정)
     * @param options  처음 옵션(나열 순서대로 넣는다 — 각자의 {@code position} 이 있으면 그 자리에)
     */
    public record NewCustomField(String fieldKey, String name, CustomFieldType fieldType, boolean required,
            Integer position, CustomFieldSettings.Patch settings, List<NewOption> options) {

        public NewCustomField {
            Objects.requireNonNull(fieldKey, "fieldKey");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(fieldType, "fieldType");
            settings = settings == null ? CustomFieldSettings.Patch.NONE : settings;
            options = options == null ? List.of() : List.copyOf(options);
        }
    }

    /**
     * 필드 수정 요청(계약 {@code UpdateCustomFieldRequest}) — 보낸 것만 바뀐다(null = 보내지 않음).
     *
     * @param settings 보낸 설정 키 또는 null
     */
    public record CustomFieldChange(long version, String name, Boolean required, Integer position,
            CustomFieldSettings.Patch settings) {
    }

    /** 옵션 추가 요청(계약 {@code CreateCustomFieldOptionRequest}). {@code position} null = 끝. */
    public record NewOption(String label, String color, Integer position) {

        public NewOption {
            Objects.requireNonNull(label, "label");
        }
    }

    /** 옵션 수정 요청(계약 {@code UpdateCustomFieldOptionRequest}) — 보낸 것만(null = 보내지 않음, 색은 "보냄" 표시로 null 과 구분). */
    public record OptionChange(long version, String label, boolean colorSent, String color, Integer position) {
    }
}
