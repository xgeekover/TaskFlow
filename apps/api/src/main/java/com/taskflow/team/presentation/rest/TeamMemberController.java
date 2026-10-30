package com.taskflow.team.presentation.rest;

import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.team.application.TeamMemberService;
import com.taskflow.team.presentation.rest.TeamRequests.AddTeamMemberRequest;
import com.taskflow.team.presentation.rest.TeamResponses.TeamMemberListResponse;
import com.taskflow.team.presentation.rest.TeamResponses.TeamMemberResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 팀 구성원 (계약 {@code listTeamMembers}·{@code addTeamMember}·{@code removeTeamMember}). */
@RestController
@RequestMapping("/api/v1/teams/{teamId}/members")
public class TeamMemberController {

    private final TeamMemberService memberService;

    public TeamMemberController(TeamMemberService memberService) {
        this.memberService = memberService;
    }

    /** 워크스페이스 구성원 누구나 — 표시 이름 → 사용자 {@code id}. */
    @GetMapping
    TeamMemberListResponse listTeamMembers(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID teamId) {
        return new TeamMemberListResponse(memberService.list(Actors.require(actor).userId(), teamId).stream()
                .map(TeamMemberResponse::from)
                .toList());
    }

    /** OWNER·ADMIN — 대상은 같은 워크스페이스 구성원(아니면 422 {@code NOT_WORKSPACE_MEMBER}). */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    TeamMemberResponse addTeamMember(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID teamId,
            @Valid @RequestBody AddTeamMemberRequest body) {
        return TeamMemberResponse.from(memberService.add(Actors.require(actor).userId(), teamId, body.userId()));
    }

    /** OWNER·ADMIN — 팀 소속만 해제한다(프로젝트 멤버십은 그대로). */
    @DeleteMapping("/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeTeamMember(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID teamId,
            @PathVariable UUID userId) {
        memberService.remove(Actors.require(actor).userId(), teamId, userId);
    }
}
