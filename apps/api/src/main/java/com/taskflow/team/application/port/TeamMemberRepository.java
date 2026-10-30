package com.taskflow.team.application.port;

import com.taskflow.team.application.TeamViews.TeamMemberView;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** {@code team_members} 영속성 포트. */
public interface TeamMemberRepository {

    /** @throws com.taskflow.shared.domain.DomainException 409 {@code MEMBER_ALREADY_EXISTS} — 기본 키 위반(경쟁) */
    void insert(UUID teamId, UUID userId, UUID workspaceId, Instant joinedAt);

    boolean exists(UUID teamId, UUID userId);

    /** 지웠으면 true. */
    boolean delete(UUID teamId, UUID userId);

    /** 그 워크스페이스의 모든 팀에서 그 사람을 뺀다(워크스페이스 구성원 제거 연쇄). 지운 행 수. */
    int deleteAllInWorkspace(UUID workspaceId, UUID userId);

    Optional<TeamMemberView> findView(UUID teamId, UUID userId);

    /** 표시 이름 오름차순 → 사용자 {@code id}(계약 {@code listTeamMembers}). */
    List<TeamMemberView> list(UUID teamId);

    /** 팀 구성원 ID — 사용자 {@code id} 오름차순. */
    List<UUID> memberIds(UUID teamId);
}
