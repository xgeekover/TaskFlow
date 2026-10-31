package com.taskflow.workflow.presentation.rest;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.taskflow.workflow.application.WorkflowViews.TransitionConfigView;
import com.taskflow.workflow.application.WorkflowViews.WorkflowStatusView;
import com.taskflow.workflow.domain.StatusCategory;
import com.taskflow.workflow.domain.WorkflowTransition;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** workflow 응답 표현 — 계약 스키마의 필드는 항상 존재한다(값이 없으면 null — D-028). */
final class WorkflowResponses {

    private WorkflowResponses() {
    }

    /** 계약 {@code WorkflowStatus}. */
    @JsonPropertyOrder({"id", "projectId", "category", "nameKo", "nameEn", "color", "position", "isDefault", "taskCount",
            "archived", "archivedAt", "version", "createdAt", "updatedAt"})
    record WorkflowStatusResponse(UUID id, UUID projectId, StatusCategory category, String nameKo, String nameEn,
            String color, int position, @JsonProperty("isDefault") boolean isDefault, int taskCount, boolean archived,
            Instant archivedAt, long version, Instant createdAt, Instant updatedAt) {

        static WorkflowStatusResponse from(WorkflowStatusView view) {
            return new WorkflowStatusResponse(view.id(), view.projectId(), view.category(), view.nameKo(),
                    view.nameEn(), view.color(), view.position(), view.isDefault(), view.taskCount(),
                    view.archivedAt() != null, view.archivedAt(), view.version(), view.createdAt(), view.updatedAt());
        }
    }

    /** 계약 {@code WorkflowStatusList} — 페이지 없이 {@code items}(활성 상태는 프로젝트당 최대 30). */
    record WorkflowStatusListResponse(List<WorkflowStatusResponse> items) {
    }

    /** 계약 {@code WorkflowTransition}. */
    @JsonPropertyOrder({"fromStatusId", "toStatusId"})
    record WorkflowTransitionResponse(UUID fromStatusId, UUID toStatusId) {

        static WorkflowTransitionResponse from(WorkflowTransition transition) {
            return new WorkflowTransitionResponse(transition.fromStatusId(), transition.toStatusId());
        }
    }

    /** 계약 {@code WorkflowTransitionConfig} — {@code version} 은 프로젝트 설정의 version(D-041 C-01). */
    @JsonPropertyOrder({"projectId", "version", "enforceTransitions", "transitions"})
    record WorkflowTransitionConfigResponse(UUID projectId, long version, boolean enforceTransitions,
            List<WorkflowTransitionResponse> transitions) {

        static WorkflowTransitionConfigResponse from(TransitionConfigView view) {
            return new WorkflowTransitionConfigResponse(view.projectId(), view.version(), view.enforceTransitions(),
                    view.transitions().stream().map(WorkflowTransitionResponse::from).toList());
        }
    }
}
