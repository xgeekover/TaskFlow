package com.taskflow.project.application;

import com.taskflow.identity.application.RateLimitKey;
import com.taskflow.identity.application.RateLimiter;
import com.taskflow.project.application.ProjectCreator.ProjectDraft;
import com.taskflow.project.application.ProjectViews.ProjectPageQuery;
import com.taskflow.project.application.ProjectViews.ProjectView;
import com.taskflow.project.application.ProjectViews.TaskCountsView;
import com.taskflow.project.application.ProjectViews.TeamRef;
import com.taskflow.project.application.ProjectViews.UserRef;
import com.taskflow.project.application.ProjectViews.WorkspaceRef;
import com.taskflow.project.application.port.ProjectMemberRepository;
import com.taskflow.project.application.port.ProjectRepository;
import com.taskflow.project.application.port.ProjectRepository.ProjectRow;
import com.taskflow.project.domain.Project;
import com.taskflow.project.domain.ProjectMember;
import com.taskflow.project.domain.ProjectPolicies;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.project.domain.ProjectStatus;
import com.taskflow.shared.application.AuditEntry;
import com.taskflow.shared.application.AuditLogService;
import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.domain.AuditEventType;
import com.taskflow.shared.domain.AuditTargetType;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.Texts;
import com.taskflow.team.application.TeamQueryService;
import com.taskflow.workspace.application.WorkspaceAccessService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 프로젝트 목록·생성·조회·수정·보관·복원 (계약 {@code listProjects}·{@code createProject}·{@code getProject}·
 * {@code updateProject}·{@code archiveProject}·{@code restoreProject}, FR-021~024·FR-029, D-013·D-018·D-019b).
 *
 * <p>프로젝트 행을 바꾸는 쓰기는 <b>프로젝트 행을 {@code FOR UPDATE} 로 잠근 뒤</b> 판정한다 — 소유권 이전과 그 사람의 강등·제거가
 * 동시에 와도 "소유자는 항상 명시적 MANAGER"(D-019b)가 깨지지 않게(서로 다른 행을 바꾸므로 낙관적 잠금이 못 잡는 write skew —
 * ADR-011 §3.4). 역할 판정은 잠금 전(404·403 을 빨리)과 잠금 후 두 번 한다.
 */
@Service
public class ProjectService {

    /**
     * 수정 요청 — "보냄" 표시가 없는 nullable 필드는 그대로 둔다. {@code name}·{@code status}·{@code ownerId} 는 nullable 이 아니라
     * null 이면 "보내지 않음"이다.
     */
    public record ProjectChange(long version, String name, boolean descriptionSent, String description,
            boolean teamIdSent, UUID teamId, ProjectStatus status, boolean startDateSent, LocalDate startDate,
            boolean dueDateSent, LocalDate dueDate, UUID ownerId) {
    }

    private final ProjectRepository projects;
    private final ProjectMemberRepository members;
    private final ProjectAccessService access;
    private final ProjectCreator creator;
    private final ProjectTaskCountsReader taskCounts;
    private final WorkspaceAccessService workspaceAccess;
    private final TeamQueryService teams;
    private final AuditLogService audit;
    private final Clock clock;
    private final RateLimiter rateLimiter;

    public ProjectService(ProjectRepository projects, ProjectMemberRepository members, ProjectAccessService access,
            ProjectCreator creator, ProjectTaskCountsReader taskCounts, WorkspaceAccessService workspaceAccess,
            TeamQueryService teams, AuditLogService audit, Clock clock, RateLimiter rateLimiter) {
        this.projects = projects;
        this.members = members;
        this.access = access;
        this.creator = creator;
        this.taskCounts = taskCounts;
        this.workspaceAccess = workspaceAccess;
        this.teams = teams;
        this.audit = audit;
        this.clock = clock;
        this.rateLimiter = rateLimiter;
    }

    /**
     * 접근 가능한 프로젝트 페이지(명시적 구성원 또는 워크스페이스 OWNER·ADMIN — 접근 제한은 SQL 에서 먼저, D-013). 범위 파라미터
     * {@code workspaceId} 가 접근할 수 없는 워크스페이스면 404.
     */
    @Transactional(readOnly = true)
    public PageResult<ProjectView> list(UUID actorId, ProjectPageQuery query) {
        if (query.workspaceId() != null) {
            workspaceAccess.requireMember(actorId, query.workspaceId());
        }
        PageResult<ProjectRow> rows = projects.page(actorId, query);
        Map<UUID, TaskCountsView> counts = taskCounts.read(actorId,
                rows.items().stream().map(row -> row.project().id()).toList());
        return rows.map(row -> toView(row, counts.get(row.project().id())));
    }

    /**
     * 프로젝트 생성 — 워크스페이스 구성원(OWNER·ADMIN·MEMBER)이면 누구나(D-013a, 403 없음). 생성자가 소유자이자 명시적 MANAGER,
     * 같은 트랜잭션에서 프로젝트 설정과 기본 상태 4종(workflow — {@code ProjectCreated}). 판정 순서: (한도가 이미 찼으면 맨 먼저 429 —
     * 세지 않는 이른 판정, 아무 일도 하지 않는다) → 워크스페이스 비구성원 404 →
     * 일정 422 → 팀 422 → (INSERT) → 429 {@code RATE_LIMITED}(쓰기 한도 {@code project-create:user} — 마지막, D-093: 429 면
     * INSERT 도 롤백된다). 기본 프로젝트({@link DefaultProjectInitializer})는 사용자 요청이 아니라 세지 않는다.
     */
    @Transactional
    public ProjectView create(UUID actorId, ProjectDraft draft) {
        // 한도가 이미 찼으면 아무 일도 하기 전에 429(세지 않는다 — RateLimiter#check). 세는 것은 아래 마지막 판정이다.
        rateLimiter.check(RateLimitKey.PROJECT_CREATE_USER, actorId.toString());
        workspaceAccess.requireMember(actorId, draft.workspaceId());
        UUID projectId = creator.create(actorId, draft);
        // 쓰기 한도 — 판정 순서의 마지막(D-093): 위 404·422 로 거절된 요청은 세지 않고, 이 뒤의 실패로 롤백되면 되돌린다.
        rateLimiter.acquireForWrite(RateLimitKey.PROJECT_CREATE_USER, actorId.toString());
        return view(actorId, projectId);
    }

    /** 읽을 수 있어야 한다(아니면 404). 보관된 프로젝트도 조회된다. */
    @Transactional(readOnly = true)
    public ProjectView get(UUID actorId, UUID projectId) {
        access.requireRead(actorId, projectId);
        return view(actorId, projectId);
    }

    /**
     * 부분 수정 — 유효 MANAGER, {@code version} 필수. 판정 순서: 404 → 403 → (프로젝트 행 잠금) 다시 판정 → 보관 409
     * {@code PROJECT_ARCHIVED} → {@code version} 409 → 일정 422(변경 후 값 기준) → 팀 422 → 새 소유자가 명시적 MANAGER 가 아니면 422
     * {@code PROJECT_OWNER_NOT_MANAGER}(D-019b — 이전 소유자의 역할은 그대로). 바뀌는 값이 없으면 변경 없이 200(version 유지, D-053).
     */
    @Transactional
    public ProjectView update(UUID actorId, UUID projectId, ProjectChange change) {
        access.requireRole(actorId, projectId, ProjectRole.MANAGER);
        access.lockForUpdate(projectId);
        ProjectAccess actor = access.requireRole(actorId, projectId, ProjectRole.MANAGER);
        if (actor.archived()) {
            throw ProjectAccessService.archived();
        }
        Project current = projects.findById(projectId).orElseThrow(ProjectAccessService::notFound);
        if (current.version() != change.version()) {
            throw DomainException.versionConflict("The project was modified by another request.", current.version());
        }
        ProjectPolicies.requireValidSchedule(change.startDateSent() ? change.startDate() : current.startDate(),
                change.dueDateSent() ? change.dueDate() : current.dueDate());
        Project changed = new Project(current.id(), current.workspaceId(),
                change.teamIdSent() ? change.teamId() : current.teamId(),
                change.name() != null ? Texts.strip(change.name()) : current.name(),
                change.descriptionSent() ? Texts.stripToNull(change.description()) : current.description(),
                change.status() != null ? change.status() : current.status(),
                change.startDateSent() ? change.startDate() : current.startDate(),
                change.dueDateSent() ? change.dueDate() : current.dueDate(),
                change.ownerId() != null ? change.ownerId() : current.ownerId(),
                current.archivedAt(), current.version(), current.createdAt(), current.updatedAt());
        if (changed.teamId() != null && !changed.teamId().equals(current.teamId())
                && !teams.belongsTo(changed.teamId(), current.workspaceId())) {
            throw new DomainException(ErrorCode.TEAM_NOT_IN_WORKSPACE, ErrorCode.TEAM_NOT_IN_WORKSPACE.defaultDetail());
        }
        if (!changed.ownerId().equals(current.ownerId())) {
            ProjectRole newOwnerRole = members.find(projectId, changed.ownerId()).map(ProjectMember::role).orElse(null);
            if (newOwnerRole != ProjectRole.MANAGER) {
                throw new DomainException(ErrorCode.PROJECT_OWNER_NOT_MANAGER,
                        "The new owner must be an explicit manager of the project.");
            }
        }
        if (!changed.sameContentAs(current)) {
            if (!projects.update(changed, change.version(), clock.instant())) {
                throw conflictAfterLock(projectId);
            }
        }
        return view(actorId, projectId);
    }

    /**
     * 보관 — 유효 MANAGER, {@code version} 필수. 보관된 프로젝트는 읽기 전용이 되고 기본 목록에서 빠진다(D-018). 이미 보관돼 있으면
     * 변경 없이 200(version 검사·감사 없음 — 멱등, README §5). 감사 {@code PROJECT_ARCHIVED}.
     */
    @Transactional
    public ProjectView archive(UUID actorId, UUID projectId, long version, RequestOrigin origin) {
        return changeArchived(actorId, projectId, version, true, origin);
    }

    /** 복원 — 유효 MANAGER, {@code version} 필수. 보관되지 않았으면 변경 없이 200(멱등). 감사 {@code PROJECT_RESTORED}. */
    @Transactional
    public ProjectView restore(UUID actorId, UUID projectId, long version, RequestOrigin origin) {
        return changeArchived(actorId, projectId, version, false, origin);
    }

    private ProjectView changeArchived(UUID actorId, UUID projectId, long version, boolean archive,
            RequestOrigin origin) {
        access.requireRole(actorId, projectId, ProjectRole.MANAGER);
        access.lockForUpdate(projectId);
        access.requireRole(actorId, projectId, ProjectRole.MANAGER);
        Project current = projects.findById(projectId).orElseThrow(ProjectAccessService::notFound);
        if (current.archived() != archive) {
            if (current.version() != version) {
                throw DomainException.versionConflict("The project was modified by another request.",
                        current.version());
            }
            Instant now = clock.instant();
            if (!projects.updateArchivedAt(projectId, archive ? now : null, version, now)) {
                throw conflictAfterLock(projectId);
            }
            audit.record(AuditEntry.of(archive ? AuditEventType.PROJECT_ARCHIVED : AuditEventType.PROJECT_RESTORED,
                            actorId)
                    .inWorkspace(current.workspaceId())
                    .inProject(projectId)
                    .target(AuditTargetType.PROJECT, projectId), origin);
        }
        return view(actorId, projectId);
    }

    /** 요청자 기준 표현(유효 역할·Task 집계) — 읽을 수 없게 됐으면 404. */
    ProjectView view(UUID viewerId, UUID projectId) {
        ProjectRow row = projects.findRow(projectId, viewerId).orElseThrow(ProjectAccessService::notFound);
        return toView(row, taskCounts.read(viewerId, List.of(projectId)).get(projectId));
    }

    private static ProjectView toView(ProjectRow row, TaskCountsView counts) {
        Project project = row.project();
        ProjectRole myRole = ProjectPolicies.effectiveRole(row.viewerWorkspaceRole(), row.viewerExplicitRole())
                .orElseThrow(ProjectAccessService::notFound);
        TeamRef team = project.teamId() == null ? null : new TeamRef(project.teamId(), row.teamName());
        return new ProjectView(project.id(), new WorkspaceRef(project.workspaceId(), row.workspaceName(),
                row.workspaceType()), team, project.name(), project.description(), project.status(),
                project.startDate(), project.dueDate(), new UserRef(project.ownerId(), row.ownerDisplayName()), myRole,
                row.memberCount(), counts, project.archivedAt(), project.version(), project.createdAt(),
                project.updatedAt());
    }

    /** 잠금을 쥔 뒤의 버전 조건 UPDATE 가 0행 — 정상 경로에서는 오지 않는다(방어). 최신 version 으로 409 또는 404. */
    private DomainException conflictAfterLock(UUID projectId) {
        long latest = projects.findVersion(projectId).orElseThrow(ProjectAccessService::notFound);
        return DomainException.versionConflict("The project was modified by another request.", latest);
    }
}
