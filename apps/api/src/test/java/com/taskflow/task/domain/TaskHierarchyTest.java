package com.taskflow.task.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 다단계 Task 트리의 모양 규칙 (D-128·D-131 — {@link TaskHierarchy}) — 순환·깊이 5·자식 200·자손 1,999(같은 뿌리 안 제외)·새 조상 간선. */
class TaskHierarchyTest {

    private static final UUID ROOT = UUID.randomUUID();
    private static final UUID A = UUID.randomUUID();
    private static final UUID B = UUID.randomUUID();
    private static final UUID C = UUID.randomUUID();
    private static final UUID D = UUID.randomUUID();
    private static final UUID OTHER_ROOT = UUID.randomUUID();

    @Test
    void limitsAreFiveLevelsAndAThousandNineHundredNinetyNineActiveDescendants() {
        assertThat(TaskPolicies.MAX_DEPTH).isEqualTo(5);
        assertThat(TaskHierarchy.DEEPEST).isEqualTo(4);
        assertThat(TaskPolicies.MAX_ACTIVE_DESCENDANTS).as("뿌리를 포함한 하위 트리 = MAX_VIEW_TASKS")
                .isEqualTo(TaskPolicies.MAX_VIEW_TASKS - 1);
        assertThat(TaskPolicies.MAX_SUBTASKS_PER_PARENT).as("자식 200 그대로").isEqualTo(200);
    }

    @Test
    void aCycleIsANewParentInsideTheMovingTasksOwnSubtree() {
        // ROOT → A → B: A 를 B 아래로 = B 의 사슬 [ROOT, A, B] 에 A 가 있다
        assertThat(TaskHierarchy.isCycle(A, List.of(ROOT, A, B))).isTrue();
        assertThat(TaskHierarchy.isCycle(A, List.of(ROOT, A))).as("자기 자신 아래").isTrue();
        assertThat(TaskHierarchy.isCycle(B, List.of(ROOT, A))).as("자기 부모 아래 — 순환 아님").isFalse();
        assertThat(TaskHierarchy.isCycle(A, List.of())).as("최상위로").isFalse();
        assertThat(TaskHierarchy.isCycle(A, List.of(OTHER_ROOT, C))).isFalse();
    }

    @Test
    void depthRuleIsNewParentDepthPlusOnePlusSubtreeHeightAtMostFour() {
        List<UUID> depth3Parent = List.of(ROOT, A, B, C); // 새 부모 깊이 3
        assertThat(TaskHierarchy.fitsDepth(depth3Parent, 0)).as("잎을 깊이 4 로 — 5단계").isTrue();
        assertThat(TaskHierarchy.fitsDepth(depth3Parent, 1)).as("높이 1 → 깊이 5 = 6단계").isFalse();
        List<UUID> depth4Parent = List.of(ROOT, A, B, C, D);
        assertThat(TaskHierarchy.fitsDepth(depth4Parent, 0)).as("깊이 4 아래 생성 = 6단계").isFalse();
        assertThat(TaskHierarchy.fitsDepth(List.of(ROOT), 3)).as("최상위 아래 높이 3 — 0 + 1 + 3 = 4").isTrue();
        assertThat(TaskHierarchy.fitsDepth(List.of(ROOT), 4)).isFalse();
        assertThat(TaskHierarchy.fitsDepth(List.of(), 4)).as("최상위로 — 높이 4 까지").isTrue();
        assertThatThrownBy(() -> TaskHierarchy.fitsDepth(List.of(), -1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aParentTakesTwoHundredChildrenCountingArchivedOnes() {
        assertThat(TaskHierarchy.canAddChild(0)).isTrue();
        assertThat(TaskHierarchy.canAddChild(199)).isTrue();
        assertThat(TaskHierarchy.canAddChild(200)).isFalse();
    }

    @Test
    void theDescendantLimitAppliesOnlyWhenTheSubtreeEntersAnotherRootsTree() {
        // 같은 뿌리 안(ROOT → A 의 하위 B 를 ROOT → C 아래로) — 보지 않는다
        assertThat(TaskHierarchy.entersAnotherRoot(B, List.of(ROOT, A), List.of(ROOT, C))).isFalse();
        // 다른 뿌리로
        assertThat(TaskHierarchy.entersAnotherRoot(B, List.of(ROOT, A), List.of(OTHER_ROOT))).isTrue();
        // 최상위 Task(자기 자신이 뿌리)를 어떤 Task 아래로 — 그 뿌리의 트리로 들어간다
        assertThat(TaskHierarchy.entersAnotherRoot(A, List.of(), List.of(OTHER_ROOT, C))).isTrue();
        // 최상위로 — 다른 뿌리에 자손을 더하지 않는다
        assertThat(TaskHierarchy.entersAnotherRoot(B, List.of(ROOT, A), List.of())).isFalse();
    }

    @Test
    void descendantLimitCountsTheRootsActiveDescendantsPlusTheIncomingActiveRows() {
        assertThat(TaskHierarchy.fitsDescendantLimit(1_998, 1)).as("1,999번째 자손").isTrue();
        assertThat(TaskHierarchy.fitsDescendantLimit(1_999, 1)).as("2,000번째 자손").isFalse();
        assertThat(TaskHierarchy.fitsDescendantLimit(1_990, 9)).isTrue();
        assertThat(TaskHierarchy.fitsDescendantLimit(1_990, 10)).as("하위 트리 10행이 들어오면 2,000").isFalse();
        assertThat(TaskHierarchy.fitsDescendantLimit(0, Integer.MAX_VALUE)).as("넘침 없이").isFalse();
        assertThatThrownBy(() -> TaskHierarchy.fitsDescendantLimit(-1, 1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void newAncestorsAreTheNewChainMinusTheCurrentChain() {
        assertThat(TaskHierarchy.newAncestors(List.of(ROOT, A), List.of(ROOT, A, C))).containsExactly(C);
        assertThat(TaskHierarchy.newAncestors(List.of(ROOT, A), List.of(ROOT))).as("내어쓰기 — 새 조상 없음").isEmpty();
        assertThat(TaskHierarchy.newAncestors(List.of(), List.of(OTHER_ROOT, C))).containsExactly(OTHER_ROOT, C);
        assertThat(TaskHierarchy.newAncestors(List.of(ROOT, A), List.of())).isEmpty();
    }

    @Test
    void anEdgeBetweenANewAncestorAndTheSubtreeIsRejectedInEitherDirection() {
        Set<UUID> ancestors = Set.of(C);
        Set<UUID> subtree = Set.of(B, D);
        assertThat(TaskHierarchy.linksNewAncestorToSubtree(C, D, ancestors, subtree)).isTrue();
        assertThat(TaskHierarchy.linksNewAncestorToSubtree(D, C, ancestors, subtree)).isTrue();
        assertThat(TaskHierarchy.linksNewAncestorToSubtree(B, D, ancestors, subtree)).as("하위 트리 안").isFalse();
        assertThat(TaskHierarchy.linksNewAncestorToSubtree(ROOT, B, ancestors, subtree)).as("그대로 남는 조상").isFalse();
    }
}
