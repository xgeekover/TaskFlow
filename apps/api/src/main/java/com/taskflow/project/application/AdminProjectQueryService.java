package com.taskflow.project.application;

import com.taskflow.identity.application.SystemAdminPolicy;
import com.taskflow.project.application.ProjectViews.UserRef;
import com.taskflow.project.application.ProjectViews.WorkspaceRef;
import com.taskflow.project.application.port.ProjectRepository;
import com.taskflow.project.application.port.ProjectRepository.AdminProjectRow;
import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.domain.AttachmentCeilings;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 시스템 관리 — 모든 프로젝트 목록 (계약 {@code listAdminProjects}, D-147). 읽기 전용이라 레이트 리밋·감사 기록이 없다.
 *
 * <p>관리자 판정은 identity 의 공개 API {@link SystemAdminPolicy} 로만 묻는다(ADR-001 §3.3 — project → identity 허용). 보안 체인의 관리 영역
 * 필터가 먼저 막지만, 이 서비스도 첫 문장에서 다시 확인한다(필터가 빠지거나 경로가 어긋나도 열리지 않게 — 두 번째 방어).
 */
@Service
public class AdminProjectQueryService {

    private final SystemAdminPolicy systemAdmins;
    private final ProjectRepository projects;
    private final AttachmentCeilings ceilings;

    public AdminProjectQueryService(SystemAdminPolicy systemAdmins, ProjectRepository projects,
            AttachmentCeilings ceilings) {
        this.systemAdmins = systemAdmins;
        this.projects = projects;
        this.ceilings = ceilings;
    }

    /**
     * 모든 워크스페이스(개인 포함)의 모든 프로젝트(보관 포함) 페이지 — 요청자의 구성원 여부와 무관.
     *
     * @throws com.taskflow.shared.domain.DomainException 404 {@code RESOURCE_NOT_FOUND} — 시스템 관리자가 아니면(목록을 읽기 전에)
     */
    @Transactional(readOnly = true)
    public PageResult<AdminProjectView> list(UUID actorId, int page, int size) {
        systemAdmins.requireSystemAdmin(actorId);
        return projects.adminPage(page, size).map(row -> view(row, ceilings));
    }

    /** 한 행 → 표현. 첨부 파일 상한의 워크스페이스 값·유효 값은 서버 값으로 깎아 계산한다(D-148 — 행마다 추가 조회 없음). */
    static AdminProjectView view(AdminProjectRow row, AttachmentCeilings ceilings) {
        return new AdminProjectView(row.projectId(), row.name(),
                new WorkspaceRef(row.workspaceId(), row.workspaceName(), row.workspaceType()),
                new UserRef(row.ownerId(), row.ownerDisplayName()), row.archivedAt(), row.version(),
                row.projectAttachmentMaxFileSizeBytes(),
                ceilings.workspaceFileLimit(row.workspaceAttachmentMaxFileSizeBytes()),
                ceilings.effectiveTaskCommentFileLimit(row.workspaceAttachmentMaxFileSizeBytes(),
                        row.projectAttachmentMaxFileSizeBytes()));
    }

    /**
     * 계약 {@code AdminProjectSummary} 의 내용 — 소유자는 표시 이름만(이메일 없음 — 사용자 결정 Q1). 첨부 파일 상한(D-148): 설정값
     * (null = 워크스페이스 값), 워크스페이스의 파일 상한 {@code min(S, W_f ?? S)}, Task·댓글 첨부의 유효 값.
     */
    public record AdminProjectView(UUID id, String name, WorkspaceRef workspace, UserRef owner, Instant archivedAt,
            long version, Long attachmentMaxFileSizeBytes, long workspaceAttachmentMaxFileSizeBytes,
            long effectiveAttachmentMaxFileSizeBytes) {
    }
}
