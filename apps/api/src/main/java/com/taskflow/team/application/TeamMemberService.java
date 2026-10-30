package com.taskflow.team.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.team.application.TeamViews.TeamMemberView;
import com.taskflow.team.application.port.TeamMemberRepository;
import com.taskflow.team.domain.Team;
import com.taskflow.workspace.application.WorkspaceAccessService;
import com.taskflow.workspace.domain.WorkspaceRole;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 팀 구성원 목록·추가·제거 (계약 {@code listTeamMembers}·{@code addTeamMember}·{@code removeTeamMember}, FR-009).
 * 팀 소속은 접근 권한을 주지 않는다(D-013) — 팀 구성원 제거는 프로젝트 멤버십에 영향이 없다. 팀 없음·워크스페이스 비구성원은 같은
 * 404({@link TeamAccess}).
 */
@Service
public class TeamMemberService {

    private final TeamMemberRepository members;
    private final TeamAccess teamAccess;
    private final WorkspaceAccessService workspaceAccess;
    private final Clock clock;

    TeamMemberService(TeamMemberRepository members, TeamAccess teamAccess, WorkspaceAccessService workspaceAccess,
            Clock clock) {
        this.members = members;
        this.teamAccess = teamAccess;
        this.workspaceAccess = workspaceAccess;
        this.clock = clock;
    }

    /** 워크스페이스 구성원 누구나 — 표시 이름 → 사용자 {@code id}. */
    @Transactional(readOnly = true)
    public List<TeamMemberView> list(UUID actorId, UUID teamId) {
        teamAccess.require(actorId, teamId, WorkspaceRole.MEMBER);
        return members.list(teamId);
    }

    /**
     * 팀 구성원 추가. 판정 순서: 팀 없음·비구성원 404 → MEMBER 403 → (워크스페이스 행 공유 잠금 — 워크스페이스 구성원 제거와 직렬화,
     * {@code fk_team_members__workspace_members}) 다시 판정 → 대상이 워크스페이스 구성원이 아니면 422 {@code NOT_WORKSPACE_MEMBER}
     * → 이미 팀 구성원 409 {@code MEMBER_ALREADY_EXISTS} → 추가.
     */
    @Transactional
    public TeamMemberView add(UUID actorId, UUID teamId, UUID userId) {
        Team team = teamAccess.require(actorId, teamId, WorkspaceRole.ADMIN);
        workspaceAccess.lockForShare(team.workspaceId());
        teamAccess.require(actorId, teamId, WorkspaceRole.ADMIN);
        if (workspaceAccess.membership(userId, team.workspaceId()).isEmpty()) {
            throw new DomainException(ErrorCode.NOT_WORKSPACE_MEMBER, ErrorCode.NOT_WORKSPACE_MEMBER.defaultDetail());
        }
        if (members.exists(teamId, userId)) {
            throw new DomainException(ErrorCode.MEMBER_ALREADY_EXISTS, ErrorCode.MEMBER_ALREADY_EXISTS.defaultDetail());
        }
        members.insert(teamId, userId, team.workspaceId(), clock.instant());
        return members.findView(teamId, userId).orElseThrow();
    }

    /** 팀 구성원 제거 — {@code OWNER}·{@code ADMIN}. 팀 구성원이 아니면 404. 프로젝트 멤버십은 그대로다. */
    @Transactional
    public void remove(UUID actorId, UUID teamId, UUID userId) {
        teamAccess.require(actorId, teamId, WorkspaceRole.ADMIN);
        if (!members.delete(teamId, userId)) {
            throw new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Team member was not found.");
        }
    }
}
