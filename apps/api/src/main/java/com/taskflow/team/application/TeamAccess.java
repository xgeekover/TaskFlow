package com.taskflow.team.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.team.application.port.TeamRepository;
import com.taskflow.team.domain.Team;
import com.taskflow.workspace.application.WorkspaceAccessService;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceMembership;
import com.taskflow.workspace.domain.WorkspaceRole;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * 팀 경로({@code /teams/{teamId}…})의 접근 판정 — 팀이 속한 워크스페이스의 역할로 본다(D-013). 팀이 없거나 그 워크스페이스의 구성원이
 * 아니면 <b>같은</b> 404(존재를 숨김 — 같은 {@code detail} 까지, D-010), 구성원이지만 역할이 모자라면 403.
 */
@Component
class TeamAccess {

    private final TeamRepository teams;
    private final WorkspaceAccessService workspaceAccess;

    TeamAccess(TeamRepository teams, WorkspaceAccessService workspaceAccess) {
        this.teams = teams;
        this.workspaceAccess = workspaceAccess;
    }

    /**
     * @throws DomainException 404 — 팀이 없거나 행위자가 그 워크스페이스 구성원이 아닐 때, 403 — 역할이 {@code minimum} 보다 낮을 때
     */
    Team require(UUID actorId, UUID teamId, WorkspaceRole minimum) {
        Team team = teams.findById(teamId).orElseThrow(TeamAccess::notFound);
        WorkspaceMembership membership = workspaceAccess.membership(actorId, team.workspaceId())
                .orElseThrow(TeamAccess::notFound);
        if (!membership.role().isAtLeast(minimum)) {
            throw new DomainException(ErrorCode.ACCESS_DENIED, ErrorCode.ACCESS_DENIED.defaultDetail());
        }
        return team;
    }

    static DomainException notFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Team was not found.");
    }
}
