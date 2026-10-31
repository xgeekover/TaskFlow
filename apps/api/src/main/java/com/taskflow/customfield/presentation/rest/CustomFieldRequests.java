package com.taskflow.customfield.presentation.rest;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.taskflow.customfield.application.CustomFieldViews.CustomFieldChange;
import com.taskflow.customfield.application.CustomFieldViews.NewCustomField;
import com.taskflow.customfield.application.CustomFieldViews.NewOption;
import com.taskflow.customfield.application.CustomFieldViews.OptionChange;
import com.taskflow.customfield.domain.CustomFieldSettings;
import com.taskflow.customfield.domain.CustomFieldType;
import com.taskflow.shared.presentation.rest.validation.NotBlankText;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.hibernate.validator.constraints.CodePointLength;

/**
 * customfield 요청 본문 — 계약 스키마와 같은 제약(길이는 코드 포인트 — JSON Schema {@code maxLength}). 알 수 없는 속성은 전역 설정이
 * 거부한다({@code additionalProperties: false} → 400 {@code UNKNOWN_FIELD} — 수정 요청의 {@code fieldKey}·{@code fieldType} 포함,
 * D-021). "생략"과 "명시적 null"을 가려야 하는 항목은 setter 로 받고(Jackson 은 본문에 있는 속성의 setter 만 부른다), nullable 이
 * 아닌 항목의 null 은 {@code Nulls.FAIL} 로 400 {@code REQUIRED} 다. 접근자는 bean getter 이름을 쓰지 않는다(위조 속성 바인딩 차단).
 */
final class CustomFieldRequests {

    /** 계약 {@code name}·{@code label} — 1~100자, 공백뿐 금지. */
    static final int MAX_NAME_LENGTH = 100;
    /** 계약 {@code color} — {@code #rrggbb}(대소문자 무관). */
    static final String COLOR_PATTERN = "^#[0-9a-fA-F]{6}$";
    /** 계약 {@code CreateCustomFieldRequest.fieldKey} — 도메인 {@code CustomFieldPolicies.FIELD_KEY_PATTERN} 과 같다(테스트로 고정). */
    static final String FIELD_KEY_PATTERN = "^[a-z][a-z0-9_]{1,49}$";
    /** 계약 {@code CreateCustomFieldRequest.options.maxItems} — 필드당 활성 옵션 상한과 같다(테스트로 고정). */
    static final int MAX_INITIAL_OPTIONS = 100;

    private CustomFieldRequests() {
    }

    /** 계약 {@code CreateCustomFieldRequest}. */
    static final class CreateCustomFieldRequest {

        @NotNull
        @Pattern(regexp = FIELD_KEY_PATTERN)
        private String fieldKey;

        @NotNull
        @NotBlankText
        @CodePointLength(max = MAX_NAME_LENGTH)
        private String name;

        @NotNull
        private CustomFieldType fieldType;

        private Boolean required;

        @Min(0)
        private Integer position;

        @Valid
        private SettingsInput settings;

        @Size(max = MAX_INITIAL_OPTIONS)
        private List<@NotNull @Valid CreateOptionRequest> options;

        public void setFieldKey(String fieldKey) {
            this.fieldKey = fieldKey;
        }

        public void setName(String name) {
            this.name = name;
        }

        public void setFieldType(CustomFieldType fieldType) {
            this.fieldType = fieldType;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setRequired(Boolean required) {
            this.required = required;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setPosition(Integer position) {
            this.position = position;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setSettings(SettingsInput settings) {
            this.settings = settings;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setOptions(List<CreateOptionRequest> options) {
            this.options = options;
        }

        NewCustomField toDraft() {
            return new NewCustomField(fieldKey, name, fieldType, Boolean.TRUE.equals(required), position,
                    settings == null ? CustomFieldSettings.Patch.NONE : settings.toPatch(),
                    options == null ? List.of() : options.stream().map(CreateOptionRequest::toDraft).toList());
        }
    }

    /**
     * 계약 {@code CustomFieldSettingsInput} — 보낸 키만(부분 변경). {@code multiline} 은 boolean(null 불가), {@code decimalPlaces} 는
     * 0~9 또는 null. 유형과 맞는지는 생성 400 / 수정 422 로 서비스가 판정한다(D-048 A-16).
     */
    static final class SettingsInput {

        private Boolean multiline;
        private boolean multilineSent;

        @Min(0)
        @Max(CustomFieldSettings.MAX_DECIMAL_PLACES)
        private Integer decimalPlaces;
        private boolean decimalPlacesSent;

        @JsonSetter(nulls = Nulls.FAIL)
        public void setMultiline(Boolean multiline) {
            this.multiline = multiline;
            this.multilineSent = true;
        }

        public void setDecimalPlaces(Integer decimalPlaces) {
            this.decimalPlaces = decimalPlaces;
            this.decimalPlacesSent = true;
        }

        CustomFieldSettings.Patch toPatch() {
            return new CustomFieldSettings.Patch(multilineSent, multiline, decimalPlacesSent, decimalPlaces);
        }
    }

    /** 계약 {@code CreateCustomFieldOptionRequest} — 필드 생성의 처음 옵션과 옵션 추가가 같은 형식. */
    static final class CreateOptionRequest {

        @NotNull
        @NotBlankText
        @CodePointLength(max = MAX_NAME_LENGTH)
        private String label;

        @Pattern(regexp = COLOR_PATTERN)
        private String color;

        @Min(0)
        private Integer position;

        public void setLabel(String label) {
            this.label = label;
        }

        public void setColor(String color) {
            this.color = color;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setPosition(Integer position) {
            this.position = position;
        }

        NewOption toDraft() {
            return new NewOption(label, color, position);
        }
    }

    /** 계약 {@code UpdateCustomFieldRequest} — {@code version} + 바꿀 항목 1개 이상({@code minProperties: 2}). */
    static final class UpdateCustomFieldRequest {

        @NotNull
        @Min(0)
        private Long version;

        @NotBlankText
        @CodePointLength(max = MAX_NAME_LENGTH)
        private String name;

        private Boolean required;

        @Min(0)
        private Integer position;

        @Valid
        private SettingsInput settings;

        public void setVersion(Long version) {
            this.version = version;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setName(String name) {
            this.name = name;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setRequired(Boolean required) {
            this.required = required;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setPosition(Integer position) {
            this.position = position;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setSettings(SettingsInput settings) {
            this.settings = settings;
        }

        boolean hasChanges() {
            return name != null || required != null || position != null || settings != null;
        }

        CustomFieldChange toChange() {
            return new CustomFieldChange(version, name, required, position,
                    settings == null ? null : settings.toPatch());
        }
    }

    /** 계약 {@code UpdateCustomFieldOptionRequest} — {@code version} + 바꿀 항목 1개 이상. 색은 nullable(null = 색 없음). */
    static final class UpdateOptionRequest {

        @NotNull
        @Min(0)
        private Long version;

        @NotBlankText
        @CodePointLength(max = MAX_NAME_LENGTH)
        private String label;

        @Pattern(regexp = COLOR_PATTERN)
        private String color;
        private boolean colorSent;

        @Min(0)
        private Integer position;

        public void setVersion(Long version) {
            this.version = version;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setLabel(String label) {
            this.label = label;
        }

        public void setColor(String color) {
            this.color = color;
            this.colorSent = true;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setPosition(Integer position) {
            this.position = position;
        }

        boolean hasChanges() {
            return label != null || colorSent || position != null;
        }

        OptionChange toChange() {
            return new OptionChange(version, label, colorSent, color, position);
        }
    }

    /** 계약 {@code VersionRequest} — 보관·복원(D-009). */
    record VersionRequest(@NotNull @Min(0) Long version) {
    }
}
