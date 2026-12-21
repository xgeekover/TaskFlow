package com.taskflow.project.application;

import com.taskflow.identity.application.SystemAdminPolicy;
import com.taskflow.project.application.AdminProjectQueryService.AdminProjectView;
import com.taskflow.project.application.port.ProjectRepository;
import com.taskflow.project.application.port.ProjectRepository.AttachmentLimitRow;
import com.taskflow.project.domain.Project;
import com.taskflow.shared.application.AuditEntry;
import com.taskflow.shared.application.AuditLogService;
import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.domain.AttachmentCeilings;
import com.taskflow.shared.domain.AuditEventType;
import com.taskflow.shared.domain.AuditTargetType;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.workspace.application.WorkspaceAccessService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 시스템 관리 — 프로젝트의 첨부 파일 상한 (계약 {@code updateAdminProjectAttachmentLimit}, D-148). 어느 워크스페이스의 어느 프로젝트든(보관 포함,
 * 관리자가 구성원이 아니어도) Task·댓글 첨부의 파일 하나 상한을 둔다. 위키 파일에는 적용하지 않는다.
 *
 * <p>판정 순서: 시스템 관리자 아님 404(첫 문장 — 보안 체인의 관리 영역 필터 뒤 두 번째 방어) → 없는 프로젝트 404 → 워크스페이스 행 공유 잠금
 * ({@code LOCK IN SHARE MODE} — {@code FOR SHARE} 는 MariaDB 문법 오류, D-052) → 프로젝트 행 {@code FOR UPDATE} → 409 {@code VERSION_CONFLICT}
 * → 같은 값이면 변경 없이 200(version 유지·감사 없음) → 422 {@code LIMIT_EXCEEDED}(워크스페이스의 파일 상한 {@code min(S, W_f ?? S)} 보다 큼) →
 * UPDATE(version + 1) → 감사 {@code PROJECT_ATTACHMENT_LIMIT_CHANGED}(같은 트랜잭션). 잠금 순서는 workspaces → projects(ADR-011 §3.4)이고,
 * 워크스페이스 파일 상한을 낮추는 수정(워크스페이스 행 {@code FOR UPDATE} + {@link WorkspaceAttachmentLimitGuard})과 직렬화된다.
 */
@Service
public class AdminProjectAttachmentLimitService {

    /** 계약 {@code UpdateAdminProjectAttachmentLimitRequest} 의 필드 이름. */
    static final String FIELD = "maxFileSizeBytes";

    private final SystemAdminPolicy systemAdmins;
    private final ProjectRepository projects;
    private final WorkspaceAccessService workspaceAccess;
    private final AuditLogService audit;
    private final AttachmentCeilings ceilings;
    private final Clock clock;

    public AdminProjectAttachmentLimitService(SystemAdminPolicy systemAdmins, ProjectRepository projects,
            WorkspaceAccessService workspaceAccess, AuditLogService audit, AttachmentCeilings ceilings, Clock clock) {
        this.systemAdmins = systemAdmins;
        this.projects = projects;
        this.workspaceAccess = workspaceAccess;
        this.audit = audit;
        this.ceilings = ceilings;
        this.clock = clock;
    }

    /**
     * @param maxFileSizeBytes 새 파일 상한(바이트, 정적 범위는 요청 단계가 이미 봤다) 또는 null(지움 — 워크스페이스 값을 따른다)
     * @throws DomainException 404 — 시스템 관리자가 아니거나 프로젝트가 없을 때, 409 — version 불일치, 422 — 워크스페이스의 파일 상한보다 클 때
     */
    @Transactional
    public AdminProjectView update(UUID actorId, UUID projectId, long version, Long maxFileSizeBytes,
            RequestOrigin origin) {
        systemAdmins.requireSystemAdmin(actorId);
        UUID workspaceId = projects.findById(projectId).map(Project::workspaceId)
                .orElseThrow(ProjectAccessService::notFound);
        workspaceAccess.lockForShare(workspaceId);
        if (!projects.lockForUpdate(projectId)) {
            throw ProjectAccessService.notFound();
        }
        AttachmentLimitRow current = projects.findAttachmentLimitRow(projectId)
                .orElseThrow(ProjectAccessService::notFound);
        if (current.version() != version) {
            throw DomainException.versionConflict("The project was modified by another request.", current.version());
        }
        Long previous = current.projectMaxFileSizeBytes();
        if (Objects.equals(previous, maxFileSizeBytes)) {
            return view(projectId);
        }
        if (!ceilings.allowsProjectFileSetting(maxFileSizeBytes, current.workspaceMaxFileSizeBytes())) {
            throw new DomainException(ErrorCode.LIMIT_EXCEEDED, "The attachment limit is above the workspace limit.",
                    List.of(new FieldViolation(FIELD, FieldErrorCode.OUT_OF_RANGE,
                            "Must not exceed the workspace limit of "
                                    + ceilings.workspaceFileLimit(current.workspaceMaxFileSizeBytes()) + " bytes.")));
        }
        Instant now = clock.instant();
        if (!projects.updateAttachmentMaxFileSize(projectId, maxFileSizeBytes, version, now)) {
            long latest = projects.findVersion(projectId).orElseThrow(ProjectAccessService::notFound);
            throw DomainException.versionConflict("The project was modified by another request.", latest);
        }
        AuditEntry entry = AuditEntry.of(AuditEventType.PROJECT_ATTACHMENT_LIMIT_CHANGED, actorId)
                .inWorkspace(workspaceId)
                .inProject(projectId)
                .target(AuditTargetType.PROJECT, projectId);
        if (previous != null) {
            entry = entry.with("previousMaxFileSizeBytes", previous);
        }
        if (maxFileSizeBytes != null) {
            entry = entry.with("newMaxFileSizeBytes", maxFileSizeBytes);
        }
        audit.record(entry, origin);
        return view(projectId);
    }

    private AdminProjectView view(UUID projectId) {
        return projects.adminRow(projectId).map(row -> AdminProjectQueryService.view(row, ceilings))
                .orElseThrow(ProjectAccessService::notFound);
    }
}
