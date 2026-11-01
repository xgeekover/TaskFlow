package com.taskflow.notification;

import static com.taskflow.support.api.NotificationApi.NOTIFICATIONS;
import static com.taskflow.support.api.NotificationApi.READ_ALL;
import static com.taskflow.support.api.NotificationApi.UNREAD_COUNT;
import static com.taskflow.support.api.NotificationApi.readPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.notification.application.DueReminderService;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.NotificationApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 알림 조회·읽음 (계약 {@code listNotifications}·{@code getUnreadNotificationCount}·{@code markNotificationRead}·
 * {@code markAllNotificationsRead}, ADR-012 §3.7·§8, testing-strategy §6.3 N 표): 본인 것만, {@code createdAt desc → id desc} 고정(같은
 * 시각은 {@code id} 내림차순 — {@code sort} 무시), {@code unreadOnly}·미읽음 수가 같은 필터, 읽음 204 멱등·남의 알림 404(본문 = 무작위
 * UUID), 모두 읽음은 요청 시점까지·본인 것만, 접근을 잃은 프로젝트의 알림은 목록·수에서 빠지고 행은 남는다(N-05, D-046).
 */
class NotificationApiIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DueReminderService dueReminders;

    @Autowired
    IdGenerator idGenerator;

    @Autowired
    Clock clock;

    private TestApi api;
    private ProjectWorld world;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
        world = ProjectWorld.create(api, "napi");
    }

    /**
     * 정렬 고정(D-048 A-22): 마감 작업은 한 청크의 알림을 같은 시각으로 만든다 — 같은 {@code createdAt} 셋이 {@code id} 내림차순으로 나오고,
     * 페이지를 나눠 이어 붙여도 같은 순서(겹침·빠짐 없음), {@code sort} 를 보내도 바뀌지 않는다.
     */
    @Test
    void listIsNewestFirstWithIdAsTheTieBreakerAndIgnoresSort() {
        LocalDate due = LocalDate.of(2410, 1, 11);
        for (int i = 0; i < 3; i++) {
            TaskApi.createTask(world.manager1(), world.p1(), "정렬 " + i,
                    Map.of("assigneeId", world.pmember1().id().toString(), "dueDate", due.toString()));
        }
        assertThat(dueReminders.run(Instant.parse("2410-01-10T03:00:00Z")).created()).isEqualTo(3);

        List<Map<String, Object>> all = NotificationApi.notifications(world.pmember1());
        assertThat(all).hasSize(6);
        assertThat(all).isSortedAccordingTo(Comparator.<Map<String, Object>, Instant>comparing(
                item -> Instant.parse((String) item.get("createdAt"))).reversed()
                .thenComparing(item -> (String) item.get("id"), Comparator.reverseOrder()));
        List<Map<String, Object>> due3 = all.stream().filter(item -> "TASK_DUE_SOON".equals(item.get("type"))).toList();
        assertThat(due3).hasSize(3).extracting(item -> item.get("createdAt")).as("같은 시각 셋").containsOnly(
                due3.getFirst().get("createdAt"));
        assertThat(due3).extracting(item -> item.get("actor")).as("스케줄 작업 — 행위자 없음").containsOnlyNulls();

        List<Object> paged = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            ApiResponse response = world.pmember1().browser().get(NOTIFICATIONS + "?size=2&page=" + page)
                    .expectStatus(200);
            assertThat(response.<Integer>json("$.totalElements")).isEqualTo(6);
            paged.addAll(response.json("$.items[*].id"));
        }
        assertThat(paged).isEqualTo(all.stream().map(item -> item.get("id")).toList());
        assertThat(world.pmember1().browser().get(NOTIFICATIONS + "?size=100&sort=createdAt,asc").expectStatus(200)
                .<List<Object>>json("$.items[*].id")).as("sort 는 무시").isEqualTo(paged);
    }

    @Test
    void unreadOnlyAndTheUnreadCountApplyTheSameFilter() {
        String first = assignedTask("첫째");
        assignedTask("둘째");
        String firstNotification = (String) NotificationApi.notificationsFor(world.pmember1(), first).getFirst()
                .get("id");
        assertThat(NotificationApi.unreadCount(world.pmember1())).isEqualTo(2);

        NotificationApi.markRead(world.pmember1(), firstNotification).expectStatus(204);

        ApiResponse unread = world.pmember1().browser().get(NOTIFICATIONS + "?unreadOnly=true").expectStatus(200);
        assertThat(unread.<List<String>>json("$.items[*].id")).doesNotContain(firstNotification).hasSize(1);
        assertThat(unread.<Integer>json("$.totalElements")).isEqualTo(NotificationApi.unreadCount(world.pmember1()))
                .isEqualTo(1);
        assertThat(world.pmember1().browser().get(NOTIFICATIONS + "?unreadOnly=false").expectStatus(200)
                .<Integer>json("$.totalElements")).isEqualTo(2);
        world.pmember1().browser().get(NOTIFICATIONS + "?unreadOnly=yes").expectProblem(400, "VALIDATION_FAILED");
        world.pmember1().browser().get(NOTIFICATIONS + "?size=101").expectProblem(400, "VALIDATION_FAILED");
    }

    /** N-03: 읽음 204, 다시 읽음 204(처음 읽은 시각 유지), 남의 알림 404(본문 = 무작위 UUID), 형식 밖 ID 404, 무인증 401. */
    @Test
    @Tag("N-03")
    void markingReadIsIdempotentAndOnlyForTheRecipient() {
        String task = assignedTask("읽음");
        String id = (String) NotificationApi.notificationsFor(world.pmember1(), task).getFirst().get("id");

        Client stranger = world.viewer1().browser();
        Map<String, Object> foreign = stranger.post(readPath(id)).expectProblem(404, "RESOURCE_NOT_FOUND")
                .problemWithoutTraceAndInstance();
        Map<String, Object> random = stranger.post(readPath(UUID.randomUUID().toString()))
                .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();
        assertThat(foreign).as("남의 알림 = 없는 알림").isEqualTo(random);
        world.outsider().browser().post(readPath(id)).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(readAt(id)).as("남의 요청은 부작용 없음").isNull();

        NotificationApi.markRead(world.pmember1(), id).expectStatus(204);
        Instant firstRead = readAt(id);
        assertThat(firstRead).isNotNull();
        Map<String, Object> item = NotificationApi.notificationsFor(world.pmember1(), task).getFirst();
        assertThat(item).containsEntry("read", true).containsEntry("readAt", firstRead.toString());
        NotificationApi.markRead(world.pmember1(), id).expectStatus(204);
        assertThat(readAt(id)).as("멱등 — 처음 읽은 시각 유지").isEqualTo(firstRead);

        world.pmember1().browser().post(NOTIFICATIONS + "/not-a-uuid/read").expectProblem(404, "RESOURCE_NOT_FOUND");
        Client anonymous = api.anonymous();
        anonymous.get(NOTIFICATIONS).expectProblem(401, "AUTHENTICATION_REQUIRED");
        anonymous.get(UNREAD_COUNT).expectProblem(401, "AUTHENTICATION_REQUIRED");
        anonymous.post(readPath(id)).expectProblem(401, "AUTHENTICATION_REQUIRED");
        anonymous.post(READ_ALL).expectProblem(401, "AUTHENTICATION_REQUIRED");
        world.pmember1().browser().withoutCsrfHeader().post(readPath(id)).expectProblem(403, "CSRF_INVALID");
    }

    /** N-04: 모두 읽음 — 본인 것만, 요청 시점까지 생성된 것만(그 뒤 시각의 알림은 미읽음), 멱등. */
    @Test
    @Tag("N-04")
    void markAllReadTouchesOnlyMyNotificationsCreatedUpToTheRequest() {
        String mine = assignedTask("모두 읽음 1");
        assignedTask("모두 읽음 2");
        String others = TaskApi.createTask(world.pmember1(), world.p1(), "남의 것",
                Map.of("assigneeId", world.manager1().id().toString())).json("$.id");
        UUID later = insertNotification(world.pmember1(), mine, clock.instant().plus(Duration.ofMinutes(10)));

        NotificationApi.markAllRead(world.pmember1()).expectStatus(204);

        assertThat(NotificationApi.notifications(world.pmember1())).filteredOn(item -> !later.toString().equals(item.get("id")))
                .hasSize(2).allSatisfy(item -> assertThat(item).containsEntry("read", true));
        assertThat(readAt(later.toString())).as("요청 뒤 시각의 알림은 미읽음").isNull();
        assertThat(NotificationApi.unreadCount(world.pmember1())).isEqualTo(1);
        assertThat(NotificationApi.notificationsFor(world.manager1(), others)).as("남의 알림 불변")
                .allSatisfy(item -> assertThat(item).containsEntry("read", false)).hasSize(1);

        NotificationApi.markAllRead(world.pmember1()).expectStatus(204);
        assertThat(NotificationApi.unreadCount(world.pmember1())).isEqualTo(1);
    }

    /**
     * N-05·D-046: 구성원에서 제거되면 그 프로젝트의 알림이 목록·미읽음 수에서 빠진다(Task 제목 비노출) — 행은 지우지 않는다. 숨겨진 알림의
     * 읽음 처리는 없는 알림과 같은 404, 모두 읽음도 건드리지 않는다. 다시 구성원이 되면 그대로(미읽음) 보인다.
     */
    @Test
    @Tag("N-05")
    void notificationsOfAProjectYouLostAccessToAreHiddenButKept() {
        String hiddenTask = assignedTask("떠날 프로젝트");
        String p2 = ProjectWorld.createProject(world.manager1(), world.w1(), "napi P2");
        ProjectWorld.addProjectMember(world.manager1(), p2, world.pmember1(), "MEMBER");
        String keptTask = TaskApi.createTask(world.manager1(), p2, "남을 프로젝트",
                Map.of("assigneeId", world.pmember1().id().toString())).json("$.id");
        String hiddenId = (String) NotificationApi.notificationsFor(world.pmember1(), hiddenTask).getFirst().get("id");
        assertThat(NotificationApi.unreadCount(world.pmember1())).isEqualTo(2);

        world.manager1().browser().delete("/api/v1/projects/" + world.p1() + "/members/" + world.pmember1().id())
                .expectStatus(204);

        List<Map<String, Object>> visible = NotificationApi.notifications(world.pmember1());
        assertThat(visible).extracting(NotificationApi::taskIdOf).containsExactly(keptTask);
        assertThat(world.pmember1().browser().get(NOTIFICATIONS).body()).as("제목 비노출").doesNotContain("떠날 프로젝트");
        assertThat(NotificationApi.unreadCount(world.pmember1())).isEqualTo(1);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM notifications WHERE recipient_id = :u").param("u", world.pmember1().id())
                .query(Long.class).single()).as("행은 남는다").isEqualTo(2);

        Map<String, Object> hidden = NotificationApi.markRead(world.pmember1(), hiddenId)
                .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();
        assertThat(hidden).isEqualTo(NotificationApi.markRead(world.pmember1(), UUID.randomUUID().toString())
                .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance());
        NotificationApi.markAllRead(world.pmember1()).expectStatus(204);
        assertThat(readAt(hiddenId)).as("숨겨진 알림은 모두 읽음에서도 빠진다").isNull();

        ProjectWorld.addProjectMember(world.manager1(), world.p1(), world.pmember1(), "MEMBER");
        assertThat(NotificationApi.notifications(world.pmember1())).extracting(NotificationApi::taskIdOf)
                .containsExactlyInAnyOrder(keptTask, hiddenTask);
        assertThat(NotificationApi.unreadCount(world.pmember1())).isEqualTo(1);
    }

    @Test
    void anEmptyInboxIsAValidPage() {
        RegisteredUser loner = api.register("napi-loner");

        ApiResponse page = loner.browser().get(NOTIFICATIONS).expectStatus(200);

        assertThat(page.<List<Object>>json("$.items")).isEmpty();
        assertThat(page.<Integer>json("$.totalElements")).isZero();
        assertThat(NotificationApi.unreadCount(loner)).isZero();
        NotificationApi.markAllRead(loner).expectStatus(204);
    }

    // ── 도움 ─────────────────────────────────────────────────────────────────────

    /** manager1 이 pmember1 에게 배정한 Task — pmember1 에게 {@code TASK_ASSIGNED} 1건. */
    private String assignedTask(String title) {
        return TaskApi.createTask(world.manager1(), world.p1(), title,
                Map.of("assigneeId", world.pmember1().id().toString())).json("$.id");
    }

    /** 그 알림의 {@code read_at}(미읽음이면 null — 행이 없으면 실패). */
    private Instant readAt(String notificationId) {
        List<Instant> rows = jdbc.sql("SELECT read_at FROM notifications WHERE id = :id")
                .param("id", UUID.fromString(notificationId))
                .query((rs, rowNum) -> JdbcValues.getInstant(rs, "read_at")).list();
        assertThat(rows).as("알림 행 %s", notificationId).hasSize(1);
        return rows.getFirst();
    }

    /** 요청 시점 뒤의 생성 시각을 가진 알림(처리 중 생긴 알림을 결정적으로 흉내 — 시각만 앞당겨 둔다). */
    private UUID insertNotification(RegisteredUser recipient, String task, Instant createdAt) {
        UUID id = idGenerator.newId();
        jdbc.sql("""
                INSERT INTO notifications (id, recipient_id, type, actor_id, project_id, task_id, comment_id, dedupe_key,
                                           created_at)
                VALUES (:id, :recipient, 'TASK_ASSIGNED', :actor, :project, :task, NULL, :key, :createdAt)
                """)
                .param("id", id)
                .param("recipient", recipient.id())
                .param("actor", world.manager1().id())
                .param("project", world.p1Id())
                .param("task", UUID.fromString(task))
                .param("key", "task_assigned:" + task + ":" + id)
                .param("createdAt", JdbcValues.utc(createdAt))
                .update();
        return id;
    }
}
