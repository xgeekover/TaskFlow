package com.taskflow.notification;

import static com.taskflow.support.api.TaskApi.taskPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.FailureTrigger;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.NotificationApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.task.application.event.TaskAssigneeChanged;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 배정 알림 — {@code TaskAssigneeChanged} → {@code TASK_ASSIGNED} (ADR-012 §3.2·§3.3·§3.5·§8, D-026·D-052·D-073). 실제 API 로 Task 를 쓰고
 * 알림 행·응답을 본다: 새 담당자에게만(행위자 본인 제외), 키 = {@code task_assigned:<taskId>:<배정 활동 행 ID>}(생성은 {@code CREATED} 행),
 * 해제 뒤 재배정은 새 알림, 구성원 제거·강등의 해제는 알림 없음, 같은 사건 두 번 → 1건, 원 변경 실패 ↔ 알림 없음(E-17 — 두 방향).
 */
class NotificationAssignmentIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    ApplicationEventPublisher events;

    private ProjectWorld world;

    @BeforeEach
    void setUp() {
        world = ProjectWorld.create(new TestApi(mockMvc), "nasg");
    }

    @Test
    @Tag("A-26")
    void creatingATaskWithAnAssigneeNotifiesTheAssigneeKeyedByTheCreatedActivity() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "배정 알림",
                Map.of("assigneeId", world.pmember1().id().toString())).json("$.id");

        List<Map<String, Object>> notifications = NotificationApi.notificationsFor(world.pmember1(), task);
        assertThat(notifications).hasSize(1);
        Map<String, Object> notification = notifications.getFirst();
        assertThat(notification).containsEntry("type", "TASK_ASSIGNED").containsEntry("read", false)
                .containsEntry("readAt", null).containsEntry("commentId", null);
        assertThat(notification.get("actor")).isEqualTo(Map.of("id", world.manager1().id().toString(),
                "displayName", world.manager1().displayName()));
        assertThat(notification.get("project")).isEqualTo(Map.of("id", world.p1(), "name", "nasg P1",
                "workspaceId", world.w1()));
        assertThat(notification.get("task")).isEqualTo(Map.of("id", task, "title", "배정 알림",
                "statusCategory", "NOT_STARTED", "archived", false));
        assertThat(keys(task)).containsExactly("task_assigned:" + task + ":" + activityId(task, "CREATED", null));
        assertThat(NotificationApi.notificationsFor(world.manager1(), task)).as("행위자에게는 없다").isEmpty();
    }

    @Test
    void assigningYourselfCreatesNothing() {
        String created = TaskApi.createTask(world.pmember1(), world.p1(), "내가 맡음",
                Map.of("assigneeId", world.pmember1().id().toString())).json("$.id");
        String patched = TaskApi.createTask(world.manager1(), world.p1(), "나중에 맡음");
        TaskApi.patch(world.manager1(), patched, Map.of("assigneeId", world.manager1().id().toString()))
                .expectStatus(200);

        assertThat(keys(created)).isEmpty();
        assertThat(keys(patched)).isEmpty();
    }

    /** 해제 뒤 재배정은 새 알림(키가 배정 활동 행마다 다르다), 해제 자체는 알림이 없다. */
    @Test
    void reassignmentAfterUnassignmentIsANewEventButUnassignmentIsSilent() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "다시 맡김");

        patchAssignee(task, world.pmember1().id());
        patchAssignee(task, null);
        patchAssignee(task, world.pmember1().id());

        List<String> assigneeActivities = jdbc.sql("""
                SELECT id FROM task_activities
                 WHERE task_id = :t AND field = 'ASSIGNEE' AND JSON_VALUE(new_value, '$.id') IS NOT NULL
                 ORDER BY created_at, id
                """).param("t", UUID.fromString(task)).query((rs, rowNum) -> JdbcValues.getUuid(rs, "id").toString())
                .list();
        assertThat(assigneeActivities).hasSize(2);
        assertThat(keys(task)).containsExactlyInAnyOrder("task_assigned:" + task + ":" + assigneeActivities.get(0),
                "task_assigned:" + task + ":" + assigneeActivities.get(1));
        assertThat(NotificationApi.notificationsFor(world.pmember1(), task)).hasSize(2)
                .allSatisfy(item -> assertThat(item).containsEntry("type", "TASK_ASSIGNED"));
    }

    /** 구성원 제거·VIEWER 강등의 담당 해제(시스템 연쇄 — 이벤트는 발행되지만 새 담당자가 없다)는 알림을 만들지 않는다. */
    @Test
    void cascadedUnassignmentsCreateNoNotification() {
        String removed = TaskApi.createTask(world.manager1(), world.p1(), "제거될 담당자",
                Map.of("assigneeId", world.pmember1().id().toString())).json("$.id");
        RegisteredUser demoted = world.admin1();
        ProjectWorld.addProjectMember(world.manager1(), world.p1(), demoted, "MEMBER");
        String demotedTask = TaskApi.createTask(world.manager1(), world.p1(), "강등될 담당자",
                Map.of("assigneeId", demoted.id().toString())).json("$.id");
        long before = totalIn(world.p1Id());

        world.manager1().browser().delete("/api/v1/projects/" + world.p1() + "/members/" + world.pmember1().id())
                .expectStatus(204);
        world.manager1().browser().patch("/api/v1/projects/" + world.p1() + "/members/" + demoted.id(),
                Map.of("role", "VIEWER", "version", ProjectWorld.memberVersion(world.manager1(), world.p1(),
                        demoted.id()))).expectStatus(200);

        assertThat(TaskApi.get(world.manager1(), removed).<Object>json("$.assigneeId")).isNull();
        assertThat(TaskApi.get(world.manager1(), demotedTask).<Object>json("$.assigneeId")).isNull();
        assertThat(totalIn(world.p1Id())).as("해제 연쇄는 알림 0건").isEqualTo(before);
    }

    /** 같은 사건(같은 배정 활동 행)을 두 번 처리해도 1건 — 리스너 재호출(ADR-012 §8). */
    @Test
    @Tag("NFR-043")
    void replayingTheSameAssignmentEventKeepsOneNotification() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "재처리",
                Map.of("assigneeId", world.pmember1().id().toString())).json("$.id");
        UUID activity = UUID.fromString(activityId(task, "CREATED", null));
        TaskAssigneeChanged replay = new TaskAssigneeChanged(UUID.fromString(task), world.p1Id(), null,
                world.pmember1().id(), world.manager1().id(), 0, activity);

        transactions.executeWithoutResult(status -> events.publishEvent(replay));
        transactions.executeWithoutResult(status -> events.publishEvent(replay));

        assertThat(keys(task)).hasSize(1);
        assertThat(NotificationApi.notificationsFor(world.pmember1(), task)).hasSize(1);
    }

    /**
     * E-17 — 원 변경의 뒤 단계가 실패하면 알림도 없다: 배정과 마감일을 함께 바꾸는 수정에서 배정 알림을 넣은 <b>뒤</b>의 마지막 쓰기
     * (활동 이력 {@code DUE_DATE})를 실패시키면 500(카나리 비노출)이고 Task·이력·알림이 모두 요청 전과 같다. 트리거를 지운 뒤 같은 요청은
     * 성공하고 알림이 1건 생긴다(대조군).
     */
    @Test
    @Tag("NFR-024")
    void whenTheOriginalChangeFailsAfterTheNotificationNothingIsCommitted() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "실패 주입");
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("assigneeId", world.pmember1().id().toString());
        change.put("dueDate", "2026-12-24");
        long version = TaskApi.version(world.manager1(), task);
        Map<String, Object> before = state(task);

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "task_activities",
                "NEW.task_id = '" + task + "' AND NEW.field = 'DUE_DATE'")) {
            trigger.assertConcealedFailure(TaskApi.patch(world.manager1(), task, change));
        }
        assertThat(state(task)).as("부분 반영 없음 — 알림 포함").isEqualTo(before);
        assertThat(TaskApi.version(world.manager1(), task)).isEqualTo(version);

        TaskApi.patch(world.manager1(), task, change).expectStatus(200);
        assertThat(keys(task)).hasSize(1);
    }

    /** E-17 — 알림 쓰기가 실패하면(리스너 예외) 원 변경도 롤백된다: 수정·생성 모두 500 이고 아무것도 남지 않는다. */
    @Test
    @Tag("NFR-024")
    void whenTheNotificationFailsTheOriginalChangeIsRolledBack() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "알림 실패");
        Map<String, Object> before = state(task);

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "notifications",
                "NEW.recipient_id = '" + world.pmember1().id() + "'")) {
            trigger.assertConcealedFailure(TaskApi.patch(world.manager1(), task,
                    Map.of("assigneeId", world.pmember1().id().toString())));
            trigger.assertConcealedFailure(world.manager1().browser().post(TaskApi.tasksPath(world.p1()),
                    Map.of("title", "생성 롤백", "assigneeId", world.pmember1().id().toString())));
        }
        assertThat(state(task)).isEqualTo(before);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM tasks WHERE project_id = :p AND title = '생성 롤백'")
                .param("p", world.p1Id()).query(Long.class).single()).as("생성도 롤백").isZero();
    }

    // ── 도움 ─────────────────────────────────────────────────────────────────────

    private void patchAssignee(String task, UUID assigneeId) {
        Map<String, Object> change = new LinkedHashMap<>();
        change.put("assigneeId", assigneeId == null ? null : assigneeId.toString());
        TaskApi.patch(world.manager1(), task, change).expectStatus(200);
    }

    private List<String> keys(String task) {
        return jdbc.sql("SELECT dedupe_key FROM notifications WHERE task_id = :t AND type = 'TASK_ASSIGNED'")
                .param("t", UUID.fromString(task)).query(String.class).list();
    }

    private String activityId(String task, String type, String field) {
        return jdbc.sql("SELECT id FROM task_activities WHERE task_id = :t AND type = :type AND field <=> :field")
                .param("t", UUID.fromString(task)).param("type", type).param("field", field)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "id").toString()).single();
    }

    private long totalIn(UUID projectId) {
        return jdbc.sql("SELECT COUNT(*) FROM notifications WHERE project_id = :p").param("p", projectId)
                .query(Long.class).single();
    }

    /** Task 행·활동 이력·알림 — 요청 전후 비교용. */
    private Map<String, Object> state(String task) {
        UUID id = UUID.fromString(task);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("task", jdbc.sql("SELECT assignee_id, due_date, version FROM tasks WHERE id = :t").param("t", id)
                .query((rs, rowNum) -> List.of(String.valueOf(JdbcValues.getUuid(rs, "assignee_id")),
                        String.valueOf(JdbcValues.getLocalDate(rs, "due_date")), rs.getLong("version")))
                .single());
        state.put("activities", jdbc.sql("SELECT id FROM task_activities WHERE task_id = :t ORDER BY id")
                .param("t", id).query(String.class).list());
        state.put("notifications", jdbc.sql("SELECT id FROM notifications WHERE task_id = :t ORDER BY id")
                .param("t", id).query(String.class).list());
        return state;
    }
}
