package com.taskflow.workspace.presentation.rest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceMemberView;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceView;
import com.taskflow.workspace.domain.WorkspaceRole;
import com.taskflow.workspace.domain.WorkspaceType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** workspace 응답 본문 — 계약 스키마와 필드명·nullable 이 같다(필드는 항상 존재 — D-028). */
final class WorkspaceResponses {

    private WorkspaceResponses() {
    }

    /** 계약 {@code Workspace}. */
    @JsonPropertyOrder({"id", "type", "name", "description", "myRole", "memberCount", "attachmentMaxFileSizeBytes",
            "attachmentQuotaBytes", "version", "createdAt", "updatedAt"})
    record WorkspaceResponse(UUID id, WorkspaceType type, String name, String description, WorkspaceRole myRole,
            int memberCount, Long attachmentMaxFileSizeBytes, Long attachmentQuotaBytes, long version, Instant createdAt,
            Instant updatedAt) {

        static WorkspaceResponse from(WorkspaceView view) {
            return new WorkspaceResponse(view.id(), view.type(), view.name(), view.description(), view.myRole(),
                    view.memberCount(), view.attachmentMaxFileSizeBytes(), view.attachmentQuotaBytes(), view.version(),
                    view.createdAt(), view.updatedAt());
        }
    }

    /** 계약 {@code WorkspaceList} — 페이지 없이 {@code items}(사용자당 최대 100). */
    record WorkspaceListResponse(List<WorkspaceResponse> items) {
    }

    /** 계약 {@code WorkspaceMember}. */
    @JsonPropertyOrder({"userId", "email", "displayName", "role", "joinedAt", "version"})
    record WorkspaceMemberResponse(UUID userId, String email, String displayName, WorkspaceRole role, Instant joinedAt,
            long version) {

        static WorkspaceMemberResponse from(WorkspaceMemberView view) {
            return new WorkspaceMemberResponse(view.userId(), view.email(), view.displayName(), view.role(),
                    view.joinedAt(), view.version());
        }
    }
}
