package com.taskflow.attachment.application;

import com.taskflow.attachment.application.AttachmentViews.AttachmentLimitsView;
import com.taskflow.attachment.application.port.AttachmentRepository;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.project.application.ProjectAttachmentSettings;
import com.taskflow.project.application.ProjectAttachmentSettings.AttachmentLimitSettings;
import com.taskflow.shared.domain.AttachmentCeilings;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 유효 첨부 한도 읽기 (계약 {@code getProjectAttachmentLimits}·{@code getWorkspaceAttachmentLimits}, D-148). 업로드({@link AttachmentService}·
 * {@link WikiFileService})와 <b>같은 식</b>({@link AttachmentCeilings})과 같은 설정값({@link ProjectAttachmentSettings})으로 계산한다 — 웹이 미리
 * 막는 값과 서버가 실제로 막는 값이 갈라지지 않게. 캐시하지 않는다(수정 직후의 값이 보인다). 잠그지 않는다 — 읽는 순간의 값이다.
 *
 * <p>접근: 프로젝트 쪽은 그 프로젝트를 읽을 수 있는 사람(VIEWER 포함), 워크스페이스 쪽은 그 워크스페이스 구성원 — 아니면 404(존재를 숨김, D-010).
 * 설정값·쓰는 양은 판정을 통과한 뒤에만 읽는다. attachment 는 workspace 를 쓸 수 없으므로(ADR-001 §3.3) 구성원 판정도 project 의 공개 API 로
 * 한다.
 */
@Service
public class AttachmentLimitsService {

    private final ProjectAccessService projectAccess;
    private final ProjectAttachmentSettings limitSettings;
    private final AttachmentRepository attachments;
    private final AttachmentCeilings ceilings;

    AttachmentLimitsService(ProjectAccessService projectAccess, ProjectAttachmentSettings limitSettings,
            AttachmentRepository attachments, AttachmentCeilings ceilings) {
        this.projectAccess = projectAccess;
        this.limitSettings = limitSettings;
        this.attachments = attachments;
        this.ceilings = ceilings;
    }

    /**
     * 그 프로젝트의 Task·댓글 첨부에 적용되는 유효 한도 — 파일 상한 {@code min(S, W_f ?? S, P_f ?? S)}, 용량·쓰는 양은 그 워크스페이스 기준.
     *
     * @throws com.taskflow.shared.domain.DomainException 404 — 프로젝트가 없거나 읽을 수 없을 때
     */
    @Transactional(readOnly = true)
    public AttachmentLimitsView forProject(UUID actorId, UUID projectId) {
        projectAccess.requireRead(actorId, projectId);
        AttachmentLimitSettings settings = limitSettings.forProject(projectId);
        return view(ceilings.effectiveTaskCommentFileLimit(settings.workspaceMaxFileSizeBytes(),
                settings.projectMaxFileSizeBytes()), settings);
    }

    /**
     * 그 워크스페이스의 유효 한도 — 파일 상한은 위키 파일의 값 {@code min(S, W_f ?? S)}(프로젝트 값은 쓰지 않는다).
     *
     * @throws com.taskflow.shared.domain.DomainException 404 — 워크스페이스가 없거나 구성원이 아닐 때
     */
    @Transactional(readOnly = true)
    public AttachmentLimitsView forWorkspace(UUID actorId, UUID workspaceId) {
        limitSettings.requireWorkspaceMember(actorId, workspaceId);
        AttachmentLimitSettings settings = limitSettings.forWorkspace(workspaceId);
        return view(ceilings.workspaceFileLimit(settings.workspaceMaxFileSizeBytes()), settings);
    }

    private AttachmentLimitsView view(long maxFileSizeBytes, AttachmentLimitSettings settings) {
        return new AttachmentLimitsView(maxFileSizeBytes, ceilings.effectiveQuota(settings.workspaceQuotaBytes()),
                attachments.sumActiveSizeByWorkspace(settings.workspaceId()), ceilings.maxFileSizeBytes(),
                ceilings.quotaBytes());
    }
}
