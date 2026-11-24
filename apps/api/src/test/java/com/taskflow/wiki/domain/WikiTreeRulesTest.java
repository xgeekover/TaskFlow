package com.taskflow.wiki.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 위키 트리 판정 — 순환·깊이 10·페이지 2,000 (D-123, ADR-013 §3.3, FR-353·FR-355) — 순수 Java 단위 테스트. */
class WikiTreeRulesTest {

    /** 살아 있는 페이지 → 부모(루트는 null). */
    private final Map<UUID, UUID> tree = new HashMap<>();

    private UUID page(UUID parent) {
        UUID id = UUID.randomUUID();
        tree.put(id, parent);
        return id;
    }

    /** 루트부터 {@code depth} 단계의 사슬 — 마지막(가장 깊은) 페이지를 돌려준다. */
    private UUID chain(UUID top, int depth) {
        UUID current = top;
        for (int i = 0; i < depth; i++) {
            current = page(current);
        }
        return current;
    }

    @Test
    void depthCountsTheRootAsOne() {
        UUID root = page(null);
        UUID child = page(root);
        UUID tenth = chain(child, 8);
        assertThat(WikiTreeRules.depthOf(tree, root)).isEqualTo(1);
        assertThat(WikiTreeRules.depthOf(tree, child)).isEqualTo(2);
        assertThat(WikiTreeRules.depthOf(tree, tenth)).isEqualTo(WikiTreeRules.MAX_DEPTH);
    }

    @Test
    void selfAndDescendantsAreCyclesButSiblingsAndAncestorsAreNot() {
        UUID a = page(null);
        UUID b = page(a);
        UUID c = page(b);
        UUID sibling = page(a);
        UUID otherRoot = page(null);

        assertThat(WikiTreeRules.isSelfOrDescendant(tree, b, b)).isTrue();
        assertThat(WikiTreeRules.isSelfOrDescendant(tree, b, c)).isTrue();
        assertThat(WikiTreeRules.isSelfOrDescendant(tree, a, c)).isTrue();
        assertThat(WikiTreeRules.isSelfOrDescendant(tree, b, a)).as("조상").isFalse();
        assertThat(WikiTreeRules.isSelfOrDescendant(tree, b, sibling)).isFalse();
        assertThat(WikiTreeRules.isSelfOrDescendant(tree, b, otherRoot)).isFalse();
    }

    @Test
    void subtreeHeightIncludesTheDeepestBranch() {
        UUID root = page(null);
        UUID left = page(root);
        page(root);
        chain(left, 3);
        assertThat(WikiTreeRules.subtreeHeight(tree, root)).isEqualTo(5);
        assertThat(WikiTreeRules.subtreeHeight(tree, left)).isEqualTo(4);
        UUID leaf = page(root);
        assertThat(WikiTreeRules.subtreeHeight(tree, leaf)).isEqualTo(1);
    }

    @Test
    void moveUnderItselfOrADescendantIsWikiMoveInvalid() {
        UUID a = page(null);
        UUID b = page(a);
        UUID c = page(b);

        assertThat(errorOf(() -> WikiTreeRules.requireMovable(tree, b, b))).isEqualTo(ErrorCode.WIKI_MOVE_INVALID);
        assertThat(errorOf(() -> WikiTreeRules.requireMovable(tree, a, c))).isEqualTo(ErrorCode.WIKI_MOVE_INVALID);
        assertThatCode(() -> WikiTreeRules.requireMovable(tree, c, a)).as("손자를 조상 아래로").doesNotThrowAnyException();
        assertThatCode(() -> WikiTreeRules.requireMovable(tree, b, null)).as("루트로").doesNotThrowAnyException();
        assertThatCode(() -> WikiTreeRules.requireMovable(tree, b, a)).as("같은 부모 안 순서만").doesNotThrowAnyException();
    }

    @Test
    void moveCountsTheWholeSubtreeAgainstDepthTen() {
        UUID deepParent = chain(page(null), 7); // 깊이 8
        UUID mover = page(null);
        page(mover); // mover 의 하위 트리 높이 2

        assertThatCode(() -> WikiTreeRules.requireMovable(tree, mover, deepParent)).as("8 + 2 = 10").doesNotThrowAnyException();
        UUID deeper = page(deepParent); // 깊이 9
        assertThat(errorOf(() -> WikiTreeRules.requireMovable(tree, mover, deeper))).as("9 + 2 = 11").isEqualTo(ErrorCode.LIMIT_EXCEEDED);
    }

    @Test
    void cycleIsJudgedBeforeDepth() {
        UUID root = page(null);
        UUID deepest = chain(root, 9); // 깊이 10, root 의 자손
        assertThat(errorOf(() -> WikiTreeRules.requireMovable(tree, root, deepest))).isEqualTo(ErrorCode.WIKI_MOVE_INVALID);
    }

    @Test
    void createAllowsDepthTenButNotEleven() {
        UUID ninth = chain(page(null), 8);
        assertThatCode(() -> WikiTreeRules.requireCreatableUnder(tree, ninth)).doesNotThrowAnyException();
        assertThatCode(() -> WikiTreeRules.requireCreatableUnder(tree, null)).doesNotThrowAnyException();
        UUID tenth = page(ninth);
        assertThat(errorOf(() -> WikiTreeRules.requireCreatableUnder(tree, tenth))).isEqualTo(ErrorCode.LIMIT_EXCEEDED);
        assertThat(WikiTreeRules.fitsUnder(tree, null, WikiTreeRules.MAX_DEPTH)).isTrue();
        assertThat(WikiTreeRules.fitsUnder(tree, null, WikiTreeRules.MAX_DEPTH + 1)).isFalse();
    }

    @Test
    void pageLimitIsTwoThousandIncludingTrash() {
        assertThatCode(() -> WikiTreeRules.requireBelowPageLimit(1_999)).doesNotThrowAnyException();
        assertThat(errorOf(() -> WikiTreeRules.requireBelowPageLimit(2_000))).isEqualTo(ErrorCode.LIMIT_EXCEEDED);
        assertThat(errorOf(() -> WikiTreeRules.requireBelowPageLimit(2_001))).isEqualTo(ErrorCode.LIMIT_EXCEEDED);
    }

    @Test
    void pagesThatAreNotLiveAndCorruptTreesAreProgrammingErrors() {
        UUID root = page(null);
        UUID unknown = UUID.randomUUID();
        assertThatThrownBy(() -> WikiTreeRules.depthOf(tree, unknown)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WikiTreeRules.requireMovable(tree, root, unknown)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WikiTreeRules.requireCreatableUnder(tree, unknown)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WikiTreeRules.fitsUnder(tree, null, 0)).isInstanceOf(IllegalArgumentException.class);

        UUID x = UUID.randomUUID();
        UUID y = UUID.randomUUID();
        tree.put(x, y);
        tree.put(y, x);
        assertThatThrownBy(() -> WikiTreeRules.depthOf(tree, x)).as("저장된 순환").isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> WikiTreeRules.isSelfOrDescendant(tree, root, x)).isInstanceOf(IllegalStateException.class);

        tree.remove(y);
        assertThatThrownBy(() -> WikiTreeRules.depthOf(tree, x)).as("부모가 목록에 없음(휴지통의 부모)").isInstanceOf(IllegalStateException.class);
    }

    @Test
    void deepChainsUseNoRecursion() {
        tree.clear();
        UUID top = page(null);
        UUID bottom = chain(top, 1_999);
        assertThat(WikiTreeRules.depthOf(tree, bottom)).isEqualTo(2_000);
        assertThat(WikiTreeRules.subtreeHeight(tree, top)).isEqualTo(2_000);
        assertThat(WikiTreeRules.isSelfOrDescendant(tree, top, bottom)).isTrue();
    }

    private static ErrorCode errorOf(Runnable call) {
        DomainException error = catchThrowableOfType(DomainException.class, call::run);
        assertThat(error).as("DomainException 이어야 한다").isNotNull();
        return error.errorCode();
    }
}
