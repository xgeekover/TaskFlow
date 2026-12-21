package com.taskflow.workspace.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 워크스페이스 (스키마 명세 §2.6). {@code version} 은 이름·설명·첨부 한도 수정의 낙관적 잠금(D-009). 첨부 한도 둘은 설정값(바이트, null =
 * 서버 값 — D-148)이고 유효 값은 {@code AttachmentCeilings} 가 정한다.
 */
public record Workspace(UUID id, WorkspaceType type, String name, String description, Long attachmentMaxFileSizeBytes,
        Long attachmentQuotaBytes, UUID createdBy, long version, Instant createdAt, Instant updatedAt) {

    public Workspace {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }
}
