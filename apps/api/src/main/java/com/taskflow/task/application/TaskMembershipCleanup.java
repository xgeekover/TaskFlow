package com.taskflow.task.application;

import com.taskflow.customfield.application.CustomFieldValueService;
import com.taskflow.customfield.application.CustomFieldValueService.ValueChange;
import com.taskflow.project.application.event.ProjectMemberRemoving;
import com.taskflow.project.application.event.ProjectMemberRoleChanged;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.task.application.TaskViews.UserRef;
import com.taskflow.task.application.event.TaskAssigneeChanged;
import com.taskflow.task.application.port.TaskRepository;
import com.taskflow.task.domain.Task;
import com.taskflow.task.domain.TaskActivityCause;
import com.taskflow.task.domain.TaskActivityField;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 프로젝트 구성원 변화에 따른 Task 정리 — project 의 동기 이벤트를 구독한다(overview §4.3 T3·T6, AR-11: 발행자 트랜잭션에
 * {@code MANDATORY} 로 합류, 예외는 원 요청 전체를 롤백한다).
 *
 * <ul>
 *   <li>{@link ProjectMemberRemoving}(멤버십 삭제 <b>직전</b>) — 그 사람의 ① 담당 해제 ② 참여 삭제 ③ USER 필드 값 삭제(customfield)를
 *       <b>보관된 Task 포함</b> 한다(D-019a·D-041 P-03 — 복합 FK {@code tasks(project_id, assignee_id)}·
 *       {@code task_participants(project_id, user_id)} → {@code project_members} 는 보관 여부를 모르므로, 빠뜨리면 멤버십 삭제가 FK
 *       1451 로 실패한다). 바뀐 Task 마다 {@code version} 을 한 번 올리고 활동 이력 {@code cause = MEMBER_REMOVED}, 행위자는 제거한
 *       사람이다.</li>
 *   <li>{@link ProjectMemberRoleChanged} 가 VIEWER 로 — 그 사람이 담당자인 Task(보관 포함)의 담당 해제, 활동 이력
 *       {@code cause = ROLE_CHANGED}(D-044 — VIEWER 는 담당자가 될 수 없다, D-020). 다른 전환은 아무것도 하지 않는다.</li>
 * </ul>
 * 보관된 Task 를 바꾸는 이 시스템 경로는 {@code TASK_ARCHIVED} 검사의 예외다(스키마 명세 §2.16 비고). 발행자가 프로젝트 행을
 * {@code FOR UPDATE} 로 쥐고 있어(모든 Task 쓰기는 그 행을 공유 잠금한다) 바꾸는 Task 행에 경쟁이 없다 — 그래도 Task 행은
 * {@code id} 오름차순으로 잠근 뒤 바꾼다. 여러 깊이의 Task 를 한 문장({@code lockByIds})에 담아도 되는 것도 같은 이유다(D-133 면제 —
 * 호출자 표는 {@code TaskHierarchyLocks}).
 *
 * <p>담당 해제마다 {@link TaskAssigneeChanged}({@code newAssigneeId = null}, 행위자 = 연쇄를 일으킨 사람)를 발행한다 — 담당자가 바뀐
 * 모든 쓰기에서 같은 사실을 알리게(P6-T03). 새 담당자가 없으므로 알림은 생기지 않는다(notification 리스너가 거른다).
 */
@Component
public class TaskMembershipCleanup {

    private final TaskRepository tasks;
    private final TaskActivityRecorder activities;
    private final CustomFieldValueService customFields;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public TaskMembershipCleanup(TaskRepository tasks, TaskActivityRecorder activities,
            CustomFieldValueService customFields, ApplicationEventPublisher events, Clock clock) {
        this.tasks = tasks;
        this.activities = activities;
        this.customFields = customFields;
        this.events = events;
        this.clock = clock;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onProjectMemberRemoving(ProjectMemberRemoving event) {
        UUID projectId = event.projectId();
        UUID userId = event.userId();
        Set<UUID> assigned = new TreeSet<>(tasks.taskIdsAssignedTo(projectId, userId));
        Set<UUID> participating = new TreeSet<>(tasks.taskIdsParticipatedBy(projectId, userId));
        List<ValueChange> valueChanges = customFields.clearUserValues(projectId, userId);
        Set<UUID> affected = new TreeSet<>(assigned);
        affected.addAll(participating);
        valueChanges.forEach(change -> affected.add(change.taskId()));
        if (affected.isEmpty()) {
            return;
        }
        Instant now = clock.instant();
        String displayName = tasks.displayNames(List.of(userId)).get(userId);
        for (Task task : tasks.lockByIds(projectId, affected)) {
            Task next = userId.equals(task.assigneeId()) ? task.withAssignee(null) : task;
            List<UserRef> participantsBefore = List.of();
            boolean participationRemoved = participating.contains(task.id());
            if (participationRemoved) {
                participantsBefore = tasks.participants(projectId, task.id());
                tasks.removeParticipants(projectId, task.id(), List.of(userId));
            }
            if (!tasks.update(next, task.version(), now)) {
                throw new IllegalStateException("잠근 Task 의 version 이 바뀌었다: " + task.id());
            }
            if (next != task) {
                UUID activityId = activities.updated(next, TaskActivityField.ASSIGNEE,
                        TaskActivityRecorder.user(userId, displayName), null, event.actorId(),
                        TaskActivityCause.MEMBER_REMOVED, now);
                events.publishEvent(new TaskAssigneeChanged(task.id(), projectId, userId, null, event.actorId(),
                        task.version() + 1, activityId));
            }
            if (participationRemoved) {
                List<UserRef> participantsAfter = new ArrayList<>(participantsBefore);
                participantsAfter.removeIf(participant -> participant.id().equals(userId));
                activities.updated(next, TaskActivityField.PARTICIPANTS, TaskActivityRecorder.users(participantsBefore),
                        TaskActivityRecorder.users(participantsAfter), event.actorId(),
                        TaskActivityCause.MEMBER_REMOVED, now);
            }
            for (ValueChange change : valueChanges) {
                if (Objects.equals(change.taskId(), task.id())) {
                    activities.customFieldUpdated(next, change.fieldId(), change.oldSnapshot(), change.newSnapshot(),
                            event.actorId(), TaskActivityCause.MEMBER_REMOVED, now);
                }
            }
        }
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onProjectMemberRoleChanged(ProjectMemberRoleChanged event) {
        if (event.newRole() != ProjectRole.VIEWER) {
            return;
        }
        List<UUID> assigned = tasks.taskIdsAssignedTo(event.projectId(), event.userId());
        if (assigned.isEmpty()) {
            return;
        }
        Instant now = clock.instant();
        Map<UUID, String> names = tasks.displayNames(List.of(event.userId()));
        for (Task task : tasks.lockByIds(event.projectId(), assigned)) {
            if (!event.userId().equals(task.assigneeId())) {
                continue;
            }
            Task next = task.withAssignee(null);
            if (!tasks.update(next, task.version(), now)) {
                throw new IllegalStateException("잠근 Task 의 version 이 바뀌었다: " + task.id());
            }
            UUID activityId = activities.updated(next, TaskActivityField.ASSIGNEE,
                    TaskActivityRecorder.user(event.userId(), names.get(event.userId())), null, event.actorId(),
                    TaskActivityCause.ROLE_CHANGED, now);
            events.publishEvent(new TaskAssigneeChanged(task.id(), event.projectId(), event.userId(), null,
                    event.actorId(), task.version() + 1, activityId));
        }
    }
}
