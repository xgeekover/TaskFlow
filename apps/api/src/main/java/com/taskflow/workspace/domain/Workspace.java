package com.taskflow.workspace.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** 워크스페이스 (스키마 명세 §2.6). {@code version} 은 이름·설명 수정의 낙관적 잠금(D-009). */
public record Workspace(UUID id, WorkspaceType type, String name, String description, UUID createdBy, long version,
        Instant createdAt, Instant updatedAt) {

    public Workspace {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }
}
