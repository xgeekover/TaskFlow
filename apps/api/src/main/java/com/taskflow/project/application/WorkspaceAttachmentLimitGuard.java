package com.taskflow.project.application;

import com.taskflow.project.application.port.ProjectRepository;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.workspace.application.event.WorkspaceAttachmentFileLimitLowering;
import java.util.List;
import java.util.OptionalLong;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 워크스페이스 파일 상한을 낮추는 수정의 project 단계 (D-148, F4): {@link WorkspaceAttachmentFileLimitLowering} → 그 워크스페이스의 프로젝트
 * (보관된 프로젝트 포함 — 사용자 결정 Q1-A)에 시스템 관리자가 둔 파일 상한 중 가장 큰 값이 새 값보다 크면 422 {@code LIMIT_EXCEEDED}
 * (fieldErrors {@code attachmentMaxFileSizeBytes}·{@code OUT_OF_RANGE})로 거부한다 — 원 요청 전체가 롤백되고 워크스페이스 행은 그대로다.
 * 새 값과 같으면 허용한다. 발행자 트랜잭션에 동기로 합류한다(AR-11 — {@link ProjectMembershipCleanup} 와 같은 방식). 발행자가 워크스페이스 행을
 * {@code FOR UPDATE} 로 쥐고 있고 프로젝트 값을 쓰는 쪽({@link AdminProjectAttachmentLimitService})은 그 행의 공유 잠금을 먼저 잡으므로, 이
 * 판정과 프로젝트 값 쓰기는 직렬화된다.
 */
@Component
public class WorkspaceAttachmentLimitGuard {

    /** 계약 {@code UpdateWorkspaceRequest} 의 필드 이름. */
    static final String FIELD = "attachmentMaxFileSizeBytes";

    private final ProjectRepository projects;

    public WorkspaceAttachmentLimitGuard(ProjectRepository projects) {
        this.projects = projects;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onWorkspaceAttachmentFileLimitLowering(WorkspaceAttachmentFileLimitLowering event) {
        OptionalLong largest = projects.maxAttachmentMaxFileSizeInWorkspace(event.workspaceId());
        if (largest.isPresent() && largest.getAsLong() > event.newLimitBytes()) {
            throw new DomainException(ErrorCode.LIMIT_EXCEEDED,
                    "The attachment limit is below a project limit in this workspace.",
                    List.of(new FieldViolation(FIELD, FieldErrorCode.OUT_OF_RANGE,
                            "Must not be lower than the largest project limit in this workspace ("
                                    + largest.getAsLong() + " bytes).")));
        }
    }
}
