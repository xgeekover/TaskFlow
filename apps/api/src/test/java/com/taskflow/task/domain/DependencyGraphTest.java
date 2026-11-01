package com.taskflow.task.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.task.domain.DependencyGraph.Edge;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * 의존성 순환 판정(순수 함수 — D-022, ADR-009 §3.2 ⑥·§8, 테스트 전략 TS-08): 자기 참조·2-순환·긴 사슬·다이아몬드(순환 아님)·보관된 Task
 * 경유 순환, 같은 쌍·개수 판정, 일정 어긋남 판정(ADR-009 §3.3).
 */
@Tag("TS-08")
class DependencyGraphTest {

    private static final UUID A = id(1);
    private static final UUID B = id(2);
    private static final UUID C = id(3);
    private static final UUID D = id(4);
    private static final UUID E = id(5);

    private static UUID id(int n) {
        return UUID.fromString("0192f1a0-0000-7000-8000-%012d".formatted(n));
    }

    private static Edge edge(UUID predecessor, UUID successor) {
        return new Edge(predecessor, successor);
    }

    @Nested
    class Cycles {

        @Test
        void aTaskCannotDependOnItself() {
            assertThat(DependencyGraph.wouldCreateCycle(List.of(), A, A)).as("자기 참조 = 길이 1 순환(E-3)").isTrue();
            assertThat(DependencyGraph.wouldCreateCycle(List.of(edge(A, B)), B, B)).isTrue();
        }

        @Test
        void theReverseOfAnExistingEdgeIsATwoCycle() {
            assertThat(DependencyGraph.wouldCreateCycle(List.of(edge(A, B)), B, A)).isTrue();
        }

        /** AC-106: A→B, B→C 에서 C→A 는 순환. 그 반대 방향(A→C)은 순환이 아니다(이미 있는 길과 같은 방향). */
        @Test
        @Tag("AC-106")
        void closingAChainIsACycleButShortcuttingItIsNot() {
            List<Edge> chain = List.of(edge(A, B), edge(B, C));
            assertThat(DependencyGraph.wouldCreateCycle(chain, C, A)).isTrue();
            assertThat(DependencyGraph.wouldCreateCycle(chain, A, C)).isFalse();
            assertThat(DependencyGraph.wouldCreateCycle(chain, C, D)).isFalse();
        }

        /** 다이아몬드(A→B, A→C, B→D, C→D)는 순환이 아니다 — 과잉 차단 방지. 마지막 간선도, D→E 도 허용, D→A 는 순환. */
        @Test
        void aDiamondIsNotACycle() {
            List<Edge> edges = List.of(edge(A, B), edge(A, C), edge(B, D));
            assertThat(DependencyGraph.wouldCreateCycle(edges, C, D)).isFalse();
            List<Edge> diamond = List.of(edge(A, B), edge(A, C), edge(B, D), edge(C, D));
            assertThat(DependencyGraph.wouldCreateCycle(diamond, D, E)).isFalse();
            assertThat(DependencyGraph.wouldCreateCycle(diamond, D, A)).isTrue();
            assertThat(DependencyGraph.wouldCreateCycle(diamond, C, B)).as("형제끼리는 순환 아님").isFalse();
        }

        /**
         * 보관된 Task 의 간선도 그래프에 있다(호출자가 프로젝트의 간선을 전부 넘긴다 — ADR-009 §3.2): A→B(B 보관), B→C 에서 C→A 를 허용하면
         * B 를 복원하는 순간 순환이 생긴다. 판정은 보관 여부를 모르고 간선만 본다.
         */
        @Test
        void edgesThroughArchivedTasksStillCount() {
            List<Edge> withArchivedMiddle = List.of(edge(A, B), edge(B, C));
            assertThat(DependencyGraph.wouldCreateCycle(withArchivedMiddle, C, A)).isTrue();
        }

        /** 긴 사슬(10,000단)도 호출 스택 없이 끝까지 본다. 무관한 갈래가 많아도 결과가 같다. */
        @Test
        void longChainsAreWalkedWithoutRecursion() {
            List<UUID> nodes = IntStream.range(0, 10_000).mapToObj(n -> id(100 + n)).toList();
            List<Edge> edges = new ArrayList<>();
            for (int i = 0; i + 1 < nodes.size(); i++) {
                edges.add(edge(nodes.get(i), nodes.get(i + 1)));
                edges.add(edge(nodes.get(i), id(50_000 + i))); // 막다른 갈래
            }
            assertThat(DependencyGraph.wouldCreateCycle(edges, nodes.getLast(), nodes.getFirst())).isTrue();
            assertThat(DependencyGraph.wouldCreateCycle(edges, nodes.getFirst(), nodes.getLast())).isFalse();
        }

        @Test
        void existingCyclesElsewhereDoNotLoopForever() {
            // 정상 경로에서는 없는 상태(순환이 이미 있는 그래프)여도 방문 표시로 끝난다.
            List<Edge> cyclic = List.of(edge(B, C), edge(C, B));
            assertThat(DependencyGraph.wouldCreateCycle(cyclic, A, B)).isFalse();
            assertThat(DependencyGraph.wouldCreateCycle(cyclic, B, A)).isFalse();
        }
    }

    /**
     * 단계 조회(D-069 P5-S-04) — 판정은 새 간선의 후행 {@code S} 에서 도달 가능한 부분만 묻는다: 단계마다 처음 닿은 Task 들의 후행만, 같은
     * Task 를 두 번 묻지 않고, 선행 {@code P} 에 닿는 단계에서 멈춘다. 자기 참조는 묻지 않고 참.
     */
    @Nested
    class Stepwise {

        /** 묻는 기록을 남기는 단계 조회. */
        private final class Recording implements DependencyGraph.Successors {

            private final DependencyGraph.Successors graph;
            private final List<Set<UUID>> asked = new ArrayList<>();

            Recording(List<Edge> edges) {
                this.graph = DependencyGraph.inMemory(edges);
            }

            @Override
            public Collection<UUID> of(Set<UUID> predecessors) {
                asked.add(Set.copyOf(predecessors));
                return graph.of(predecessors);
            }
        }

        @Test
        void selfReferenceNeedsNoLookup() {
            Recording graph = new Recording(List.of(edge(A, B)));
            assertThat(DependencyGraph.wouldCreateCycle(graph, A, A)).isTrue();
            assertThat(graph.asked).isEmpty();
        }

        @Test
        void aSuccessorWithNoSuccessorsIsOneLookup() {
            Recording graph = new Recording(List.of(edge(A, B), edge(B, C)));
            assertThat(DependencyGraph.wouldCreateCycle(graph, A, D)).isFalse();
            assertThat(graph.asked).containsExactly(Set.of(D));
        }

        /** 다른 갈래(S 에서 닿지 않는 E 쪽)는 묻지 않는다 — 탐색은 S 의 아래만. */
        @Test
        void onlyTheReachablePartIsAskedLevelByLevel() {
            Recording graph = new Recording(List.of(edge(A, B), edge(A, C), edge(B, D), edge(C, D), edge(E, B)));
            assertThat(DependencyGraph.wouldCreateCycle(graph, E, A)).isFalse();
            assertThat(graph.asked).as("A → {B, C} → {D} → 끝, D 는 한 번만")
                    .containsExactly(Set.of(A), Set.of(B, C), Set.of(D));
        }

        @Test
        void theSearchStopsAtTheLevelThatReachesThePredecessor() {
            Recording graph = new Recording(List.of(edge(A, B), edge(B, C), edge(C, D), edge(D, E)));
            assertThat(DependencyGraph.wouldCreateCycle(graph, C, A)).isTrue();
            assertThat(graph.asked).as("A → B → C(닿음) — D·E 는 묻지 않는다").containsExactly(Set.of(A), Set.of(B));
        }

        /** 독립 판정(전이 폐포 — 플로이드·워셜)과 같은 답이다 — 무작위 DAG(30 Task)의 모든 쌍. */
        @Test
        void theStepwiseSearchAgreesWithTheTransitiveClosureOnEveryPair() {
            int n = 30;
            List<UUID> nodes = IntStream.range(0, n).mapToObj(i -> id(200 + i)).toList();
            Random random = new Random(69);
            boolean[][] reach = new boolean[n][n];
            List<Edge> edges = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                for (int j = i + 1; j < n; j++) {
                    if (random.nextInt(6) == 0) {
                        edges.add(edge(nodes.get(i), nodes.get(j)));
                        reach[i][j] = true;
                    }
                }
            }
            for (int k = 0; k < n; k++) {
                for (int i = 0; i < n; i++) {
                    for (int j = 0; j < n; j++) {
                        reach[i][j] |= reach[i][k] && reach[k][j];
                    }
                }
            }
            for (int p = 0; p < n; p++) {
                for (int s = 0; s < n; s++) {
                    assertThat(DependencyGraph.wouldCreateCycle(new Recording(edges), nodes.get(p), nodes.get(s)))
                            .as("%d → %d", p, s).isEqualTo(p == s || reach[s][p]);
                }
            }
        }
    }

    @Nested
    class PairsAndCounts {

        @Test
        void theSamePairIsDirectional() {
            List<Edge> edges = List.of(edge(A, B));
            assertThat(DependencyGraph.contains(edges, A, B)).isTrue();
            assertThat(DependencyGraph.contains(edges, B, A)).as("반대 방향은 같은 쌍이 아니다(순환이다)").isFalse();
        }

        /** Task 당 의존성 = 선행 + 후행(D-049) — 한 간선은 양쪽 Task 에 한 번씩 센다. */
        @Test
        void aTasksCountIsItsPredecessorsPlusItsSuccessors() {
            List<Edge> edges = List.of(edge(A, B), edge(C, B), edge(B, D), edge(A, D));
            assertThat(DependencyGraph.dependencyCount(edges, B)).isEqualTo(3);
            assertThat(DependencyGraph.dependencyCount(edges, A)).isEqualTo(2);
            assertThat(DependencyGraph.dependencyCount(edges, D)).isEqualTo(2);
            assertThat(DependencyGraph.dependencyCount(edges, E)).isZero();
            assertThat(TaskPolicies.MAX_DEPENDENCIES_PER_TASK).isEqualTo(100);
        }

        @Test
        void aDependencyCannotPointAtItsOwnTask() {
            assertThatThrownBy(() -> new TaskDependency(id(9), id(8), A, A, DependencyType.FINISH_TO_START, id(7),
                    Instant.parse("2026-10-25T03:00:00Z"))).isInstanceOf(IllegalArgumentException.class);
            TaskDependency dependency = new TaskDependency(id(9), id(8), A, B, DependencyType.DEFAULT, id(7),
                    Instant.parse("2026-10-25T03:00:00Z"));
            assertThat(dependency.edge()).isEqualTo(edge(A, B));
            assertThat(dependency.touches(A)).isTrue();
            assertThat(dependency.touches(B)).isTrue();
            assertThat(dependency.touches(C)).isFalse();
            assertThat(DependencyType.DEFAULT).isEqualTo(DependencyType.FINISH_TO_START);
        }
    }

    /** 일정 어긋남(ADR-009 §3.3, 계약 {@code TaskDependency.scheduleConflict}·{@code TimelineWarning}). */
    @Nested
    class ScheduleConflicts {

        private final LocalDate oct27 = LocalDate.of(2026, 10, 27);

        @Test
        void aSuccessorStartingBeforeThePredecessorIsDueConflicts() {
            assertThat(TaskPolicies.isScheduleConflict(oct27, oct27.minusDays(1))).isTrue();
        }

        @Test
        void startingOnTheDueDateOrLaterDoesNotConflict() {
            assertThat(TaskPolicies.isScheduleConflict(oct27, oct27)).as("같은 날은 이어서 시작 — 경고 없음").isFalse();
            assertThat(TaskPolicies.isScheduleConflict(oct27, oct27.plusDays(1))).isFalse();
        }

        @Test
        void aMissingDateNeverConflicts() {
            assertThat(TaskPolicies.isScheduleConflict(null, oct27)).isFalse();
            assertThat(TaskPolicies.isScheduleConflict(oct27, null)).isFalse();
            assertThat(TaskPolicies.isScheduleConflict(null, null)).isFalse();
        }
    }
}
