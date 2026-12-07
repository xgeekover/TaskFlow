package com.taskflow.task.domain;

import com.taskflow.workflow.domain.StatusCategory;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 프로젝트의 보관되지 않은 Task 트리 — 골격(D-130: 행마다 {@code id}·{@code parent_task_id}·{@code wbs_position}·{@code status_category})
 * 에서 만드는 순수 계산. 요청마다 한 번 만들고 그 응답의 모든 Task 가 같은 값을 읽는다(뷰 간 일관성 — AC-384).
 *
 * <ul>
 *   <li><b>형제 순서</b>: ({@code wbsPosition}, {@code id}) — 같은 {@code wbsPosition} 도 합법이다(D-130). {@code id} 는 부호 없는 바이트
 *       순서({@link #ID_ORDER})로 비교한다 — 앱의 ID 는 UUIDv7 이고 MariaDB {@code UUID} 타입은 v7 을 바꿔 적지 않아 DB 의
 *       {@code ORDER BY id} 와 같은 순서다(쓰기 응답의 사슬 문장은 같은 순서를 SQL 로 센다 — D-131). <b>전제: ID 는 UUID v6 이상(앱은
 *       v7)</b> — MariaDB {@code UUID} 타입은 v1~v5 의 시간 필드를 바꿔 적어 저장 순서가 바이트 순서와 달라진다. 그런 ID 가 같은
 *       {@code wbsPosition} 의 형제로 섞이면 읽기의 코드와 쓰기 응답의 코드가 어긋날 수 있다({@code TaskTreeIntegrationTest} 가 v7 의
 *       같은 값 형제로 둘을 맞춘다 — WBS-07 리뷰 R5).</li>
 *   <li><b>전위 순서</b>: 뿌리들(형제 순서) → 각 뿌리 아래 깊이 우선. {@link #preorder()} 는 타임라인 순서와 잘림(앞 2,000)의 기준이다.</li>
 *   <li><b>깊이</b>: 뿌리 0 … 최대 4(D-128). <b>WBS 코드</b>: 단계마다 형제 순서의 1부터의 순번을 점으로 잇는다(예 {@code 2.1.3}).</li>
 *   <li><b>자식 수</b>: 보관되지 않은 자식 수(계약 {@code subtaskCount}). 자식이 없으면 잎, 있으면 요약.</li>
 *   <li><b>진척</b>({@link TaskProgress} — D-129): 요약마다 아래 잎들 중 CANCELLED 를 뺀 수와 그중 DONE 수. 잎은 null.</li>
 * </ul>
 *
 * <p>입력은 보관되지 않은 행만이다 — 보관된 Task 는 트리에 없고 모든 값이 없다(깊이·코드·진척 null, 자식 수 0). 부모가 입력에 없는
 * 행(정상 경로에서는 없다 — 보관은 하위 트리 전체로 번지고 보관된 부모 아래로의 복원·이동은 409 — D-128)은 뿌리로 다룬다. 부모 사슬의
 * 순환(앱 불변식이 막는다 — D-133)에 걸린 행은 어느 뿌리에서도 닿지 않아 트리에 들지 않는다.
 */
public final class TaskTree {

    /** 골격 한 행. */
    public record Node(UUID id, UUID parentTaskId, long wbsPosition, StatusCategory statusCategory) {

        public Node {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(statusCategory, "statusCategory");
        }
    }

    /** {@code id} 의 부호 없는 바이트 순서 — DB 의 UUIDv7 정렬과 같다(클래스 설명). {@link UUID#compareTo} 는 부호 있는 비교라 쓰지 않는다. */
    public static final Comparator<UUID> ID_ORDER = (a, b) -> {
        int high = Long.compareUnsigned(a.getMostSignificantBits(), b.getMostSignificantBits());
        return high != 0 ? high : Long.compareUnsigned(a.getLeastSignificantBits(), b.getLeastSignificantBits());
    };

    /** 형제 순서 ({@code wbsPosition}, {@code id}). */
    public static final Comparator<Node> SIBLING_ORDER = Comparator.comparingLong(Node::wbsPosition)
            .thenComparing(Node::id, ID_ORDER);

    private final List<UUID> preorder;
    private final Map<UUID, Entry> entries;

    private TaskTree(List<UUID> preorder, Map<UUID, Entry> entries) {
        this.preorder = List.copyOf(preorder);
        this.entries = entries;
    }

    /** 골격 행(순서 무관)으로 트리를 만든다. 같은 {@code id} 가 두 번 오면 거절한다. */
    public static TaskTree of(Collection<Node> nodes) {
        Map<UUID, Node> byId = new HashMap<>();
        for (Node node : nodes) {
            if (byId.put(node.id(), node) != null) {
                throw new IllegalArgumentException("골격에 같은 Task 가 두 번 있다: " + node.id());
            }
        }
        Map<UUID, List<Node>> children = new HashMap<>();
        List<Node> roots = new ArrayList<>();
        for (Node node : nodes) {
            if (node.parentTaskId() != null && byId.containsKey(node.parentTaskId())) {
                children.computeIfAbsent(node.parentTaskId(), parent -> new ArrayList<>()).add(node);
            } else {
                roots.add(node);
            }
        }
        roots.sort(SIBLING_ORDER);
        children.values().forEach(list -> list.sort(SIBLING_ORDER));

        List<UUID> preorder = new ArrayList<>(nodes.size());
        Map<UUID, Entry> entries = new LinkedHashMap<>();
        Deque<Visit> stack = new ArrayDeque<>();
        for (int i = roots.size() - 1; i >= 0; i--) {
            stack.push(new Visit(roots.get(i), 0, Integer.toString(i + 1)));
        }
        while (!stack.isEmpty()) {
            Visit visit = stack.pop();
            UUID id = visit.node().id();
            List<Node> kids = children.getOrDefault(id, List.of());
            entries.put(id, new Entry(visit.node(), preorder.size(), visit.depth(), visit.code(), kids.size()));
            preorder.add(id);
            for (int i = kids.size() - 1; i >= 0; i--) {
                stack.push(new Visit(kids.get(i), visit.depth() + 1, visit.code() + "." + (i + 1)));
            }
        }
        // 뒤에서부터(자손이 조상보다 먼저) 잎의 몫을 부모로 올린다 — 하위 트리 크기도 같이.
        for (int i = preorder.size() - 1; i >= 0; i--) {
            Entry entry = entries.get(preorder.get(i));
            if (entry.childCount == 0) {
                entry.done = entry.node.statusCategory() == StatusCategory.DONE ? 1 : 0;
                entry.total = entry.node.statusCategory() == StatusCategory.CANCELLED ? 0 : 1;
            }
            UUID parentId = entry.node.parentTaskId();
            Entry parent = parentId == null ? null : entries.get(parentId);
            if (parent != null && entry.depth > 0) {
                parent.done += entry.done;
                parent.total += entry.total;
                parent.subtreeSize += entry.subtreeSize;
            }
        }
        return new TaskTree(preorder, entries);
    }

    /** 트리의 Task 수(보관되지 않은 것, 뿌리에서 닿는 것). */
    public int size() {
        return preorder.size();
    }

    /** 전위 순서의 Task ID(바꿀 수 없는 목록). */
    public List<UUID> preorder() {
        return preorder;
    }

    public boolean contains(UUID id) {
        return entries.containsKey(id);
    }

    /** 전위 순번(0부터) — 트리에 없으면 -1. */
    public int preorderIndex(UUID id) {
        Entry entry = entries.get(id);
        return entry == null ? -1 : entry.index;
    }

    /** 깊이 0..4 — 트리에 없으면(보관됨) null. */
    public Integer depth(UUID id) {
        Entry entry = entries.get(id);
        return entry == null ? null : entry.depth;
    }

    /** WBS 코드 — 트리에 없으면(보관됨) null. */
    public String wbsCode(UUID id) {
        Entry entry = entries.get(id);
        return entry == null ? null : entry.code;
    }

    /** 트리 안의 부모 — 뿌리이거나 트리에 없으면 null. */
    public UUID parent(UUID id) {
        Entry entry = entries.get(id);
        return entry == null || entry.depth == 0 ? null : entry.node.parentTaskId();
    }

    /** 보관되지 않은 자식 수 — 트리에 없으면 0. */
    public int childCount(UUID id) {
        Entry entry = entries.get(id);
        return entry == null ? 0 : entry.childCount;
    }

    /** 보관되지 않은 자식이 있는가(요약 Task). */
    public boolean isSummary(UUID id) {
        return childCount(id) > 0;
    }

    /** 요약의 진척 — 잎이거나 트리에 없으면 null. */
    public TaskProgress progress(UUID id) {
        Entry entry = entries.get(id);
        return entry == null || entry.childCount == 0 ? null : new TaskProgress(entry.done, entry.total);
    }

    /** 그 Task 와 그 하위 트리(전위 순서) — 트리에 없으면 빈 목록. */
    public List<UUID> subtree(UUID id) {
        Entry entry = entries.get(id);
        return entry == null ? List.of() : preorder.subList(entry.index, entry.index + entry.subtreeSize);
    }

    private record Visit(Node node, int depth, String code) {
    }

    /** 계산 중에 몫을 더해 가는 칸. */
    private static final class Entry {
        final Node node;
        final int index;
        final int depth;
        final String code;
        final int childCount;
        int done;
        int total;
        int subtreeSize = 1;

        Entry(Node node, int index, int depth, String code, int childCount) {
            this.node = node;
            this.index = index;
            this.depth = depth;
            this.code = code;
            this.childCount = childCount;
        }
    }
}
