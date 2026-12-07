package com.taskflow.task.presentation.rest;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.taskflow.project.application.ProjectViews.TaskCountsView;
import com.taskflow.task.application.TaskViews.BoardColumnView;
import com.taskflow.task.application.TaskViews.BoardView;
import com.taskflow.task.application.TaskViews.DependencyEdgeView;
import com.taskflow.task.application.TaskViews.TaskTreeNodeView;
import com.taskflow.task.application.TaskViews.TaskTreeView;
import com.taskflow.task.application.TaskViews.TimelineMilestoneView;
import com.taskflow.task.application.TaskViews.TimelineView;
import com.taskflow.task.application.TaskViews.TimelineWarningType;
import com.taskflow.task.application.TaskViews.TimelineWarningView;
import com.taskflow.task.domain.DependencyType;
import com.taskflow.task.presentation.rest.TaskResponses.StatusRefResponse;
import com.taskflow.task.presentation.rest.TaskResponses.CustomFieldValueResponse;
import com.taskflow.task.presentation.rest.TaskResponses.TaskSummaryResponse;
import com.taskflow.workflow.domain.WorkflowTransition;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * 보드·타임라인 응답 본문 — 계약 {@code Board}·{@code BoardColumn}·{@code Timeline}·{@code DependencyEdge}·{@code TimelineWarning}·
 * {@code Milestone} 과 필드명·nullable 이 같다(필드는 항상 존재 — D-028). 카드·막대는 리스트와 같은 {@code TaskSummary} 다(같은 Task
 * 모델의 다른 투영).
 */
final class TaskViewResponses {

    private TaskViewResponses() {
    }

    /** 계약 {@code WorkflowTransition}. */
    @JsonPropertyOrder({"fromStatusId", "toStatusId"})
    record TransitionResponse(UUID fromStatusId, UUID toStatusId) {

        static TransitionResponse from(WorkflowTransition transition) {
            return new TransitionResponse(transition.fromStatusId(), transition.toStatusId());
        }
    }

    /** 계약 {@code BoardColumn}. */
    @JsonPropertyOrder({"status", "isDefault", "taskCount", "tasks"})
    record BoardColumnResponse(StatusRefResponse status, @JsonProperty("isDefault") boolean isDefault, int taskCount,
            List<TaskSummaryResponse> tasks) {

        static BoardColumnResponse from(BoardColumnView view) {
            return new BoardColumnResponse(new StatusRefResponse(view.status().id(), view.status().category(),
                    view.status().nameKo(), view.status().nameEn(), view.status().color()), view.isDefault(),
                    view.taskCount(), view.tasks().stream().map(TaskSummaryResponse::from).toList());
        }
    }

    /** 계약 {@code Board}. */
    @JsonPropertyOrder({"projectId", "enforceTransitions", "transitions", "columns", "truncated"})
    record BoardResponse(UUID projectId, boolean enforceTransitions, List<TransitionResponse> transitions,
            List<BoardColumnResponse> columns, boolean truncated) {

        static BoardResponse from(BoardView view) {
            return new BoardResponse(view.projectId(), view.enforceTransitions(),
                    view.transitions().stream().map(TransitionResponse::from).toList(),
                    view.columns().stream().map(BoardColumnResponse::from).toList(), view.truncated());
        }
    }

    /** 계약 {@code DependencyEdge}. */
    @JsonPropertyOrder({"id", "type", "predecessorTaskId", "successorTaskId"})
    record DependencyEdgeResponse(UUID id, DependencyType type, UUID predecessorTaskId, UUID successorTaskId) {

        static DependencyEdgeResponse from(DependencyEdgeView view) {
            return new DependencyEdgeResponse(view.id(), view.type(), view.predecessorTaskId(), view.successorTaskId());
        }
    }

    /** 계약 {@code TimelineWarning}. */
    @JsonPropertyOrder({"type", "dependencyId", "predecessorTaskId", "successorTaskId"})
    record TimelineWarningResponse(TimelineWarningType type, UUID dependencyId, UUID predecessorTaskId,
            UUID successorTaskId) {

        static TimelineWarningResponse from(TimelineWarningView view) {
            return new TimelineWarningResponse(view.type(), view.dependencyId(), view.predecessorTaskId(),
                    view.successorTaskId());
        }
    }

    /** 계약 {@code TaskCounts}. */
    @JsonPropertyOrder({"total", "notStarted", "inProgress", "done", "cancelled", "overdue", "dueSoon", "progress"})
    record TaskCountsResponse(int total, int notStarted, int inProgress, int done, int cancelled, int overdue,
            int dueSoon, Double progress) {

        static TaskCountsResponse from(TaskCountsView view) {
            return new TaskCountsResponse(view.total(), view.notStarted(), view.inProgress(), view.done(),
                    view.cancelled(), view.overdue(), view.dueSoon(), view.progress());
        }
    }

    /** 계약 {@code Milestone} — 타임라인의 마일스톤(보관되지 않은 것, {@code taskCounts} 는 task 가 센다 — D-064). */
    @JsonPropertyOrder({"id", "projectId", "name", "description", "dueDate", "status", "taskCounts", "archived",
            "archivedAt", "version", "createdAt", "updatedAt"})
    record MilestoneResponse(UUID id, UUID projectId, String name, String description, LocalDate dueDate,
            String status, TaskCountsResponse taskCounts, boolean archived, Instant archivedAt, long version,
            Instant createdAt, Instant updatedAt) {

        static MilestoneResponse from(TimelineMilestoneView view) {
            return new MilestoneResponse(view.id(), view.projectId(), view.name(), view.description(), view.dueDate(),
                    view.status(), TaskCountsResponse.from(view.taskCounts()), view.archivedAt() != null,
                    view.archivedAt(), view.version(), view.createdAt(), view.updatedAt());
        }
    }

    /** 계약 {@code Timeline}. */
    @JsonPropertyOrder({"projectId", "today", "tasks", "dependencies", "milestones", "warnings", "truncated"})
    record TimelineResponse(UUID projectId, LocalDate today, List<TaskSummaryResponse> tasks,
            List<DependencyEdgeResponse> dependencies, List<MilestoneResponse> milestones,
            List<TimelineWarningResponse> warnings, boolean truncated) {

        static TimelineResponse from(TimelineView view) {
            return new TimelineResponse(view.projectId(), view.today(),
                    view.tasks().stream().map(TaskSummaryResponse::from).toList(),
                    view.dependencies().stream().map(DependencyEdgeResponse::from).toList(),
                    view.milestones().stream().map(MilestoneResponse::from).toList(),
                    view.warnings().stream().map(TimelineWarningResponse::from).toList(), view.truncated());
        }
    }

    /** 계약 {@code TaskTree}(D-131). */
    @JsonPropertyOrder({"projectId", "today", "nodes", "truncated"})
    record TaskTreeResponse(UUID projectId, LocalDate today, List<TaskTreeNodeResponse> nodes, boolean truncated) {

        static TaskTreeResponse from(TaskTreeView view) {
            return new TaskTreeResponse(view.projectId(), view.today(),
                    view.nodes().stream().map(TaskTreeNodeResponse::from).toList(), view.truncated());
        }
    }

    /** 계약 {@code TaskTreeNode} = {@code TaskListItem}({@code TaskSummary} + {@code customFieldValues}) + {@code matched}. */
    @JsonPropertyOrder({"summary", "customFieldValues", "matched"})
    record TaskTreeNodeResponse(@JsonUnwrapped TaskSummaryResponse summary,
            List<CustomFieldValueResponse> customFieldValues, boolean matched) {

        static TaskTreeNodeResponse from(TaskTreeNodeView view) {
            return new TaskTreeNodeResponse(TaskSummaryResponse.from(view.item().summary()),
                    CustomFieldValueResponse.from(view.item().customFieldValues()), view.matched());
        }
    }
}
