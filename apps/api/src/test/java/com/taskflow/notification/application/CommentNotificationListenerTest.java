package com.taskflow.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.taskflow.collaboration.application.event.CommentCreated;
import com.taskflow.notification.application.port.NotificationRepository;
import com.taskflow.notification.domain.NewNotification;
import com.taskflow.notification.domain.NotificationType;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.task.application.TaskNotificationQueries;
import com.taskflow.task.application.TaskNotificationQueries.TaskAudience;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 댓글 알림 수신자 규칙 (ADR-012 §3.3 — A-26, 계약 {@code NotificationType}): 한 사건에 수신자당 하나, {@code COMMENT_REPLIED} 우선, 행위자
 * 제외, 수신자 없음은 조용히 끝(예외 없음). 실제 트랜잭션·DB 로 같은 규칙을 보는 것은 {@code NotificationCommentIntegrationTest}.
 */
class CommentNotificationListenerTest {

    private static final UUID TASK = id(1);
    private static final UUID PROJECT = id(2);
    private static final UUID COMMENT = id(3);
    private static final UUID PARENT = id(4);
    private static final UUID AUTHOR = id(10);
    private static final UUID ASSIGNEE = id(11);
    private static final UUID PARTICIPANT = id(12);
    private static final UUID PARENT_AUTHOR = id(13);

    private final NotificationRepository repository = mock(NotificationRepository.class);
    private final TaskNotificationQueries tasks = mock(TaskNotificationQueries.class);
    private final CommentNotificationListener listener = new CommentNotificationListener(repository, tasks,
            new SequenceIds(), Clock.fixed(Instant.parse("2026-10-25T03:00:00Z"), ZoneOffset.UTC));

    @Test
    void topLevelCommentNotifiesAssigneeAndParticipantsExceptTheAuthor() {
        audience(ASSIGNEE, PARTICIPANT, AUTHOR);

        Map<UUID, NotificationType> sent = handle(new CommentCreated(COMMENT, TASK, PROJECT, AUTHOR, null, null));

        assertThat(sent).containsExactlyInAnyOrderEntriesOf(Map.of(ASSIGNEE, NotificationType.TASK_COMMENTED,
                PARTICIPANT, NotificationType.TASK_COMMENTED));
    }

    @Test
    void replyGivesTheParentAuthorOnlyCommentRepliedEvenIfAlsoAParticipant() {
        audience(ASSIGNEE, PARENT_AUTHOR, PARTICIPANT);

        Map<UUID, NotificationType> sent = handle(reply(AUTHOR, PARENT_AUTHOR));

        assertThat(sent).containsExactlyInAnyOrderEntriesOf(Map.of(PARENT_AUTHOR, NotificationType.COMMENT_REPLIED,
                ASSIGNEE, NotificationType.TASK_COMMENTED, PARTICIPANT, NotificationType.TASK_COMMENTED));
    }

    @Test
    void replyToOwnCommentNotifiesOnlyOthers() {
        audience(AUTHOR, PARTICIPANT);

        Map<UUID, NotificationType> sent = handle(reply(AUTHOR, AUTHOR));

        assertThat(sent).containsExactlyInAnyOrderEntriesOf(Map.of(PARTICIPANT, NotificationType.TASK_COMMENTED));
    }

    @Test
    void assigneeWhoIsAlsoAParticipantGetsOneNotification() {
        when(tasks.audience(PROJECT, TASK)).thenReturn(Optional.of(new TaskAudience(ASSIGNEE, List.of(ASSIGNEE))));

        Map<UUID, NotificationType> sent = handle(new CommentCreated(COMMENT, TASK, PROJECT, AUTHOR, null, null));

        assertThat(sent).containsExactlyInAnyOrderEntriesOf(Map.of(ASSIGNEE, NotificationType.TASK_COMMENTED));
    }

    @Test
    void nobodyToNotifyIsANormalSituation() {
        when(tasks.audience(PROJECT, TASK)).thenReturn(Optional.of(new TaskAudience(AUTHOR, List.of(AUTHOR))));

        listener.onCommentCreated(new CommentCreated(COMMENT, TASK, PROJECT, AUTHOR, null, null));
        when(tasks.audience(PROJECT, TASK)).thenReturn(Optional.empty());
        listener.onCommentCreated(new CommentCreated(COMMENT, TASK, PROJECT, AUTHOR, null, null));

        verify(repository, never()).insertIgnoringDuplicates(any());
    }

    @Test
    void keysAndFieldsIdentifyTheComment() {
        audience(ASSIGNEE);

        List<NewNotification> rows = capture(reply(AUTHOR, PARENT_AUTHOR));

        assertThat(rows).allSatisfy(row -> {
            assertThat(row.actorId()).isEqualTo(AUTHOR);
            assertThat(row.projectId()).isEqualTo(PROJECT);
            assertThat(row.taskId()).isEqualTo(TASK);
            assertThat(row.commentId()).isEqualTo(COMMENT);
        });
        assertThat(rows).extracting(NewNotification::dedupeKey)
                .containsExactlyInAnyOrder("replied:" + COMMENT, "commented:" + COMMENT);
    }

    private void audience(UUID assignee, UUID... participants) {
        when(tasks.audience(PROJECT, TASK)).thenReturn(Optional.of(new TaskAudience(assignee, List.of(participants))));
    }

    private static CommentCreated reply(UUID author, UUID parentAuthor) {
        return new CommentCreated(COMMENT, TASK, PROJECT, author, PARENT, parentAuthor);
    }

    private Map<UUID, NotificationType> handle(CommentCreated event) {
        return capture(event).stream().collect(Collectors.toMap(NewNotification::recipientId, NewNotification::type));
    }

    @SuppressWarnings("unchecked")
    private List<NewNotification> capture(CommentCreated event) {
        listener.onCommentCreated(event);
        ArgumentCaptor<List<NewNotification>> rows = ArgumentCaptor.forClass(List.class);
        verify(repository).insertIgnoringDuplicates(rows.capture());
        List<NewNotification> captured = rows.getValue();
        assertThat(captured).extracting(NewNotification::recipientId).as("한 사건에 수신자당 하나").doesNotHaveDuplicates()
                .doesNotContain(event.authorId());
        return captured;
    }

    private static UUID id(int n) {
        return new UUID(0x0192f1a000007000L, 0x8000000000000000L | n);
    }

    private static final class SequenceIds implements IdGenerator {

        private long next = 100;

        @Override
        public UUID newId() {
            return id((int) next++);
        }
    }
}
