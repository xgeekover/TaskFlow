package com.taskflow.task.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.task.domain.TaskTree.Node;
import com.taskflow.workflow.domain.StatusCategory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * {@link TaskTree} — 골격에서 만드는 전위·깊이·WBS 코드·자식 수·진척(D-129·D-130, 카드 WBS-07). 입력 순서와 무관하고, 형제 순서는
 * ({@code wbsPosition}, {@code id} 부호 없는 바이트 순)이다.
 */
class TaskTreeTest {

    private static final StatusCategory TODO = StatusCategory.NOT_STARTED;
    private static final StatusCategory DOING = StatusCategory.IN_PROGRESS;
    private static final StatusCategory DONE = StatusCategory.DONE;
    private static final StatusCategory CANCELLED = StatusCategory.CANCELLED;

    /** AC-384 의 모양: 요약 S(잎 DONE 2·IN_PROGRESS 1·CANCELLED 1 — 보관된 잎은 골격에 없다), 잎이 모두 CANCELLED 인 요약 C, 잎 L. */
    @Test
    void progressCountsLeavesOnlyWithoutCancelled() {
        UUID s = id(1);
        UUID c = id(2);
        UUID l = id(3);
        List<Node> nodes = List.of(node(s, null, 1, DOING), node(id(11), s, 1, DONE), node(id(12), s, 2, DONE),
                node(id(13), s, 3, DOING), node(id(14), s, 4, CANCELLED), node(c, null, 2, TODO),
                node(id(21), c, 1, CANCELLED), node(id(22), c, 2, CANCELLED), node(l, null, 3, DONE));
        TaskTree tree = TaskTree.of(nodes);

        assertThat(tree.progress(s)).isEqualTo(new TaskProgress(2, 3));
        assertThat(tree.progress(c)).as("잎이 모두 CANCELLED").isEqualTo(new TaskProgress(0, 0));
        assertThat(tree.progress(l)).as("잎은 진척 없음").isNull();
        assertThat(tree.progress(id(11))).isNull();
        assertThat(tree.childCount(s)).isEqualTo(4);
        assertThat(tree.childCount(l)).isZero();
        assertThat(tree.isSummary(c)).isTrue();
        assertThat(tree.isSummary(l)).isFalse();
    }

    /** 진척은 잎 자손 전체 — 가운데 요약의 상태는 세지 않는다(요약 상태는 수동 — D-129). */
    @Test
    void progressRollsUpThroughEveryLevel() {
        List<Node> chain = chainOfFive();
        UUID root = chain.getFirst().id();
        UUID mid = chain.get(2).id();
        List<Node> nodes = new ArrayList<>(chain);
        nodes.add(node(id(90), mid, 99, DONE)); // 깊이 3 잎(DONE)
        TaskTree tree = TaskTree.of(nodes);

        assertThat(tree.progress(root)).as("잎 둘 — 깊이 4 (TODO) · 깊이 3 (DONE)").isEqualTo(new TaskProgress(1, 2));
        assertThat(tree.progress(chain.get(3).id())).isEqualTo(new TaskProgress(0, 1));
        assertThat(tree.progress(chain.get(4).id())).isNull();
    }

    @Test
    void depthAndWbsCodeFollowSiblingOrder() {
        UUID a = id(1);
        UUID b = id(2);
        UUID a1 = id(3);
        UUID a2 = id(4);
        UUID a21 = id(5);
        // a(위치 10), b(5) — b 가 먼저. a 의 자식: a2(위치 1) 가 a1(위치 2) 보다 먼저.
        TaskTree tree = TaskTree.of(List.of(node(a, null, 10, TODO), node(b, null, 5, TODO), node(a1, a, 2, TODO),
                node(a2, a, 1, TODO), node(a21, a2, 1, TODO)));

        assertThat(tree.preorder()).containsExactly(b, a, a2, a21, a1);
        assertThat(tree.wbsCode(b)).isEqualTo("1");
        assertThat(tree.wbsCode(a)).isEqualTo("2");
        assertThat(tree.wbsCode(a2)).isEqualTo("2.1");
        assertThat(tree.wbsCode(a21)).isEqualTo("2.1.1");
        assertThat(tree.wbsCode(a1)).isEqualTo("2.2");
        assertThat(tree.depth(b)).isZero();
        assertThat(tree.depth(a21)).isEqualTo(2);
        assertThat(tree.subtree(a)).containsExactly(a, a2, a21, a1);
        assertThat(tree.subtree(a21)).containsExactly(a21);
        assertThat(tree.preorderIndex(a1)).isEqualTo(4);
    }

    /** 같은 {@code wbsPosition} 은 합법 — {@code id} 의 부호 없는 바이트 순(UUIDv7 의 DB 순서)으로 가른다. 부호 있는 비교면 뒤집힌다. */
    @Test
    void equalPositionsAreOrderedByUnsignedId() {
        UUID low = UUID.fromString("01000000-0000-7000-8000-000000000001");
        UUID high = UUID.fromString("f1000000-0000-7000-8000-000000000001"); // 부호 있는 long 으로는 음수
        TaskTree tree = TaskTree.of(List.of(node(high, null, 65_536, TODO), node(low, null, 65_536, TODO)));

        assertThat(tree.preorder()).containsExactly(low, high);
        assertThat(high.compareTo(low)).as("전제: UUID.compareTo 는 부호 있는 비교라 반대로 본다").isNegative();
        assertThat(tree.wbsCode(high)).isEqualTo("2");
    }

    /** 1.2 가 보관되면(골격에서 빠지면) 1.3 이 1.2 가 된다 — 코드는 저장하지 않는다(D-130). 보관된 Task 는 값이 없다. */
    @Test
    void archivedSiblingsDoNotCountAndHaveNoValues() {
        UUID parent = id(1);
        UUID first = id(2);
        UUID archived = id(3);
        UUID third = id(4);
        TaskTree tree = TaskTree.of(List.of(node(parent, null, 1, TODO), node(first, parent, 1, TODO),
                node(third, parent, 3, TODO)));

        assertThat(tree.wbsCode(third)).isEqualTo("1.2");
        assertThat(tree.wbsCode(archived)).isNull();
        assertThat(tree.depth(archived)).isNull();
        assertThat(tree.progress(archived)).isNull();
        assertThat(tree.childCount(archived)).isZero();
        assertThat(tree.preorderIndex(archived)).isEqualTo(-1);
        assertThat(tree.subtree(archived)).isEmpty();
        assertThat(tree.contains(archived)).isFalse();
    }

    /** 입력 순서가 달라도 같은 트리 — 골격 문장은 순서를 정하지 않는다. */
    @Test
    void inputOrderDoesNotMatter() {
        List<Node> nodes = new ArrayList<>(chainOfFive());
        UUID root = nodes.getFirst().id();
        for (int i = 0; i < 30; i++) {
            nodes.add(node(id(100 + i), root, 1_000 - i, i % 3 == 0 ? DONE : TODO));
        }
        TaskTree expected = TaskTree.of(nodes);
        Random random = new Random(7);
        for (int round = 0; round < 20; round++) {
            List<Node> shuffled = new ArrayList<>(nodes);
            Collections.shuffle(shuffled, random);
            TaskTree tree = TaskTree.of(shuffled);
            assertThat(tree.preorder()).isEqualTo(expected.preorder());
            for (Node node : nodes) {
                assertThat(tree.wbsCode(node.id())).isEqualTo(expected.wbsCode(node.id()));
                assertThat(tree.progress(node.id())).isEqualTo(expected.progress(node.id()));
            }
        }
    }

    /** 부모가 골격에 없는 행(정상 경로에서는 없다)은 뿌리, 부모 사슬의 순환은 어느 뿌리에서도 닿지 않아 빠진다. */
    @Test
    void orphansBecomeRootsAndCyclesAreLeftOut() {
        UUID orphan = id(1);
        UUID x = id(2);
        UUID y = id(3);
        TaskTree tree = TaskTree.of(List.of(node(orphan, id(99), 1, TODO), node(x, y, 1, TODO), node(y, x, 1, TODO)));

        assertThat(tree.preorder()).containsExactly(orphan);
        assertThat(tree.depth(orphan)).isZero();
        assertThat(tree.contains(x)).isFalse();
        assertThat(tree.size()).isOne();
    }

    @Test
    void rejectsDuplicateIdsAndBadProgress() {
        UUID a = id(1);
        assertThatThrownBy(() -> TaskTree.of(List.of(node(a, null, 1, TODO), node(a, null, 2, TODO))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TaskProgress(3, 2)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TaskProgress(-1, 2)).isInstanceOf(IllegalArgumentException.class);
        assertThat(TaskTree.of(List.of()).preorder()).isEmpty();
    }

    /** 깊이 0..4 사슬 — 끝(깊이 4)만 잎(TODO). */
    private static List<Node> chainOfFive() {
        List<Node> chain = new ArrayList<>();
        UUID parent = null;
        for (int depth = 0; depth < 5; depth++) {
            UUID current = id(200 + depth);
            chain.add(node(current, parent, 1, depth == 4 ? TODO : DOING));
            parent = current;
        }
        return chain;
    }

    private static Node node(UUID id, UUID parent, long position, StatusCategory category) {
        return new Node(id, parent, position * 65_536L, category);
    }

    private static UUID id(int n) {
        return UUID.fromString("0192f5d0-0000-7000-8000-%012d".formatted(n));
    }
}
