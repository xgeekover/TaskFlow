package com.taskflow.task.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.taskflow.task.application.port.TaskDependencyRepository;
import com.taskflow.task.domain.DependencyGraph;
import com.taskflow.task.domain.DependencyGraph.Edge;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * 순환 판정이 읽는 그래프(D-069 P5-S-04) — 단계 조회는 {@link ReachableSuccessors#STEPWISE_LEVELS} 단계까지, 그 뒤는 프로젝트 간선 전체
 * 읽기 <b>한 번</b>으로 메모리에서 잇는다. 사슬 깊이와 무관하게 저장소 호출 수가 묶이고 답은 같다.
 */
class ReachableSuccessorsTest {

    private static final UUID PROJECT = UUID.fromString("0192f1a0-0000-7000-8000-000000000001");

    private static UUID id(int n) {
        return UUID.fromString("0192f1a0-0000-7000-8000-%012d".formatted(1000 + n));
    }

    /** t0 → t1 → … → t(length-1). */
    private static List<Edge> chain(int length) {
        List<Edge> edges = new ArrayList<>();
        for (int i = 0; i + 1 < length; i++) {
            edges.add(new Edge(id(i), id(i + 1)));
        }
        return edges;
    }

    /** 저장소 가짜 — 단계 조회와 전체 읽기를 같은 간선 목록으로 답한다. */
    private static TaskDependencyRepository repository(List<Edge> edges) {
        TaskDependencyRepository dependencies = mock(TaskDependencyRepository.class);
        DependencyGraph.Successors graph = DependencyGraph.inMemory(edges);
        when(dependencies.successorsOf(eq(PROJECT), anyCollection())).thenAnswer(invocation -> {
            Collection<UUID> predecessors = invocation.getArgument(1);
            return new LinkedHashSet<>(graph.of(Set.copyOf(predecessors)));
        });
        when(dependencies.edgesOf(PROJECT)).thenReturn(edges);
        return dependencies;
    }

    @Test
    void shallowSearchesNeverReadTheWholeGraph() {
        int depth = ReachableSuccessors.STEPWISE_LEVELS - 2;
        TaskDependencyRepository dependencies = repository(chain(depth + 1));
        assertThat(DependencyGraph.wouldCreateCycle(new ReachableSuccessors(dependencies, PROJECT), id(depth), id(0)))
                .isTrue();
        verify(dependencies, times(depth)).successorsOf(eq(PROJECT), anyCollection());
        verify(dependencies, never()).edgesOf(PROJECT);
    }

    @Test
    void deepSearchesSwitchToOneWholeReadAfterTheStepLimit() {
        int length = 3_000;
        TaskDependencyRepository dependencies = repository(chain(length));
        assertThat(DependencyGraph.wouldCreateCycle(new ReachableSuccessors(dependencies, PROJECT), id(length - 1),
                id(0))).as("깊이 2,999 의 순환도 찾는다").isTrue();
        verify(dependencies, times(ReachableSuccessors.STEPWISE_LEVELS)).successorsOf(eq(PROJECT), anyCollection());
        verify(dependencies, times(1)).edgesOf(PROJECT);

        TaskDependencyRepository again = repository(chain(length));
        assertThat(DependencyGraph.wouldCreateCycle(new ReachableSuccessors(again, PROJECT), id(4_999), id(0)))
                .as("닿지 않는 선행 — 끝까지 보고 순환 아님").isFalse();
        verify(again, times(ReachableSuccessors.STEPWISE_LEVELS)).successorsOf(eq(PROJECT), anyCollection());
        verify(again, times(1)).edgesOf(PROJECT);
    }

    @Test
    void theAnswerMatchesTheInMemoryGraphAcrossTheSwitch() {
        List<Edge> edges = new ArrayList<>(chain(80));
        IntStream.range(0, 79).forEach(i -> edges.add(new Edge(id(i), id(500 + i)))); // 막다른 갈래
        for (int predecessor : List.of(0, 10, 31, 32, 33, 79, 500, 578)) {
            for (int successor : List.of(0, 1, 32, 33, 40, 79)) {
                boolean expected = DependencyGraph.wouldCreateCycle(edges, id(predecessor), id(successor));
                boolean stepwise = DependencyGraph.wouldCreateCycle(new ReachableSuccessors(repository(edges), PROJECT),
                        id(predecessor), id(successor));
                assertThat(stepwise).as("%d → %d", predecessor, successor).isEqualTo(expected);
            }
        }
    }
}
