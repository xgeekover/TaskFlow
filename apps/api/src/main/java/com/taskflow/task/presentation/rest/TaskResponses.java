package com.taskflow.task.presentation.rest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.taskflow.task.application.TaskViews.MilestoneRef;
import com.taskflow.task.application.TaskViews.TaskDetailView;
import com.taskflow.task.application.TaskViews.TaskSummaryView;
import com.taskflow.task.application.TaskViews.UserRef;
import com.taskflow.task.domain.Priority;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * task 응답 본문 — 계약 스키마와 필드명·nullable 이 같다(필드는 항상 존재, 값이 없으면 null — D-028). {@code TaskListItem}·{@code Task}
 * 는 {@code TaskSummary} 의 모든 필드에 몇 개를 더한 것이라 요약을 펼쳐(unwrapped) 넣는다.
 *
 * <p>Phase 3 의 빈 자리: 사용자 정의 필드 값은 Phase 4 부터(항상 빈 배열), 마일스톤은 Phase 5 부터(항상 null).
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
            "milestone", "subtaskCount", "archived", "archivedAt", "version", "createdAt", "updatedAt"})
    record TaskSummaryResponse(UUID id, UUID projectId, ProjectRefResponse project, UUID parentTaskId,
            TaskRefResponse parentTask, UUID statusId, StatusRefResponse status, String title, UUID assigneeId,
            UserSummaryResponse assignee, Priority priority, LocalDate startDate, LocalDate dueDate,
            Instant completedAt, boolean overdue, boolean dueSoon, MilestoneRefResponse milestone, int subtaskCount,
            boolean archived, Instant archivedAt, long version, Instant createdAt, Instant updatedAt) {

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
                    MilestoneRefResponse.from(view.milestone()), view.subtaskCount(), view.archived(),
                    view.archivedAt(), view.version(), view.createdAt(), view.updatedAt());
        }
    }

    /** 계약 {@code TaskListItem} = {@code TaskSummary} + {@code customFieldValues}(값이 있는 활성 필드만 — Phase 4 전에는 빈 배열). */
    @JsonPropertyOrder({"summary", "customFieldValues"})
    record TaskListItemResponse(@JsonUnwrapped TaskSummaryResponse summary, List<Object> customFieldValues) {

        static TaskListItemResponse from(TaskSummaryView view) {
            return new TaskListItemResponse(TaskSummaryResponse.from(view), List.of());
        }
    }

    /** 계약 {@code Task}(상세) = {@code TaskSummary} + 아래 필드. */
    @JsonPropertyOrder({"summary", "description", "participantIds", "participants", "subtasks", "customFieldValues",
            "archivedBy", "archivedViaParent", "createdBy"})
    record TaskResponse(@JsonUnwrapped TaskSummaryResponse summary, String description, List<UUID> participantIds,
            List<UserSummaryResponse> participants, List<TaskSummaryResponse> subtasks, List<Object> customFieldValues,
            UserSummaryResponse archivedBy, boolean archivedViaParent, UserSummaryResponse createdBy) {

        static TaskResponse from(TaskDetailView view) {
            return new TaskResponse(TaskSummaryResponse.from(view.summary()), view.description(),
                    view.participants().stream().map(UserRef::id).toList(),
                    view.participants().stream().map(UserSummaryResponse::from).toList(),
                    view.subtasks().stream().map(TaskSummaryResponse::from).toList(), List.of(),
                    UserSummaryResponse.from(view.archivedBy()), view.archivedViaParent(),
                    UserSummaryResponse.from(view.createdBy()));
        }
    }
}
