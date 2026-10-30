package com.taskflow.team.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.domain.Texts;
import com.taskflow.team.application.TeamViews.TeamView;
import com.taskflow.team.application.port.TeamRepository;
import com.taskflow.team.domain.Team;
import com.taskflow.team.domain.TeamPolicies;
import com.taskflow.workspace.application.WorkspaceAccessService;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceMembership;
import com.taskflow.workspace.domain.WorkspaceRole;
import com.taskflow.workspace.domain.WorkspaceType;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 팀 목록·생성·수정 (계약 {@code listTeams}·{@code createTeam}·{@code updateTeam}, FR-009, D-013·D-044·D-048 A-23).
 *
 * <p>권한은 그 팀이 속한 워크스페이스의 역할로 본다({@link WorkspaceAccessService}): 조회는 워크스페이스 구성원 누구나, 쓰기는
 * {@code OWNER}·{@code ADMIN}(MEMBER 403). 워크스페이스 비구성원에게는 팀이 없는 것과 같다(404 — 존재를 숨김, D-010).
 */
@Service
public class TeamService {

    /** 수정 요청 — {@code name} 이 null 이면 그대로, {@code descriptionChanged} 면 {@code description}(null = 지움)으로. */
    public record TeamChange(long version, String name, boolean descriptionChanged, String description) {
    }

    private final TeamRepository teams;
    private final TeamAccess teamAccess;
    private final WorkspaceAccessService workspaceAccess;
    private final IdGenerator idGenerator;
    private final Clock clock;

    TeamService(TeamRepository teams, TeamAccess teamAccess, WorkspaceAccessService workspaceAccess,
            IdGenerator idGenerator, Clock clock) {
        this.teams = teams;
        this.teamAccess = teamAccess;
        this.workspaceAccess = workspaceAccess;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    /** 워크스페이스 구성원 누구나 — 이름 → {@code id}(최대 200건). 비구성원 404. */
    @Transactional(readOnly = true)
    public List<TeamView> list(UUID actorId, UUID workspaceId) {
        workspaceAccess.requireMember(actorId, workspaceId);
        return teams.listInWorkspace(workspaceId);
    }

    /**
     * 팀 생성. 판정 순서: 비구성원 404 → MEMBER 403 → PERSONAL 422 → (워크스페이스 행 배타 잠금 — 팀 200 상한의 동시 생성 경쟁,
     * ADR-011 §3.4 세부 표) 다시 판정 → 팀 200개 422 {@code LIMIT_EXCEEDED} → 생성.
     */
    @Transactional
    public TeamView create(UUID actorId, UUID workspaceId, String name, String description) {
        WorkspaceMembership actor = workspaceAccess.requireRole(actorId, workspaceId, WorkspaceRole.ADMIN);
        if (actor.workspaceType() == WorkspaceType.PERSONAL) {
            throw new DomainException(ErrorCode.PERSONAL_WORKSPACE_RESTRICTED,
                    ErrorCode.PERSONAL_WORKSPACE_RESTRICTED.defaultDetail());
        }
        workspaceAccess.lockForUpdate(workspaceId);
        workspaceAccess.requireRole(actorId, workspaceId, WorkspaceRole.ADMIN);
        if (teams.countInWorkspace(workspaceId) >= TeamPolicies.MAX_TEAMS_PER_WORKSPACE) {
            throw new DomainException(ErrorCode.LIMIT_EXCEEDED, "The workspace already has the maximum number of teams.");
        }
        Instant now = clock.instant();
        Team team = new Team(idGenerator.newId(), workspaceId, Texts.strip(name), Texts.stripToNull(description), actorId,
                0, now, now);
        teams.insert(team);
        return teams.findView(team.id()).orElseThrow();
    }

    /**
     * 이름·설명 수정 — {@code OWNER}·{@code ADMIN}, {@code version} 필수(D-041 C-01). 같은 값이면 변경 없이 200(version 유지 —
     * D-053). 판정 순서: 팀 없음·비구성원 404 → MEMBER 403 → {@code version} 불일치 409.
     */
    @Transactional
    public TeamView update(UUID actorId, UUID teamId, TeamChange change) {
        Team current = teamAccess.require(actorId, teamId, WorkspaceRole.ADMIN);
        if (current.version() != change.version()) {
            throw DomainException.versionConflict("The team was modified by another request.", current.version());
        }
        String name = change.name() != null ? Texts.strip(change.name()) : current.name();
        String description = change.descriptionChanged() ? Texts.stripToNull(change.description())
                : current.description();
        if (!name.equals(current.name()) || !Objects.equals(description, current.description())) {
            if (!teams.update(teamId, name, description, change.version(), clock.instant())) {
                long latest = teams.findVersion(teamId).orElseThrow(TeamAccess::notFound);
                throw DomainException.versionConflict("The team was modified by another request.", latest);
            }
        }
        return teams.findView(teamId).orElseThrow(TeamAccess::notFound);
    }
}
