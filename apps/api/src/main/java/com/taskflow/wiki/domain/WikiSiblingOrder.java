package com.taskflow.wiki.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 형제 순서 — 순수 함수(D-123, ADR-013 §3.3). 형제는 빽빽한 {@code position} 0..n−1 이고, 생성·이동은 새 순서를 만든 뒤 목록의 자리를 그대로
 * {@code position} 으로 쓴다(다시 매기기). 입력 {@code siblings} 는 지금 순서({@code position} → {@code id})의 살아 있는 형제이고, 놓을 페이지는
 * 들어 있지 않아야 한다(이동이면 호출자가 먼저 뺀다).
 */
public final class WikiSiblingOrder {

    private WikiSiblingOrder() {
    }

    /** 맨 뒤에 놓은 새 순서 — {@code createWikiPage} 의 {@code afterPageId} 생략·null. */
    public static List<UUID> append(List<UUID> siblings, UUID pageId) {
        List<UUID> order = copyWithout(siblings, pageId);
        order.add(pageId);
        return List.copyOf(order);
    }

    /**
     * {@code afterId} 바로 뒤에 놓은 새 순서, {@code afterId} 가 null 이면 맨 앞 — {@code moveWikiPage} 의 {@code afterPageId}(null = 맨 앞).
     *
     * @throws IllegalArgumentException {@code afterId} 가 형제 목록에 없을 때(호출자가 409 로 이미 끝냈어야 한다)
     */
    public static List<UUID> insertAfter(List<UUID> siblings, UUID pageId, UUID afterId) {
        List<UUID> order = copyWithout(siblings, pageId);
        if (afterId == null) {
            order.addFirst(pageId);
            return List.copyOf(order);
        }
        int index = order.indexOf(afterId);
        if (index < 0) {
            throw new IllegalArgumentException("afterId 가 형제 목록에 없다: " + afterId);
        }
        order.add(index + 1, pageId);
        return List.copyOf(order);
    }

    private static List<UUID> copyWithout(List<UUID> siblings, UUID pageId) {
        Objects.requireNonNull(siblings, "siblings");
        Objects.requireNonNull(pageId, "pageId");
        if (siblings.contains(pageId)) {
            throw new IllegalArgumentException("놓을 페이지가 이미 형제 목록에 있다: " + pageId);
        }
        return new ArrayList<>(siblings);
    }
}
