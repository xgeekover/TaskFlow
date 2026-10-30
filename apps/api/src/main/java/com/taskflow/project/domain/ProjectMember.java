package com.taskflow.project.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 명시적 프로젝트 멤버십 (스키마 명세 §2.11). {@code workspaceId} 는 프로젝트의 워크스페이스 사본(복합 FK 로 "같은 워크스페이스의
 * 구성원"을 DB 가 강제 — D-019), {@code version} 은 역할 변경의 낙관적 잠금(D-041 C-01). 워크스페이스 OWNER·ADMIN 의 암묵적
 * MANAGER 는 행으로 만들지 않는다(D-013).
 */
public record ProjectMember(UUID projectId, UUID userId, UUID workspaceId, ProjectRole role, long version,
        Instant joinedAt, Instant updatedAt) {

    public ProjectMember {
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(joinedAt, "joinedAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }
}
