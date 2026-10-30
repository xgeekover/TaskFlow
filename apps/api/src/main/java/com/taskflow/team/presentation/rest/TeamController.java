package com.taskflow.team.presentation.rest;

import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.team.application.TeamService;
import com.taskflow.team.application.TeamService.TeamChange;
import com.taskflow.team.presentation.rest.TeamRequests.CreateTeamRequest;
import com.taskflow.team.presentation.rest.TeamRequests.UpdateTeamRequest;
import com.taskflow.team.presentation.rest.TeamResponses.TeamListResponse;
import com.taskflow.team.presentation.rest.TeamResponses.TeamResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 팀 (계약 {@code listTeams}·{@code createTeam}·{@code updateTeam}). 팀 삭제·보관 오퍼레이션은 없다(D-044 — 405). */
@RestController
@RequestMapping("/api/v1")
public class TeamController {

    private final TeamService teamService;

    public TeamController(TeamService teamService) {
        this.teamService = teamService;
    }

    /** 워크스페이스 구성원 누구나 — 이름 → {@code id}. */
    @GetMapping("/workspaces/{workspaceId}/teams")
    TeamListResponse listTeams(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID workspaceId) {
        return new TeamListResponse(teamService.list(Actors.require(actor).userId(), workspaceId).stream()
                .map(TeamResponse::from)
                .toList());
    }

    /** OWNER·ADMIN. PERSONAL 422, 워크스페이스당 200개 초과 422. */
    @PostMapping("/workspaces/{workspaceId}/teams")
    @ResponseStatus(HttpStatus.CREATED)
    TeamResponse createTeam(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID workspaceId,
            @Valid @RequestBody CreateTeamRequest body) {
        return TeamResponse.from(teamService.create(Actors.require(actor).userId(), workspaceId, body.name(),
                body.description()));
    }

    /** 이름·설명 — OWNER·ADMIN, {@code version} 필수. {@code version} 만 보내면 400(객체 전체 오류 — {@code field = null}). */
    @PatchMapping("/teams/{teamId}")
    TeamResponse updateTeam(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID teamId,
            @Valid @RequestBody UpdateTeamRequest body) {
        if (!body.hasChanges()) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(),
                    List.of(new FieldViolation(null, FieldErrorCode.REQUIRED,
                            "At least one of name, description is required.")));
        }
        TeamChange change = new TeamChange(body.version(), body.name(), body.descriptionChanged(), body.description());
        return TeamResponse.from(teamService.update(Actors.require(actor).userId(), teamId, change));
    }
}
