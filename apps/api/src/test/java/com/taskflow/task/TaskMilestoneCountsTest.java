package com.taskflow.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.taskflow.task.application.TaskMilestoneCounts;
import org.junit.jupiter.api.Test;

/**
 * 계약 {@code TaskCounts} 의 계산(task 공개 API {@link TaskMilestoneCounts} — D-064) — {@code total} = 네 카테고리의 합, 진행률 =
 * {@code done ÷ (total − cancelled)}(0~1), 분모 0 이면 null(A-08). TS-07 의 시드 오라클과 같은 값.
 */
class TaskMilestoneCountsTest {

    @Test
    void progressSeparatesDoneFromCancelled() {
        assertThat(TaskMilestoneCounts.of(0, 2, 2, 1, 0, 0).progress()).as("AC-125 — DONE 2·CANCELLED 1·진행 중 2")
                .isEqualTo(0.5);
        assertThat(TaskMilestoneCounts.of(0, 2, 1, 1, 0, 0).progress()).as("DONE 1·CANCELLED 1·진행 중 2")
                .isCloseTo(1.0 / 3, within(1e-9));
        assertThat(TaskMilestoneCounts.of(3, 2, 3, 0, 0, 0).progress()).isEqualTo(0.375);
        assertThat(TaskMilestoneCounts.of(0, 0, 4, 0, 0, 0).progress()).isEqualTo(1.0);
        assertThat(TaskMilestoneCounts.of(5, 0, 0, 0, 0, 0).progress()).isEqualTo(0.0);
    }

    @Test
    void progressIsNullWhenTheDenominatorIsZero() {
        assertThat(TaskMilestoneCounts.NONE.progress()).isNull();
        assertThat(TaskMilestoneCounts.NONE.total()).isZero();
        TaskMilestoneCounts allCancelled = TaskMilestoneCounts.of(0, 0, 0, 3, 0, 0);
        assertThat(allCancelled.total()).isEqualTo(3);
        assertThat(allCancelled.progress()).isNull();
    }

    @Test
    void totalIsTheSumOfTheFourCategories() {
        TaskMilestoneCounts counts = TaskMilestoneCounts.of(1, 2, 3, 4, 1, 1);
        assertThat(counts.total()).isEqualTo(10);
        assertThatThrownBy(() -> new TaskMilestoneCounts(9, 1, 2, 3, 4, 0, 0, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TaskMilestoneCounts.of(-1, 0, 0, 0, 0, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
