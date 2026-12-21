package com.taskflow.project.presentation.rest;

import com.taskflow.project.application.AdminProjectAttachmentLimitService;
import com.taskflow.project.application.AdminProjectQueryService;
import com.taskflow.project.presentation.rest.ProjectRequests.UpdateAdminProjectAttachmentLimitRequest;
import com.taskflow.project.presentation.rest.ProjectResponses.AdminProjectResponse;
import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.shared.presentation.rest.PageResponse;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.shared.presentation.web.RequestOrigins;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 시스템 관리 영역의 프로젝트 (계약 {@code listAdminProjects} — D-147, {@code updateAdminProjectAttachmentLimit} — D-148). 경로
 * {@code /api/v1/admin/**} 는 보안 체인의 관리 영역 필터가 먼저 지킨다 — 관리자가 아니면 이 컨트롤러가 파라미터·본문을 해석하기 전에 404 다(계약
 * README §2.2 의 예외).
 */
@RestController
@RequestMapping("/api/v1/admin/projects")
public class AdminProjectController {

    private final AdminProjectQueryService adminProjects;
    private final AdminProjectAttachmentLimitService attachmentLimits;

    public AdminProjectController(AdminProjectQueryService adminProjects,
            AdminProjectAttachmentLimitService attachmentLimits) {
        this.adminProjects = adminProjects;
        this.attachmentLimits = attachmentLimits;
    }

    /** 모든 워크스페이스의 모든 프로젝트 페이지 — 순서 고정(워크스페이스 이름 → 프로젝트 이름 → ID), {@code sort} 없음. */
    @GetMapping
    PageResponse<AdminProjectResponse> listAdminProjects(@AuthenticationPrincipal AuthenticatedUser actor,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.of(adminProjects.list(Actors.require(actor).userId(), page, size),
                AdminProjectResponse::from);
    }

    /** 프로젝트의 Task·댓글 첨부 파일 상한 설정(null = 지움) — {@code version} 필수, 같은 값이면 변경 없이 200, 바꾸면 감사(D-148). */
    @PutMapping("/{projectId}/attachment-limits")
    AdminProjectResponse updateAdminProjectAttachmentLimit(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID projectId, @Valid @RequestBody UpdateAdminProjectAttachmentLimitRequest body,
            HttpServletRequest request) {
        if (!body.maxFileSizeBytesSent()) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(),
                    List.of(new FieldViolation("maxFileSizeBytes", FieldErrorCode.REQUIRED,
                            "maxFileSizeBytes is required (null clears the limit).")));
        }
        return AdminProjectResponse.from(attachmentLimits.update(Actors.require(actor).userId(), projectId,
                body.version(), body.maxFileSizeBytes(), RequestOrigins.of(request)));
    }
}
