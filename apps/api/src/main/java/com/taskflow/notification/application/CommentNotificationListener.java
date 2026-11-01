package com.taskflow.notification.application;

import com.taskflow.collaboration.application.event.CommentCreated;
import com.taskflow.notification.application.port.NotificationRepository;
import com.taskflow.notification.domain.NewNotification;
import com.taskflow.notification.domain.NotificationKeys;
import com.taskflow.notification.domain.NotificationType;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.task.application.TaskNotificationQueries;
import com.taskflow.task.application.TaskNotificationQueries.TaskAudience;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 댓글 알림 — collaboration 의 {@link CommentCreated}(댓글 INSERT 직후 발행)를 구독한다(ADR-012 §3.2·§3.3, overview §4.3 T7). 발행자
 * 트랜잭션에 {@code MANDATORY} 로 합류한다(AR-11·E3) — 댓글과 알림이 함께 커밋·롤백된다(D-026).
 *
 * <p>수신자 규칙(ADR-012 §3.3 — 요구사항 A-26, 계약 {@code NotificationType}): <b>한 사건에 수신자당 하나</b>, {@code COMMENT_REPLIED} 우선.
 * <ol>
 *   <li>대댓글이면 부모 댓글 작성자에게 {@code COMMENT_REPLIED}(키 {@code replied:<commentId>}) — 행위자 본인이면(자기 댓글에 답글) 없음.</li>
 *   <li>Task 의 담당자 + 참여자(겹치면 한 사람)에게 {@code TASK_COMMENTED}(키 {@code commented:<commentId>}) — 행위자 본인과 1에서
 *       {@code COMMENT_REPLIED} 를 받은 사람은 뺀다.</li>
 * </ol>
 * 수신자가 없거나 모두 빠지는 정상 상황에서는 아무것도 하지 않는다(예외 없음 — 예외는 댓글 작성 전체를 롤백한다, E5). 같은 사건을 두 번
 * 처리해도 키가 같아 수신자당 한 건이다. 생성 시 권한 검사는 하지 않는다 — 볼 수 있는지는 조회 때 거른다(ADR-012 §3.3). 모든 행은 한
 * 문장으로 넣는다(참여자 상한 50 — D-047 이 행 수를 묶는다).
 */
@Component
public class CommentNotificationListener {

    private final NotificationRepository notifications;
    private final TaskNotificationQueries tasks;
    private final IdGenerator idGenerator;
    private final Clock clock;

    CommentNotificationListener(NotificationRepository notifications, TaskNotificationQueries tasks,
            IdGenerator idGenerator, Clock clock) {
        this.notifications = notifications;
        this.tasks = tasks;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onCommentCreated(CommentCreated event) {
        UUID actor = event.authorId();
        Instant now = clock.instant();
        List<NewNotification> rows = new ArrayList<>();
        UUID repliedTo = null;
        if (event.parentAuthorId() != null && !event.parentAuthorId().equals(actor)) {
            repliedTo = event.parentAuthorId();
            rows.add(notification(repliedTo, NotificationType.COMMENT_REPLIED, event,
                    NotificationKeys.replied(event.commentId()), now));
        }
        Set<UUID> audience = tasks.audience(event.projectId(), event.taskId()).map(TaskAudience::members)
                .orElse(Set.of());
        for (UUID member : audience) {
            if (member.equals(actor) || member.equals(repliedTo)) {
                continue;
            }
            rows.add(notification(member, NotificationType.TASK_COMMENTED, event,
                    NotificationKeys.commented(event.commentId()), now));
        }
        if (!rows.isEmpty()) {
            notifications.insertIgnoringDuplicates(rows);
        }
    }

    private NewNotification notification(UUID recipient, NotificationType type, CommentCreated event, String key,
            Instant now) {
        return new NewNotification(idGenerator.newId(), recipient, type, event.authorId(), event.projectId(),
                event.taskId(), event.commentId(), key, now);
    }
}
