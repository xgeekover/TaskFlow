package com.taskflow.wiki.application;

import com.taskflow.wiki.application.port.WikiPageRepository.BundleMember;
import com.taskflow.wiki.domain.WikiTreeRules;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 잠근 뒤 읽은 휴지통 묶음 하나 (ADR-013 §3.3, FR-354) — 같은 {@code trash_root_id} 의 페이지들. 묶음은 뿌리에서 이어진 하위 트리다(휴지통 보내기가
 * 뿌리와 그 살아 있는 자손을 한 번에 표시했고, 휴지통 안의 페이지는 옮기거나 만들 수 없다). 뿌리의 부모는 묶음 밖이다(원래 부모 — 살아 있거나, 다른
 * 묶음이거나, 영구 삭제로 떼어져 null).
 */
final class WikiTrashBundle {

    private final UUID rootId;
    private final UUID originalParentId;
    private final List<List<UUID>> levels;
    private final int pageCount;

    private WikiTrashBundle(UUID rootId, UUID originalParentId, List<List<UUID>> levels, int pageCount) {
        this.rootId = rootId;
        this.originalParentId = originalParentId;
        this.levels = levels;
        this.pageCount = pageCount;
    }

    /**
     * @return 뿌리가 없으면(그사이 복원·영구 삭제됐다) {@link #isEmpty()} 인 묶음
     * @throws IllegalStateException 묶음이 뿌리에서 이어진 트리가 아닐 때(잠금 아래에서는 일어나지 않아야 한다 — 롤백)
     */
    static WikiTrashBundle of(UUID rootId, List<BundleMember> members) {
        Map<UUID, List<UUID>> children = new HashMap<>();
        UUID originalParentId = null;
        boolean hasRoot = false;
        for (BundleMember member : members) {
            if (member.id().equals(rootId)) {
                hasRoot = true;
                originalParentId = member.parentId();
            } else {
                children.computeIfAbsent(member.parentId(), key -> new ArrayList<>()).add(member.id());
            }
        }
        if (!hasRoot) {
            if (!members.isEmpty()) {
                throw new IllegalStateException("휴지통 묶음에 뿌리가 없다: " + rootId);
            }
            return new WikiTrashBundle(rootId, null, List.of(), 0);
        }
        List<List<UUID>> levels = new ArrayList<>();
        List<UUID> level = List.of(rootId);
        int seen = 0;
        while (!level.isEmpty()) {
            levels.add(level);
            seen += level.size();
            if (seen > members.size()) {
                throw new IllegalStateException("휴지통 묶음에 순환이 있다: " + rootId);
            }
            List<UUID> next = new ArrayList<>();
            for (UUID id : level) {
                next.addAll(children.getOrDefault(id, List.of()));
            }
            level = next;
        }
        if (seen != members.size()) {
            throw new IllegalStateException("휴지통 묶음이 뿌리에서 이어진 트리가 아니다: " + rootId);
        }
        return new WikiTrashBundle(rootId, originalParentId, Collections.unmodifiableList(levels), seen);
    }

    boolean isEmpty() {
        return pageCount == 0;
    }

    UUID rootId() {
        return rootId;
    }

    /** 뿌리의 부모(묶음 밖) — 복원이 먼저 노리는 자리. 루트였거나 떼어졌으면 null. */
    UUID originalParentId() {
        return originalParentId;
    }

    int pageCount() {
        return pageCount;
    }

    /** 묶음의 높이(뿌리만이면 1) — 복원 깊이 판정({@link WikiTreeRules#fitsUnder})에 쓴다. */
    int height() {
        return levels.size();
    }

    /** 묶음의 페이지 전부(뿌리 먼저, 위에서부터). */
    List<UUID> pageIds() {
        List<UUID> ids = new ArrayList<>(pageCount);
        levels.forEach(ids::addAll);
        return ids;
    }

    /** 뿌리 아래 층들 — 가장 깊은 층 먼저(영구 삭제는 잎부터 — RESTRICT 자기 FK, INV-48). 한 층 안의 페이지는 서로를 가리키지 않는다. */
    List<List<UUID>> levelsBelowRootDeepestFirst() {
        List<List<UUID>> below = new ArrayList<>(levels.subList(Math.min(1, levels.size()), levels.size()));
        Collections.reverse(below);
        return below;
    }
}
