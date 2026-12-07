package com.taskflow.dashboard.presentation.rest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.taskflow.dashboard.application.DashboardViews.OverviewView;
import com.taskflow.dashboard.application.DashboardViews.ProjectDashboardView;
import com.taskflow.dashboard.application.DashboardViews.StatusCountView;
import com.taskflow.project.application.ProjectViews.TaskCountsView;
import com.taskflow.task.application.TaskDashboardQueries.AssigneeCounts;
import com.taskflow.task.application.TaskViews.MilestoneRef;
import com.taskflow.task.application.TaskViews.ProjectRef;
import com.taskflow.task.application.TaskViews.StatusRef;
import com.taskflow.task.application.TaskViews.TaskSummaryView;
import com.taskflow.task.application.TaskViews.UserRef;
import com.taskflow.task.domain.Priority;
import com.taskflow.task.domain.TaskProgress;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * dashboard 응답 본문 — 계약 스키마와 필드명·nullable 이 같다(필드는 항상 존재, 값이 없으면 null — D-028). {@code TaskSummary} 는 task
 * 의 리스트·보드와 같은 표현이다(계약이 같은 스키마 — 다른 모듈의 presentation 을 쓸 수 없어 같은 모양을 여기 둔다, AR-06).
 */
final class DashboardResponses {

    private DashboardResponses() {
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

    /** 계약 {@code DashboardOverview}. */
    @JsonPropertyOrder({"today", "dueSoonDays", "workspaceId", "projectCount", "myTasks", "allTasks"})
    record DashboardOverviewResponse(LocalDate today, int dueSoonDays, UUID workspaceId, int projectCount,
            TaskCountsResponse myTasks, TaskCountsResponse allTasks) {

        static DashboardOverviewResponse from(OverviewView view) {
            return new DashboardOverviewResponse(view.today(), view.dueSoonDays(), view.workspaceId(),
                    view.projectCount(), TaskCountsResponse.from(view.myTasks()),
                    TaskCountsResponse.from(view.allTasks()));
        }
    }

    /** 계약 {@code ProjectRef}. */
    @JsonPropertyOrder({"id", "name", "workspaceId"})
    record ProjectRefResponse(UUID id, String name, UUID workspaceId) {

        static ProjectRefResponse from(ProjectRef project) {
            return new ProjectRefResponse(project.id(), project.name(), project.workspaceId());
        }
    }

    /** 계약 {@code StatusRef}. */
    @JsonPropertyOrder({"id", "category", "nameKo", "nameEn", "color"})
    record StatusRefResponse(UUID id, StatusCategory category, String nameKo, String nameEn, String color) {

        static StatusRefResponse from(StatusRef status) {
            return new StatusRefResponse(status.id(), status.category(), status.nameKo(), status.nameEn(),
                    status.color());
        }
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

    /** 계약 {@code TaskSummary} — 내 업무·지연 업무의 항목. */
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
            return new TaskSummaryResponse(view.id(), view.projectId(), ProjectRefResponse.from(view.project()),
                    view.parentTaskId(), parent, view.statusId(), StatusRefResponse.from(view.status()), view.title(),
                    view.assigneeId(), UserSummaryResponse.from(view.assignee()), view.priority(), view.startDate(),
                    view.dueDate(), view.completedAt(), view.overdue(), view.dueSoon(),
                    MilestoneRefResponse.from(view.milestone()), view.subtaskCount(), view.depth(), view.wbsCode(),
                    view.progress(), view.archived(),
                    view.archivedAt(), view.version(), view.createdAt(), view.updatedAt());
        }
    }

    /** 계약 {@code StatusTaskCount}. */
    @JsonPropertyOrder({"status", "count"})
    record StatusTaskCountResponse(StatusRefResponse status, int count) {

        static StatusTaskCountResponse from(StatusCountView view) {
            return new StatusTaskCountResponse(StatusRefResponse.from(view.status()), view.count());
        }
    }

    /** 계약 {@code AssigneeTaskCounts} — {@code assignee} 가 null 이면 "담당자 없음" 묶음. */
    @JsonPropertyOrder({"assignee", "taskCounts"})
    record AssigneeTaskCountsResponse(UserSummaryResponse assignee, TaskCountsResponse taskCounts) {

        static AssigneeTaskCountsResponse from(AssigneeCounts counts) {
            return new AssigneeTaskCountsResponse(UserSummaryResponse.from(counts.assignee()),
                    TaskCountsResponse.from(counts.taskCounts()));
        }
    }

    /** 계약 {@code ProjectDashboard}. */
    @JsonPropertyOrder({"project", "today", "dueSoonDays", "taskCounts", "byStatus", "byAssignee"})
    record ProjectDashboardResponse(ProjectRefResponse project, LocalDate today, int dueSoonDays,
            TaskCountsResponse taskCounts, List<StatusTaskCountResponse> byStatus,
            List<AssigneeTaskCountsResponse> byAssignee) {

        static ProjectDashboardResponse from(ProjectDashboardView view) {
            return new ProjectDashboardResponse(ProjectRefResponse.from(view.project()), view.today(),
                    view.dueSoonDays(), TaskCountsResponse.from(view.taskCounts()),
                    view.byStatus().stream().map(StatusTaskCountResponse::from).toList(),
                    view.byAssignee().stream().map(AssigneeTaskCountsResponse::from).toList());
        }
    }
}
