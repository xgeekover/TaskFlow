package com.taskflow.task.presentation.rest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.taskflow.customfield.application.CustomFieldViews.CustomFieldValueView;
import com.taskflow.customfield.domain.CustomFieldType;
import com.taskflow.task.application.TaskViews.MilestoneRef;
import com.taskflow.task.application.TaskViews.TaskDetailView;
import com.taskflow.task.application.TaskViews.TaskListItemView;
import com.taskflow.task.application.TaskViews.TaskSummaryView;
import com.taskflow.task.application.TaskViews.UserRef;
import com.taskflow.task.domain.Priority;
import com.taskflow.task.domain.TaskProgress;
import com.taskflow.workflow.domain.StatusCategory;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.annotation.JsonSerialize;

/**
 * task 응답 본문 — 계약 스키마와 필드명·nullable 이 같다(필드는 항상 존재, 값이 없으면 null — D-028). {@code TaskListItem}·{@code Task}
 * 는 {@code TaskSummary} 의 모든 필드에 몇 개를 더한 것이라 요약을 펼쳐(unwrapped) 넣는다. 사용자 정의 필드 값은 계약의
 * {@code fieldType} 판별 유니온 그대로 유형마다 다른 레코드로 낸다. 마일스톤은 연결된 것({@code {id, name}} — 보관된 마일스톤 포함),
 * 없으면 null(D-064).
 */
final class TaskResponses {

    private TaskResponses() {
    }

    /** 계약 {@code ProjectRef}. */
    @JsonPropertyOrder({"id", "name", "workspaceId"})
    record ProjectRefResponse(UUID id, String name, UUID workspaceId) {
    }

    /** 계약 {@code StatusRef}. */
    @JsonPropertyOrder({"id", "category", "nameKo", "nameEn", "color"})
    record StatusRefResponse(UUID id, StatusCategory category, String nameKo, String nameEn, String color) {
    }

    /** 계약 {@code UserSummary} — 이메일 없음. */
    @JsonPropertyOrder({"id", "displayName"})
    record UserSummaryResponse(UUID id, String displayName) {

        static UserSummaryResponse from(UserRef user) {
            return user == null ? null : new UserSummaryResponse(user.id(), user.displayName());
        }
    }

    /** 계약 {@code TaskRef}. */
    @JsonPropertyOrder({"id", "title", "statusCategory", "archived"})
    record TaskRefResponse(UUID id, String title, StatusCategory statusCategory, boolean archived) {
    }

    /** 계약 {@code MilestoneRef}. */
    @JsonPropertyOrder({"id", "name"})
    record MilestoneRefResponse(UUID id, String name) {

        static MilestoneRefResponse from(MilestoneRef milestone) {
            return milestone == null ? null : new MilestoneRefResponse(milestone.id(), milestone.name());
        }
    }

    /** 계약 {@code TaskSummary}. */
    @JsonPropertyOrder({"id", "projectId", "project", "parentTaskId", "parentTask", "statusId", "status", "title",
            "assigneeId", "assignee", "priority", "startDate", "dueDate", "completedAt", "overdue", "dueSoon",
            "milestone", "subtaskCount", "depth", "wbsCode", "progress", "archived", "archivedAt", "version", "createdAt", "updatedAt"})
    record TaskSummaryResponse(UUID id, UUID projectId, ProjectRefResponse project, UUID parentTaskId,
            TaskRefResponse parentTask, UUID statusId, StatusRefResponse status, String title, UUID assigneeId,
            UserSummaryResponse assignee, Priority priority, LocalDate startDate, LocalDate dueDate,
            Instant completedAt, boolean overdue, boolean dueSoon, MilestoneRefResponse milestone, int subtaskCount,
            Integer depth, String wbsCode, TaskProgress progress, boolean archived, Instant archivedAt, long version, Instant createdAt, Instant updatedAt) {

        static TaskSummaryResponse from(TaskSummaryView view) {
            TaskRefResponse parent = view.parentTask() == null ? null
                    : new TaskRefResponse(view.parentTask().id(), view.parentTask().title(),
                            view.parentTask().statusCategory(), view.parentTask().archived());
            return new TaskSummaryResponse(view.id(), view.projectId(),
                    new ProjectRefResponse(view.project().id(), view.project().name(), view.project().workspaceId()),
                    view.parentTaskId(), parent, view.statusId(),
                    new StatusRefResponse(view.status().id(), view.status().category(), view.status().nameKo(),
                            view.status().nameEn(), view.status().color()),
                    view.title(), view.assigneeId(), UserSummaryResponse.from(view.assignee()), view.priority(),
                    view.startDate(), view.dueDate(), view.completedAt(), view.overdue(), view.dueSoon(),
                    MilestoneRefResponse.from(view.milestone()), view.subtaskCount(), view.depth(), view.wbsCode(),
                    view.progress(), view.archived(),
                    view.archivedAt(), view.version(), view.createdAt(), view.updatedAt());
        }
    }

    /** 계약 {@code TaskListItem} = {@code TaskSummary} + {@code customFieldValues}(값이 있는 활성 필드만). */
    @JsonPropertyOrder({"summary", "customFieldValues"})
    record TaskListItemResponse(@JsonUnwrapped TaskSummaryResponse summary,
            List<CustomFieldValueResponse> customFieldValues) {

        static TaskListItemResponse from(TaskListItemView view) {
            return new TaskListItemResponse(TaskSummaryResponse.from(view.summary()),
                    CustomFieldValueResponse.from(view.customFieldValues()));
        }
    }

    /** 계약 {@code Task}(상세) = {@code TaskSummary} + 아래 필드. */
    @JsonPropertyOrder({"summary", "description", "participantIds", "participants", "ancestors", "subtasks",
            "customFieldValues", "archivedBy", "archivedViaParent", "createdBy"})
    record TaskResponse(@JsonUnwrapped TaskSummaryResponse summary, String description, List<UUID> participantIds,
            List<UserSummaryResponse> participants, List<TaskRefResponse> ancestors, List<TaskSummaryResponse> subtasks,
            List<CustomFieldValueResponse> customFieldValues, UserSummaryResponse archivedBy, boolean archivedViaParent,
            UserSummaryResponse createdBy) {

        static TaskResponse from(TaskDetailView view) {
            return new TaskResponse(TaskSummaryResponse.from(view.summary()), view.description(),
                    view.participants().stream().map(UserRef::id).toList(),
                    view.participants().stream().map(UserSummaryResponse::from).toList(),
                    view.ancestors().stream().map(ancestor -> new TaskRefResponse(ancestor.id(), ancestor.title(),
                            ancestor.statusCategory(), ancestor.archived())).toList(),
                    view.subtasks().stream().map(TaskSummaryResponse::from).toList(),
                    CustomFieldValueResponse.from(view.customFieldValues()),
                    UserSummaryResponse.from(view.archivedBy()), view.archivedViaParent(),
                    UserSummaryResponse.from(view.createdBy()));
        }
    }

    // ── 사용자 정의 필드 값 (계약 CustomFieldValue — fieldType 판별 유니온) ──────────────────────

    /**
     * 계약 {@code CustomFieldValue} 의 한 갈래 — 유형마다 {@code value} 의 JSON 타입이 정해져 있고 USER 만 {@code user} 를 더 가진다
     * (다른 유형에는 그 속성이 없다). 값이 있는 활성 필드만 나오므로 {@code value} 는 null 이 아니다.
     */
    sealed interface CustomFieldValueResponse {

        static List<CustomFieldValueResponse> from(List<CustomFieldValueView> views) {
            return views.stream().map(CustomFieldValueResponse::from).toList();
        }

        @SuppressWarnings("unchecked")
        static CustomFieldValueResponse from(CustomFieldValueView view) {
            UUID id = view.fieldId();
            String key = view.fieldKey();
            return switch (view.fieldType()) {
                case TEXT -> new TextValue(id, key, view.fieldType(), (String) view.value());
                case NUMBER -> new NumberValue(id, key, view.fieldType(), (BigDecimal) view.value());
                case DATE -> new DateValue(id, key, view.fieldType(), (LocalDate) view.value());
                case DATETIME -> new DateTimeValue(id, key, view.fieldType(), (Instant) view.value());
                case BOOLEAN -> new BooleanValue(id, key, view.fieldType(), (Boolean) view.value());
                case SINGLE_SELECT -> new OptionValue(id, key, view.fieldType(), (UUID) view.value());
                case MULTI_SELECT -> new OptionsValue(id, key, view.fieldType(), (List<UUID>) view.value());
                case USER -> new UserValue(id, key, view.fieldType(), (UUID) view.value(),
                        new UserSummaryResponse(view.user().id(), view.user().displayName()));
            };
        }
    }

    /** 계약 {@code TextCustomFieldValue}. */
    @JsonPropertyOrder({"fieldId", "fieldKey", "fieldType", "value"})
    record TextValue(UUID fieldId, String fieldKey, CustomFieldType fieldType, String value)
            implements CustomFieldValueResponse {
    }

    /** 계약 {@code NumberCustomFieldValue} — 지수 표기 없이(AC-175 "반올림·지수 표기 변환 없음"). */
    @JsonPropertyOrder({"fieldId", "fieldKey", "fieldType", "value"})
    record NumberValue(UUID fieldId, String fieldKey, CustomFieldType fieldType,
            @JsonSerialize(using = PlainNumberSerializer.class) BigDecimal value) implements CustomFieldValueResponse {
    }

    /** 계약 {@code DateCustomFieldValue}. */
    @JsonPropertyOrder({"fieldId", "fieldKey", "fieldType", "value"})
    record DateValue(UUID fieldId, String fieldKey, CustomFieldType fieldType, LocalDate value)
            implements CustomFieldValueResponse {
    }

    /** 계약 {@code DateTimeCustomFieldValue} — UTC {@code Z}, 저장 정밀도(마이크로초)까지. */
    @JsonPropertyOrder({"fieldId", "fieldKey", "fieldType", "value"})
    record DateTimeValue(UUID fieldId, String fieldKey, CustomFieldType fieldType, Instant value)
            implements CustomFieldValueResponse {
    }

    /** 계약 {@code BooleanCustomFieldValue} — false 도 "값 있음". */
    @JsonPropertyOrder({"fieldId", "fieldKey", "fieldType", "value"})
    record BooleanValue(UUID fieldId, String fieldKey, CustomFieldType fieldType, Boolean value)
            implements CustomFieldValueResponse {
    }

    /** 계약 {@code SingleSelectCustomFieldValue} — 옵션 ID(라벨·색은 필드 정의의 {@code options} 에서 — 보관된 옵션 포함). */
    @JsonPropertyOrder({"fieldId", "fieldKey", "fieldType", "value"})
    record OptionValue(UUID fieldId, String fieldKey, CustomFieldType fieldType, UUID value)
            implements CustomFieldValueResponse {
    }

    /** 계약 {@code MultiSelectCustomFieldValue} — 옵션 ID 목록(옵션 순서). */
    @JsonPropertyOrder({"fieldId", "fieldKey", "fieldType", "value"})
    record OptionsValue(UUID fieldId, String fieldKey, CustomFieldType fieldType, List<UUID> value)
            implements CustomFieldValueResponse {
    }

    /** 계약 {@code UserCustomFieldValue} — 표시용 {@code user} 를 함께 준다. */
    @JsonPropertyOrder({"fieldId", "fieldKey", "fieldType", "value", "user"})
    record UserValue(UUID fieldId, String fieldKey, CustomFieldType fieldType, UUID value, UserSummaryResponse user)
            implements CustomFieldValueResponse {
    }

    /**
     * NUMBER 값을 지수 표기 없는 JSON number 로 — {@code BigDecimal} 의 기본 직렬화({@code toString})는 {@code -0.000000001} 을
     * {@code -1E-9} 로 쓴다. 값은 이미 끝의 0 을 지운 표현이다(customfield).
     */
    static final class PlainNumberSerializer extends ValueSerializer<BigDecimal> {

        @Override
        public void serialize(BigDecimal value, JsonGenerator generator, SerializationContext context) {
            generator.writeNumber(value.toPlainString());
        }
    }
}
