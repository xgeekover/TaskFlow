package com.taskflow.task.domain;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 의존성 그래프 판정 — 순수 함수(D-022, ADR-009 §3.2 ⑥). 간선은 선행 → 후행 방향이고, 호출자가 프로젝트의 간선을 <b>전부</b>(보관된
 * Task 의 간선 포함 — 복원은 간선을 만들지 않아 검사가 없으므로, 빼면 복원하는 순간 순환이 생긴다) 프로젝트 행 잠금 아래에서 읽어
 * 넘긴다. 그래프 크기는 Task 당 의존성 100(D-049)으로 묶여 메모리 탐색으로 충분하다 — 큰 프로젝트의 비용은 성능 시나리오에서 잰다.
 */
public final class DependencyGraph {

    private DependencyGraph() {
    }

    /** 간선 하나(선행 → 후행). */
    public record Edge(UUID predecessorId, UUID successorId) {

        public Edge {
            Objects.requireNonNull(predecessorId, "predecessorId");
            Objects.requireNonNull(successorId, "successorId");
        }
    }

    /**
     * 선행 {@code P} → 후행 {@code S} 를 더하면 순환이 생기는가 — 자기 참조({@code P = S}, 길이 1 순환)이거나 기존 간선으로 {@code S} 에서
     * {@code P} 에 도달할 수 있으면 참. 다이아몬드(A→B, A→C, B→D, C→D)처럼 같은 곳에 두 길로 닿는 것은 순환이 아니다. 깊은 사슬에서도
     * 호출 스택을 쓰지 않는다(반복 탐색).
     */
    public static boolean wouldCreateCycle(Collection<Edge> edges, UUID predecessorId, UUID successorId) {
        Objects.requireNonNull(predecessorId, "predecessorId");
        Objects.requireNonNull(successorId, "successorId");
        if (predecessorId.equals(successorId)) {
            return true;
        }
        Map<UUID, List<UUID>> next = new HashMap<>();
        for (Edge edge : edges) {
            next.computeIfAbsent(edge.predecessorId(), id -> new ArrayList<>()).add(edge.successorId());
        }
        Deque<UUID> pending = new ArrayDeque<>();
        Set<UUID> seen = new HashSet<>();
        pending.push(successorId);
        seen.add(successorId);
        while (!pending.isEmpty()) {
            for (UUID reached : next.getOrDefault(pending.pop(), List.of())) {
                if (reached.equals(predecessorId)) {
                    return true;
                }
                if (seen.add(reached)) {
                    pending.push(reached);
                }
            }
        }
        return false;
    }

    /** 같은 방향의 같은 쌍이 이미 있는가(반대 방향은 같은 쌍이 아니다 — 그것은 순환이다). */
    public static boolean contains(Collection<Edge> edges, UUID predecessorId, UUID successorId) {
        return edges.contains(new Edge(predecessorId, successorId));
    }

    /**
     * 그 Task 의 의존성 수 — 선행 + 후행(상대가 보관된 것 포함 — D-049 의 계수 기준, 응답 배열 크기를 묶기 위해). 자기 참조 간선은 없다
     * (DB CHECK)고 보고 한 간선을 한 번만 센다.
     */
    public static int dependencyCount(Collection<Edge> edges, UUID taskId) {
        int count = 0;
        for (Edge edge : edges) {
            if (edge.predecessorId().equals(taskId) || edge.successorId().equals(taskId)) {
                count++;
            }
        }
        return count;
    }
}
