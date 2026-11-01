package com.taskflow.task.application;

import com.taskflow.task.application.port.TaskDependencyRepository;
import com.taskflow.task.domain.DependencyGraph;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * 의존성 추가의 순환 판정이 읽는 그래프 — 요청 하나에서만 쓴다(상태가 있다). 새 간선의 후행에서 도달 가능한 부분만 단계별로 읽는다
 * ({@link TaskDependencyRepository#successorsOf} — 한 단계 = 한 문장, 후행 열 하나, D-069 P5-S-04). 예전처럼 프로젝트 간선 전부를 행 전체로
 * 읽지 않는다 — 막 만든 Task 끼리의 추가처럼 후행에서 닿는 곳이 없으면 한 문장으로 끝난다.
 *
 * <p>단계마다 문장이 하나라서 깊은 사슬(t0 → t1 → … — 깊이에는 데이터 상한이 없다)에서는 문장 수가 깊이만큼 는다. 그래서
 * {@link #STEPWISE_LEVELS} 단계를 묻고도 탐색이 끝나지 않으면 남은 탐색은 프로젝트 간선(두 열)을 <b>한 번</b> 읽어 메모리에서 잇는다
 * ({@link TaskDependencyRepository#edgesOf}). 그래서 요청 하나의 문장 수는 {@code STEPWISE_LEVELS + 1} 을, 읽는 간선 수는 프로젝트 간선
 * 수의 두 배를 넘지 않는다(실측 — 사슬 3,000: 단계 조회만이면 문장 3,000개).
 */
final class ReachableSuccessors implements DependencyGraph.Successors {

    /** 단계 조회로 물을 최대 단계 수 — 보통 프로젝트의 의존성 깊이는 이보다 얕아 전체 읽기에 닿지 않는다. */
    static final int STEPWISE_LEVELS = 32;

    private final TaskDependencyRepository dependencies;
    private final UUID projectId;
    private int levels;
    private DependencyGraph.Successors whole;

    ReachableSuccessors(TaskDependencyRepository dependencies, UUID projectId) {
        this.dependencies = dependencies;
        this.projectId = projectId;
    }

    @Override
    public Collection<UUID> of(Set<UUID> predecessors) {
        if (whole == null && levels < STEPWISE_LEVELS) {
            levels++;
            return dependencies.successorsOf(projectId, predecessors);
        }
        if (whole == null) {
            whole = DependencyGraph.inMemory(dependencies.edgesOf(projectId));
        }
        return whole.of(predecessors);
    }
}
