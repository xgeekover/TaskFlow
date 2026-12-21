package com.taskflow.workspace.application;

import com.taskflow.identity.application.UserQueryService;
import com.taskflow.shared.domain.AttachmentCeilings;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.domain.Texts;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceView;
import com.taskflow.workspace.application.event.WorkspaceAttachmentFileLimitLowering;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 워크스페이스 목록·생성·조회·수정 (계약 {@code listWorkspaces}·{@code createWorkspace}·{@code getWorkspace}·{@code updateWorkspace}). */
@Service
public class WorkspaceService {

    /**
     * 수정 요청 — {@code name} 이 null 이면 그대로, {@code descriptionChanged} 면 {@code description}(null = 지움)으로. 첨부 한도 둘도
     * 같은 방식이다(…Changed 가 false = 생략 = 그대로, true + null = 지움 = 서버 값 — D-148).
     */
    public record WorkspaceChange(long version, String name, boolean descriptionChanged, String description,
            boolean attachmentMaxFileSizeChanged, Long attachmentMaxFileSizeBytes, boolean attachmentQuotaChanged,
            Long attachmentQuotaBytes) {

        /** 이름·설명만 바꾸는 요청. */
        public WorkspaceChange(long version, String name, boolean descriptionChanged, String description) {
            this(version, name, descriptionChanged, description, false, null, false, null);
        }

        boolean touchesAttachmentLimits() {
            return attachmentMaxFileSizeChanged || attachmentQuotaChanged;
        }
    }

    /** 첨부 한도의 계약 필드 이름(422 {@code fieldErrors[].field}). */
    static final String MAX_FILE_SIZE_FIELD = "attachmentMaxFileSizeBytes";
    static final String QUOTA_FIELD = "attachmentQuotaBytes";

    private final WorkspaceRepository workspaces;
    private final WorkspaceMemberRepository members;
    private final WorkspaceAccessService access;
    private final UserQueryService users;
    private final ApplicationEventPublisher events;
    private final IdGenerator idGenerator;
    private final Clock clock;
    private final AttachmentCeilings ceilings;

    public WorkspaceService(WorkspaceRepository workspaces, WorkspaceMemberRepository members,
            WorkspaceAccessService access, UserQueryService users, ApplicationEventPublisher events,
            IdGenerator idGenerator, Clock clock, AttachmentCeilings ceilings) {
        this.workspaces = workspaces;
        this.members = members;
        this.access = access;
        this.users = users;
        this.events = events;
        this.idGenerator = idGenerator;
        this.clock = clock;
        this.ceilings = ceilings;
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
                Texts.stripToNull(description), null, null, actorId, 0, now, now);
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
     * 이름·설명·첨부 한도 수정 — OWNER·ADMIN(MEMBER 403, 비구성원 404), {@code version} 불일치 409(D-009). 바뀌는 값이 없으면 변경 없이
     * 200({@code version}·{@code updatedAt} 유지 — D-053·D-055, 프로젝트·팀·구성원 역할과 같은 규칙).
     *
     * <p>첨부 한도(D-148)를 보내면 워크스페이스 행을 {@code FOR UPDATE} 로 잠그고 역할을 다시 판정한 뒤 409 → 422 순서로 본다. 422
     * {@code LIMIT_EXCEEDED}(fieldErrors {@code OUT_OF_RANGE}): 바꾸는 값이 서버 값보다 큼 — 저장된 값과 같은 값은 다시 보지 않는다(서버 값을 나중에
     * 낮춰도 다른 항목을 고칠 수 있게, 업로드가 어차피 깎는다). 파일 상한을 null 이 아닌 새 값으로 바꾸면 {@link WorkspaceAttachmentFileLimitLowering}
     * 을 UPDATE 직전에 발행한다 — project 가 그 워크스페이스의 가장 큰 프로젝트 파일 상한보다 낮으면 422 로 거부한다(아무것도 쓰지 않는다).
     * 프로젝트 값을 쓰는 쪽은 이 행의 공유 잠금을 먼저 잡으므로 둘은 직렬화된다(잠금 순서 workspaces → projects).
     */
    @Transactional
    public WorkspaceView update(UUID actorId, UUID workspaceId, WorkspaceChange change) {
        access.requireRole(actorId, workspaceId, WorkspaceRole.ADMIN);
        if (change.touchesAttachmentLimits()) {
            access.lockForUpdate(workspaceId);
            access.requireRole(actorId, workspaceId, WorkspaceRole.ADMIN);
        }
        Workspace current = workspaces.findById(workspaceId).orElseThrow(WorkspaceAccessService::notFound);
        if (current.version() != change.version()) {
            throw DomainException.versionConflict("The workspace was modified by another request.", current.version());
        }
        String name = change.name() != null ? Texts.strip(change.name()) : current.name();
        String description = change.descriptionChanged() ? Texts.stripToNull(change.description())
                : current.description();
        Long maxFileSize = change.attachmentMaxFileSizeChanged() ? change.attachmentMaxFileSizeBytes()
                : current.attachmentMaxFileSizeBytes();
        Long quota = change.attachmentQuotaChanged() ? change.attachmentQuotaBytes() : current.attachmentQuotaBytes();
        boolean maxFileSizeChanges = !Objects.equals(maxFileSize, current.attachmentMaxFileSizeBytes());
        boolean quotaChanges = !Objects.equals(quota, current.attachmentQuotaBytes());
        requireWithinServerCeilings(maxFileSizeChanges, maxFileSize, quotaChanges, quota);
        if (name.equals(current.name()) && Objects.equals(description, current.description()) && !maxFileSizeChanges
                && !quotaChanges) {
            return workspaces.findForMember(workspaceId, actorId).orElseThrow(WorkspaceAccessService::notFound);
        }
        if (maxFileSizeChanges && maxFileSize != null) {
            events.publishEvent(new WorkspaceAttachmentFileLimitLowering(workspaceId, maxFileSize));
        }
        if (!workspaces.update(workspaceId, name, description, maxFileSize, quota, change.version(),
                clock.instant())) {
            long latest = workspaces.findVersion(workspaceId).orElseThrow(WorkspaceAccessService::notFound);
            throw DomainException.versionConflict("The workspace was modified by another request.", latest);
        }
        return workspaces.findForMember(workspaceId, actorId).orElseThrow(WorkspaceAccessService::notFound);
    }

    /** 바뀌는 첨부 한도가 서버 값 이하인가 — 아니면 422 {@code LIMIT_EXCEEDED}(어긴 필드마다 {@code OUT_OF_RANGE}). */
    private void requireWithinServerCeilings(boolean maxFileSizeChanges, Long maxFileSize, boolean quotaChanges,
            Long quota) {
        List<FieldViolation> violations = new ArrayList<>();
        if (maxFileSizeChanges && !ceilings.allowsWorkspaceFileSetting(maxFileSize)) {
            violations.add(new FieldViolation(MAX_FILE_SIZE_FIELD, FieldErrorCode.OUT_OF_RANGE,
                    "Must not exceed the server limit of " + ceilings.maxFileSizeBytes() + " bytes."));
        }
        if (quotaChanges && !ceilings.allowsWorkspaceQuotaSetting(quota)) {
            violations.add(new FieldViolation(QUOTA_FIELD, FieldErrorCode.OUT_OF_RANGE,
                    "Must not exceed the server quota of " + ceilings.quotaBytes() + " bytes."));
        }
        if (!violations.isEmpty()) {
            throw new DomainException(ErrorCode.LIMIT_EXCEEDED,
                    "The attachment limit is above the server limit.", violations);
        }
    }
}
