package com.taskflow.team.application;

import java.time.Instant;
import java.util.UUID;

/** team 의 공개 조회 결과 (application 공개 API). */
public final class TeamViews {

    private TeamViews() {
    }

    /** 계약 {@code Team} — 구성원 수 포함. */
    public record TeamView(UUID id, UUID workspaceId, String name, String description, int memberCount, long version,
            Instant createdAt, Instant updatedAt) {
    }

    /** 계약 {@code TeamMember} — 이메일은 같은 워크스페이스 구성원에게만 보인다(팀 조회는 워크스페이스 구성원만). */
    public record TeamMemberView(UUID userId, String email, String displayName, Instant joinedAt) {
    }
}
