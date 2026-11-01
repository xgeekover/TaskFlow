package com.taskflow.task.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Task 의존성 한 건 (D-022, 스키마 명세 §2.18, ADR-009 §3.1) — 선행이 끝나야 후행을 시작한다(Finish-to-Start). 추가·삭제만 하는
 * 관계라 {@code version} 이 없고, 두 Task 행의 {@code version}·{@code updatedAt} 도 바꾸지 않는다(D-064 — 증분 연산).
 *
 * <p>불변식(DB 와 같다 — 앱이 먼저 지킨다): 자기 자신에 걸 수 없다({@code ck_task_dependencies__not_self}). 같은 프로젝트(복합 FK
 * {@code fk_task_dependencies__tasks__predecessor}·{@code …__successor}), 같은 쌍은 하나({@code uq_…}), 순환 금지와 Task 당 100
 * 상한은 application 이 프로젝트 행 잠금 아래에서 판정한다({@link DependencyGraph}·{@link TaskPolicies#MAX_DEPENDENCIES_PER_TASK}).
 */
public record TaskDependency(UUID id, UUID projectId, UUID predecessorTaskId, UUID successorTaskId, DependencyType type,
        UUID createdBy, Instant createdAt) {

    public TaskDependency {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(predecessorTaskId, "predecessorTaskId");
        Objects.requireNonNull(successorTaskId, "successorTaskId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(createdAt, "createdAt");
        if (predecessorTaskId.equals(successorTaskId)) {
            throw new IllegalArgumentException("자기 자신에 의존할 수 없다 (ck_task_dependencies__not_self)");
        }
    }

    /** 순환 판정용 간선. */
    public DependencyGraph.Edge edge() {
        return new DependencyGraph.Edge(predecessorTaskId, successorTaskId);
    }

    /** 이 의존성이 그 Task 의 것인가(선행 또는 후행). */
    public boolean touches(UUID taskId) {
        return predecessorTaskId.equals(taskId) || successorTaskId.equals(taskId);
    }
}
