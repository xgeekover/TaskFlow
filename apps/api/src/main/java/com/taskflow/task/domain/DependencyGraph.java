package com.taskflow.task.domain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 의존성 그래프 판정 — 순수 함수(D-022, ADR-009 §3.2 ⑥). 간선은 선행 → 후행 방향이고, 그래프는 프로젝트의 간선 <b>전부</b>다(보관된
 * Task 의 간선 포함 — 복원은 간선을 만들지 않아 검사가 없으므로, 빼면 복원하는 순간 순환이 생긴다). 호출자가 프로젝트 행 잠금 아래에서
 * 읽어 넘긴다 — 순환 판정은 그래프 전체가 아니라 새 간선의 후행에서 <b>도달 가능한 부분만</b> 단계별로 묻는다({@link Successors},
 * D-069 P5-S-04), 중복·개수 판정은 두 Task 에 닿는 간선만 있으면 된다.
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
     * 그래프의 한 단계 — 이 Task 들이 선행인 간선의 후행 Task(보관된 Task 의 간선 포함, 순서·중복 무관). 순환 판정이 단계마다 한 번 부른다
     * (지금까지 처음 닿은 Task 들 — 같은 Task 를 두 번 묻지 않는다).
     */
    @FunctionalInterface
    public interface Successors {

        Collection<UUID> of(Set<UUID> predecessors);
    }

    /**
     * 선행 {@code P} → 후행 {@code S} 를 더하면 순환이 생기는가 — 자기 참조({@code P = S}, 길이 1 순환)이거나 기존 간선으로 {@code S} 에서
     * {@code P} 에 도달할 수 있으면 참. 다이아몬드(A→B, A→C, B→D, C→D)처럼 같은 곳에 두 길로 닿는 것은 순환이 아니다. {@code S} 에서
     * 너비 우선으로 단계마다 처음 닿은 Task 들의 후행만 묻고, {@code P} 에 닿으면 바로 멈춘다 — 닿지 않는 부분은 묻지 않는다. 깊은 사슬에서도
     * 호출 스택을 쓰지 않는다(반복 탐색).
     */
    public static boolean wouldCreateCycle(Successors graph, UUID predecessorId, UUID successorId) {
        Objects.requireNonNull(graph, "graph");
        Objects.requireNonNull(predecessorId, "predecessorId");
        Objects.requireNonNull(successorId, "successorId");
        if (predecessorId.equals(successorId)) {
            return true;
        }
        Set<UUID> seen = new HashSet<>();
        seen.add(successorId);
        Set<UUID> frontier = Set.of(successorId);
        while (!frontier.isEmpty()) {
            Set<UUID> next = new LinkedHashSet<>();
            for (UUID reached : graph.of(frontier)) {
                if (reached.equals(predecessorId)) {
                    return true;
                }
                if (seen.add(reached)) {
                    next.add(reached);
                }
            }
            frontier = next;
        }
        return false;
    }

    /** {@link #wouldCreateCycle(Successors, UUID, UUID)} 를 메모리의 간선 목록으로 — 그래프 전체를 이미 가진 호출자·테스트용. */
    public static boolean wouldCreateCycle(Collection<Edge> edges, UUID predecessorId, UUID successorId) {
        return wouldCreateCycle(inMemory(edges), predecessorId, successorId);
    }

    /** 간선 목록 → 단계 조회(선행 → 후행 인접 목록을 한 번 만든다). */
    public static Successors inMemory(Collection<Edge> edges) {
        Map<UUID, List<UUID>> next = new HashMap<>();
        for (Edge edge : edges) {
            next.computeIfAbsent(edge.predecessorId(), id -> new ArrayList<>()).add(edge.successorId());
        }
        return predecessors -> {
            List<UUID> reached = new ArrayList<>();
            for (UUID predecessor : predecessors) {
                reached.addAll(next.getOrDefault(predecessor, List.of()));
            }
            return reached;
        };
    }

    /**
     * 같은 방향의 같은 쌍이 이미 있는가(반대 방향은 같은 쌍이 아니다 — 그것은 순환이다). {@code edges} 는 두 Task 중 하나에 닿는 간선을
     * 모두 담고 있으면 된다.
     */
    public static boolean contains(Collection<Edge> edges, UUID predecessorId, UUID successorId) {
        return edges.contains(new Edge(predecessorId, successorId));
    }

    /**
     * 그 Task 의 의존성 수 — 선행 + 후행(상대가 보관된 것 포함 — D-049 의 계수 기준, 응답 배열 크기를 묶기 위해). 자기 참조 간선은 없다
     * (DB CHECK)고 보고 한 간선을 한 번만 센다. {@code edges} 는 그 Task 에 닿는 간선을 모두 담고 있으면 된다(같은 간선이 두 번 들어 있으면
     * 안 된다).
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
