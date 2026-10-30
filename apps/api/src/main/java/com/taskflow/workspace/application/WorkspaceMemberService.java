package com.taskflow.workspace.application;

import com.taskflow.identity.application.RateLimitKey;
import com.taskflow.identity.application.RateLimiter;
import com.taskflow.identity.application.UserQueryService;
import com.taskflow.identity.application.UserSummary;
import com.taskflow.shared.application.AuditEntry;
import com.taskflow.shared.application.AuditLogService;
import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.domain.AuditEventType;
import com.taskflow.shared.domain.AuditTargetType;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.workspace.application.WorkspaceViews.MemberPageQuery;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceMemberView;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceMembership;
import com.taskflow.workspace.application.event.WorkspaceMemberRemoving;
import com.taskflow.workspace.application.port.WorkspaceMemberRepository;
import com.taskflow.workspace.application.port.WorkspaceRepository;
import com.taskflow.workspace.domain.WorkspaceMember;
import com.taskflow.workspace.domain.WorkspacePolicies;
import com.taskflow.workspace.domain.WorkspaceRole;
import com.taskflow.workspace.domain.WorkspaceType;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 워크스페이스 구성원 목록·추가·역할 변경·제거 (계약 {@code listWorkspaceMembers}·{@code addWorkspaceMember}·
 * {@code updateWorkspaceMember}·{@code removeWorkspaceMember}, D-013·D-013a·D-019a·D-048 A-23).
 *
 * <p>쓰기는 <b>워크스페이스 행을 {@code FOR UPDATE} 로 잠근 뒤</b> 판정한다 — "OWNER 최소 1명"·구성원 1,000 같은 집합 불변식이 동시
 * 요청에서도 깨지지 않게(D-042, ADR-011 §3.4). 잠금 순서는 workspaces → users(추가되는 사용자의 소속 100 상한) → projects(제거
 * 연쇄 — overview §4.4)다. 역할 판정은 잠금 전(404·403 을 빨리)과 잠금 후(그 사이 행위자의 역할이 바뀌었을 수 있다) 두 번 한다.
 */
@Service
public class WorkspaceMemberService {

    private final WorkspaceMemberRepository members;
    private final WorkspaceRepository workspaces;
    private final WorkspaceAccessService access;
    private final UserQueryService users;
    private final RateLimiter rateLimiter;
    private final AuditLogService audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public WorkspaceMemberService(WorkspaceMemberRepository members, WorkspaceRepository workspaces,
            WorkspaceAccessService access, UserQueryService users, RateLimiter rateLimiter, AuditLogService audit,
            ApplicationEventPublisher events, Clock clock) {
        this.members = members;
        this.workspaces = workspaces;
        this.access = access;
        this.users = users;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
    }

    /** 구성원 누구나 조회한다(비구성원 404). */
    @Transactional(readOnly = true)
    public PageResult<WorkspaceMemberView> list(UUID actorId, UUID workspaceId, MemberPageQuery query) {
        access.requireMember(actorId, workspaceId);
        return members.page(workspaceId, query);
    }

    /**
     * 가입된 사용자를 이메일로 바로 추가한다(초대 메일 없음 — D-013a). 판정 순서: 비구성원 404 → MEMBER 403 → PERSONAL 422 →
     * 레이트 리밋 {@code member-add:actor} 429(가입 여부 탐색 완화 — 미가입 이메일 시도도 센다) → 미가입 422
     * {@code USER_NOT_REGISTERED} → (워크스페이스 잠금) 이미 구성원 409 → 구성원 1,000 → (추가되는 사용자 잠금) 그 사용자의
     * 소속 100 → 추가 + 감사 {@code WORKSPACE_MEMBER_ADDED}.
     *
     * @param role {@code ADMIN} 또는 {@code MEMBER}(계약 — {@code OWNER} 는 추가 뒤 역할 변경으로만)
     */
    @Transactional
    public WorkspaceMemberView add(UUID actorId, UUID workspaceId, String email, WorkspaceRole role,
            RequestOrigin origin) {
        if (role == WorkspaceRole.OWNER) {
            throw new IllegalArgumentException("구성원 추가의 역할은 ADMIN·MEMBER 뿐이다 (요청 검증이 막는다)");
        }
        WorkspaceMembership actor = access.requireRole(actorId, workspaceId, WorkspaceRole.ADMIN);
        if (actor.workspaceType() == WorkspaceType.PERSONAL) {
            throw personalRestricted();
        }
        rateLimiter.acquire(RateLimitKey.MEMBER_ADD_ACTOR, actorId.toString());
        UserSummary target = users.findByEmail(email).orElse(null);
        if (target == null) {
            // D-053: 미가입 이메일 시도도 감사한다(관리자의 가입 여부 탐색을 드러내기 위해). 아래 예외가 이 트랜잭션을 롤백하므로
            // 별도 트랜잭션으로 남기고, 시도한 이메일은 기록하지 않는다(가입하지 않은 제3자의 개인정보).
            audit.recordIndependently(AuditEntry.of(AuditEventType.WORKSPACE_MEMBER_ADD_REJECTED, actorId)
                    .inWorkspace(workspaceId)
                    .with("reason", ErrorCode.USER_NOT_REGISTERED.name()), origin);
            throw new DomainException(ErrorCode.USER_NOT_REGISTERED, ErrorCode.USER_NOT_REGISTERED.defaultDetail());
        }

        lockAndRecheck(actorId, workspaceId);
        if (members.find(workspaceId, target.id()).isPresent()) {
            throw new DomainException(ErrorCode.MEMBER_ALREADY_EXISTS, ErrorCode.MEMBER_ALREADY_EXISTS.defaultDetail());
        }
        if (members.countMembers(workspaceId) >= WorkspacePolicies.MAX_MEMBERS_PER_WORKSPACE) {
            throw new DomainException(ErrorCode.LIMIT_EXCEEDED, "The workspace already has the maximum number of members.");
        }
        users.lockForUpdate(target.id());
        if (members.countWorkspacesOf(target.id()) >= WorkspacePolicies.MAX_WORKSPACES_PER_USER) {
            throw new DomainException(ErrorCode.LIMIT_EXCEEDED,
                    "The user already belongs to the maximum number of workspaces.");
        }
        Instant now = clock.instant();
        members.insert(new WorkspaceMember(workspaceId, target.id(), WorkspaceType.TEAM, role, 0, now, now));
        audit.record(AuditEntry.of(AuditEventType.WORKSPACE_MEMBER_ADDED, actorId)
                .inWorkspace(workspaceId)
                .target(AuditTargetType.USER, target.id())
                .with("role", role.name()), origin);
        return members.findView(workspaceId, target.id()).orElseThrow();
    }

    /**
     * 역할 변경. 판정 순서: 비구성원 404 → MEMBER 403 → PERSONAL 422 → (워크스페이스 잠금) 대상이 구성원이 아니면 404 → 대상이
     * OWNER 이거나 OWNER 를 지정하면 행위자가 OWNER 여야 함(아니면 403 — A-02) → {@code version} 불일치 409 → 같은 역할이면 변경 없음
     * → 마지막 OWNER 강등 422 {@code LAST_OWNER_REQUIRED} → 변경 + 감사 {@code WORKSPACE_MEMBER_ROLE_CHANGED}.
     */
    @Transactional
    public WorkspaceMemberView changeRole(UUID actorId, UUID workspaceId, UUID targetUserId, WorkspaceRole newRole,
            long version, RequestOrigin origin) {
        WorkspaceMembership actor = access.requireRole(actorId, workspaceId, WorkspaceRole.ADMIN);
        if (actor.workspaceType() == WorkspaceType.PERSONAL) {
            throw personalRestricted();
        }
        actor = lockAndRecheck(actorId, workspaceId);
        WorkspaceMember target = members.find(workspaceId, targetUserId).orElseThrow(() -> new DomainException(
                ErrorCode.RESOURCE_NOT_FOUND, "Workspace member was not found."));
        if ((target.role() == WorkspaceRole.OWNER || newRole == WorkspaceRole.OWNER)
                && actor.role() != WorkspaceRole.OWNER) {
            throw new DomainException(ErrorCode.ACCESS_DENIED, "Only an owner can grant or change the owner role.");
        }
        if (target.version() != version) {
            throw DomainException.versionConflict("The workspace member was modified by another request.",
                    target.version());
        }
        if (target.role() != newRole) {
            if (target.role() == WorkspaceRole.OWNER && members.countOwners(workspaceId) <= 1) {
                throw new DomainException(ErrorCode.LAST_OWNER_REQUIRED, ErrorCode.LAST_OWNER_REQUIRED.defaultDetail());
            }
            if (!members.updateRole(workspaceId, targetUserId, newRole, version, clock.instant())) {
                long latest = members.find(workspaceId, targetUserId).map(WorkspaceMember::version)
                        .orElseThrow(() -> new DomainException(ErrorCode.RESOURCE_NOT_FOUND,
                                "Workspace member was not found."));
                throw DomainException.versionConflict("The workspace member was modified by another request.", latest);
            }
            audit.record(AuditEntry.of(AuditEventType.WORKSPACE_MEMBER_ROLE_CHANGED, actorId)
                    .inWorkspace(workspaceId)
                    .target(AuditTargetType.USER, targetUserId)
                    .with("previousRole", target.role().name())
                    .with("newRole", newRole.name()), origin);
        }
        return members.findView(workspaceId, targetUserId).orElseThrow();
    }

    /**
     * 구성원 제거 또는 본인 탈퇴 (계약 {@code removeWorkspaceMember}, FR-008, D-019a·D-041 P-03). 판정 순서: 비구성원 404 →
     * (다른 사람을 제거하면) MEMBER 403 → PERSONAL 422 → (워크스페이스 잠금) 다시 판정 → 대상이 구성원이 아니면 404 → 대상이 OWNER
     * 인데 행위자가 OWNER 가 아니면 403(본인 탈퇴는 제외 — 요구사항 §4.1) → 마지막 OWNER 422 {@code LAST_OWNER_REQUIRED} →
     * {@link WorkspaceMemberRemoving} 발행(같은 트랜잭션 — project 가 모든 프로젝트에서 구성원 제거 절차를 밟고, 그 사람이 프로젝트
     * 소유자면 422 {@code PROJECT_OWNER_NOT_MANAGER} 로 전체를 거부한다. team 은 팀 멤버십을 지운다) → 멤버십 삭제 → 감사
     * {@code WORKSPACE_MEMBER_REMOVED}. 어느 단계든 예외면 전부 롤백된다(AC-009).
     */
    @Transactional
    public void remove(UUID actorId, UUID workspaceId, UUID targetUserId, RequestOrigin origin) {
        boolean selfRemoval = actorId.equals(targetUserId);
        WorkspaceMembership actor = selfRemoval ? access.requireMember(actorId, workspaceId)
                : access.requireRole(actorId, workspaceId, WorkspaceRole.ADMIN);
        if (actor.workspaceType() == WorkspaceType.PERSONAL) {
            throw personalRestricted();
        }
        if (!workspaces.lockById(workspaceId)) {
            throw WorkspaceAccessService.notFound();
        }
        actor = selfRemoval ? access.requireMember(actorId, workspaceId)
                : access.requireRole(actorId, workspaceId, WorkspaceRole.ADMIN);
        WorkspaceMember target = members.find(workspaceId, targetUserId).orElseThrow(() -> new DomainException(
                ErrorCode.RESOURCE_NOT_FOUND, "Workspace member was not found."));
        if (!selfRemoval && target.role() == WorkspaceRole.OWNER && actor.role() != WorkspaceRole.OWNER) {
            throw new DomainException(ErrorCode.ACCESS_DENIED, "Only an owner can remove an owner.");
        }
        if (target.role() == WorkspaceRole.OWNER && members.countOwners(workspaceId) <= 1) {
            throw new DomainException(ErrorCode.LAST_OWNER_REQUIRED, ErrorCode.LAST_OWNER_REQUIRED.defaultDetail());
        }
        events.publishEvent(new WorkspaceMemberRemoving(workspaceId, targetUserId, actorId));
        if (!members.delete(workspaceId, targetUserId)) {
            throw new IllegalStateException("워크스페이스 행을 잠근 뒤 확인한 멤버십이 사라졌다: " + workspaceId);
        }
        audit.record(AuditEntry.of(AuditEventType.WORKSPACE_MEMBER_REMOVED, actorId)
                .inWorkspace(workspaceId)
                .target(AuditTargetType.USER, targetUserId)
                .with("role", target.role().name())
                .with("selfRemoval", selfRemoval), origin);
    }

    /** 워크스페이스 행을 잠근 뒤 행위자의 역할을 다시 본다(잠금 전 판정과 잠금 사이에 바뀌었을 수 있다). */
    private WorkspaceMembership lockAndRecheck(UUID actorId, UUID workspaceId) {
        if (!workspaces.lockById(workspaceId)) {
            throw WorkspaceAccessService.notFound();
        }
        return access.requireRole(actorId, workspaceId, WorkspaceRole.ADMIN);
    }

    private static DomainException personalRestricted() {
        return new DomainException(ErrorCode.PERSONAL_WORKSPACE_RESTRICTED,
                ErrorCode.PERSONAL_WORKSPACE_RESTRICTED.defaultDetail());
    }
}
