package com.taskflow.task.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Task 도메인 규칙 — 완료 시각(D-015), 지연·임박(D-026a), 일정(D-022), 칸반 위치(스키마 명세 §4), 불변식(DB CHECK 와 같음). */
class TaskDomainTest {

    private static final Instant T0 = Instant.parse("2026-10-25T03:00:00Z");
    private static final Instant T1 = Instant.parse("2026-10-26T03:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 25);

    @Test
    void completedAtIsSetOnEnteringDoneKeptBetweenDoneStatusesAndClearedOnLeaving() {
        assertThat(TaskPolicies.completedAt(StatusCategory.NOT_STARTED, null, StatusCategory.DONE, T1)).isEqualTo(T1);
        assertThat(TaskPolicies.completedAt(StatusCategory.DONE, T0, StatusCategory.DONE, T1)).isEqualTo(T0);
        assertThat(TaskPolicies.completedAt(StatusCategory.DONE, T0, StatusCategory.IN_PROGRESS, T1)).isNull();
        assertThat(TaskPolicies.completedAt(StatusCategory.DONE, T0, StatusCategory.CANCELLED, T1))
                .as("취소는 완료가 아니다").isNull();
    }

    @Test
    void overdueAndDueSoonAreExclusiveAndSkipFinishedTasks() {
        int days = 3;
        assertThat(TaskPolicies.isOverdue(TODAY.minusDays(1), StatusCategory.NOT_STARTED, TODAY)).isTrue();
        assertThat(TaskPolicies.isOverdue(TODAY, StatusCategory.NOT_STARTED, TODAY)).isFalse();
        assertThat(TaskPolicies.isDueSoon(TODAY, StatusCategory.IN_PROGRESS, TODAY, days)).isTrue();
        assertThat(TaskPolicies.isDueSoon(TODAY.plusDays(3), StatusCategory.IN_PROGRESS, TODAY, days)).isTrue();
        assertThat(TaskPolicies.isDueSoon(TODAY.plusDays(4), StatusCategory.IN_PROGRESS, TODAY, days)).isFalse();
        assertThat(TaskPolicies.isDueSoon(TODAY.minusDays(1), StatusCategory.IN_PROGRESS, TODAY, days)).isFalse();
        for (StatusCategory finished : new StatusCategory[] {StatusCategory.DONE, StatusCategory.CANCELLED}) {
            assertThat(TaskPolicies.isOverdue(TODAY.minusDays(1), finished, TODAY)).isFalse();
            assertThat(TaskPolicies.isDueSoon(TODAY, finished, TODAY, days)).isFalse();
        }
        assertThat(TaskPolicies.isOverdue(null, StatusCategory.NOT_STARTED, TODAY)).isFalse();
        assertThat(TaskPolicies.isDueSoon(null, StatusCategory.NOT_STARTED, TODAY, days)).isFalse();
        for (int offset = -5; offset <= 5; offset++) {
            LocalDate due = TODAY.plusDays(offset);
            assertThat(TaskPolicies.isOverdue(due, StatusCategory.NOT_STARTED, TODAY)
                    && TaskPolicies.isDueSoon(due, StatusCategory.NOT_STARTED, TODAY, days)).isFalse();
        }
    }

    @Test
    void scheduleAllowsTheSameDayButNotAReversedRange() {
        TaskPolicies.requireValidSchedule(TODAY, TODAY);
        TaskPolicies.requireValidSchedule(null, TODAY);
        TaskPolicies.requireValidSchedule(TODAY, null);
        assertThatThrownBy(() -> TaskPolicies.requireValidSchedule(TODAY.plusDays(1), TODAY))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.INVALID_SCHEDULE));
    }

    @Test
    void positionsAreAppendedWithAGap() {
        assertThat(TaskPolicies.nextPosition(null)).isEqualTo(65_536L);
        assertThat(TaskPolicies.nextPosition(65_536L)).isEqualTo(131_072L);
        assertThat(TaskPolicies.nextPosition(-65_536L)).isZero();
    }

    @Test
    void wbsPositionsGoToTheEndOfTheSiblingGroup() {
        // D-130: 맨 뒤 = 형제(보관 포함)의 최댓값 + 65,536, 형제가 없으면 65,536 — 같은 값·음수 형제도 합법이다.
        assertThat(TaskPolicies.nextWbsPosition(null)).isEqualTo(65_536L);
        assertThat(TaskPolicies.nextWbsPosition(3 * 65_536L)).isEqualTo(4 * 65_536L);
        assertThat(TaskPolicies.nextWbsPosition(-65_536L)).isZero();
        assertThatThrownBy(() -> TaskPolicies.nextWbsPosition(Long.MAX_VALUE)).isInstanceOf(ArithmeticException.class);
    }

    @Test
    void moveTaskPlacesBetweenNeighboursOrAsksForARenumber() {
        // D-130 (WBS-05): 빈 묶음 65,536 · 맨 앞 = 첫 형제 − 65,536 · 맨 뒤 = 마지막 + 65,536 · 가운데 값(내림)
        assertThat(TaskPolicies.wbsPositionBetween(null, null)).hasValue(65_536L);
        assertThat(TaskPolicies.wbsPositionBetween(null, 65_536L)).hasValue(0L);
        assertThat(TaskPolicies.wbsPositionBetween(null, -65_536L)).hasValue(-131_072L);
        assertThat(TaskPolicies.wbsPositionBetween(3 * 65_536L, null)).hasValue(4 * 65_536L);
        assertThat(TaskPolicies.wbsPositionBetween(65_536L, 131_072L)).hasValue(98_304L);
        assertThat(TaskPolicies.wbsPositionBetween(10L, 13L)).as("내림").hasValue(11L);
        assertThat(TaskPolicies.wbsPositionBetween(-13L, -10L)).as("음수도 내림 쪽 — 앞 + 간격/2").hasValue(-12L);
        assertThat(TaskPolicies.wbsPositionBetween(10L, 12L)).hasValue(11L);
        // 간격 0·1(같은 값 포함) → 다시 매기기
        assertThat(TaskPolicies.wbsPositionBetween(10L, 11L)).isEmpty();
        assertThat(TaskPolicies.wbsPositionBetween(10L, 10L)).isEmpty();
        // 범위(±2^53−1) 끝 → 다시 매기기(CHECK 를 넘지 않는다)
        long max = TaskPolicies.MAX_WBS_POSITION;
        assertThat(max).isEqualTo(9_007_199_254_740_991L);
        assertThat(TaskPolicies.wbsPositionBetween(max - 65_536L, null)).hasValue(max);
        assertThat(TaskPolicies.wbsPositionBetween(max - 65_535L, null)).isEmpty();
        assertThat(TaskPolicies.wbsPositionBetween(null, -max + 65_536L)).hasValue(-max);
        assertThat(TaskPolicies.wbsPositionBetween(null, -max + 65_535L)).isEmpty();
        assertThatThrownBy(() -> TaskPolicies.wbsPositionBetween(11L, 10L)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void priorityRankFollowsTheContractOrder() {
        assertThat(Arrays.stream(Priority.values()).map(Priority::rank)).containsExactly(0, 1, 2, 3, 4);
        assertThat(Priority.DEFAULT).isEqualTo(Priority.NONE);
        assertThat(Priority.URGENT.rank()).isGreaterThan(Priority.HIGH.rank());
    }

    @Test
    void taskInvariantsMirrorTheDatabaseChecks() {
        Task task = task(StatusCategory.NOT_STARTED, null);
        assertThatThrownBy(() -> task(StatusCategory.NOT_STARTED, T0)).as("DONE 이 아닌데 completedAt")
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> task(StatusCategory.DONE, null)).as("DONE 인데 completedAt 없음")
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Task(task.id(), task.projectId(), null, task.statusId(), StatusCategory.NOT_STARTED,
                "t", null, null, Priority.NONE, null, null, 1, 65_536, null, T0, null, false, task.createdBy(), 0, T0, T0))
                .as("archivedAt 만").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> task.archive(UUID.randomUUID(), T0, true)).as("최상위 Task 는 부모 경유 보관 불가")
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> task.withParent(task.id(), 65_536)).as("자기 자신이 부모")
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> task.withSchedule(TODAY.plusDays(1), TODAY)).isInstanceOf(IllegalArgumentException.class);

        UUID parentId = UUID.randomUUID();
        Task child = task.withParent(parentId, 3 * 65_536L);
        assertThat(child.parentTaskId()).isEqualTo(parentId);
        assertThat(child.wbsPosition()).as("새 형제 묶음의 맨 뒤 — 부모 변경이 함께 쓴다(D-130)").isEqualTo(3 * 65_536L);
        assertThat(child.position()).as("칸반 position 은 그대로").isEqualTo(task.position());
        assertThat(child.isSubtask()).isTrue();
        Task archived = child.archive(UUID.randomUUID(), T0, true);
        assertThat(archived.archived()).isTrue();
        assertThat(archived.restore()).isEqualTo(child);
    }

    @Test
    void movingToAnotherStatusUpdatesTheCategoryCopyCompletionAndPosition() {
        Task task = task(StatusCategory.NOT_STARTED, null);
        assertThat(task.movedTo(task.statusId(), StatusCategory.NOT_STARTED, 999, T1)).isSameAs(task);
        UUID done = UUID.randomUUID();
        Task finished = task.movedTo(done, StatusCategory.DONE, 131_072, T1);
        assertThat(finished.statusId()).isEqualTo(done);
        assertThat(finished.statusCategory()).isEqualTo(StatusCategory.DONE);
        assertThat(finished.completedAt()).isEqualTo(T1);
        assertThat(finished.position()).isEqualTo(131_072);
        Task reopened = finished.movedTo(UUID.randomUUID(), StatusCategory.IN_PROGRESS, 65_536, T1);
        assertThat(reopened.completedAt()).isNull();
    }

    @Test
    void activityInvariantsMirrorTheDatabaseChecks() {
        UUID id = UUID.randomUUID();
        UUID project = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        new TaskActivity(id, project, taskId, null, TaskActivityType.CREATED, null, null, TaskActivityCause.USER, null,
                null, T0);
        new TaskActivity(id, project, taskId, null, TaskActivityType.UPDATED, TaskActivityField.TITLE, null,
                TaskActivityCause.USER, "a", "b", T0);
        assertThatThrownBy(() -> new TaskActivity(id, project, taskId, null, TaskActivityType.UPDATED, null, null,
                TaskActivityCause.USER, null, null, T0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TaskActivity(id, project, taskId, null, TaskActivityType.ARCHIVED,
                TaskActivityField.TITLE, null, TaskActivityCause.USER, null, null, T0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TaskActivity(id, project, taskId, null, TaskActivityType.UPDATED,
                TaskActivityField.DESCRIPTION, null, TaskActivityCause.USER, "본문", null, T0))
                .as("설명 변경은 값 없이(D-044)").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TaskActivity(id, project, taskId, null, TaskActivityType.UPDATED,
                TaskActivityField.CUSTOM_FIELD, null, TaskActivityCause.USER, null, null, T0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TaskActivity(id, project, taskId, null, TaskActivityType.UPDATED,
                TaskActivityField.TITLE, UUID.randomUUID(), TaskActivityCause.USER, null, null, T0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Task task(StatusCategory category, Instant completedAt) {
        return new Task(UUID.randomUUID(), UUID.randomUUID(), null, UUID.randomUUID(), category, "제목", null, null,
                Priority.NONE, null, null, 65_536, 65_536, completedAt, null, null, false, UUID.randomUUID(), 0, T0, T0);
    }
}
