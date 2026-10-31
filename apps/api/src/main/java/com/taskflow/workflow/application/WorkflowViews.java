package com.taskflow.workflow.application;

import com.taskflow.workflow.domain.StatusCategory;
import com.taskflow.workflow.domain.WorkflowTransition;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** workflow 의 공개 조회 결과 (application 공개 API — task 모듈도 쓴다). */
public final class WorkflowViews {

    private WorkflowViews() {
    }

    /** 계약 {@code WorkflowStatus} — {@code taskCount} 는 이 상태의 보관되지 않은 Task 수. */
    public record WorkflowStatusView(UUID id, UUID projectId, StatusCategory category, String nameKo, String nameEn,
            String color, int position, boolean isDefault, int taskCount, Instant archivedAt, long version,
            Instant createdAt, Instant updatedAt) {
    }

    /**
     * 계약 {@code StatusRef} — 다른 응답(Task 요약·활동 이력 등)에 넣는 상태 요약. Task 의 상태 카테고리 사본({@code tasks.status_category},
     * D-041 P-02)에도 {@code category} 를 쓴다.
     */
    public record StatusRef(UUID id, UUID projectId, StatusCategory category, String nameKo, String nameEn,
            String color) {
    }

    /**
     * 계약 {@code WorkflowTransitionConfig} — {@code version} 은 프로젝트 설정({@code project_settings})의 version(D-041 C-01),
     * {@code transitions} 는 활성 상태끼리의 허용 전환({@code fromStatusId} → {@code toStatusId} 순).
     */
    public record TransitionConfigView(UUID projectId, long version, boolean enforceTransitions,
            List<WorkflowTransition> transitions) {

        public TransitionConfigView {
            transitions = List.copyOf(transitions);
        }
    }
}
