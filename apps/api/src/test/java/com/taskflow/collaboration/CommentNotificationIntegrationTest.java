package com.taskflow.collaboration;

import static com.taskflow.support.api.CommentApi.createComment;
import static com.taskflow.support.api.CommentApi.reply;
import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.FailureTrigger;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.NotificationApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 댓글 → 알림 종단 테스트 (P6-T02 — 발행자 쪽 이음매 확인, ADR-012 §3.2·§3.3, D-026·D-073·D-074): 실제 {@code createComment} 가 INSERT 직후
 * {@code CommentCreated} 를 같은 트랜잭션에서 발행하고, notification 리스너가 수신자 규칙대로 알림을 만든다 — 확인은 수신자의 실제
 * {@code listNotifications}({@code NotificationApi.notificationsFor}).
 *
 * <ul>
 *   <li>최상위 댓글 → 담당자·참여자에게 {@code TASK_COMMENTED}(행위자 제외).</li>
 *   <li>대댓글 → 부모 작성자에게 {@code COMMENT_REPLIED} <b>하나만</b>(그 사람의 {@code TASK_COMMENTED} 없음 — 한 사건에 수신자당 하나),
 *       나머지 담당자·참여자에게 {@code TASK_COMMENTED}.</li>
 *   <li>자기 댓글에 답글 → {@code COMMENT_REPLIED} 없음.</li>
 *   <li>댓글 작성이 실패하면(거부·롤백) 알림도 없다 — 알림 쓰기가 실패하면 댓글도 없다(같은 트랜잭션, E-17).</li>
 * </ul>
 * 픽스처: P1 의 Task 마다 담당자 = pmember1, 참여자 = viewer1·extra(VIEWER). manager1 은 담당·참여가 아니다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CommentNotificationIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;
    private RegisteredUser extra;

    @BeforeAll
    void createWorld() {
        TestApi api = new TestApi(mockMvc);
        world = ProjectWorld.create(api, "cnotify");
        extra = api.register("cnotify-extra", "ko", "cnotify 참여자");
        ProjectWorld.addWorkspaceMember(world.owner1(), world.w1(), extra, "MEMBER");
        addProjectMember(world.manager1(), world.p1(), extra, "VIEWER");
    }

    @Test
    @Tag("A-26")
    void aTopLevelCommentNotifiesTheAssigneeAndParticipantsButNotItsAuthor() {
        String task = task("최상위 댓글 알림");

        String comment = createComment(world.viewer1(), task, "참여자의 댓글");

        assertThat(received(task, comment)).isEqualTo(Map.of(
                world.pmember1().id(), "TASK_COMMENTED", extra.id(), "TASK_COMMENTED"));
        Map<String, Object> notification = commentNotifications(world.pmember1(), task).getFirst();
        assertThat(notification).containsEntry("type", "TASK_COMMENTED").containsEntry("commentId", comment)
                .containsEntry("read", false);
        assertThat(notification.get("actor")).isEqualTo(Map.of("id", world.viewer1().id().toString(), "displayName",
                world.viewer1().displayName()));
        assertThat(commentNotifications(world.viewer1(), task)).as("작성자 본인 제외").isEmpty();
        assertThat(commentNotifications(world.manager1(), task)).as("담당·참여가 아니면 없음").isEmpty();
    }

    /** 부모 작성자가 참여자이기도 하면 {@code COMMENT_REPLIED} 하나만 받는다(ADR-012 §3.3 — {@code COMMENT_REPLIED} 우선). */
    @Test
    @Tag("A-26")
    void aReplyGivesTheParentAuthorOnlyCommentRepliedAndTheOthersTaskCommented() {
        String task = task("답글 알림");
        String parent = createComment(extra, task, "extra 의 댓글");

        String answer = reply(world.pmember1(), task, parent, "담당자의 답글");

        assertThat(received(task, answer)).isEqualTo(Map.of(
                extra.id(), "COMMENT_REPLIED", world.viewer1().id(), "TASK_COMMENTED"));
        assertThat(commentNotifications(extra, task)).extracting(item -> item.get("type"))
                .as("extra: 최상위 댓글은 자기 것(없음), 답글은 COMMENT_REPLIED 하나").containsExactly("COMMENT_REPLIED");
        assertThat(commentNotifications(world.pmember1(), task)).extracting(item -> item.get("commentId"))
                .as("pmember1: extra 의 최상위 댓글 알림만 — 자기 답글은 없음").containsExactly(parent);

        String outsiderAnswer = reply(world.manager1(), task, parent, "담당·참여가 아닌 사람의 답글");
        assertThat(received(task, outsiderAnswer)).isEqualTo(Map.of(extra.id(), "COMMENT_REPLIED",
                world.pmember1().id(), "TASK_COMMENTED", world.viewer1().id(), "TASK_COMMENTED"));
    }

    @Test
    @Tag("A-26")
    void replyingToYourOwnCommentNotifiesOnlyTheOthers() {
        String task = task("자기 댓글에 답글");
        String parent = createComment(world.viewer1(), task, "내 댓글");

        String answer = reply(world.viewer1(), task, parent, "내 댓글에 내 답글");

        assertThat(received(task, answer)).isEqualTo(Map.of(
                world.pmember1().id(), "TASK_COMMENTED", extra.id(), "TASK_COMMENTED"));
        assertThat(commentNotifications(world.viewer1(), task)).isEmpty();
    }

    /** 수정·삭제는 알림을 만들지 않는다 — 알림은 작성(INSERT 직후의 {@code CommentCreated})뿐이다. */
    @Test
    void editingAndDeletingCreateNoNotifications() {
        String task = task("수정·삭제는 알림 없음");
        String comment = createComment(world.viewer1(), task, "고치고 지울 댓글");
        long before = notificationCount(task);

        CommentApi.update(world.viewer1(), comment, 0, "고침").expectStatus(200);
        CommentApi.delete(world.viewer1(), comment, 1).expectStatus(204);

        assertThat(notificationCount(task)).isEqualTo(before).isEqualTo(2);
    }

    /**
     * 실패한 작성은 알림을 남기지 않는다: ① 판정에서 거부된 작성(422·409 — 이벤트 이전) ② 알림 쓰기가 실패한 작성(E-17 — 리스너의 INSERT 를
     * 테스트 트리거로 실패시킨다) → 500(내부 정보 없음), 댓글도 알림도 없다(같은 트랜잭션 — 함께 롤백).
     */
    @Test
    @Tag("NFR-024")
    void aFailedCommentLeavesNoNotificationsAndAFailedNotificationLeavesNoComment() {
        String task = task("실패하면 없음");
        String deleted = createComment(extra, task, "지운 부모");
        CommentApi.delete(extra, deleted, 0).expectStatus(204);
        long before = notificationCount(task);

        CommentApi.createReply(world.manager1(), task, UUID.randomUUID().toString(), "없는 부모")
                .expectProblem(422, "INVALID_PARENT_COMMENT");
        CommentApi.createReply(world.manager1(), task, deleted, "지운 부모에 답글").expectProblem(409, "COMMENT_DELETED");
        assertThat(notificationCount(task)).isEqualTo(before);

        String body = "알림 실패로 롤백될 댓글 " + UUID.randomUUID();
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "notifications",
                "NEW.task_id = '" + task + "'")) {
            trigger.assertConcealedFailure(CommentApi.create(world.manager1(), task, body));
        }
        assertThat(jdbc.sql("SELECT COUNT(*) FROM task_comments WHERE task_id = :t AND body = :b")
                .param("t", UUID.fromString(task)).param("b", body).query(Long.class).single())
                .as("알림이 실패하면 댓글도 없다").isZero();
        assertThat(notificationCount(task)).isEqualTo(before);

        String survivor = createComment(world.manager1(), task, "트리거를 걷은 뒤");
        assertThat(received(task, survivor)).hasSize(3);
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    private String task(String title) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("assigneeId", world.pmember1().id().toString());
        fields.put("participantIds", List.of(world.viewer1().id().toString(), extra.id().toString()));
        return TaskApi.createTask(world.manager1(), world.p1(), title, fields).json("$.id");
    }

    /** 그 댓글로 생긴 알림 — 수신자 → 유형(수신자당 하나여야 한다 — 중복이면 실패). */
    private Map<UUID, String> received(String task, String commentId) {
        Map<UUID, String> byRecipient = new LinkedHashMap<>();
        for (RegisteredUser user : List.of(world.owner1(), world.admin1(), world.manager1(), world.pmember1(),
                world.viewer1(), world.wsmember2(), extra)) {
            List<Map<String, Object>> mine = NotificationApi.notificationsFor(user, task).stream()
                    .filter(item -> commentId.equals(item.get("commentId"))).toList();
            assertThat(mine).as("%s 의 알림 — 한 사건에 수신자당 하나", user.displayName()).hasSizeLessThanOrEqualTo(1);
            mine.forEach(item -> byRecipient.put(user.id(), (String) item.get("type")));
        }
        assertThat(jdbc.sql("SELECT COUNT(*) FROM notifications WHERE comment_id = :c")
                .param("c", UUID.fromString(commentId)).query(Long.class).single())
                .as("DB 의 알림 수 = API 로 본 수").isEqualTo(byRecipient.size());
        return byRecipient;
    }

    /** 그 Task 의 댓글 알림 수(담당자 지정의 {@code TASK_ASSIGNED} 는 세지 않는다 — 픽스처 Task 는 담당자와 함께 만든다). */
    private long notificationCount(String task) {
        return jdbc.sql("SELECT COUNT(*) FROM notifications WHERE task_id = :t AND comment_id IS NOT NULL")
                .param("t", UUID.fromString(task)).query(Long.class).single();
    }

    /** 그 사람의 그 Task 댓글 알림(최신순 — {@code TASK_ASSIGNED} 제외). */
    private static List<Map<String, Object>> commentNotifications(RegisteredUser recipient, String task) {
        return NotificationApi.notificationsFor(recipient, task).stream().filter(item -> item.get("commentId") != null)
                .toList();
    }
}
