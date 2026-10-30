package com.taskflow.team.presentation.rest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.taskflow.team.application.TeamViews.TeamMemberView;
import com.taskflow.team.application.TeamViews.TeamView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** team 응답 본문 — 계약 스키마와 필드명·nullable 이 같다(필드는 항상 존재 — D-028). */
final class TeamResponses {

    private TeamResponses() {
    }

    /** 계약 {@code Team}. */
    @JsonPropertyOrder({"id", "workspaceId", "name", "description", "memberCount", "version", "createdAt", "updatedAt"})
    record TeamResponse(UUID id, UUID workspaceId, String name, String description, int memberCount, long version,
            Instant createdAt, Instant updatedAt) {

        static TeamResponse from(TeamView view) {
            return new TeamResponse(view.id(), view.workspaceId(), view.name(), view.description(), view.memberCount(),
                    view.version(), view.createdAt(), view.updatedAt());
        }
    }

    /** 계약 {@code TeamList} — 페이지 없이 {@code items}(워크스페이스당 최대 200). */
    record TeamListResponse(List<TeamResponse> items) {
    }

    /** 계약 {@code TeamMember}. */
    @JsonPropertyOrder({"userId", "email", "displayName", "joinedAt"})
    record TeamMemberResponse(UUID userId, String email, String displayName, Instant joinedAt) {

        static TeamMemberResponse from(TeamMemberView view) {
            return new TeamMemberResponse(view.userId(), view.email(), view.displayName(), view.joinedAt());
        }
    }

    /** 계약 {@code TeamMemberList} — 페이지 없이 {@code items}(워크스페이스 구성원 상한 1,000 에 묶인다). */
    record TeamMemberListResponse(List<TeamMemberResponse> items) {
    }
}
