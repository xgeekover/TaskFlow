package com.taskflow.notification;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.collaboration.application.event.CommentCreated;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.NotificationApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 댓글 알림 — 이음매 이벤트 {@link CommentCreated}(collaboration 이 댓글 INSERT 직후 발행 — D-073)를 <b>실제 트랜잭션 안에서</b> 발행해
 * notification 리스너의 수신자 규칙·dedupe·원자성을 본다(ADR-012 §3.2·§3.3·§8, testing-strategy §13.7, NFR-043). 댓글 API 는 P6-T02 라
 * 아직 없으므로 댓글 행은 발행자처럼 같은 트랜잭션에서 SQL 로 넣는다(알림의 복합 FK {@code (task_id, comment_id) → task_comments} 때문에
 * 행이 있어야 한다) — 발행자가 생기면 댓글 → 알림 종단 테스트는 P6-T02 가 API 로 덧붙인다.
 *
 * <p>픽스처(프로젝트 P1): Task 의 담당자 = pmember1, 참여자 = viewer1·extra(VIEWER 도 참여자가 될 수 있다 — D-020), 댓글 작성자는 그때그때.
 */
class NotificationCommentIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    IdGenerator idGenerator;

    @Autowired
    Clock clock;

    private TestApi api;
    private ProjectWorld world;
    private RegisteredUser extra;
    private UUID taskId;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
        world = ProjectWorld.create(api, "ncom");
        extra = api.register("ncom-extra", "ko", "ncom 참여자");
        ProjectWorld.addWorkspaceMember(world.owner1(), world.w1(), extra, "MEMBER");
        addProjectMember(world.manager1(), world.p1(), extra, "VIEWER");
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("assigneeId", world.pmember1().id().toString());
        fields.put("participantIds", List.of(world.viewer1().id().toString(), extra.id().toString()));
        taskId = UUID.fromString(TaskApi.createTask(world.manager1(), world.p1(), "댓글 알림", fields).json("$.id"));
    }

    @Test
    @Tag("A-26")
    void topLevelCommentNotifiesAssigneeAndParticipantsButNotTheAuthor() {
        CommentCreated event = comment(world.viewer1(), null, null);

        assertThat(recipients(event.commentId())).containsExactlyInAnyOrderEntriesOf(Map.of(
                world.pmember1().id(), "TASK_COMMENTED", extra.id(), "TASK_COMMENTED"));

        Map<String, Object> notification = NotificationApi.notificationsFor(world.pmember1(), taskId.toString())
                .getFirst();
        assertThat(notification).containsEntry("type", "TASK_COMMENTED").containsEntry("read", false)
                .containsEntry("commentId", event.commentId().toString());
        assertThat(notification.get("actor")).isEqualTo(Map.of("id", world.viewer1().id().toString(), "displayName",
                world.viewer1().displayName()));
        assertThat(notification.get("task")).isEqualTo(Map.of("id", taskId.toString(), "title", "댓글 알림",
                "statusCategory", "NOT_STARTED", "archived", false));
        assertThat(NotificationApi.notificationsFor(world.viewer1(), taskId.toString())).as("작성자 본인 제외").isEmpty();
    }

    /** 부모 작성자가 참여자이기도 하면 {@code COMMENT_REPLIED} 1건만(ADR-012 §8 — 한 사건에 알림 하나, {@code COMMENT_REPLIED} 우선). */
    @Test
    @Tag("A-26")
    void replyGivesTheParentAuthorOnlyCommentRepliedAndOthersTaskCommented() {
        CommentCreated parent = comment(extra, null, null);

        CommentCreated reply = comment(world.pmember1(), parent.commentId(), extra.id());

        assertThat(recipients(reply.commentId())).containsExactlyInAnyOrderEntriesOf(Map.of(
                extra.id(), "COMMENT_REPLIED", world.viewer1().id(), "TASK_COMMENTED"));
        assertThat(NotificationApi.notificationsFor(extra, taskId.toString())).extracting(item -> item.get("type"))
                .as("extra: 최상위 댓글은 자기 것(없음), 답글은 COMMENT_REPLIED 하나").containsExactly("COMMENT_REPLIED");
    }

    @Test
    void replyToOwnCommentNotifiesOnlyTheOthers() {
        CommentCreated parent = comment(world.viewer1(), null, null);

        CommentCreated reply = comment(world.viewer1(), parent.commentId(), world.viewer1().id());

        assertThat(recipients(reply.commentId())).containsExactlyInAnyOrderEntriesOf(Map.of(
                world.pmember1().id(), "TASK_COMMENTED", extra.id(), "TASK_COMMENTED"));
    }

    /** 담당자·참여자가 없는 Task 의 최상위 댓글 — 수신자가 없는 정상 상황(예외 없음, 댓글은 커밋된다). */
    @Test
    void commentWithoutAudienceCreatesNothingAndDoesNotFail() {
        UUID lonely = UUID.fromString(TaskApi.createTask(world.manager1(), world.p1(), "아무도 없음"));

        CommentCreated event = comment(lonely, world.manager1(), null, null);

        assertThat(recipients(event.commentId())).isEmpty();
        assertThat(count("SELECT COUNT(*) FROM task_comments WHERE id = :id", event.commentId())).isEqualTo(1);
    }

    /** 같은 사건을 두 번 처리해도(리스너 재호출) 수신자당 1건(ADR-012 §8 — UNIQUE(recipient_id, dedupe_key)). */
    @Test
    @Tag("NFR-043")
    void processingTheSameEventTwiceKeepsOneNotificationPerRecipient() {
        CommentCreated parent = comment(world.viewer1(), null, null);
        CommentCreated reply = comment(world.manager1(), parent.commentId(), world.viewer1().id());
        Map<UUID, String> first = recipients(reply.commentId());

        transactions.executeWithoutResult(status -> events.publishEvent(reply));

        assertThat(recipients(reply.commentId())).isEqualTo(first).hasSize(3);
        assertThat(count("SELECT COUNT(*) FROM notifications WHERE comment_id = :id", reply.commentId())).isEqualTo(3);
    }

    /**
     * 동시 경쟁(NFR-043): 같은 사건을 두 트랜잭션이 동시에 처리한다 — 하나가 넣은(미커밋) 유일 키를 다른 하나가 만나면 그 커밋을 기다렸다가
     * 중복으로 아무것도 바꾸지 않는다(오류·500·교착 없음). ① 결정적 순서(먼저 넣은 쪽이 커밋을 늦춘다) ② 배리어 경쟁 10회.
     */
    @Test
    @Tag("NFR-043")
    void concurrentProcessingOfTheSameEventNeitherFailsNorDuplicates() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CommentCreated waited = committedCommentWithoutNotifications();
            CountDownLatch inserted = new CountDownLatch(1);
            Future<?> holder = pool.submit(() -> transactions.executeWithoutResult(status -> {
                events.publishEvent(waited);
                inserted.countDown();
                sleep(400); // 다른 트랜잭션이 이 미커밋 키를 만나 기다리게
            }));
            assertThat(inserted.await(10, TimeUnit.SECONDS)).isTrue();
            Future<?> follower = pool.submit(() -> transactions.executeWithoutResult(status -> events.publishEvent(waited)));
            holder.get(20, TimeUnit.SECONDS);
            follower.get(20, TimeUnit.SECONDS);
            assertThat(count("SELECT COUNT(*) FROM notifications WHERE comment_id = :id", waited.commentId())).isEqualTo(3);

            for (int round = 0; round < 10; round++) {
                CommentCreated raced = committedCommentWithoutNotifications();
                CyclicBarrier barrier = new CyclicBarrier(2);
                List<Future<?>> racers = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    racers.add(pool.submit(() -> transactions.executeWithoutResult(status -> {
                        await(barrier);
                        events.publishEvent(raced);
                    })));
                }
                for (Future<?> racer : racers) {
                    racer.get(20, TimeUnit.SECONDS);
                }
                assertThat(recipients(raced.commentId())).as("round %d", round).hasSize(3);
                assertThat(count("SELECT COUNT(*) FROM notifications WHERE comment_id = :id", raced.commentId()))
                        .as("round %d", round).isEqualTo(3);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** 원 변경(댓글)이 롤백되면 알림도 없다 — 같은 트랜잭션(D-026, E-17 의 원자성). */
    @Test
    @Tag("NFR-024")
    void rollingBackTheCommentRollsBackItsNotifications() {
        UUID[] commentId = new UUID[1];

        transactions.executeWithoutResult(status -> {
            commentId[0] = insertComment(taskId, world.viewer1().id(), null);
            events.publishEvent(new CommentCreated(commentId[0], taskId, world.p1Id(), world.viewer1().id(), null, null));
            assertThat(count("SELECT COUNT(*) FROM notifications WHERE comment_id = :id", commentId[0]))
                    .as("같은 트랜잭션에서는 보인다").isEqualTo(2);
            status.setRollbackOnly();
        });

        assertThat(count("SELECT COUNT(*) FROM notifications WHERE comment_id = :id", commentId[0])).isZero();
        assertThat(count("SELECT COUNT(*) FROM task_comments WHERE id = :id", commentId[0])).isZero();
    }

    /** 리스너는 발행자 트랜잭션에만 합류한다(MANDATORY — AR-11): 트랜잭션 밖 발행은 즉시 실패하고 아무것도 남기지 않는다. */
    @Test
    void theListenerRefusesToRunOutsideThePublishersTransaction() {
        CommentCreated event = committedCommentWithoutNotifications();

        assertThatThrownBy(() -> events.publishEvent(event)).isInstanceOf(IllegalTransactionStateException.class);

        assertThat(count("SELECT COUNT(*) FROM notifications WHERE comment_id = :id", event.commentId())).isZero();
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    /** 발행자처럼: 한 트랜잭션에서 댓글 INSERT → {@link CommentCreated} 발행 → 커밋. */
    private CommentCreated comment(RegisteredUser author, UUID parentId, UUID parentAuthorId) {
        return comment(taskId, author, parentId, parentAuthorId);
    }

    private CommentCreated comment(UUID task, RegisteredUser author, UUID parentId, UUID parentAuthorId) {
        return transactions.execute(status -> {
            UUID id = insertComment(task, author.id(), parentId);
            CommentCreated event = new CommentCreated(id, task, world.p1Id(), author.id(), parentId, parentAuthorId);
            events.publishEvent(event);
            return event;
        });
    }

    /** 댓글만 커밋하고(알림 없이) 그 사건을 돌려준다 — 같은 사건을 따로 처리하는 경쟁·트랜잭션 밖 시험용. */
    private CommentCreated committedCommentWithoutNotifications() {
        UUID id = transactions.execute(status -> insertComment(taskId, world.manager1().id(), null));
        return new CommentCreated(id, taskId, world.p1Id(), world.manager1().id(), null, null);
    }

    private UUID insertComment(UUID task, UUID authorId, UUID parentId) {
        UUID id = idGenerator.newId();
        jdbc.sql("""
                INSERT INTO task_comments (id, task_id, parent_comment_id, author_id, body, version, created_at, updated_at)
                VALUES (:id, :taskId, :parentId, :authorId, :body, 0, :now, :now)
                """)
                .param("id", id)
                .param("taskId", task)
                .param("parentId", parentId)
                .param("authorId", authorId)
                .param("body", "댓글 " + id)
                .param("now", JdbcValues.utc(clock.instant()))
                .update();
        return id;
    }

    /** 그 댓글의 알림 — 수신자 → 유형. */
    private Map<UUID, String> recipients(UUID commentId) {
        Map<UUID, String> recipients = new LinkedHashMap<>();
        jdbc.sql("SELECT recipient_id, type FROM notifications WHERE comment_id = :id ORDER BY recipient_id")
                .param("id", commentId)
                .query((rs, rowNum) -> Map.entry(JdbcValues.getUuid(rs, "recipient_id"), rs.getString("type")))
                .list()
                .forEach(entry -> assertThat(recipients.put(entry.getKey(), entry.getValue()))
                        .as("수신자당 하나 — %s", entry.getKey()).isNull());
        return recipients;
    }

    private long count(String sql, UUID id) {
        return jdbc.sql(sql).param("id", id).query(Long.class).single();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
