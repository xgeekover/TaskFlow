package com.taskflow.notification.application;

import com.taskflow.notification.application.port.NotificationRepository;
import com.taskflow.notification.domain.NewNotification;
import com.taskflow.notification.domain.NotificationKeys;
import com.taskflow.notification.domain.NotificationType;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.task.application.event.TaskAssigneeChanged;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 배정 알림 — task 의 {@link TaskAssigneeChanged} 를 구독해 새 담당자에게 {@code TASK_ASSIGNED} 를 만든다(ADR-012 §3.2·§3.3·§3.5,
 * overview §4.3 T7). 발행자 트랜잭션에 {@code MANDATORY} 로 합류한다(AR-11·E3) — Task 쓰기·활동 이력·알림이 함께 커밋·롤백된다(D-026).
 *
 * <p>새 담당자가 없거나(해제 — 구성원 제거·강등 연쇄 포함) 행위자 본인이면(자기 배정 — D-026) 아무것도 하지 않는다. 이 정상 상황에서는
 * 예외를 던지지 않는다(예외는 원 쓰기 전체를 롤백한다 — E5). 같은 사건(같은 배정 활동 행)을 두 번 처리해도 dedupe 키
 * {@code task_assigned:<taskId>:<activityId>}(D-052·D-073) 때문에 한 건이다. 생성 시 권한 검사는 하지 않는다 — 담당자는 복합 FK 로
 * 구성원이 보장되고, 볼 수 있는지는 조회 때 거른다(ADR-012 §3.3).
 */
@Component
public class AssignmentNotificationListener {

    private final NotificationRepository notifications;
    private final IdGenerator idGenerator;
    private final Clock clock;

    AssignmentNotificationListener(NotificationRepository notifications, IdGenerator idGenerator, Clock clock) {
        this.notifications = notifications;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onTaskAssigneeChanged(TaskAssigneeChanged event) {
        UUID recipient = event.newAssigneeId();
        if (recipient == null || recipient.equals(event.actorId())) {
            return;
        }
        notifications.insertIgnoringDuplicates(List.of(new NewNotification(idGenerator.newId(), recipient,
                NotificationType.TASK_ASSIGNED, event.actorId(), event.projectId(), event.taskId(), null,
                NotificationKeys.taskAssigned(event.taskId(), event.activityId()), clock.instant())));
    }
}
