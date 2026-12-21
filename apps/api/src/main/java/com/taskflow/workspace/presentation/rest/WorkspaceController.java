package com.taskflow.workspace.presentation.rest;

import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.workspace.application.WorkspaceService;
import com.taskflow.workspace.application.WorkspaceService.WorkspaceChange;
import com.taskflow.workspace.presentation.rest.WorkspaceRequests.CreateWorkspaceRequest;
import com.taskflow.workspace.presentation.rest.WorkspaceRequests.UpdateWorkspaceRequest;
import com.taskflow.workspace.presentation.rest.WorkspaceResponses.WorkspaceListResponse;
import com.taskflow.workspace.presentation.rest.WorkspaceResponses.WorkspaceResponse;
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

/** 워크스페이스 (계약 {@code listWorkspaces}·{@code createWorkspace}·{@code getWorkspace}·{@code updateWorkspace}). */
@RestController
@RequestMapping("/api/v1/workspaces")
public class WorkspaceController {

    private final WorkspaceService workspaceService;

    public WorkspaceController(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    /** 내 워크스페이스 — PERSONAL 먼저 → 이름 → {@code id}. */
    @GetMapping
    WorkspaceListResponse listWorkspaces(@AuthenticationPrincipal AuthenticatedUser actor) {
        return new WorkspaceListResponse(workspaceService.listMine(Actors.require(actor).userId()).stream()
                .map(WorkspaceResponse::from)
                .toList());
    }

    /** TEAM 워크스페이스 생성(생성자 OWNER). 사용자당 소속 100(PERSONAL 포함)을 넘으면 422 {@code LIMIT_EXCEEDED}. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    WorkspaceResponse createWorkspace(@AuthenticationPrincipal AuthenticatedUser actor,
            @Valid @RequestBody CreateWorkspaceRequest body) {
        return WorkspaceResponse.from(workspaceService.createTeamWorkspace(Actors.require(actor).userId(), body.name(),
                body.description()));
    }

    @GetMapping("/{workspaceId}")
    WorkspaceResponse getWorkspace(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID workspaceId) {
        return WorkspaceResponse.from(workspaceService.get(Actors.require(actor).userId(), workspaceId));
    }

    /** 이름·설명 — OWNER·ADMIN, {@code version} 필수. {@code version} 만 보내면 400(객체 전체 오류 — {@code field = null}). */
    @PatchMapping("/{workspaceId}")
    WorkspaceResponse updateWorkspace(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID workspaceId,
            @Valid @RequestBody UpdateWorkspaceRequest body) {
        if (!body.hasChanges()) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(),
                    List.of(new FieldViolation(null, FieldErrorCode.REQUIRED,
                            "At least one of name, description, attachmentMaxFileSizeBytes, attachmentQuotaBytes is required.")));
        }
        WorkspaceChange change = new WorkspaceChange(body.version(), body.name(), body.descriptionChanged(),
                body.description(), body.attachmentMaxFileSizeChanged(), body.attachmentMaxFileSizeBytes(),
                body.attachmentQuotaChanged(), body.attachmentQuotaBytes());
        return WorkspaceResponse.from(workspaceService.update(Actors.require(actor).userId(), workspaceId, change));
    }
}
