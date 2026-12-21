package com.taskflow.project.presentation.rest;

import com.taskflow.project.application.AdminProjectQueryService;
import com.taskflow.project.presentation.rest.ProjectResponses.AdminProjectResponse;
import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.presentation.rest.PageResponse;
import com.taskflow.shared.presentation.web.Actors;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 시스템 관리 영역의 프로젝트 (계약 {@code listAdminProjects}, D-147). 경로 {@code /api/v1/admin/**} 는 보안 체인의 관리 영역 필터가 먼저 지킨다
 * — 관리자가 아니면 이 컨트롤러가 파라미터를 해석하기 전에 404 다(계약 README §2.2 의 예외).
 */
@RestController
@RequestMapping("/api/v1/admin/projects")
public class AdminProjectController {

    private final AdminProjectQueryService adminProjects;

    public AdminProjectController(AdminProjectQueryService adminProjects) {
        this.adminProjects = adminProjects;
    }

    /** 모든 워크스페이스의 모든 프로젝트 페이지 — 순서 고정(워크스페이스 이름 → 프로젝트 이름 → ID), {@code sort} 없음. */
    @GetMapping
    PageResponse<AdminProjectResponse> listAdminProjects(@AuthenticationPrincipal AuthenticatedUser actor,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.of(adminProjects.list(Actors.require(actor).userId(), page, size),
                AdminProjectResponse::from);
    }
}
