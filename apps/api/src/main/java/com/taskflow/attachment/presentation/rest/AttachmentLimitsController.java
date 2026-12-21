package com.taskflow.attachment.presentation.rest;

import com.taskflow.attachment.application.AttachmentLimitsService;
import com.taskflow.attachment.presentation.rest.AttachmentResponses.AttachmentLimitsResponse;
import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.presentation.web.Actors;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 유효 첨부 한도 (계약 {@code getProjectAttachmentLimits}·{@code getWorkspaceAttachmentLimits} — D-148). 읽기 전용이라 CSRF 가 없다. 업로드가
 * 실제로 쓰는 값을 돌려준다({@link AttachmentLimitsService} — 캐시 없음). 읽을 수 없는 프로젝트·구성원이 아닌 워크스페이스는 404.
 */
@RestController
@RequestMapping("/api/v1")
public class AttachmentLimitsController {

    private final AttachmentLimitsService limits;

    public AttachmentLimitsController(AttachmentLimitsService limits) {
        this.limits = limits;
    }

    /** 그 프로젝트의 Task·댓글 첨부에 적용되는 유효 한도 — 프로젝트를 읽을 수 있는 사람 누구나(VIEWER 포함). */
    @GetMapping("/projects/{projectId}/attachment-limits")
    AttachmentLimitsResponse getProjectAttachmentLimits(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID projectId) {
        return AttachmentLimitsResponse.from(limits.forProject(Actors.require(actor).userId(), projectId));
    }

    /** 그 워크스페이스의 유효 한도(파일 상한은 위키 파일 값) — 구성원 누구나. */
    @GetMapping("/workspaces/{workspaceId}/attachment-limits")
    AttachmentLimitsResponse getWorkspaceAttachmentLimits(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID workspaceId) {
        return AttachmentLimitsResponse.from(limits.forWorkspace(Actors.require(actor).userId(), workspaceId));
    }
}
