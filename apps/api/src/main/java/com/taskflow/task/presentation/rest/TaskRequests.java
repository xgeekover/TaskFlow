package com.taskflow.task.presentation.rest;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.taskflow.shared.presentation.rest.validation.NotBlankText;
import com.taskflow.task.domain.DependencyType;
import com.taskflow.task.domain.Priority;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.hibernate.validator.constraints.CodePointLength;
import org.hibernate.validator.constraints.UniqueElements;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.node.NullNode;

/**
 * task 요청 본문 — 계약 스키마와 같은 제약(길이는 코드 포인트 — JSON Schema {@code maxLength}). 알 수 없는 속성은 전역 설정이
 * 거부한다({@code additionalProperties: false} → 400 {@code UNKNOWN_FIELD}). "생략"과 "명시적 null"을 가려야 하는 요청은 setter 를
 * 쓰고(Jackson 은 본문에 있는 속성의 setter 만 부른다), nullable 이 아닌 항목의 null 은 {@code Nulls.FAIL} 로 400 {@code REQUIRED}
 * 다. 접근자는 bean getter 이름을 쓰지 않는다(위조 속성 바인딩 차단).
 */
final class TaskRequests {

    /** 계약 {@code CreateTaskRequest.participantIds}·{@code ReplaceTaskParticipantsRequest} — {@code maxItems: 50}(D-047). */
    static final int MAX_PARTICIPANTS = 50;
    /** 계약 {@code customFieldValues.maxItems}. */
    static final int MAX_CUSTOM_FIELD_VALUES = 50;

    private TaskRequests() {
    }

    /**
     * 계약 {@code CreateTaskRequest}. {@code statusId}·{@code priority}·목록은 생략할 수 있지만 nullable 이 아니라 명시적 null 은 400.
     * 설명·담당자·일정·부모는 nullable.
     */
    static final class CreateTaskRequest {

        @NotNull
        @NotBlankText
        @CodePointLength(max = 200)
        private String title;

        @CodePointLength(max = 20_000)
        private String description;

        private UUID statusId;

        private UUID assigneeId;

        @Size(max = MAX_PARTICIPANTS)
        @UniqueElements
        private List<@NotNull UUID> participantIds;

        private Priority priority;

        private LocalDate startDate;

        private LocalDate dueDate;

        private UUID parentTaskId;

        @Size(max = MAX_CUSTOM_FIELD_VALUES)
        private List<@NotNull CustomFieldValueInputRequest> customFieldValues;

        public void setTitle(String title) {
            this.title = title;
        }

        public void setDescription(String description) {
            this.description = description;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setStatusId(UUID statusId) {
            this.statusId = statusId;
        }

        public void setAssigneeId(UUID assigneeId) {
            this.assigneeId = assigneeId;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setParticipantIds(List<UUID> participantIds) {
            this.participantIds = participantIds;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setPriority(Priority priority) {
            this.priority = priority;
        }

        public void setStartDate(LocalDate startDate) {
            this.startDate = startDate;
        }

        public void setDueDate(LocalDate dueDate) {
            this.dueDate = dueDate;
        }

        public void setParentTaskId(UUID parentTaskId) {
            this.parentTaskId = parentTaskId;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setCustomFieldValues(List<CustomFieldValueInputRequest> customFieldValues) {
            this.customFieldValues = customFieldValues;
        }

        String title() {
            return title;
        }

        String description() {
            return description;
        }

        UUID statusId() {
            return statusId;
        }

        UUID assigneeId() {
            return assigneeId;
        }

        List<UUID> participantIds() {
            return participantIds == null ? List.of() : participantIds;
        }

        Priority priority() {
            return priority;
        }

        LocalDate startDate() {
            return startDate;
        }

        LocalDate dueDate() {
            return dueDate;
        }

        UUID parentTaskId() {
            return parentTaskId;
        }

        List<CustomFieldValueInputRequest> customFieldValues() {
            return customFieldValues == null ? List.of() : customFieldValues;
        }
    }

    /**
     * 계약 {@code UpdateTaskRequest} — {@code version} + 바꿀 항목 1개 이상({@code minProperties: 2}). nullable 항목(설명·담당자·일정·
     * 부모)의 null 은 값을 지우고, 생략은 그대로 둔다. {@code title}·{@code statusId}·{@code priority}·{@code customFieldValues} 는
     * nullable 이 아니라 명시적 null 은 400. 참여자는 {@code PUT …/participants}, {@code projectId} 는 바꿀 수 없다(보내면
     * {@code UNKNOWN_FIELD}).
     */
    static final class UpdateTaskRequest {

        @NotNull
        @Min(0)
        private Long version;

        @NotBlankText
        @CodePointLength(max = 200)
        private String title;
        private boolean titleSent;

        @CodePointLength(max = 20_000)
        private String description;
        private boolean descriptionSent;

        private UUID statusId;
        private boolean statusIdSent;

        private UUID assigneeId;
        private boolean assigneeIdSent;

        private Priority priority;
        private boolean prioritySent;

        private LocalDate startDate;
        private boolean startDateSent;

        private LocalDate dueDate;
        private boolean dueDateSent;

        private UUID parentTaskId;
        private boolean parentTaskIdSent;

        @Size(max = MAX_CUSTOM_FIELD_VALUES)
        private List<@NotNull CustomFieldValueInputRequest> customFieldValues;

        public void setVersion(Long version) {
            this.version = version;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setTitle(String title) {
            this.title = title;
            this.titleSent = true;
        }

        public void setDescription(String description) {
            this.description = description;
            this.descriptionSent = true;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setStatusId(UUID statusId) {
            this.statusId = statusId;
            this.statusIdSent = true;
        }

        public void setAssigneeId(UUID assigneeId) {
            this.assigneeId = assigneeId;
            this.assigneeIdSent = true;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setPriority(Priority priority) {
            this.priority = priority;
            this.prioritySent = true;
        }

        public void setStartDate(LocalDate startDate) {
            this.startDate = startDate;
            this.startDateSent = true;
        }

        public void setDueDate(LocalDate dueDate) {
            this.dueDate = dueDate;
            this.dueDateSent = true;
        }

        public void setParentTaskId(UUID parentTaskId) {
            this.parentTaskId = parentTaskId;
            this.parentTaskIdSent = true;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setCustomFieldValues(List<CustomFieldValueInputRequest> customFieldValues) {
            this.customFieldValues = customFieldValues;
        }

        long version() {
            return version;
        }

        String title() {
            return title;
        }

        boolean descriptionSent() {
            return descriptionSent;
        }

        String description() {
            return description;
        }

        UUID statusId() {
            return statusId;
        }

        boolean assigneeIdSent() {
            return assigneeIdSent;
        }

        UUID assigneeId() {
            return assigneeId;
        }

        Priority priority() {
            return priority;
        }

        boolean startDateSent() {
            return startDateSent;
        }

        LocalDate startDate() {
            return startDate;
        }

        boolean dueDateSent() {
            return dueDateSent;
        }

        LocalDate dueDate() {
            return dueDate;
        }

        boolean parentTaskIdSent() {
            return parentTaskIdSent;
        }

        UUID parentTaskId() {
            return parentTaskId;
        }

        /** 보내지 않았으면 null(빈 배열과 다르다 — 빈 배열은 "보냄"이라 필수 필드 검사가 돈다, D-021). */
        List<CustomFieldValueInputRequest> customFieldValues() {
            return customFieldValues;
        }

        /** {@code version} 외에 바꿀 항목이 하나라도 있는가. */
        boolean hasChanges() {
            return titleSent || descriptionSent || statusIdSent || assigneeIdSent || prioritySent || startDateSent
                    || dueDateSent || parentTaskIdSent || customFieldValues != null;
        }
    }

    /** 계약 {@code ReplaceTaskParticipantsRequest} — 전체 교체(빈 배열 = 모두 제거), 목록 안 중복 400(D-020), 최대 50명(D-047). */
    record ReplaceTaskParticipantsRequest(
            @NotNull @Min(0) Long version,
            @NotNull @Size(max = MAX_PARTICIPANTS) @UniqueElements List<@NotNull UUID> participantIds) {
    }

    /** 계약 {@code VersionRequest} — 보관·복원(D-009). */
    record VersionRequest(@NotNull @Min(0) Long version) {
    }

    /** 계약 {@code ChangeTaskStatusRequest} — 둘 다 필수, null 불가(누락·null → 400 {@code REQUIRED}). */
    record ChangeTaskStatusRequest(@NotNull @Min(0) Long version, @NotNull UUID statusId) {
    }

    /**
     * 계약 {@code ChangeTaskScheduleRequest} — 세 속성 모두 필수이고 두 날짜는 nullable({@code null} = 비움). 날짜를 <b>보내지 않으면</b>
     * 400 {@code REQUIRED}(그 속성 경로) — 보냈는지는 setter 가 부른 값 상자({@link Sent})로 가린다(누락이면 상자가 없다). 날짜 형식·범위
     * 는 전역 엄격 역직렬화기가 본다(D-063 — 1000-01-01 ~ 9999-12-31, {@code INVALID_FORMAT}·{@code OUT_OF_RANGE}).
     */
    static final class ChangeTaskScheduleRequest {

        @NotNull
        @Min(0)
        private Long version;

        @NotNull
        private Sent<LocalDate> startDate;

        @NotNull
        private Sent<LocalDate> dueDate;

        public void setVersion(Long version) {
            this.version = version;
        }

        public void setStartDate(LocalDate startDate) {
            this.startDate = new Sent<>(startDate);
        }

        public void setDueDate(LocalDate dueDate) {
            this.dueDate = new Sent<>(dueDate);
        }

        long version() {
            return version;
        }

        LocalDate startDate() {
            return startDate.value();
        }

        LocalDate dueDate() {
            return dueDate.value();
        }
    }

    /**
     * 계약 {@code MoveTaskRequest} — 세 속성 모두 필수이고 {@code parentTaskId}·{@code afterTaskId} 는 nullable({@code null} = 최상위·맨
     * 앞, D-131). 보내지 않으면 400 {@code REQUIRED}(그 속성 경로) — 보냈는지는 {@link Sent} 상자로 가린다({@link ChangeTaskScheduleRequest}
     * 와 같다). 생략을 "그대로"로 읽지 않는다 — 생략된 부모를 최상위로 읽으면 실수로 트리를 바꾼다.
     */
    static final class MoveTaskRequest {

        @NotNull
        @Min(0)
        private Long version;

        @NotNull
        private Sent<UUID> parentTaskId;

        @NotNull
        private Sent<UUID> afterTaskId;

        public void setVersion(Long version) {
            this.version = version;
        }

        public void setParentTaskId(UUID parentTaskId) {
            this.parentTaskId = new Sent<>(parentTaskId);
        }

        public void setAfterTaskId(UUID afterTaskId) {
            this.afterTaskId = new Sent<>(afterTaskId);
        }

        long version() {
            return version;
        }

        UUID parentTaskId() {
            return parentTaskId.value();
        }

        UUID afterTaskId() {
            return afterTaskId.value();
        }
    }

    /**
     * 계약 {@code AddTaskDependencyRequest} — {@code predecessorTaskId} 필수, {@code type} 은 생략하면 {@code FINISH_TO_START}(nullable
     * 이 아니라 명시적 null 은 400). {@code version} 은 받지 않는다(증분 연산 — README §5, 보내면 {@code UNKNOWN_FIELD}).
     */
    static final class AddTaskDependencyRequest {

        @NotNull
        private UUID predecessorTaskId;

        private DependencyType type;

        public void setPredecessorTaskId(UUID predecessorTaskId) {
            this.predecessorTaskId = predecessorTaskId;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setType(DependencyType type) {
            this.type = type;
        }

        UUID predecessorTaskId() {
            return predecessorTaskId;
        }

        DependencyType type() {
            return type == null ? DependencyType.DEFAULT : type;
        }
    }

    /** 보낸 값 상자 — 요청 본문에 속성이 있었다는 표시(값은 null 일 수 있다). */
    record Sent<T>(T value) {
    }

    /**
     * 계약 {@code CustomFieldValueInput} 한 항목 — {@code fieldType} 판별 유니온. 값의 형식은 유형마다 다르므로 여기서는 원래 JSON 값을
     * 받고 {@link CustomFieldValueInputs} 가 유형별로 검사한다(오류 위치를 배열 인덱스가 아니라 {@code customFieldValues.<fieldId>}
     * 로 가리키기 위해 — D-050). {@code value} 는 필수지만 nullable 이라(null = 값 삭제) "보냄" 표시로 생략과 null 을 가른다.
     */
    static final class CustomFieldValueInputRequest {

        private UUID fieldId;
        private String fieldType;
        private JsonNode value;
        private boolean valueSent;

        public void setFieldId(UUID fieldId) {
            this.fieldId = fieldId;
        }

        public void setFieldType(String fieldType) {
            this.fieldType = fieldType;
        }

        @JsonDeserialize(using = ExactJsonValueDeserializer.class)
        public void setValue(JsonNode value) {
            this.value = value == null ? NullNode.getInstance() : value;
            this.valueSent = true;
        }

        UUID fieldId() {
            return fieldId;
        }

        String fieldType() {
            return fieldType;
        }

        /** 보낸 JSON 값({@code null} 은 {@link NullNode}). 보내지 않았으면 null. */
        JsonNode value() {
            return value;
        }

        boolean valueSent() {
            return valueSent;
        }
    }

    /**
     * 사용자 정의 필드 값의 원래 JSON — 숫자는 {@code double} 을 거치지 않고 {@link java.math.BigDecimal} 로 읽는다(D-021b: 유효 숫자
     * 15자리·소수 9자리 판정이 반올림으로 흐려지지 않게). 그 밖의 값은 그대로 트리로 읽는다. 명시적 null 은 {@link NullNode}.
     */
    static final class ExactJsonValueDeserializer extends ValueDeserializer<JsonNode> {

        @Override
        public JsonNode deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.currentToken() != null && parser.currentToken().isNumeric()) {
                return context.getNodeFactory().numberNode(parser.getDecimalValue());
            }
            return context.readTree(parser);
        }

        @Override
        public JsonNode getNullValue(DeserializationContext context) {
            return NullNode.getInstance();
        }
    }
}
