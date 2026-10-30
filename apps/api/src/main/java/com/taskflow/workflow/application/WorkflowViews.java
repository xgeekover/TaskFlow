package com.taskflow.workflow.application;

import com.taskflow.workflow.domain.StatusCategory;
import java.time.Instant;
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
}
