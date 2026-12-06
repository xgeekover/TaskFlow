package com.taskflow.task.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.task.application.port.TaskRepository;
import com.taskflow.task.application.port.TaskRepository.StatusSnapshot;
import com.taskflow.task.domain.Task;
import com.taskflow.task.domain.TaskActivityCause;
import com.taskflow.task.domain.TaskActivityField;
import com.taskflow.task.domain.TaskPolicies;
import com.taskflow.workflow.application.event.WorkflowStatusArchiving;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 상태 보관에 따른 Task 이동 — workflow 의 동기 이벤트 {@link WorkflowStatusArchiving} 을 구독한다(overview §4.1 T5·§4.3, AR-11:
 * 발행자 트랜잭션에 {@code MANDATORY} 로 합류, 예외는 보관 전체를 롤백한다).
 *
 * <p>그 상태의 <b>보관되지 않은</b> Task 를 대체 상태로 옮긴다(계약 {@code archiveWorkflowStatus}, D-015·D-046) — 전환 규칙은 적용하지
 * 않는다. Task 마다 카테고리 사본·{@code completedAt}(DONE 으로 들어가면 지금, DONE 끼리는 처음 완료 시각, DONE 에서 나가면 null —
 * D-015)·대체 상태 열의 끝 위치(원래 열 안 순서대로)를 바꾸고 {@code version} 을 한 번 올리며, 활동 이력 {@code UPDATED}/{@code STATUS}
 * ({@code cause = STATUS_ARCHIVED}, 행위자 = 보관한 사람)을 남긴다. <b>보관된 Task 는 건드리지 않는다</b> — 원래 상태를 그대로 가리키고
 * 복원 때 기본 상태로 옮겨진다({@code TaskService.restore}). 이 이동은 날짜도 부모도 바꾸지 않으므로 요약 날짜 집계({@code TaskRollups} —
 * D-129)를 부르지 않는다(상태·진척은 요약 날짜의 입력이 아니다).
 *
 * <p>잠금: 발행자가 프로젝트 행과 그 상태 행을 배타 잠금했다(모든 Task 쓰기는 프로젝트 행을 공유 잠금한다) — 옮길 Task 집합이 그 사이
 * 바뀌지 않는다. 그래도 Task 행은 기본 키 범위만 {@code id} 오름차순으로 잠근 뒤({@code lockByIds} — ADR-011 §3.4 ④) 잠긴 값으로 다시
 * 거른다. 상태 행(발행자) → Task 행 순서라 상태를 지정하는 쓰기(상태 행 공유 잠금 → Task 행)와 교착하지 않는다. 여러 깊이의 Task 를
 * 한 문장에 담아도 되는 것도 같은 이유다 — 프로젝트 행 배타 잠금 아래에서는 다른 Task 쓰기(보관 연쇄 포함)가 돌지 않는다(D-133 면제,
 * 호출자 표는 {@code TaskHierarchyLocks}).
 */
@Component
public class TaskStatusArchivingHandler {

    private final TaskRepository tasks;
    private final TaskActivityRecorder activities;
    private final Clock clock;

    public TaskStatusArchivingHandler(TaskRepository tasks, TaskActivityRecorder activities, Clock clock) {
        this.tasks = tasks;
        this.activities = activities;
        this.clock = clock;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onWorkflowStatusArchiving(WorkflowStatusArchiving event) {
        UUID projectId = event.projectId();
        UUID archivedId = event.statusId();
        List<UUID> affected = tasks.activeTaskIdsInStatus(projectId, archivedId);
        if (affected.isEmpty()) {
            return;
        }
        if (event.replacementStatusId() == null) {
            // 발행자가 판정한다(STATUS_REPLACEMENT_REQUIRED) — 남은 Task 를 보관된 상태에 두고 커밋하지 않게 한 번 더 거부한다(E4 veto).
            throw new DomainException(ErrorCode.STATUS_REPLACEMENT_REQUIRED,
                    ErrorCode.STATUS_REPLACEMENT_REQUIRED.defaultDetail());
        }
        Map<UUID, StatusSnapshot> statuses = tasks.statuses(projectId, List.of(archivedId, event.replacementStatusId()));
        StatusSnapshot from = statuses.get(archivedId);
        StatusSnapshot to = statuses.get(event.replacementStatusId());
        if (from == null || to == null || to.archived()) {
            throw new IllegalStateException("대체 상태는 같은 프로젝트의 활성 상태여야 한다(발행자가 판정): " + event);
        }

        List<Task> moving = tasks.lockByIds(projectId, affected).stream()
                .filter(task -> task.statusId().equals(archivedId) && !task.archived())
                .sorted(Comparator.comparingLong(Task::position).thenComparing(Task::id))
                .toList();
        Instant now = clock.instant();
        OptionalLong max = tasks.maxPosition(projectId, to.id());
        Long position = max.isPresent() ? max.getAsLong() : null;
        Object oldValue = TaskActivityRecorder.status(from.id(), from.category(), from.nameKo(), from.nameEn());
        Object newValue = TaskActivityRecorder.status(to.id(), to.category(), to.nameKo(), to.nameEn());
        for (Task task : moving) {
            position = TaskPolicies.nextPosition(position);
            Task moved = task.movedTo(to.id(), to.category(), position, now);
            if (!tasks.update(moved, task.version(), now)) {
                throw new IllegalStateException("잠근 Task 의 version 이 바뀌었다: " + task.id());
            }
            activities.updated(moved, TaskActivityField.STATUS, oldValue, newValue, event.actorId(),
                    TaskActivityCause.STATUS_ARCHIVED, now);
        }
    }
}
