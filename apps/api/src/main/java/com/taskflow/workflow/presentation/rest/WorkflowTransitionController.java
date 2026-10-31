package com.taskflow.workflow.presentation.rest;

import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.workflow.application.WorkflowTransitionService;
import com.taskflow.workflow.domain.WorkflowTransition;
import com.taskflow.workflow.presentation.rest.WorkflowRequests.ReplaceWorkflowTransitionsRequest;
import com.taskflow.workflow.presentation.rest.WorkflowRequests.WorkflowTransitionRequest;
import com.taskflow.workflow.presentation.rest.WorkflowResponses.WorkflowTransitionConfigResponse;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 전환 규칙 (계약 {@code getWorkflowTransitions}·{@code replaceWorkflowTransitions} — D-015·D-041 C-01, FR-148). 같은 상태 사이의
 * 전환({@code fromStatusId = toStatusId})은 요청만으로 판정되는 400 이라 여기서 거른다(원칙 ① — 리소스 접근보다 먼저, README §17.3 E-3
 * 괄호: 도메인 규칙의 승인된 예외가 아니다). 목록 안 중복은 요청 검증({@code uniqueItems})이 400 으로 거른다.
 */
@RestController
@RequestMapping("/api/v1/projects/{projectId}/workflow-transitions")
public class WorkflowTransitionController {

    private final WorkflowTransitionService transitions;

    public WorkflowTransitionController(WorkflowTransitionService transitions) {
        this.transitions = transitions;
    }

    /** 프로젝트를 읽을 수 있으면 — 강제 여부·허용 전환·프로젝트 설정 {@code version}. */
    @GetMapping
    WorkflowTransitionConfigResponse getWorkflowTransitions(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID projectId) {
        return WorkflowTransitionConfigResponse.from(transitions.get(Actors.require(actor).userId(), projectId));
    }

    /** 전체 교체(멱등) — MANAGER, {@code version}(프로젝트 설정) 필수. */
    @PutMapping
    WorkflowTransitionConfigResponse replaceWorkflowTransitions(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID projectId, @Valid @RequestBody ReplaceWorkflowTransitionsRequest body) {
        List<WorkflowTransition> requested = new ArrayList<>();
        List<FieldViolation> violations = new ArrayList<>();
        for (int index = 0; index < body.transitions().size(); index++) {
            WorkflowTransitionRequest item = body.transitions().get(index);
            if (item.fromStatusId().equals(item.toStatusId())) {
                violations.add(new FieldViolation("transitions[" + index + "].toStatusId", FieldErrorCode.INVALID_VALUE,
                        "A transition must connect two different statuses."));
            } else {
                requested.add(new WorkflowTransition(item.fromStatusId(), item.toStatusId()));
            }
        }
        if (!violations.isEmpty()) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(),
                    violations);
        }
        return WorkflowTransitionConfigResponse.from(transitions.replace(Actors.require(actor).userId(), projectId,
                body.version(), body.enforceTransitions(), requested));
    }
}
