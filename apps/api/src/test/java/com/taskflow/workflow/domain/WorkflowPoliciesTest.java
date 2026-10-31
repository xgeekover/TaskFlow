package com.taskflow.workflow.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 워크플로 상태 규칙 (D-015·D-015a·D-048 A-23) — 순수 Java 단위 테스트. */
class WorkflowPoliciesTest {

    private static final Instant NOW = Instant.parse("2026-10-31T03:00:00Z");

    @Test
    void thirtyActiveStatusesAtMost() {
        assertThatCode(() -> WorkflowPolicies.requireBelowActiveLimit(29)).doesNotThrowAnyException();
        assertCode(() -> WorkflowPolicies.requireBelowActiveLimit(30), ErrorCode.LIMIT_EXCEEDED);
        assertCode(() -> WorkflowPolicies.requireBelowActiveLimit(31), ErrorCode.LIMIT_EXCEEDED);
    }

    @Test
    void onlyOpenCategoriesCanBecomeTheDefault() {
        assertThatCode(() -> WorkflowPolicies.requireCanBeDefault(StatusCategory.NOT_STARTED)).doesNotThrowAnyException();
        assertThatCode(() -> WorkflowPolicies.requireCanBeDefault(StatusCategory.IN_PROGRESS)).doesNotThrowAnyException();
        assertCode(() -> WorkflowPolicies.requireCanBeDefault(StatusCategory.DONE), ErrorCode.INVALID_DEFAULT_STATUS);
        assertCode(() -> WorkflowPolicies.requireCanBeDefault(StatusCategory.CANCELLED), ErrorCode.INVALID_DEFAULT_STATUS);
    }

    /** 계약 검사 순서: 마지막 활성 상태(그 상태가 기본이어도) → 기본 상태. */
    @Test
    void theLastActiveStatusRuleComesBeforeTheDefaultRule() {
        WorkflowStatus defaultStatus = status(StatusCategory.NOT_STARTED, true);
        WorkflowStatus other = status(StatusCategory.IN_PROGRESS, false);
        assertCode(() -> WorkflowPolicies.requireArchivable(defaultStatus, 1), ErrorCode.LAST_ACTIVE_STATUS);
        assertCode(() -> WorkflowPolicies.requireArchivable(other, 1), ErrorCode.LAST_ACTIVE_STATUS);
        assertCode(() -> WorkflowPolicies.requireArchivable(defaultStatus, 2), ErrorCode.INVALID_DEFAULT_STATUS);
        assertThatCode(() -> WorkflowPolicies.requireArchivable(other, 2)).doesNotThrowAnyException();
    }

    @Test
    void positionsAreTargetIndexesAmongActiveStatusesAndOverflowGoesLast() {
        assertThat(WorkflowPolicies.insertionIndex(null, 4)).isEqualTo(4);
        assertThat(WorkflowPolicies.insertionIndex(0, 4)).isZero();
        assertThat(WorkflowPolicies.insertionIndex(9, 4)).isEqualTo(4);
        assertThat(WorkflowPolicies.moveIndex(9, 4)).isEqualTo(3);
        assertThat(WorkflowPolicies.moveIndex(1, 4)).isEqualTo(1);

        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        UUID d = UUID.randomUUID();
        assertThat(WorkflowPolicies.placed(List.of(a, b, c), d, 1)).containsExactly(a, d, b, c);
        assertThat(WorkflowPolicies.placed(List.of(a, b, c), d, 9)).containsExactly(a, b, c, d);
        assertThat(WorkflowPolicies.placed(List.of(a, b, c), c, 0)).containsExactly(c, a, b);
        assertThat(WorkflowPolicies.placed(List.of(a, b, c), a, 2)).containsExactly(b, c, a);
        assertThat(WorkflowPolicies.placed(List.of(a, b, c), b, 1)).containsExactly(a, b, c);
    }

    /** 카테고리는 바꾸는 메서드가 없고(D-015a), 기본 상태는 보관할 수 없으며, 같은 내용이면 같다고 본다(D-055). */
    @Test
    void statusWithersKeepTheInvariants() {
        WorkflowStatus status = status(StatusCategory.IN_PROGRESS, false);
        assertThat(status.withNames("가", "A").withColor("#000000").withPosition(3).withDefault(true))
                .satisfies(changed -> {
                    assertThat(changed.category()).isEqualTo(StatusCategory.IN_PROGRESS);
                    assertThat(changed.version()).isEqualTo(status.version());
                    assertThat(changed.sameContentAs(status)).isFalse();
                });
        assertThat(status.withNames(status.nameKo(), status.nameEn()).sameContentAs(status)).isTrue();
        assertThat(status.archive(NOW).archived()).isTrue();
        assertThatThrownBy(() -> status(StatusCategory.NOT_STARTED, true).archive(NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> status(StatusCategory.DONE, false).withDefault(true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aTransitionConnectsTwoDifferentStatuses() {
        UUID from = UUID.randomUUID();
        UUID to = UUID.randomUUID();
        WorkflowTransition transition = new WorkflowTransition(from, to);
        assertThat(transition.involves(from)).isTrue();
        assertThat(transition.involves(to)).isTrue();
        assertThat(transition.involves(UUID.randomUUID())).isFalse();
        assertThat(transition).isEqualTo(new WorkflowTransition(from, to)).isNotEqualTo(new WorkflowTransition(to, from));
        assertThatThrownBy(() -> new WorkflowTransition(from, from)).isInstanceOf(IllegalArgumentException.class);
    }

    private static WorkflowStatus status(StatusCategory category, boolean isDefault) {
        return new WorkflowStatus(UUID.randomUUID(), UUID.randomUUID(), category, "이름", "Name", 0, null, isDefault, null,
                2, NOW, NOW);
    }

    private static void assertCode(Runnable call, ErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }
}
