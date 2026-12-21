package com.taskflow.project.presentation.rest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.taskflow.project.application.AdminProjectQueryService.AdminProjectView;
import com.taskflow.project.application.ProjectViews.FromTeamResult;
import com.taskflow.project.application.ProjectViews.ProjectMemberView;
import com.taskflow.project.application.ProjectViews.ProjectView;
import com.taskflow.project.application.ProjectViews.TaskCountsView;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.project.domain.ProjectStatus;
import com.taskflow.workspace.domain.WorkspaceType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** project 응답 본문 — 계약 스키마와 필드명·nullable 이 같다(필드는 항상 존재, 값이 없으면 null — D-028). */
final class ProjectResponses {

    private ProjectResponses() {
    }

    /** 계약 {@code WorkspaceRef}. */
    @JsonPropertyOrder({"id", "name", "type"})
    record WorkspaceRefResponse(UUID id, String name, WorkspaceType type) {
    }

    /** 계약 {@code TeamRef}. */
    @JsonPropertyOrder({"id", "name"})
    record TeamRefResponse(UUID id, String name) {
    }

    /** 계약 {@code UserSummary}. */
    @JsonPropertyOrder({"id", "displayName"})
    record UserSummaryResponse(UUID id, String displayName) {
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

    /** 계약 {@code Project} — 목록과 상세가 같은 표현. */
    @JsonPropertyOrder({"id", "workspaceId", "workspace", "teamId", "team", "name", "description", "status", "startDate",
            "dueDate", "ownerId", "owner", "myRole", "memberCount", "taskCounts", "archived", "archivedAt", "version",
            "createdAt", "updatedAt"})
    record ProjectResponse(UUID id, UUID workspaceId, WorkspaceRefResponse workspace, UUID teamId,
            TeamRefResponse team, String name, String description, ProjectStatus status, LocalDate startDate,
            LocalDate dueDate, UUID ownerId, UserSummaryResponse owner, ProjectRole myRole, int memberCount,
            TaskCountsResponse taskCounts, boolean archived, Instant archivedAt, long version, Instant createdAt,
            Instant updatedAt) {

        static ProjectResponse from(ProjectView view) {
            TeamRefResponse team = view.team() == null ? null
                    : new TeamRefResponse(view.team().id(), view.team().name());
            return new ProjectResponse(view.id(), view.workspace().id(),
                    new WorkspaceRefResponse(view.workspace().id(), view.workspace().name(), view.workspace().type()),
                    team == null ? null : team.id(), team, view.name(), view.description(), view.status(),
                    view.startDate(), view.dueDate(), view.owner().id(),
                    new UserSummaryResponse(view.owner().id(), view.owner().displayName()), view.myRole(),
                    view.memberCount(), TaskCountsResponse.from(view.taskCounts()), view.archivedAt() != null,
                    view.archivedAt(), view.version(), view.createdAt(), view.updatedAt());
        }
    }

    /** 계약 {@code AdminProjectSummary} — 시스템 관리 목록의 한 줄(D-147). 소유자는 표시 이름만. */
    @JsonPropertyOrder({"id", "name", "workspace", "owner", "archived", "archivedAt", "version", "attachmentMaxFileSizeBytes",
            "workspaceAttachmentMaxFileSizeBytes", "effectiveAttachmentMaxFileSizeBytes"})
    record AdminProjectResponse(UUID id, String name, WorkspaceRefResponse workspace, UserSummaryResponse owner,
            boolean archived, Instant archivedAt, long version, Long attachmentMaxFileSizeBytes,
            long workspaceAttachmentMaxFileSizeBytes, long effectiveAttachmentMaxFileSizeBytes) {

        static AdminProjectResponse from(AdminProjectView view) {
            return new AdminProjectResponse(view.id(), view.name(),
                    new WorkspaceRefResponse(view.workspace().id(), view.workspace().name(), view.workspace().type()),
                    new UserSummaryResponse(view.owner().id(), view.owner().displayName()), view.archivedAt() != null,
                    view.archivedAt(), view.version(), view.attachmentMaxFileSizeBytes(),
                    view.workspaceAttachmentMaxFileSizeBytes(), view.effectiveAttachmentMaxFileSizeBytes());
        }
    }

    /** 계약 {@code ProjectMember}. */
    @JsonPropertyOrder({"userId", "email", "displayName", "role", "joinedAt", "version"})
    record ProjectMemberResponse(UUID userId, String email, String displayName, ProjectRole role, Instant joinedAt,
            long version) {

        static ProjectMemberResponse from(ProjectMemberView view) {
            return new ProjectMemberResponse(view.userId(), view.email(), view.displayName(), view.role(),
                    view.joinedAt(), view.version());
        }
    }

    /** 계약 {@code ProjectMemberList} — 페이지 없이 {@code items}(프로젝트 구성원 상한 1,000). */
    record ProjectMemberListResponse(List<ProjectMemberResponse> items) {
    }

    /** 계약 {@code AddProjectMembersFromTeamResult}. */
    @JsonPropertyOrder({"added", "skipped"})
    record FromTeamResultResponse(int added, int skipped) {

        static FromTeamResultResponse from(FromTeamResult result) {
            return new FromTeamResultResponse(result.added(), result.skipped());
        }
    }
}
