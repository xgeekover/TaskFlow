package com.taskflow.workflow.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 워크플로 도메인 — 기본 상태 4종(D-015, FR-141)과 기본 상태 불변식. */
class WorkflowDomainTest {

    @Test
    void defaultSeedsAreTheFourD015StatusesInBoardOrder() {
        assertThat(DefaultStatuses.SEEDS).extracting(DefaultStatuses.Seed::category).containsExactly(
                StatusCategory.NOT_STARTED, StatusCategory.IN_PROGRESS, StatusCategory.DONE, StatusCategory.CANCELLED);
        assertThat(DefaultStatuses.SEEDS).extracting(DefaultStatuses.Seed::nameKo)
                .containsExactly("할 일", "진행 중", "완료", "취소");
        assertThat(DefaultStatuses.SEEDS).extracting(DefaultStatuses.Seed::nameEn)
                .containsExactly("To Do", "In Progress", "Done", "Cancelled");
        assertThat(DefaultStatuses.SEEDS).filteredOn(DefaultStatuses.Seed::isDefault)
                .singleElement().extracting(DefaultStatuses.Seed::category).isEqualTo(StatusCategory.NOT_STARTED);
    }

    @Test
    void onlyOpenCategoriesCanBeTheDefault() {
        assertThat(StatusCategory.NOT_STARTED.canBeDefault()).isTrue();
        assertThat(StatusCategory.IN_PROGRESS.canBeDefault()).isTrue();
        assertThat(StatusCategory.DONE.canBeDefault()).isFalse();
        assertThat(StatusCategory.CANCELLED.canBeDefault()).isFalse();

        Instant now = Instant.parse("2026-10-25T03:00:00Z");
        assertThatThrownBy(() -> new WorkflowStatus(UUID.randomUUID(), UUID.randomUUID(), StatusCategory.DONE, "완료",
                "Done", 0, null, true, null, 0, now, now)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowStatus(UUID.randomUUID(), UUID.randomUUID(), StatusCategory.NOT_STARTED,
                "할 일", "To Do", 0, null, true, now, 0, now, now)).as("보관된 기본 상태")
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowStatus(UUID.randomUUID(), UUID.randomUUID(), StatusCategory.NOT_STARTED,
                "할 일", "To Do", -1, null, false, null, 0, now, now)).isInstanceOf(IllegalArgumentException.class);
    }
}
