package com.taskflow.task.application.event;

import java.util.Objects;
import java.util.UUID;

/**
 * Task 의 주 담당자({@code tasks.assignee_id})가 바뀌었다 — Task 쓰기와 그 배정의 활동 이력 행을 남긴 <b>직후</b> 같은 트랜잭션에서
 * 발행된다(overview §4.3 이벤트 표·E4 — 생성형 사실은 쓰기 뒤에, D-026 — 원 변경과 알림이 함께 커밋·롤백). 담당자가 실제로 바뀐 모든
 * 쓰기에서 발행한다:
 * <ul>
 *   <li>생성의 담당자 지정 — {@code previousAssigneeId = null}, {@code activityId} = {@code CREATED} 활동 행(생성은 배정을 따로 기록하지
 *       않는다 — 그 사건의 원천이 생성 행이다).</li>
 *   <li>수정({@code updateTask})의 담당자 변경 — 해제({@code newAssigneeId = null}) 포함, {@code activityId} = {@code UPDATED}/
 *       {@code ASSIGNEE} 활동 행.</li>
 *   <li>시스템 연쇄 해제(구성원 제거 {@code MEMBER_REMOVED}·VIEWER 강등 {@code ROLE_CHANGED}) — {@code newAssigneeId = null},
 *       {@code actorId} = 연쇄를 일으킨 사람.</li>
 * </ul>
 *
 * <p>구독(notification — P6-T03 {@code AssignmentNotificationListener}): 새 담당자가 있고 행위자 본인이 아니면 {@code TASK_ASSIGNED}
 * (ADR-012 §3.3), dedupe 키 {@code task_assigned:<taskId>:<activityId>}(D-052·D-073 — 배정 활동 행이 사건의 원천이라 같은 사건의 중복
 * 처리만 막고, 해제 뒤 재배정은 새 알림). 새 담당자가 없는 사건(해제)은 아무것도 하지 않는다. 리스너는 {@code @EventListener} +
 * {@code @Transactional(propagation = MANDATORY)}(AR-11) — 예외는 원 쓰기 전체를 롤백한다(E5).
 *
 * @param previousAssigneeId 바뀌기 전 담당자(없었으면 null)
 * @param newAssigneeId      바뀐 뒤 담당자(해제면 null) — {@code previousAssigneeId} 와 다르다
 * @param actorId            행위자 — 요청한 사용자, 연쇄 변경이면 그 연쇄를 일으킨 사용자
 * @param taskVersion        바뀐 뒤 Task 의 {@code version}
 * @param activityId         이 배정을 기록한 활동 이력 행({@code task_activities.id})
 */
public record TaskAssigneeChanged(UUID taskId, UUID projectId, UUID previousAssigneeId, UUID newAssigneeId,
        UUID actorId, long taskVersion, UUID activityId) {

    public TaskAssigneeChanged {
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(activityId, "activityId");
        if (Objects.equals(previousAssigneeId, newAssigneeId)) {
            throw new IllegalArgumentException("담당자가 바뀌지 않았다: " + newAssigneeId);
        }
        if (taskVersion < 0) {
            throw new IllegalArgumentException("taskVersion ≥ 0: " + taskVersion);
        }
    }
}
