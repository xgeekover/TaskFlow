package com.taskflow.workspace.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 워크스페이스 멤버십 (스키마 명세 §2.7). {@code workspaceType} 은 워크스페이스 type 의 사본(복합 FK 로 일치 강제 — PERSONAL 가드),
 * {@code version} 은 역할 변경의 낙관적 잠금(D-041 C-01).
 */
public record WorkspaceMember(UUID workspaceId, UUID userId, WorkspaceType workspaceType, WorkspaceRole role,
        long version, Instant joinedAt, Instant updatedAt) {

    public WorkspaceMember {
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(workspaceType, "workspaceType");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(joinedAt, "joinedAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (workspaceType == WorkspaceType.PERSONAL && role != WorkspaceRole.OWNER) {
            throw new IllegalArgumentException("PERSONAL 워크스페이스 구성원은 OWNER 뿐이다 (ck_workspace_members__personal_owner_only)");
        }
    }
}
