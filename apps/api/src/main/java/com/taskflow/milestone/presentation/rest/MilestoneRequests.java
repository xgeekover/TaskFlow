package com.taskflow.milestone.presentation.rest;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.taskflow.milestone.domain.MilestoneStatus;
import com.taskflow.shared.presentation.rest.validation.NotBlankText;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.hibernate.validator.constraints.CodePointLength;
import org.hibernate.validator.constraints.UniqueElements;

/**
 * milestone 요청 본문 — 계약 스키마와 같은 제약(길이는 코드 포인트 — JSON Schema {@code maxLength}). 알 수 없는 속성은 전역 설정이
 * 거부한다({@code additionalProperties: false} → 400 {@code UNKNOWN_FIELD} — 생성 요청의 {@code status} 도 이것이다, D-048 A-18).
 * 날짜는 전역 엄격 역직렬화기({@code YYYY-MM-DD}, 1000-01-01 ~ 9999-12-31 — D-063: 형식 위반 {@code INVALID_FORMAT}·범위 밖
 * {@code OUT_OF_RANGE}). "생략"과 "명시적 null"을 가려야 하는 요청은 setter 를 쓰고(Jackson 은 본문에 있는 속성의 setter 만 부른다),
 * nullable 이 아닌 항목의 null 은 {@code Nulls.FAIL} 로 400 {@code REQUIRED} 다. 접근자는 bean getter 이름을 쓰지 않는다(위조 속성
 * 바인딩 차단).
 */
final class MilestoneRequests {

    /** 계약 {@code Milestone.name.maxLength}(DB {@code VARCHAR(100)}). */
    static final int MAX_NAME = 100;
    /** 계약 {@code Milestone.description.maxLength}(DB {@code VARCHAR(2000)}). */
    static final int MAX_DESCRIPTION = 2000;
    /** 계약 {@code LinkMilestoneTasksRequest.taskIds.maxItems}. */
    static final int MAX_TASK_IDS = 100;

    private MilestoneRequests() {
    }

    /** 계약 {@code CreateMilestoneRequest} — 이름·{@code dueDate} 필수, 설명 nullable. {@code status} 가 없다(항상 OPEN). */
    record CreateMilestoneRequest(
            @NotNull @NotBlankText @CodePointLength(max = MAX_NAME) String name,
            @CodePointLength(max = MAX_DESCRIPTION) String description,
            @NotNull LocalDate dueDate) {
    }

    /**
     * 계약 {@code UpdateMilestoneRequest} — {@code version} + 바꿀 항목 1개 이상({@code minProperties: 2}). 설명의 null 은 비우고 생략은
     * 그대로. 이름·목표일·상태는 nullable 이 아니라 명시적 null 은 400({@code REQUIRED}).
     */
    static final class UpdateMilestoneRequest {

        @NotNull
        @Min(0)
        private Long version;

        @NotBlankText
        @CodePointLength(max = MAX_NAME)
        private String name;

        @CodePointLength(max = MAX_DESCRIPTION)
        private String description;
        private boolean descriptionSent;

        private LocalDate dueDate;

        private MilestoneStatus status;

        public void setVersion(Long version) {
            this.version = version;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setName(String name) {
            this.name = name;
        }

        public void setDescription(String description) {
            this.description = description;
            this.descriptionSent = true;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setDueDate(LocalDate dueDate) {
            this.dueDate = dueDate;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setStatus(MilestoneStatus status) {
            this.status = status;
        }

        long version() {
            return version;
        }

        String name() {
            return name;
        }

        boolean descriptionSent() {
            return descriptionSent;
        }

        String description() {
            return description;
        }

        LocalDate dueDate() {
            return dueDate;
        }

        MilestoneStatus status() {
            return status;
        }

        /** {@code version} 외에 바꿀 항목이 하나라도 있는가. */
        boolean hasChanges() {
            return name != null || descriptionSent || dueDate != null || status != null;
        }
    }

    /** 계약 {@code VersionRequest} — 보관·복원(D-009). */
    record VersionRequest(@NotNull @Min(0) Long version) {
    }

    /**
     * 계약 {@code LinkMilestoneTasksRequest} — 1~100개, 목록 안 중복은 400 {@code DUPLICATE}(필드 {@code taskIds}), 형식이 아닌 ID 는
     * 400 {@code INVALID_FORMAT}({@code taskIds[<i>]}).
     */
    record LinkMilestoneTasksRequest(
            @NotNull @Size(min = 1, max = MAX_TASK_IDS) @UniqueElements
            List<@NotNull UUID> taskIds) {
    }
}
