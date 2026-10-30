package com.taskflow.workflow.presentation.rest;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.workflow.application.WorkflowQueryService;
import com.taskflow.workflow.application.WorkflowViews.WorkflowStatusView;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 워크플로 상태 목록 (계약 {@code listWorkflowStatuses} — Phase 3 은 읽기 전용, 상태 추가·수정·보관·전환 규칙은 Phase 4). 경로는
 * 프로젝트 아래지만 workflow 모듈이 처리한다(overview §3.3).
 */
@RestController
@RequestMapping("/api/v1/projects/{projectId}/workflow-statuses")
public class WorkflowStatusController {

    private final WorkflowQueryService queryService;

    public WorkflowStatusController(WorkflowQueryService queryService) {
        this.queryService = queryService;
    }

    /** 프로젝트를 읽을 수 있으면 — 기본은 활성만, {@code includeArchived=true} 면 보관된 상태도. 활성 먼저 → position → id. */
    @GetMapping
    WorkflowStatusListResponse listWorkflowStatuses(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID projectId, @RequestParam(defaultValue = "false") boolean includeArchived) {
        return new WorkflowStatusListResponse(queryService.list(Actors.require(actor).userId(), projectId,
                includeArchived).stream().map(WorkflowStatusResponse::from).toList());
    }

    /** 계약 {@code WorkflowStatus} — 필드는 항상 존재(D-028). */
    @JsonPropertyOrder({"id", "projectId", "category", "nameKo", "nameEn", "color", "position", "isDefault", "taskCount",
            "archived", "archivedAt", "version", "createdAt", "updatedAt"})
    record WorkflowStatusResponse(UUID id, UUID projectId, StatusCategory category, String nameKo, String nameEn,
            String color, int position, @JsonProperty("isDefault") boolean isDefault, int taskCount, boolean archived,
            Instant archivedAt,
            long version, Instant createdAt, Instant updatedAt) {

        static WorkflowStatusResponse from(WorkflowStatusView view) {
            return new WorkflowStatusResponse(view.id(), view.projectId(), view.category(), view.nameKo(),
                    view.nameEn(), view.color(), view.position(), view.isDefault(), view.taskCount(),
                    view.archivedAt() != null, view.archivedAt(), view.version(), view.createdAt(), view.updatedAt());
        }
    }

    /** 계약 {@code WorkflowStatusList} — 페이지 없이 {@code items}(활성 상태는 프로젝트당 최대 30). */
    record WorkflowStatusListResponse(List<WorkflowStatusResponse> items) {
    }
}
