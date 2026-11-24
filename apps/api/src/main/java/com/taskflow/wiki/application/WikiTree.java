package com.taskflow.wiki.application;

import com.taskflow.wiki.application.port.WikiPageRepository.TreeNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 구조 변경 잠금 아래에서 읽은 워크스페이스의 살아 있는 페이지 트리 (ADR-013 §3.3) — 판정({@code WikiTreeRules})과 다시 매기기에 쓴다.
 */
final class WikiTree {

    private static final Comparator<TreeNode> SIBLING_ORDER = Comparator.comparingInt(TreeNode::position)
            .thenComparing(TreeNode::id);

    private final Map<UUID, TreeNode> nodes;
    private final Map<UUID, UUID> parentById;
    private final Map<UUID, List<UUID>> childrenByParent;

    private WikiTree(Map<UUID, TreeNode> nodes, Map<UUID, UUID> parentById, Map<UUID, List<UUID>> childrenByParent) {
        this.nodes = nodes;
        this.parentById = parentById;
        this.childrenByParent = childrenByParent;
    }

    static WikiTree of(List<TreeNode> rows) {
        Map<UUID, TreeNode> nodes = new LinkedHashMap<>();
        Map<UUID, UUID> parentById = new HashMap<>();
        Map<UUID, List<TreeNode>> grouped = new HashMap<>();
        for (TreeNode row : rows) {
            nodes.put(row.id(), row);
            parentById.put(row.id(), row.parentId());
            grouped.computeIfAbsent(row.parentId(), key -> new ArrayList<>()).add(row);
        }
        Map<UUID, List<UUID>> children = new HashMap<>();
        grouped.forEach((parent, siblings) -> children.put(parent,
                siblings.stream().sorted(SIBLING_ORDER).map(TreeNode::id).toList()));
        return new WikiTree(nodes, Collections.unmodifiableMap(parentById), children);
    }

    /** "페이지 ID → 부모 ID(루트면 null)" — {@code WikiTreeRules} 의 입력. */
    Map<UUID, UUID> parentById() {
        return parentById;
    }

    boolean contains(UUID pageId) {
        return nodes.containsKey(pageId);
    }

    UUID parentOf(UUID pageId) {
        return parentById.get(pageId);
    }

    long versionOf(UUID pageId) {
        return Objects.requireNonNull(nodes.get(pageId), "살아 있는 페이지가 아니다").version();
    }

    /** {@code pageId} 가 {@code parentId}(null = 루트) 의 살아 있는 자식인가. */
    boolean isChildOf(UUID pageId, UUID parentId) {
        return contains(pageId) && Objects.equals(parentOf(pageId), parentId);
    }

    /** {@code parentId}(null = 루트) 의 살아 있는 자식 — 지금 순서({@code position} → {@code id}). */
    List<UUID> childrenOf(UUID parentId) {
        return childrenByParent.getOrDefault(parentId, List.of());
    }

    /** {@code pageId} 와 그 살아 있는 자손 전부 — 휴지통 묶음(FR-354). 위에서부터 층 순서(뿌리가 맨 앞). */
    List<UUID> subtreeOf(UUID pageId) {
        if (!contains(pageId)) {
            throw new IllegalArgumentException("살아 있는 페이지가 아니다: " + pageId);
        }
        List<UUID> subtree = new ArrayList<>();
        subtree.add(pageId);
        for (int next = 0; next < subtree.size(); next++) {
            subtree.addAll(childrenOf(subtree.get(next)));
            if (subtree.size() > nodes.size()) {
                throw new IllegalStateException("위키 트리에 순환이 있다: " + pageId);
            }
        }
        return subtree;
    }

    /** 새 순서에서 자리가 지금과 다른 기존 페이지만 "ID → 새 position". 트리에 없는 ID(새 페이지)는 넣지 않는다. */
    Map<UUID, Integer> changedPositions(List<UUID> order) {
        Map<UUID, Integer> changed = new LinkedHashMap<>();
        for (int position = 0; position < order.size(); position++) {
            TreeNode node = nodes.get(order.get(position));
            if (node != null && node.position() != position) {
                changed.put(node.id(), position);
            }
        }
        return changed;
    }
}
