package com.taskflow.task.domain;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 다단계 Task 트리의 모양 규칙 (D-128·D-131 — FR-367). 순수 Java(D-029) — 사슬·하위 트리 재료는 application 이 단계별 문장으로 읽어 넘긴다
 * (깊이는 저장하지 않는다 — D-128, 재귀 CTE 없음 — D-130).
 *
 * <p><b>사슬</b>(chain)은 어떤 Task 의 뿌리 → … → 그 Task 자신 순서의 ID 목록이다. 새 부모의 사슬이 {@code [뿌리, …, 새 부모]} 면 새
 * 부모의 깊이는 {@code 크기 - 1}, 그 아래에 놓이는 Task 의 깊이는 {@code 크기} 다. 최상위로 옮기면 새 부모의 사슬은 빈 목록이다.
 *
 * <p>규칙과 오류(호출자가 이 순서로 판정 — D-131 트리 규칙): 순환·깊이 초과 422 {@code INVALID_PARENT_TASK} → (보관된 부모 409
 * {@code PARENT_ARCHIVED}) → 자식 200 · 자손 1,999 422 {@code LIMIT_EXCEEDED} → 새 조상–하위 트리 의존성 422 {@code INVALID_PARENT_TASK}.
 */
public final class TaskHierarchy {

    /** 가장 깊은 깊이 — 깊이는 0 부터({@link TaskPolicies#MAX_DEPTH} 단계 = 깊이 0..4). */
    public static final int DEEPEST = TaskPolicies.MAX_DEPTH - 1;

    private TaskHierarchy() {
    }

    /**
     * 순환인가 — 옮기는 Task 가 새 부모의 사슬에 있다(새 부모가 자기 자신이거나 자기 하위 트리 안). 사슬은 자기 하위 트리를 지나야만
     * 자기를 담는다.
     *
     * @param newParentChain 새 부모의 사슬(뿌리 → 새 부모, 최상위로 옮기면 빈 목록)
     */
    public static boolean isCycle(UUID movingTaskId, List<UUID> newParentChain) {
        Objects.requireNonNull(movingTaskId, "movingTaskId");
        return newParentChain.contains(movingTaskId);
    }

    /**
     * 깊이 규칙 — 새 부모의 깊이 + 1 + 하위 트리 높이 ≤ {@link #DEEPEST}(D-128). 새로 만드는 Task 는 높이 0.
     *
     * @param newParentChain 새 부모의 사슬(뿌리 → 새 부모)
     * @param subtreeHeight  옮기는 Task 아래 단계 수(자식이 없으면 0) — 보관된 자손도 센다(복원하면 돌아오는 행이라 5단계 안에 있어야
     *                       한다)
     */
    public static boolean fitsDepth(List<UUID> newParentChain, int subtreeHeight) {
        if (subtreeHeight < 0) {
            throw new IllegalArgumentException("subtreeHeight < 0: " + subtreeHeight);
        }
        return newParentChain.size() + subtreeHeight <= DEEPEST;
    }

    /** 자식 한도 — 그 부모의 자식(보관 포함 — D-049)이 아직 {@link TaskPolicies#MAX_SUBTASKS_PER_PARENT} 보다 적은가. */
    public static boolean canAddChild(int childCountIncludingArchived) {
        return childCountIncludingArchived < TaskPolicies.MAX_SUBTASKS_PER_PARENT;
    }

    /**
     * 하위 트리가 다른 뿌리의 트리로 들어가는가 — 자손 한도를 볼지 정한다(D-128). 옮기는 Task 의 지금 뿌리(최상위면 자기 자신)와 새
     * 부모의 뿌리가 다르면 참. 최상위로 옮기면(새 부모의 사슬이 비어 있음) 다른 뿌리에 자손을 더하지 않으므로 거짓. 같은 뿌리 안의 부모
     * 변경은 뿌리의 보관되지 않은 자손 수가 그대로라 거짓.
     *
     * @param currentParentChain 옮기는 Task 의 지금 부모의 사슬(뿌리 → 지금 부모, 최상위면 빈 목록)
     * @param newParentChain     새 부모의 사슬(뿌리 → 새 부모, 최상위로 옮기면 빈 목록)
     */
    public static boolean entersAnotherRoot(UUID movingTaskId, List<UUID> currentParentChain,
            List<UUID> newParentChain) {
        if (newParentChain.isEmpty()) {
            return false;
        }
        UUID currentRoot = currentParentChain.isEmpty() ? movingTaskId : currentParentChain.getFirst();
        return !currentRoot.equals(newParentChain.getFirst());
    }

    /**
     * 자손 한도 — 새 뿌리의 보관되지 않은 자손 + 들어오는 보관되지 않은 행 ≤ {@link TaskPolicies#MAX_ACTIVE_DESCENDANTS}(D-128). 생성은
     * 들어오는 행 1, 이동은 하위 트리의 보관되지 않은 행(옮기는 Task 포함).
     */
    public static boolean fitsDescendantLimit(int rootActiveDescendants, int incomingActiveRows) {
        if (rootActiveDescendants < 0 || incomingActiveRows < 0) {
            throw new IllegalArgumentException("음수 개수: " + rootActiveDescendants + ", " + incomingActiveRows);
        }
        return (long) rootActiveDescendants + incomingActiveRows <= TaskPolicies.MAX_ACTIVE_DESCENDANTS;
    }

    /**
     * 새로 조상이 되는 Task — 새 부모의 사슬 가운데 지금 부모의 사슬에 없던 것(사슬 순서). 이들과 옮기는 하위 트리 사이에 의존성 간선이
     * 있으면 부모 변경이 그 간선을 조상–자손 간선으로 만들므로 422 {@code INVALID_PARENT_TASK}(D-131). 하위 트리 안의 간선·그대로 남는
     * 조상과의 간선은 관계가 바뀌지 않아 막지 않는다.
     */
    public static Set<UUID> newAncestors(List<UUID> currentParentChain, List<UUID> newParentChain) {
        Set<UUID> fresh = new LinkedHashSet<>(newParentChain);
        currentParentChain.forEach(fresh::remove);
        return fresh;
    }

    /**
     * 간선 하나가 새 조상과 하위 트리를 잇는가(방향 무관).
     *
     * @param subtree 옮기는 하위 트리의 Task 전부(보관 포함, 옮기는 Task 자신 포함)
     */
    public static boolean linksNewAncestorToSubtree(UUID predecessorId, UUID successorId, Collection<UUID> newAncestors,
            Collection<UUID> subtree) {
        return newAncestors.contains(predecessorId) && subtree.contains(successorId)
                || newAncestors.contains(successorId) && subtree.contains(predecessorId);
    }
}
