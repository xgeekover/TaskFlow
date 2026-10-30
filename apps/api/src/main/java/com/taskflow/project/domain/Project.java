package com.taskflow.project.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * 프로젝트 (스키마 명세 §2.10). {@code ownerId} 는 항상 이 프로젝트의 명시적 MANAGER 구성원이다(D-019b — 앱이 프로젝트 행 잠금 뒤
 * 보장, DB 는 "같은 워크스페이스 구성원"까지만 강제). {@code archivedAt} 이 있으면 읽기 전용(D-018). {@code version} 은 낙관적
 * 잠금(D-009).
 */
public record Project(UUID id, UUID workspaceId, UUID teamId, String name, String description, ProjectStatus status,
        LocalDate startDate, LocalDate dueDate, UUID ownerId, Instant archivedAt, long version, Instant createdAt,
        Instant updatedAt) {

    public Project {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        ProjectPolicies.requireValidSchedule(startDate, dueDate);
    }

    public boolean archived() {
        return archivedAt != null;
    }

    /** 사용자가 바꿀 수 있는 내용(이름·설명·팀·상태·일정·소유자)이 같은가 — 같으면 수정은 변경 없이 200(D-053). */
    public boolean sameContentAs(Project other) {
        return name.equals(other.name) && Objects.equals(description, other.description)
                && Objects.equals(teamId, other.teamId) && status == other.status
                && Objects.equals(startDate, other.startDate) && Objects.equals(dueDate, other.dueDate)
                && ownerId.equals(other.ownerId);
    }
}
