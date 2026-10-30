package com.taskflow.project.presentation.rest;

import com.taskflow.project.application.ProjectMemberService;
import com.taskflow.project.presentation.rest.ProjectRequests.AddProjectMemberRequest;
import com.taskflow.project.presentation.rest.ProjectRequests.AddProjectMembersFromTeamRequest;
import com.taskflow.project.presentation.rest.ProjectRequests.UpdateProjectMemberRequest;
import com.taskflow.project.presentation.rest.ProjectResponses.FromTeamResultResponse;
import com.taskflow.project.presentation.rest.ProjectResponses.ProjectMemberListResponse;
import com.taskflow.project.presentation.rest.ProjectResponses.ProjectMemberResponse;
import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.shared.presentation.web.RequestOrigins;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 프로젝트 구성원 (계약 {@code listProjectMembers}·{@code addProjectMember}·{@code addProjectMembersFromTeam}·
 * {@code updateProjectMember}·{@code removeProjectMember}).
 */
@RestController
@RequestMapping("/api/v1/projects/{projectId}/members")
public class ProjectMemberController {

    private final ProjectMemberService memberService;

    public ProjectMemberController(ProjectMemberService memberService) {
        this.memberService = memberService;
    }

    /** 프로젝트를 읽을 수 있는 사람 누구나 — 명시적 구성원만, 표시 이름 → 사용자 {@code id}. */
    @GetMapping
    ProjectMemberListResponse listProjectMembers(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID projectId) {
        return new ProjectMemberListResponse(memberService.list(Actors.require(actor).userId(), projectId).stream()
                .map(ProjectMemberResponse::from)
                .toList());
    }

    /** 유효 MANAGER — 같은 워크스페이스 구성원을 지정 역할로. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ProjectMemberResponse addProjectMember(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID projectId, @Valid @RequestBody AddProjectMemberRequest body, HttpServletRequest request) {
        return ProjectMemberResponse.from(memberService.add(Actors.require(actor).userId(), projectId, body.userId(),
                body.role(), RequestOrigins.of(request)));
    }

    /** 유효 MANAGER — 팀 구성원 전원을 지정 역할로(이미 구성원은 건너뜀). 상한을 넘으면 아무도 추가하지 않는다. */
    @PostMapping("/from-team")
    FromTeamResultResponse addProjectMembersFromTeam(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID projectId, @Valid @RequestBody AddProjectMembersFromTeamRequest body,
            HttpServletRequest request) {
        return FromTeamResultResponse.from(memberService.addFromTeam(Actors.require(actor).userId(), projectId,
                body.teamId(), body.role(), RequestOrigins.of(request)));
    }

    /** 역할 변경 — 유효 MANAGER, 구성원 행의 {@code version} 필수. 소유자 강등 422. */
    @PatchMapping("/{userId}")
    ProjectMemberResponse updateProjectMember(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID projectId, @PathVariable UUID userId, @Valid @RequestBody UpdateProjectMemberRequest body,
            HttpServletRequest request) {
        return ProjectMemberResponse.from(memberService.changeRole(Actors.require(actor).userId(), projectId, userId,
                body.role(), body.version(), RequestOrigins.of(request)));
    }

    /** 제거(유효 MANAGER) 또는 본인 탈퇴. 소유자 422. */
    @DeleteMapping("/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeProjectMember(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID projectId,
            @PathVariable UUID userId, HttpServletRequest request) {
        memberService.remove(Actors.require(actor).userId(), projectId, userId, RequestOrigins.of(request));
    }
}
