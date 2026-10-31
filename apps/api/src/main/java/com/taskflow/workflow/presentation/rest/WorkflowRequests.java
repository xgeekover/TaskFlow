package com.taskflow.workflow.presentation.rest;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.taskflow.shared.presentation.rest.validation.NotBlankText;
import com.taskflow.workflow.domain.StatusCategory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.hibernate.validator.constraints.CodePointLength;
import org.hibernate.validator.constraints.UniqueElements;

/**
 * workflow 요청 본문 — 계약 스키마와 같은 제약(길이는 코드 포인트 — JSON Schema {@code maxLength}). 알 수 없는 속성은 전역 설정이
 * 거부한다({@code additionalProperties: false} → 400 {@code UNKNOWN_FIELD} — 상태 수정의 {@code category} 도 이것이다, D-015a).
 * "생략"과 "명시적 null"을 가려야 하는 요청은 setter 를 쓰고(Jackson 은 본문에 있는 속성의 setter 만 부른다), nullable 이 아닌 항목의
 * null 은 {@code Nulls.FAIL} 로 400 {@code REQUIRED} 다. 접근자는 bean getter 이름을 쓰지 않는다(위조 속성 바인딩 차단).
 */
final class WorkflowRequests {

    /** 계약 {@code StatusRef.color}·{@code WorkflowStatus.color} — {@code #RRGGBB}(대소문자 허용). */
    static final String COLOR_PATTERN = "#[0-9a-fA-F]{6}";
    /** 계약 상태 이름 {@code maxLength: 50}. */
    static final int MAX_NAME = 50;
    /** 계약 {@code ReplaceWorkflowTransitionsRequest.transitions.maxItems}. */
    static final int MAX_TRANSITIONS = 1000;

    private WorkflowRequests() {
    }

    /**
     * 계약 {@code CreateWorkflowStatusRequest}. {@code position}·{@code isDefault} 는 생략할 수 있지만 nullable 이 아니라 명시적 null 은
     * 400({@code REQUIRED}). {@code color} 는 nullable(기본 색).
     */
    static final class CreateWorkflowStatusRequest {

        @NotNull
        private StatusCategory category;

        @NotNull
        @NotBlankText
        @CodePointLength(max = MAX_NAME)
        private String nameKo;

        @NotNull
        @NotBlankText
        @CodePointLength(max = MAX_NAME)
        private String nameEn;

        @Pattern(regexp = COLOR_PATTERN)
        private String color;

        @Min(0)
        private Integer position;

        private Boolean isDefault;

        public void setCategory(StatusCategory category) {
            this.category = category;
        }

        public void setNameKo(String nameKo) {
            this.nameKo = nameKo;
        }

        public void setNameEn(String nameEn) {
            this.nameEn = nameEn;
        }

        public void setColor(String color) {
            this.color = color;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setPosition(Integer position) {
            this.position = position;
        }

        @JsonProperty("isDefault")
        @JsonSetter(nulls = Nulls.FAIL)
        public void setIsDefault(Boolean isDefault) {
            this.isDefault = isDefault;
        }

        StatusCategory category() {
            return category;
        }

        String nameKo() {
            return nameKo;
        }

        String nameEn() {
            return nameEn;
        }

        String color() {
            return color;
        }

        Integer position() {
            return position;
        }

        boolean defaultRequested() {
            return Boolean.TRUE.equals(isDefault);
        }
    }

    /**
     * 계약 {@code UpdateWorkflowStatusRequest} — {@code version} + 바꿀 항목 1개 이상({@code minProperties: 2}). {@code color} 의 null 은
     * 기본 색으로, 생략은 그대로. 이름·위치는 nullable 이 아니라 명시적 null 은 400. {@code isDefault} 는 {@code true} 만({@code const} —
     * {@code false} 는 400 {@code INVALID_VALUE}: 기본을 해제하려면 다른 상태를 기본으로 지정한다).
     */
    static final class UpdateWorkflowStatusRequest {

        @NotNull
        @Min(0)
        private Long version;

        @NotBlankText
        @CodePointLength(max = MAX_NAME)
        private String nameKo;

        @NotBlankText
        @CodePointLength(max = MAX_NAME)
        private String nameEn;

        @Pattern(regexp = COLOR_PATTERN)
        private String color;
        private boolean colorSent;

        @Min(0)
        private Integer position;

        @AssertTrue
        private Boolean isDefault;

        public void setVersion(Long version) {
            this.version = version;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setNameKo(String nameKo) {
            this.nameKo = nameKo;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setNameEn(String nameEn) {
            this.nameEn = nameEn;
        }

        public void setColor(String color) {
            this.color = color;
            this.colorSent = true;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setPosition(Integer position) {
            this.position = position;
        }

        @JsonProperty("isDefault")
        @JsonSetter(nulls = Nulls.FAIL)
        public void setIsDefault(Boolean isDefault) {
            this.isDefault = isDefault;
        }

        long version() {
            return version;
        }

        String nameKo() {
            return nameKo;
        }

        String nameEn() {
            return nameEn;
        }

        boolean colorSent() {
            return colorSent;
        }

        String color() {
            return color;
        }

        Integer position() {
            return position;
        }

        boolean defaultRequested() {
            return Boolean.TRUE.equals(isDefault);
        }

        /** {@code version} 외에 바꿀 항목이 하나라도 있는가. */
        boolean hasChanges() {
            return nameKo != null || nameEn != null || colorSent || position != null || isDefault != null;
        }
    }

    /** 계약 {@code ArchiveWorkflowStatusRequest} — 보관되지 않은 Task 가 남았으면 {@code replacementStatusId} 가 필수다(서버가 판정). */
    record ArchiveWorkflowStatusRequest(@NotNull @Min(0) Long version, UUID replacementStatusId) {
    }

    /** 계약 {@code WorkflowTransition}. */
    record WorkflowTransitionRequest(@NotNull UUID fromStatusId, @NotNull UUID toStatusId) {
    }

    /**
     * 계약 {@code ReplaceWorkflowTransitionsRequest} — 셋 다 필수, {@code version} 은 프로젝트 설정의 version(D-041 C-01). 목록 안 중복은
     * 400 {@code DUPLICATE}(필드 {@code transitions}), 같은 상태 사이의 전환은 컨트롤러가 400 {@code INVALID_VALUE} 로 거른다.
     */
    record ReplaceWorkflowTransitionsRequest(@NotNull @Min(0) Long version, @NotNull Boolean enforceTransitions,
            @NotNull @Size(max = MAX_TRANSITIONS) @UniqueElements
            List<@NotNull @Valid WorkflowTransitionRequest> transitions) {
    }
}
