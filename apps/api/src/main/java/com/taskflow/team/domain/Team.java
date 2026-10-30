package com.taskflow.team.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 팀 (스키마 명세 §2.8) — 워크스페이스 안의 조직·그룹핑 단위. 팀 소속은 어떤 접근 권한도 주지 않는다(D-013). MVP 에서 팀은
 * 삭제·보관하지 않는다(D-044 — {@code archived_at} 은 P2 예약). {@code version} 은 이름·설명 수정의 낙관적 잠금(D-041 C-01).
 */
public record Team(UUID id, UUID workspaceId, String name, String description, UUID createdBy, long version,
        Instant createdAt, Instant updatedAt) {

    public Team {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }
}
