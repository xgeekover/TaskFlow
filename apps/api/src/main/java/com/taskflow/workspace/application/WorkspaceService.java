package com.taskflow.workspace.application;

import com.taskflow.identity.application.UserQueryService;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.domain.Texts;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceView;
import com.taskflow.workspace.application.event.WorkspaceCreated;
import com.taskflow.workspace.application.port.WorkspaceMemberRepository;
import com.taskflow.workspace.application.port.WorkspaceRepository;
import com.taskflow.workspace.domain.Workspace;
import com.taskflow.workspace.domain.WorkspaceMember;
import com.taskflow.workspace.domain.WorkspacePolicies;
import com.taskflow.workspace.domain.WorkspaceRole;
import com.taskflow.workspace.domain.WorkspaceType;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 워크스페이스 목록·생성·조회·수정 (계약 {@code listWorkspaces}·{@code createWorkspace}·{@code getWorkspace}·{@code updateWorkspace}). */
@Service
public class WorkspaceService {

    /** 수정 요청 — {@code name} 이 null 이면 그대로, {@code descriptionChanged} 면 {@code description}(null = 지움)으로. */
    public record WorkspaceChange(long version, String name, boolean descriptionChanged, String description) {
    }

    private final WorkspaceRepository workspaces;
    private final WorkspaceMemberRepository members;
    private final WorkspaceAccessService access;
    private final UserQueryService users;
    private final ApplicationEventPublisher events;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public WorkspaceService(WorkspaceRepository workspaces, WorkspaceMemberRepository members,
            WorkspaceAccessService access, UserQueryService users, ApplicationEventPublisher events,
            IdGenerator idGenerator, Clock clock) {
        this.workspaces = workspaces;
        this.members = members;
        this.access = access;
        this.users = users;
        this.events = events;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    /** 내가 구성원인 워크스페이스 전부(최대 100 — 상한이 목록 크기를 묶는다). */
    @Transactional(readOnly = true)
    public List<WorkspaceView> listMine(UUID userId) {
        return workspaces.findAllForMember(userId);
    }

    /**
     * TEAM 워크스페이스 생성 — 생성자가 OWNER(D-013). 생성자의 {@code users} 행을 잠근 뒤 소속 수를 세어 100 을 넘지 않게 한다
     * (동시 생성·추가 경쟁 — ADR-011 §3.4 세부 표). 넘으면 422 {@code LIMIT_EXCEEDED}.
     */
    @Transactional
    public WorkspaceView createTeamWorkspace(UUID actorId, String name, String description) {
        users.lockForUpdate(actorId);
        if (members.countWorkspacesOf(actorId) >= WorkspacePolicies.MAX_WORKSPACES_PER_USER) {
            throw new DomainException(ErrorCode.LIMIT_EXCEEDED,
                    "The user already belongs to the maximum number of workspaces.");
        }
        Instant now = clock.instant();
        Workspace workspace = new Workspace(idGenerator.newId(), WorkspaceType.TEAM, Texts.strip(name),
                Texts.stripToNull(description), actorId, 0, now, now);
        workspaces.insert(workspace);
        members.insert(new WorkspaceMember(workspace.id(), actorId, WorkspaceType.TEAM, WorkspaceRole.OWNER, 0, now,
                now));
        events.publishEvent(new WorkspaceCreated(workspace.id(), WorkspaceType.TEAM, actorId));
        return workspaces.findForMember(workspace.id(), actorId).orElseThrow();
    }

    /** 구성원만 — 아니면 404(존재를 숨김). */
    @Transactional(readOnly = true)
    public WorkspaceView get(UUID actorId, UUID workspaceId) {
        access.requireMember(actorId, workspaceId);
        return workspaces.findForMember(workspaceId, actorId).orElseThrow(WorkspaceAccessService::notFound);
    }

    /**
     * 이름·설명 수정 — OWNER·ADMIN(MEMBER 403, 비구성원 404), {@code version} 불일치 409(D-009). 바뀌는 값이 없으면 변경 없이 200
     * ({@code version}·{@code updatedAt} 유지 — D-053·D-055, 프로젝트·팀·구성원 역할과 같은 규칙).
     */
    @Transactional
    public WorkspaceView update(UUID actorId, UUID workspaceId, WorkspaceChange change) {
        access.requireRole(actorId, workspaceId, WorkspaceRole.ADMIN);
        Workspace current = workspaces.findById(workspaceId).orElseThrow(WorkspaceAccessService::notFound);
        if (current.version() != change.version()) {
            throw DomainException.versionConflict("The workspace was modified by another request.", current.version());
        }
        String name = change.name() != null ? Texts.strip(change.name()) : current.name();
        String description = change.descriptionChanged() ? Texts.stripToNull(change.description())
                : current.description();
        if (name.equals(current.name()) && Objects.equals(description, current.description())) {
            return workspaces.findForMember(workspaceId, actorId).orElseThrow(WorkspaceAccessService::notFound);
        }
        if (!workspaces.update(workspaceId, name, description, change.version(), clock.instant())) {
            long latest = workspaces.findVersion(workspaceId).orElseThrow(WorkspaceAccessService::notFound);
            throw DomainException.versionConflict("The workspace was modified by another request.", latest);
        }
        return workspaces.findForMember(workspaceId, actorId).orElseThrow(WorkspaceAccessService::notFound);
    }
}
