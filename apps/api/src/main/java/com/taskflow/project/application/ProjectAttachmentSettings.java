package com.taskflow.project.application;

import com.taskflow.project.application.port.ProjectRepository;
import com.taskflow.project.application.port.ProjectRepository.AttachmentLimitRow;
import com.taskflow.workspace.application.WorkspaceAccessService;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceAttachmentSettings;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 첨부 한도 설정값 — project 의 <b>공개 application API</b> (D-148). 상위 모듈 attachment 는 workspace 를 직접 쓸 수 없으므로(ADR-001 §3.3 —
 * attachment → task·project·shared) 워크스페이스 설정값도 이 API 로 읽는다. project → workspace 는 허용된 길이다
 * ({@link ProjectAccessService#lockWorkspaceForUpdate} 와 같은 길). 돌려주는 값은 project 소유 레코드다 — 유효 값 계산은
 * {@code AttachmentCeilings} 의 몫이다.
 *
 * <p>접근 판정·잠금은 하지 않는다(설정값 읽기만). 업로드는 워크스페이스 행 잠금을 쥔 뒤 부르므로 잠근 시점의 값을 읽는다. 결과를 캐시하지 않는다.
 */
@Service
public class ProjectAttachmentSettings {

    private final ProjectRepository projects;
    private final WorkspaceAccessService workspaceAccess;

    public ProjectAttachmentSettings(ProjectRepository projects, WorkspaceAccessService workspaceAccess) {
        this.projects = projects;
        this.workspaceAccess = workspaceAccess;
    }

    /**
     * 그 프로젝트의 첨부 한도 설정값 — 소속 워크스페이스의 두 값과 프로젝트 파일 상한(Task·댓글 첨부).
     *
     * @throws com.taskflow.shared.domain.DomainException 404 — 프로젝트가 없을 때
     */
    @Transactional(readOnly = true)
    public AttachmentLimitSettings forProject(UUID projectId) {
        AttachmentLimitRow row = projects.findAttachmentLimitRow(projectId).orElseThrow(ProjectAccessService::notFound);
        return new AttachmentLimitSettings(row.workspaceId(), row.workspaceMaxFileSizeBytes(), row.workspaceQuotaBytes(),
                row.projectMaxFileSizeBytes());
    }

    /**
     * 그 워크스페이스의 첨부 한도 설정값 — 위키 파일·워크스페이스 단위 조회용이라 {@code projectMaxFileSizeBytes} 는 늘 null.
     *
     * @throws com.taskflow.shared.domain.DomainException 404 — 워크스페이스가 없을 때
     */
    @Transactional(readOnly = true)
    public AttachmentLimitSettings forWorkspace(UUID workspaceId) {
        WorkspaceAttachmentSettings settings = workspaceAccess.attachmentLimitSettings(workspaceId);
        return new AttachmentLimitSettings(workspaceId, settings.maxFileSizeBytes(), settings.quotaBytes(), null);
    }

    /**
     * 워크스페이스 구성원인가 — 아니면 404(존재를 숨김, D-010). attachment 의 워크스페이스 단위 조회가 workspace 를 직접 부르지 않게 둔다.
     *
     * @throws com.taskflow.shared.domain.DomainException 404 — 구성원이 아니거나 워크스페이스가 없을 때
     */
    @Transactional(readOnly = true)
    public void requireWorkspaceMember(UUID userId, UUID workspaceId) {
        workspaceAccess.requireMember(userId, workspaceId);
    }

    /**
     * 첨부 한도 설정값(바이트, null = 상위 값을 따른다 — D-148).
     *
     * @param workspaceMaxFileSizeBytes 워크스페이스 파일 상한 W_f
     * @param workspaceQuotaBytes       워크스페이스 첨부 용량 W_q
     * @param projectMaxFileSizeBytes   프로젝트 파일 상한 P_f(Task·댓글 첨부만, 워크스페이스 조회면 null)
     */
    public record AttachmentLimitSettings(UUID workspaceId, Long workspaceMaxFileSizeBytes, Long workspaceQuotaBytes,
            Long projectMaxFileSizeBytes) {
    }
}
