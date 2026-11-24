package com.taskflow.wiki.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 형제 순서 — 순수 함수 (ADR-013 §3.3). */
class WikiSiblingOrderTest {

    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();
    private final UUID c = UUID.randomUUID();
    private final UUID page = UUID.randomUUID();

    @Test
    void appendPutsThePageLast() {
        assertThat(WikiSiblingOrder.append(List.of(a, b), page)).containsExactly(a, b, page);
        assertThat(WikiSiblingOrder.append(List.of(), page)).containsExactly(page);
    }

    @Test
    void insertAfterPutsThePageRightAfterTheSiblingOrFirstForNull() {
        assertThat(WikiSiblingOrder.insertAfter(List.of(a, b, c), page, a)).containsExactly(a, page, b, c);
        assertThat(WikiSiblingOrder.insertAfter(List.of(a, b, c), page, c)).containsExactly(a, b, c, page);
        assertThat(WikiSiblingOrder.insertAfter(List.of(a, b, c), page, null)).containsExactly(page, a, b, c);
        assertThat(WikiSiblingOrder.insertAfter(List.of(), page, null)).containsExactly(page);
    }

    @Test
    void rejectsAnUnknownSiblingOrAPageAlreadyInTheList() {
        assertThatThrownBy(() -> WikiSiblingOrder.insertAfter(List.of(a), page, b)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WikiSiblingOrder.insertAfter(List.of(a, page), page, a))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WikiSiblingOrder.append(List.of(page), page)).isInstanceOf(IllegalArgumentException.class);
    }
}
