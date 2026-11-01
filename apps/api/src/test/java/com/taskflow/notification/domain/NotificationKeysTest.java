package com.taskflow.notification.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** dedupe 키 형식(D-073·D-052·D-026, README §17.4-12)과 새 알림의 불변식(DB CHECK 와 같음). */
class NotificationKeysTest {

    private static final UUID TASK = UUID.fromString("0192f1a0-0000-7000-8000-00000000000a");
    private static final UUID OTHER = UUID.fromString("0192f1a0-0000-7000-8000-00000000000b");
    private static final UUID COMMENT = UUID.fromString("0192f1a0-0000-7000-8000-00000000000c");
    private static final Instant NOW = Instant.parse("2026-10-25T03:00:00Z");

    @Test
    void keysFollowTheDecidedFormatPerEvent() {
        assertThat(NotificationKeys.taskAssigned(TASK, OTHER))
                .isEqualTo("task_assigned:0192f1a0-0000-7000-8000-00000000000a:0192f1a0-0000-7000-8000-00000000000b");
        assertThat(NotificationKeys.commented(COMMENT)).isEqualTo("commented:0192f1a0-0000-7000-8000-00000000000c");
        assertThat(NotificationKeys.replied(COMMENT)).isEqualTo("replied:0192f1a0-0000-7000-8000-00000000000c");
        assertThat(NotificationKeys.dueSoon(TASK, LocalDate.of(2026, 10, 27)))
                .isEqualTo("due_soon:0192f1a0-0000-7000-8000-00000000000a:2026-10-27");
        assertThat(NotificationKeys.overdue(TASK, LocalDate.of(2026, 10, 24)))
                .isEqualTo("overdue:0192f1a0-0000-7000-8000-00000000000a:2026-10-24");
        assertThat(NotificationKeys.dueSoon(TASK, LocalDate.of(2026, 10, 27)))
                .as("마감일이 바뀌면 다른 키 — 새 알림").isNotEqualTo(NotificationKeys.dueSoon(TASK, LocalDate.of(2026, 10, 28)));
        assertThat(NotificationKeys.taskAssigned(TASK, OTHER).length()).isLessThanOrEqualTo(NotificationKeys.MAX_LENGTH);
    }

    @Test
    void newNotificationsKeepTheSchemaInvariants() {
        assertThat(notification(NotificationType.TASK_COMMENTED, COMMENT).commentId()).isEqualTo(COMMENT);
        assertThat(notification(NotificationType.TASK_DUE_SOON, null).actorId()).isNull();

        assertThatThrownBy(() -> notification(NotificationType.COMMENT_REPLIED, null))
                .as("댓글 알림에는 댓글이 있다").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> notification(NotificationType.TASK_ASSIGNED, COMMENT))
                .as("댓글 알림이 아니면 댓글이 없다").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NewNotification(UUID.randomUUID(), OTHER, NotificationType.TASK_ASSIGNED, null, TASK,
                TASK, null, " ", NOW)).as("빈 키").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NewNotification(UUID.randomUUID(), OTHER, NotificationType.TASK_ASSIGNED, null, null,
                TASK, null, "k", NOW)).as("Task 알림은 프로젝트가 있다").isInstanceOf(NullPointerException.class);
    }

    private static NewNotification notification(NotificationType type, UUID commentId) {
        return new NewNotification(UUID.randomUUID(), OTHER, type, null, TASK, TASK, commentId, "key", NOW);
    }
}
