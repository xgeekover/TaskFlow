package com.taskflow.workflow.presentation.rest;

import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.workflow.application.WorkflowQueryService;
import com.taskflow.workflow.application.WorkflowStatusService;
import com.taskflow.workflow.application.WorkflowStatusService.NewStatus;
import com.taskflow.workflow.application.WorkflowStatusService.StatusChange;
import com.taskflow.workflow.presentation.rest.WorkflowRequests.ArchiveWorkflowStatusRequest;
import com.taskflow.workflow.presentation.rest.WorkflowRequests.CreateWorkflowStatusRequest;
import com.taskflow.workflow.presentation.rest.WorkflowRequests.UpdateWorkflowStatusRequest;
import com.taskflow.workflow.presentation.rest.WorkflowResponses.WorkflowStatusListResponse;
import com.taskflow.workflow.presentation.rest.WorkflowResponses.WorkflowStatusResponse;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 워크플로 상태 (계약 {@code listWorkflowStatuses}·{@code createWorkflowStatus}·{@code updateWorkflowStatus}·
 * {@code archiveWorkflowStatus}). 목록·생성은 프로젝트 아래, 수정·보관은 경로에 프로젝트가 없다({@code /workflow-statuses/{statusId}} —
 * 권한은 상태의 프로젝트로 판정한다). 경로는 프로젝트 아래지만 workflow 모듈이 처리한다(overview §3.3).
 *
 * <p>핸들러 인자는 경로 → 쿼리 → 본문 순서로 둔다 — Spring 이 선언 순서대로 해석하므로 그것이 오류 판정 순서가 된다(README §2.2). 요청만으로
 * 판정되는 조합 오류(생성의 {@code isDefault} + DONE/CANCELLED, 보관의 자기 자신 대체)는 여기서 400 으로 거른다 — 리소스 접근(404)보다
 * 먼저(원칙 ① — D-048 A-16·D-049).
 */
@RestController
@RequestMapping("/api/v1")
public class WorkflowStatusController {

    private final WorkflowQueryService queryService;
    private final WorkflowStatusService statusService;

    public WorkflowStatusController(WorkflowQueryService queryService, WorkflowStatusService statusService) {
        this.queryService = queryService;
        this.statusService = statusService;
    }

    /** 프로젝트를 읽을 수 있으면 — 기본은 활성만, {@code includeArchived=true} 면 보관된 상태도. 활성 먼저 → position → id. */
    @GetMapping("/projects/{projectId}/workflow-statuses")
    WorkflowStatusListResponse listWorkflowStatuses(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID projectId, @RequestParam(defaultValue = "false") boolean includeArchived) {
        return new WorkflowStatusListResponse(queryService.list(Actors.require(actor).userId(), projectId,
                includeArchived).stream().map(WorkflowStatusResponse::from).toList());
    }

    /**
     * 추가 — MANAGER. 기본 상태는 NOT_STARTED/IN_PROGRESS 만이라 {@code isDefault=true} + DONE/CANCELLED 는 요청만으로 판정되는 400
     * ({@code fieldErrors[].field = isDefault}, {@code INVALID_VALUE}).
     */
    @PostMapping("/projects/{projectId}/workflow-statuses")
    @ResponseStatus(HttpStatus.CREATED)
    WorkflowStatusResponse createWorkflowStatus(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID projectId, @Valid @RequestBody CreateWorkflowStatusRequest body) {
        if (body.defaultRequested() && !body.category().canBeDefault()) {
            throw validation("isDefault", "Only NOT_STARTED or IN_PROGRESS statuses can be the default status.");
        }
        NewStatus draft = new NewStatus(body.category(), body.nameKo(), body.nameEn(), body.color(), body.position(),
                body.defaultRequested());
        return WorkflowStatusResponse.from(statusService.create(Actors.require(actor).userId(), projectId, draft));
    }

    /** 수정 — MANAGER, {@code version} 필수. {@code version} 만 보내면 400(객체 전체 오류). */
    @PatchMapping("/workflow-statuses/{statusId}")
    WorkflowStatusResponse updateWorkflowStatus(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID statusId, @Valid @RequestBody UpdateWorkflowStatusRequest body) {
        if (!body.hasChanges()) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(),
                    List.of(new FieldViolation(null, FieldErrorCode.REQUIRED,
                            "At least one of nameKo, nameEn, color, position, isDefault is required.")));
        }
        StatusChange change = new StatusChange(body.version(), body.nameKo(), body.nameEn(), body.colorSent(),
                body.color(), body.position(), body.defaultRequested());
        return WorkflowStatusResponse.from(statusService.update(Actors.require(actor).userId(), statusId, change));
    }

    /** 보관(대체 상태 지정) — MANAGER, {@code version} 필수, 이미 보관이면 200(멱등). 자기 자신을 대체 상태로 지정하면 400. */
    @PostMapping("/workflow-statuses/{statusId}/archive")
    WorkflowStatusResponse archiveWorkflowStatus(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID statusId, @Valid @RequestBody ArchiveWorkflowStatusRequest body) {
        if (statusId.equals(body.replacementStatusId())) {
            throw validation("replacementStatusId", "The replacement must be another status.");
        }
        return WorkflowStatusResponse.from(statusService.archive(Actors.require(actor).userId(), statusId,
                body.version(), body.replacementStatusId()));
    }

    private static DomainException validation(String field, String message) {
        return new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(),
                List.of(new FieldViolation(field, FieldErrorCode.INVALID_VALUE, message)));
    }
}
