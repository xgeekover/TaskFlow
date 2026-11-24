package com.taskflow.wiki.domain;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 위키 트리 판정 — 순수 함수(D-123, ADR-013 §3.3, FR-353·FR-355). 입력 {@code parentById} 는 한 워크스페이스의 <b>살아 있는</b> 페이지 전부의
 * "페이지 ID → 부모 ID(루트면 null)" 이고, 호출자가 구조 변경 잠금(workspaces 행 → 페이지 행) 아래에서 읽어 넘긴다. 키에 없는 ID 는 살아 있는
 * 페이지가 아니다(호출자가 이미 404 로 끝냈어야 한다 — 여기서는 {@link IllegalArgumentException}). 깊이는 루트 = 1 이다.
 *
 * <p>판정 순서(계약 {@code moveWikiPage}): 자기 아래·자손 아래 → 422 {@code WIKI_MOVE_INVALID}, 그다음 결과 깊이 &gt; {@value #MAX_DEPTH} →
 * 422 {@code LIMIT_EXCEEDED}. 저장된 트리에 순환이 있으면(DB 는 순환을 막지 못한다 — 잠금과 이 판정이 막는다) {@link IllegalStateException}.
 * 모든 탐색은 반복이라 깊은 사슬에서도 호출 스택을 쓰지 않는다.
 */
public final class WikiTreeRules {

    /** 페이지의 최대 깊이 — 루트 = 1(FR-355). */
    public static final int MAX_DEPTH = 10;
    /** 워크스페이스당 살아 있는 + 휴지통 페이지 상한(FR-355). 넘기는 생성은 422 {@code LIMIT_EXCEEDED}. */
    public static final int MAX_PAGES_PER_WORKSPACE = 2_000;

    private WikiTreeRules() {
    }

    /** 살아 있는 페이지의 깊이(루트 = 1). */
    public static int depthOf(Map<UUID, UUID> parentById, UUID pageId) {
        requireLive(parentById, pageId, "pageId");
        int depth = 0;
        UUID current = pageId;
        while (current != null) {
            depth++;
            if (depth > parentById.size()) {
                throw new IllegalStateException("위키 트리에 순환이 있다: " + pageId);
            }
            current = parentFor(parentById, current);
        }
        return depth;
    }

    /** {@code candidateId} 가 {@code pageId} 자신이거나 그 자손인가 — 그 아래로 옮기면 순환이다. */
    public static boolean isSelfOrDescendant(Map<UUID, UUID> parentById, UUID pageId, UUID candidateId) {
        requireLive(parentById, pageId, "pageId");
        requireLive(parentById, candidateId, "candidateId");
        int steps = 0;
        for (UUID current = candidateId; current != null; current = parentFor(parentById, current)) {
            if (current.equals(pageId)) {
                return true;
            }
            if (++steps > parentById.size()) {
                throw new IllegalStateException("위키 트리에 순환이 있다: " + candidateId);
            }
        }
        return false;
    }

    /** {@code pageId} 를 뿌리로 하는 하위 트리의 높이 — 잎이면 1. 옮기거나 복원할 때 하위 트리 전체가 함께 내려간다. */
    public static int subtreeHeight(Map<UUID, UUID> parentById, UUID pageId) {
        requireLive(parentById, pageId, "pageId");
        Map<UUID, List<UUID>> children = new HashMap<>();
        parentById.forEach((child, parent) -> {
            if (parent != null) {
                children.computeIfAbsent(parent, key -> new ArrayList<>()).add(child);
            }
        });
        Set<UUID> seen = new HashSet<>();
        seen.add(pageId);
        List<UUID> level = List.of(pageId);
        int height = 0;
        while (!level.isEmpty()) {
            height++;
            List<UUID> next = new ArrayList<>();
            for (UUID id : level) {
                for (UUID child : children.getOrDefault(id, List.of())) {
                    if (!seen.add(child)) {
                        throw new IllegalStateException("위키 트리에 순환이 있다: " + child);
                    }
                    next.add(child);
                }
            }
            level = next;
        }
        return height;
    }

    /**
     * 높이 {@code height} 인 하위 트리를 {@code parentId} 아래(null 이면 루트)에 두어도 깊이 {@value #MAX_DEPTH} 안인가 — 생성(높이 1)·이동·복원의
     * 깊이 판정이 같이 쓴다.
     */
    public static boolean fitsUnder(Map<UUID, UUID> parentById, UUID parentId, int height) {
        if (height < 1) {
            throw new IllegalArgumentException("height ≥ 1: " + height);
        }
        int parentDepth = parentId == null ? 0 : depthOf(parentById, parentId);
        return parentDepth + height <= MAX_DEPTH;
    }

    /**
     * 새 페이지를 {@code parentId} 아래(null 이면 루트)에 만들 수 있는가(깊이).
     *
     * @throws DomainException 422 {@code LIMIT_EXCEEDED} — 결과 깊이가 {@value #MAX_DEPTH} 를 넘는다
     */
    public static void requireCreatableUnder(Map<UUID, UUID> parentById, UUID parentId) {
        if (!fitsUnder(parentById, parentId, 1)) {
            throw depthExceeded();
        }
    }

    /**
     * {@code pageId} 를 {@code newParentId} 아래(null 이면 루트)로 옮길 수 있는가.
     *
     * @throws DomainException 422 {@code WIKI_MOVE_INVALID} — 자기 아래·자손 아래(먼저 본다), 422 {@code LIMIT_EXCEEDED} — 하위 트리를 포함한
     *                         결과 깊이가 {@value #MAX_DEPTH} 를 넘는다
     */
    public static void requireMovable(Map<UUID, UUID> parentById, UUID pageId, UUID newParentId) {
        requireLive(parentById, pageId, "pageId");
        if (newParentId != null && isSelfOrDescendant(parentById, pageId, newParentId)) {
            throw new DomainException(ErrorCode.WIKI_MOVE_INVALID, ErrorCode.WIKI_MOVE_INVALID.defaultDetail());
        }
        if (!fitsUnder(parentById, newParentId, subtreeHeight(parentById, pageId))) {
            throw depthExceeded();
        }
    }

    /**
     * 페이지 하나를 더 만들 수 있는가.
     *
     * @param pageCount 그 워크스페이스의 지금 살아 있는 + 휴지통 페이지 수(잠근 뒤 센 값)
     * @throws DomainException 422 {@code LIMIT_EXCEEDED} — 이미 {@value #MAX_PAGES_PER_WORKSPACE}개일 때
     */
    public static void requireBelowPageLimit(int pageCount) {
        if (pageCount >= MAX_PAGES_PER_WORKSPACE) {
            throw new DomainException(ErrorCode.LIMIT_EXCEEDED, "The wiki already has the maximum number of pages.");
        }
    }

    private static DomainException depthExceeded() {
        return new DomainException(ErrorCode.LIMIT_EXCEEDED, "A wiki page cannot be deeper than " + MAX_DEPTH + " levels.");
    }

    private static UUID parentFor(Map<UUID, UUID> parentById, UUID pageId) {
        UUID parent = parentById.get(pageId);
        if (parent != null && !parentById.containsKey(parent)) {
            throw new IllegalStateException("살아 있는 페이지의 부모가 목록에 없다: " + pageId + " → " + parent);
        }
        return parent;
    }

    private static void requireLive(Map<UUID, UUID> parentById, UUID pageId, String name) {
        Objects.requireNonNull(parentById, "parentById");
        Objects.requireNonNull(pageId, name);
        if (!parentById.containsKey(pageId)) {
            throw new IllegalArgumentException("살아 있는 페이지가 아니다(" + name + "): " + pageId);
        }
    }
}
