package com.taskflow.task.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.task.application.TaskViews.TaskFilter;
import com.taskflow.task.application.port.TaskQueryRepository.TaskScope;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 조회 범위 {@link TaskScope} 의 {@code rootTaskId} 가드(WBS-08 리뷰 R4) — {@code subtreeTaskIds = null} 은 "제한 없음"이라
 * {@code rootTaskId} 가 있는 필터와 함께 오면 하위 트리 조건이 조용히 빠진다. 그런 범위는 만들 수 없고, 하위 트리 집합(비어 있어도 —
 * "결과 없음")을 주면 만들 수 있다.
 */
class TaskScopeTest {

    private static final UUID PROJECT = UUID.fromString("0192f1a0-0000-7000-8000-000000000001");
    private static final UUID ROOT = UUID.fromString("0192f1a0-0000-7000-8000-000000000002");

    private static TaskFilter filter(UUID rootTaskId) {
        return TaskFilter.ofView(null, false, null, null, null, rootTaskId, false);
    }

    @Test
    void aRootTaskIdWithoutItsSubtreeIsRejected() {
        assertThatThrownBy(() -> new TaskScope(PROJECT, filter(ROOT), null))
                .as("3인자 생성자 — subtreeTaskIds 가 null").isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("rootTaskId");
        assertThatThrownBy(() -> new TaskScope(PROJECT, filter(ROOT), Set.of(ROOT), null))
                .as("마일스톤 집합이 있어도").isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aRootTaskIdWithASubtreeSetIsAcceptedEvenWhenTheSetIsEmpty() {
        assertThat(new TaskScope(PROJECT, filter(ROOT), null, Set.of(ROOT)).subtreeTaskIds()).containsExactly(ROOT);
        assertThat(new TaskScope(PROJECT, filter(ROOT), null, Set.of()).subtreeTaskIds())
                .as("없는·다른 프로젝트의 rootTaskId — 빈 집합(결과 없음)").isEmpty();
    }

    @Test
    void withoutARootTaskIdTheSubtreeMayBeNull() {
        TaskScope scope = new TaskScope(PROJECT, filter(null), null);
        assertThat(scope.subtreeTaskIds()).as("제한 없음").isNull();
        assertThat(new TaskScope(PROJECT, filter(null), Set.of(ROOT), null).onlyTaskIds()).containsExactly(ROOT);
    }
}
