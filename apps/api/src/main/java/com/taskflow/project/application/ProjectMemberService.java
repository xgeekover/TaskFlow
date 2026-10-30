package com.taskflow.project.application;

import com.taskflow.project.application.ProjectViews.FromTeamResult;
import com.taskflow.project.application.ProjectViews.ProjectMemberView;
import com.taskflow.project.application.event.ProjectMemberRemoving;
import com.taskflow.project.application.event.ProjectMemberRoleChanged;
import com.taskflow.project.application.port.ProjectMemberRepository;
import com.taskflow.project.application.port.ProjectRepository;
import com.taskflow.project.domain.Project;
import com.taskflow.project.domain.ProjectMember;
import com.taskflow.project.domain.ProjectPolicies;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.shared.application.AuditEntry;
import com.taskflow.shared.application.AuditLogService;
import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.domain.AuditEventType;
import com.taskflow.shared.domain.AuditTargetType;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.team.application.TeamQueryService;
import com.taskflow.workspace.application.WorkspaceAccessService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 프로젝트 구성원 목록·추가·팀 일괄 추가·역할 변경·제거 (계약 {@code listProjectMembers}·{@code addProjectMember}·
 * {@code addProjectMembersFromTeam}·{@code updateProjectMember}·{@code removeProjectMember}, FR-025~027·FR-031·FR-032,
 * D-013·D-019a·D-019b·D-044·D-048 A-23), 그리고 워크스페이스 구성원 제거 연쇄의 project 단계.
 *
 * <p>멤버십을 바꾸는 쓰기는 <b>프로젝트 행을 {@code FOR UPDATE} 로 잠근 뒤</b> 판정한다 — 소유자 불변식(D-019b)·구성원 1,000 이
 * 동시 요청에서도 깨지지 않게(ADR-011 §3.4). 구성원을 새로 만드는 쓰기는 그 앞에 워크스페이스 행을 공유 잠금한다(워크스페이스 구성원
 * 제거와 직렬화 — {@code fk_project_members__workspace_members}). 잠금 순서: workspaces → projects.
 */
@Service
public class ProjectMemberService {

    private final ProjectMemberRepository members;
    private final ProjectRepository projects;
    private final ProjectAccessService access;
    private final WorkspaceAccessService workspaceAccess;
    private final TeamQueryService teams;
    private final ApplicationEventPublisher events;
    private final AuditLogService audit;
    private final Clock clock;

    public ProjectMemberService(ProjectMemberRepository members, ProjectRepository projects,
            ProjectAccessService access, WorkspaceAccessService workspaceAccess, TeamQueryService teams,
            ApplicationEventPublisher events, AuditLogService audit, Clock clock) {
        this.members = members;
        this.projects = projects;
        this.access = access;
        this.workspaceAccess = workspaceAccess;
        this.teams = teams;
        this.events = events;
        this.audit = audit;
        this.clock = clock;
    }

    /** 프로젝트를 읽을 수 있는 사람 누구나 — 명시적 구성원만(암묵적 MANAGER 는 나오지 않는다), 표시 이름 → 사용자 {@code id}. */
    @Transactional(readOnly = true)
    public List<ProjectMemberView> list(UUID actorId, UUID projectId) {
        access.requireRead(actorId, projectId);
        return members.list(projectId);
    }

    /**
     * 구성원 추가. 판정 순서: 404 → MANAGER 아니면 403 → (워크스페이스 공유 잠금 → 프로젝트 배타 잠금) 다시 판정 → 보관 409 → PERSONAL
     * 422 → 워크스페이스 비구성원 422 {@code NOT_WORKSPACE_MEMBER} → 이미 구성원 409 → 1,000명 422 → 추가 + 감사
     * {@code PROJECT_MEMBER_ADDED}.
     */
    @Transactional
    public ProjectMemberView add(UUID actorId, UUID projectId, UUID userId, ProjectRole role, RequestOrigin origin) {
        ProjectAccess actor = lockForMembershipWrite(actorId, projectId, true);
        if (workspaceAccess.membership(userId, actor.workspaceId()).isEmpty()) {
            throw new DomainException(ErrorCode.NOT_WORKSPACE_MEMBER, ErrorCode.NOT_WORKSPACE_MEMBER.defaultDetail());
        }
        if (members.find(projectId, userId).isPresent()) {
            throw new DomainException(ErrorCode.MEMBER_ALREADY_EXISTS, ErrorCode.MEMBER_ALREADY_EXISTS.defaultDetail());
        }
        if (members.count(projectId) >= ProjectPolicies.MAX_MEMBERS_PER_PROJECT) {
            throw limitExceeded();
        }
        Instant now = clock.instant();
        members.insert(new ProjectMember(projectId, userId, actor.workspaceId(), role, 0, now, now));
        audit.record(memberEntry(AuditEventType.PROJECT_MEMBER_ADDED, actorId, actor, userId)
                .with("role", role.name()), origin);
        return members.findView(projectId, userId).orElseThrow();
    }

    /**
     * 팀 구성원 일괄 추가(FR-032, AC-033). 이미 구성원인 사람은 건너뛰고 역할도 바꾸지 않는다. 판정 순서: 404 → 403 → (잠금) 다시
     * 판정 → 보관 409 → PERSONAL 422 → 팀이 같은 워크스페이스에 없으면 422 {@code TEAM_NOT_IN_WORKSPACE} → 추가 후 1,000명을 넘으면
     * <b>아무도 추가하지 않고</b> 422(D-049) → 추가된 사람마다 감사. 팀 소속은 권한을 주지 않는다 — 만들어지는 것은 평범한 멤버십이다.
     */
    @Transactional
    public FromTeamResult addFromTeam(UUID actorId, UUID projectId, UUID teamId, ProjectRole role,
            RequestOrigin origin) {
        ProjectAccess actor = lockForMembershipWrite(actorId, projectId, true);
        if (!teams.belongsTo(teamId, actor.workspaceId())) {
            throw new DomainException(ErrorCode.TEAM_NOT_IN_WORKSPACE, ErrorCode.TEAM_NOT_IN_WORKSPACE.defaultDetail());
        }
        List<UUID> teamMembers = teams.memberIds(teamId);
        Set<UUID> existing = members.memberIdsAmong(projectId, teamMembers);
        List<UUID> toAdd = teamMembers.stream().filter(userId -> !existing.contains(userId)).toList();
        if (members.count(projectId) + toAdd.size() > ProjectPolicies.MAX_MEMBERS_PER_PROJECT) {
            throw limitExceeded();
        }
        Instant now = clock.instant();
        for (UUID userId : toAdd) {
            members.insert(new ProjectMember(projectId, userId, actor.workspaceId(), role, 0, now, now));
            audit.record(memberEntry(AuditEventType.PROJECT_MEMBER_ADDED, actorId, actor, userId)
                    .with("role", role.name())
                    .with("teamId", teamId.toString()), origin);
        }
        return new FromTeamResult(toAdd.size(), existing.size());
    }

    /**
     * 역할 변경 — 유효 MANAGER, 구성원 행의 {@code version} 필수(D-041 C-01). 판정 순서: 404 → 403 → (프로젝트 잠금) 다시 판정 → 보관
     * 409 → 대상이 구성원이 아니면 404 → {@code version} 409 → 같은 역할이면 변경 없음(200, D-053) → 소유자를 MANAGER 가 아닌 역할로
     * 422 {@code PROJECT_OWNER_NOT_MANAGER}(D-019b) → 변경 → {@link ProjectMemberRoleChanged}(VIEWER 강등이면 task 가 담당 해제 —
     * D-044) → 감사 {@code PROJECT_MEMBER_ROLE_CHANGED}.
     */
    @Transactional
    public ProjectMemberView changeRole(UUID actorId, UUID projectId, UUID userId, ProjectRole newRole, long version,
            RequestOrigin origin) {
        ProjectAccess actor = lockForMembershipWrite(actorId, projectId, false);
        ProjectMember target = members.find(projectId, userId).orElseThrow(ProjectMemberService::memberNotFound);
        if (target.version() != version) {
            throw DomainException.versionConflict("The project member was modified by another request.",
                    target.version());
        }
        if (target.role() != newRole) {
            if (actor.ownerId().equals(userId) && newRole != ProjectRole.MANAGER) {
                throw ownerNotManager();
            }
            if (!members.updateRole(projectId, userId, newRole, version, clock.instant())) {
                long latest = members.find(projectId, userId).map(ProjectMember::version)
                        .orElseThrow(ProjectMemberService::memberNotFound);
                throw DomainException.versionConflict("The project member was modified by another request.", latest);
            }
            events.publishEvent(new ProjectMemberRoleChanged(projectId, userId, target.role(), newRole, actorId));
            audit.record(memberEntry(AuditEventType.PROJECT_MEMBER_ROLE_CHANGED, actorId, actor, userId)
                    .with("previousRole", target.role().name())
                    .with("newRole", newRole.name()), origin);
        }
        return members.findView(projectId, userId).orElseThrow(ProjectMemberService::memberNotFound);
    }

    /**
     * 구성원 제거(유효 MANAGER) 또는 본인 탈퇴(역할 무관 — 요구사항 §4.1). 판정 순서: 404 → (다른 사람을 제거하면) 403 → (프로젝트
     * 잠금) 다시 판정 → 보관 409 → 대상이 구성원이 아니면 404 → 소유자 422 {@code PROJECT_OWNER_NOT_MANAGER}(먼저 소유권 이전 —
     * D-019b) → {@link ProjectMemberRemoving}(삭제 <b>전</b> — task 가 보관된 Task 포함 담당·참여를 정리) → 멤버십 삭제 → 감사
     * {@code PROJECT_MEMBER_REMOVED}.
     */
    @Transactional
    public void remove(UUID actorId, UUID projectId, UUID userId, RequestOrigin origin) {
        boolean selfRemoval = actorId.equals(userId);
        ProjectRole minimum = selfRemoval ? ProjectRole.VIEWER : ProjectRole.MANAGER;
        access.requireRole(actorId, projectId, minimum);
        access.lockForUpdate(projectId);
        ProjectAccess actor = access.requireRole(actorId, projectId, minimum);
        if (actor.archived()) {
            throw ProjectAccessService.archived();
        }
        ProjectMember target = members.find(projectId, userId).orElseThrow(ProjectMemberService::memberNotFound);
        if (actor.ownerId().equals(userId)) {
            throw ownerNotManager();
        }
        events.publishEvent(new ProjectMemberRemoving(projectId, userId, actorId));
        if (!members.delete(projectId, userId)) {
            throw new IllegalStateException("프로젝트 행을 잠근 뒤 확인한 멤버십이 사라졌다: " + projectId);
        }
        audit.record(memberEntry(AuditEventType.PROJECT_MEMBER_REMOVED, actorId, actor, userId)
                .with("role", target.role().name())
                .with("selfRemoval", selfRemoval), origin);
    }

    /**
     * 워크스페이스 구성원 제거 연쇄(overview §4.4 T4, D-019a·D-041 P-03): 그 워크스페이스에서 그 사람이 구성원인 <b>모든</b> 프로젝트
     * (보관된 프로젝트 포함 — {@code PROJECT_ARCHIVED} 검사 없음)에서 {@link ProjectMemberRemoving} → 멤버십 삭제를 프로젝트
     * {@code id} 오름차순(잠금 순서)으로 한다. 그 사람이 어떤 프로젝트의 소유자면 422 {@code PROJECT_OWNER_NOT_MANAGER} 로 전체를
     * 거부한다(D-019b — 먼저 소유권 이전). 소유자 판정은 프로젝트 행을 잠근 <b>뒤</b>에 다시 한다 — 그 사람에게로의 소유권 이전과의
     * 경쟁(ADR-011 §3.4). 호출자(워크스페이스 구성원 제거)가 워크스페이스 행을 이미 배타 잠금했다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void removeFromWorkspace(UUID workspaceId, UUID userId, UUID actorId) {
        if (!projects.idsOwnedBy(workspaceId, userId).isEmpty()) {
            throw ownerNotManager();
        }
        for (UUID projectId : members.projectIdsOf(workspaceId, userId)) {
            access.lockForUpdate(projectId);
            Project project = projects.findById(projectId).orElseThrow(ProjectAccessService::notFound);
            if (project.ownerId().equals(userId)) {
                throw ownerNotManager();
            }
            if (members.find(projectId, userId).isEmpty()) {
                continue; // 목록을 읽은 뒤 잠금을 얻기 전에 다른 요청이 이미 뺐다.
            }
            events.publishEvent(new ProjectMemberRemoving(projectId, userId, actorId));
            members.delete(projectId, userId);
        }
    }

    /**
     * 멤버십 쓰기의 공통 앞부분: 404 → 403(MANAGER) → (구성원을 새로 만들면 워크스페이스 공유 잠금) 프로젝트 배타 잠금 → 다시 판정 →
     * 보관 409 → (새로 만들면) PERSONAL 422.
     */
    private ProjectAccess lockForMembershipWrite(UUID actorId, UUID projectId, boolean addsMembers) {
        ProjectAccess actor = access.requireRole(actorId, projectId, ProjectRole.MANAGER);
        if (addsMembers) {
            workspaceAccess.lockForShare(actor.workspaceId());
        }
        access.lockForUpdate(projectId);
        actor = access.requireRole(actorId, projectId, ProjectRole.MANAGER);
        if (actor.archived()) {
            throw ProjectAccessService.archived();
        }
        if (addsMembers && actor.personal()) {
            throw new DomainException(ErrorCode.PERSONAL_WORKSPACE_RESTRICTED,
                    ErrorCode.PERSONAL_WORKSPACE_RESTRICTED.defaultDetail());
        }
        return actor;
    }

    private static AuditEntry memberEntry(AuditEventType type, UUID actorId, ProjectAccess project, UUID targetUserId) {
        return AuditEntry.of(type, actorId)
                .inWorkspace(project.workspaceId())
                .inProject(project.projectId())
                .target(AuditTargetType.USER, targetUserId);
    }

    private static DomainException memberNotFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Project member was not found.");
    }

    private static DomainException ownerNotManager() {
        return new DomainException(ErrorCode.PROJECT_OWNER_NOT_MANAGER,
                "The project owner must stay an explicit manager — transfer the ownership first.");
    }

    private static DomainException limitExceeded() {
        return new DomainException(ErrorCode.LIMIT_EXCEEDED, "The project already has the maximum number of members.");
    }
}
