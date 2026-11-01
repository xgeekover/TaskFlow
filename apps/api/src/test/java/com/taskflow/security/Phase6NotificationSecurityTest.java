package com.taskflow.security;

import static com.taskflow.support.api.NotificationApi.NOTIFICATIONS;
import static com.taskflow.support.api.NotificationApi.READ_ALL;
import static com.taskflow.support.api.NotificationApi.UNREAD_COUNT;
import static com.taskflow.support.api.NotificationApi.readPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.collaboration.application.event.CommentCreated;
import com.taskflow.notification.application.DueReminderService;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.NotificationApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * P6-T06 — 알림(테스트 전략 §6.3 N-01 ~ N-05, ADR-012 §3.3·§3.6·§3.7, D-026·D-046·D-074) 반증. 구현 작업자의
 * {@code notification.*IntegrationTest} 는 기본형(남의 알림 하나·프로젝트 구성원 제거 하나)을 덮었다 — 여기서는 <b>읽음 처리의 IDOR 를 대상
 * 종류 전부 × 요청자</b>로, 접근을 잃는 <b>다른 길</b>(워크스페이스에서 제거·워크스페이스 ADMIN 강등으로 암묵적 MANAGER 를 잃음)과 보관
 * 프로젝트, 실재 대상 CSRF 다섯 방식, 쿼리 엄격성, 그리고 마감 작업이 <b>Task 를 더는 맡지 않은 사람</b>(강등·제거·재배정)·보관·완료 Task 에
 * 알림을 만들지 않는지를 본다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase6NotificationSecurityTest extends IntegrationTest {

    /** 이 클래스의 마감 작업 시각 — 다른 테스트와 겹치지 않는 먼 미래의 해(후보 창은 DB 전체를 본다 — DueReminderServiceIntegrationTest). */
    private static final Instant DUE_RUN = Instant.parse("2471-03-10T03:00:00Z");
    private static final LocalDate SEOUL_TODAY = LocalDate.of(2471, 3, 10);

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    IdGenerator ids;

    @Autowired
    Clock clock;

    @Autowired
    DueReminderService dueReminders;

    private TestApi api;
    private SecurityWorld world;

    @BeforeAll
    void createWorld() {
        api = new TestApi(mockMvc);
        world = SecurityWorld.create(api, "p6ntf");
    }

    // ── N-03 · IDOR ──────────────────────────────────────────────────────────────

    /**
     * {@code POST /notifications/{id}/read} 의 경로 ID 가 <b>지금 보이는 내 알림</b>이 아니면 모두 무작위 UUID 와 problem 필드 단위로 같은 404
     * 이고 아무 알림의 {@code read_at} 도 바뀌지 않는다 — 남의 알림(같은 프로젝트의 구성원·워크스페이스 비구성원·다른 워크스페이스 사용자가
     * 보내도), 접근을 잃은 프로젝트의 내 알림, 다른 종류의 ID(Task·프로젝트·워크스페이스·사용자·첨부). 남의 알림은 누구의 목록에도 섞이지 않는다
     * (N-01).
     */
    @Test
    @Tag("N-03")
    void markingAnythingButMyOwnVisibleNotificationReadIsTheSame404AsARandomId() {
        String mineVisible = assigned(world.manager, world.member, world.project, "secret-내 알림");
        String elsewhere = world.freshProject(world.uniqueName("secret-떠날 곳"), false);
        String mineHidden = assigned(world.manager, world.member, elsewhere, "secret-숨을 알림");
        world.manager.browser().delete("/api/v1/projects/" + elsewhere + "/members/" + world.member.id()).expectStatus(204);
        String othersVisible = assigned(world.member, world.manager, world.project, "secret-남의 알림");
        String task = TaskApi.createTask(world.member, world.project, "secret-종류");
        Map<String, String> others = new LinkedHashMap<>();
        others.put("남의 알림", othersVisible);
        others.put("Task ID", task);
        others.put("프로젝트 ID", world.project);
        others.put("워크스페이스 ID", world.w1);
        others.put("사용자 ID", world.member.id().toString());
        others.put("첨부 ID", AttachmentApi.uploadToTask(world.member, task, "secret.png", Samples.png()));
        Map<String, String> forRecipient = new LinkedHashMap<>(others);
        forRecipient.put("접근을 잃은 프로젝트의 내 알림", mineHidden);
        Map<String, String> forStrangers = new LinkedHashMap<>(others);
        forStrangers.put("남(member)의 보이는 알림", mineVisible);
        forStrangers.put("남(member)의 숨은 알림", mineHidden);
        Map<UUID, Instant> readBefore = readAts();

        SoftAssertions softly = new SoftAssertions();
        probe(softly, world.member, forRecipient);
        for (RegisteredUser stranger : List.of(world.viewer, world.nonMember, world.outsider)) {
            probe(softly, stranger, forStrangers);
            List<String> listed = stranger.browser().get(NOTIFICATIONS + "?size=100").expectStatus(200)
                    .json("$.items[*].id");
            softly.assertThat(listed).as("%s 의 목록에 남의 알림 없음", stranger.displayName())
                    .doesNotContain(mineVisible, mineHidden, othersVisible);
        }
        softly.assertThat(readAts()).as("거부된 읽음 처리는 어떤 알림도 바꾸지 않는다").isEqualTo(readBefore);
        softly.assertThat(NotificationApi.markRead(world.member, mineVisible).status()).as("대조군 — 내 보이는 알림")
                .isEqualTo(204);
        softly.assertAll();
    }

    private void probe(SoftAssertions softly, RegisteredUser requester, Map<String, String> targets) {
        Client browser = requester.browser();
        Map<String, Object> absent = browser.post(readPath(UUID.randomUUID().toString()))
                .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();
        targets.forEach((label, id) -> {
            ApiResponse response = browser.post(readPath(id));
            softly.assertThat(response.code() == null ? Map.of() : response.problemWithoutTraceAndInstance())
                    .as("%s × %s", requester.displayName(), label).isEqualTo(absent);
            softly.assertThat(response.body()).as("%s × %s — 제목 없음", requester.displayName(), label)
                    .doesNotContain("secret-");
        });
    }

    // ── N-05 · 접근을 잃는 다른 길 ──────────────────────────────────────────────────────

    /**
     * 접근을 잃으면 그 프로젝트의 알림은 목록·{@code totalElements}·미읽음 수·읽음 처리·모두 읽음 어디에도 없다(제목 비노출 — D-046·D-074) —
     * 프로젝트 구성원 제거(구현 작업자 테스트) 말고도 <b>워크스페이스에서 제거</b>(그 워크스페이스의 모든 프로젝트)와 <b>워크스페이스 ADMIN 의
     * 강등</b>(구성원 행 없이 암묵적 MANAGER 로만 보던 프로젝트 — 그 사람이 쓴 댓글의 답글 알림 {@code COMMENT_REPLIED})에서도. 보관된 프로젝트는
     * 여전히 읽을 수 있으므로 그 알림은 보인다. 접근이 돌아오면 같은 알림이 미읽음으로 다시 보인다(행은 지우지 않는다).
     */
    @Test
    @Tag("N-05")
    void losingAccessByAnyRouteHidesTheNotificationsEverywhereUntilAccessReturns() {
        // (가) 워크스페이스에서 제거
        RegisteredUser wanderer = api.register("p6ntf-wanderer");
        ProjectWorld.addWorkspaceMember(world.owner, world.w1, wanderer, "MEMBER");
        ProjectWorld.addProjectMember(world.manager, world.project, wanderer, "MEMBER");
        String wandererTask = TaskApi.createTask(world.manager, world.project, "secret-canary-떠도는 이의 업무",
                Map.of("assigneeId", wanderer.id().toString())).json("$.id");
        String wandererNote = idOfNotificationFor(wanderer, wandererTask);
        world.owner.browser().delete("/api/v1/workspaces/" + world.w1 + "/members/" + wanderer.id()).expectStatus(204);

        // (나) 워크스페이스 ADMIN 의 강등 — 구성원 행 없이 쓴 댓글에 누군가 답글을 달았다
        RegisteredUser admin = api.register("p6ntf-admin");
        ProjectWorld.addWorkspaceMember(world.owner, world.w1, admin, "ADMIN");
        String adminTask = TaskApi.createTask(world.member, world.project, "secret-canary-관리자가 댓글 단 업무");
        UUID parent = comment(adminTask, admin, null, null).commentId();
        CommentCreated reply = comment(adminTask, world.member, parent, admin.id());
        String adminNote = jdbc.sql("SELECT id FROM notifications WHERE recipient_id = :r AND comment_id = :c")
                .param("r", admin.id()).param("c", reply.commentId()).query(String.class).single();
        assertThat(NotificationApi.notifications(admin)).extracting(item -> item.get("id")).containsExactly(adminNote);
        changeWorkspaceRole(admin, "MEMBER");

        // (다) 보관된 프로젝트 — 읽을 수 있으므로 보인다
        String closed = world.freshProject(world.uniqueName("보관될 곳"), false);
        String closedTask = TaskApi.createTask(world.manager, closed, "보관 프로젝트의 배정",
                Map.of("assigneeId", world.member.id().toString())).json("$.id");
        String closedNote = idOfNotificationFor(world.member, closedTask);
        world.manager.browser().post("/api/v1/projects/" + closed + "/archive",
                Map.of("version", ProjectWorld.projectVersion(world.manager, closed))).expectStatus(200);

        SoftAssertions softly = new SoftAssertions();
        for (RegisteredUser lost : List.of(wanderer, admin)) {
            String hidden = lost == wanderer ? wandererNote : adminNote;
            ApiResponse page = lost.browser().get(NOTIFICATIONS + "?size=100").expectStatus(200);
            softly.assertThat(page.<List<String>>json("$.items[*].id")).as("%s — 목록", lost.displayName())
                    .doesNotContain(hidden);
            softly.assertThat(page.<Integer>json("$.totalElements")).as("%s — totalElements", lost.displayName()).isZero();
            softly.assertThat(page.body()).as("%s — 제목·프로젝트 이름 없음", lost.displayName()).doesNotContain("canary");
            softly.assertThat(NotificationApi.unreadCount(lost)).as("%s — 미읽음 수", lost.displayName()).isZero();
            softly.assertThat(lost.browser().get(NOTIFICATIONS + "?unreadOnly=true").<Integer>json("$.totalElements"))
                    .isZero();
            Map<String, Object> absent = NotificationApi.markRead(lost, UUID.randomUUID().toString())
                    .problemWithoutTraceAndInstance();
            ApiResponse hiddenRead = NotificationApi.markRead(lost, hidden);
            softly.assertThat(hiddenRead.code() == null ? Map.of() : hiddenRead.problemWithoutTraceAndInstance())
                    .as("%s — 숨은 알림 읽음 = 없는 알림", lost.displayName()).isEqualTo(absent);
            softly.assertThat(NotificationApi.markAllRead(lost).status()).isEqualTo(204);
            softly.assertThat(readAt(hidden)).as("%s — 모두 읽음도 숨은 알림은 건드리지 않는다", lost.displayName()).isNull();
        }
        softly.assertThat(NotificationApi.notifications(world.member)).extracting(item -> item.get("id"))
                .as("보관된 프로젝트의 알림은 보인다").contains(closedNote);
        softly.assertThat(NotificationApi.markRead(world.member, closedNote).status()).isEqualTo(204);

        // 접근이 돌아오면 같은 알림이 미읽음으로 다시 보인다
        ProjectWorld.addWorkspaceMember(world.owner, world.w1, wanderer, "MEMBER");
        ProjectWorld.addProjectMember(world.manager, world.project, wanderer, "MEMBER");
        changeWorkspaceRole(admin, "ADMIN");
        softly.assertThat(NotificationApi.notifications(wanderer)).extracting(item -> item.get("id"))
                .contains(wandererNote);
        softly.assertThat(NotificationApi.notifications(admin)).extracting(item -> item.get("id")).contains(adminNote);
        softly.assertThat(NotificationApi.unreadCount(admin)).isEqualTo(1);
        softly.assertAll();
    }

    // ── C · CSRF (실재 대상) ────────────────────────────────────────────────────────

    /**
     * 실재 대상(내 미읽음 알림)에 읽음·모두 읽음을 헤더 없이·{@code ?_csrf=} 쿼리·폼 본문 {@code _csrf}·다른 세션의 토큰·틀린 토큰으로 보내면
     * 모두 403 {@code CSRF_INVALID} 이고 아무것도 읽음이 되지 않는다(D-012a). 대조군: 자기 헤더면 204.
     */
    @Test
    @Tag("C-01")
    void forgedReadWritesAreRejectedAndChangeNothing() {
        String note = assigned(world.manager, world.member, world.project, "CSRF 알림");
        Client noHeader = world.member.browser().withoutCsrfHeader();
        String own = world.member.browser().csrfToken();
        String others = world.viewer.browser().csrfToken();
        int unreadBefore = NotificationApi.unreadCount(world.member);
        List<ApiResponse> forged = new ArrayList<>();
        for (String path : List.of(readPath(note), READ_ALL)) {
            forged.add(noHeader.post(path));
            forged.add(noHeader.post(path + "?_csrf=" + own));
            forged.add(noHeader.perform(HttpMethod.POST, MockMvcRequestBuilders.post(path)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).content("_csrf=" + own)));
            forged.add(noHeader.perform(HttpMethod.POST, MockMvcRequestBuilders.post(path)
                    .header(Client.CSRF_HEADER, others)));
            forged.add(noHeader.perform(HttpMethod.POST, MockMvcRequestBuilders.post(path)
                    .header(Client.CSRF_HEADER, own.substring(1))));
        }
        SoftAssertions softly = new SoftAssertions();
        forged.forEach(response -> softly.assertThat(response.code()).as(response.body()).isEqualTo("CSRF_INVALID"));
        softly.assertThat(readAt(note)).as("위조 요청은 읽음으로 만들지 않는다").isNull();
        softly.assertThat(NotificationApi.unreadCount(world.member)).isEqualTo(unreadBefore);
        softly.assertThat(NotificationApi.markRead(world.member, note).status()).as("대조군").isEqualTo(204);
        softly.assertThat(NotificationApi.markAllRead(world.member).status()).as("대조군").isEqualTo(204);
        softly.assertAll();
    }

    // ── 쿼리 엄격성 (D-069·D-071) ────────────────────────────────────────────────────

    /**
     * {@code unreadOnly} 는 {@code true}·{@code false} 만 — 그 밖의 철자·빈 값·이름만·쉼표 목록은 400 {@code INVALID_FORMAT}(위치
     * {@code unreadOnly}), 알림이 있는 사람과 없는 사람에게 같은 problem(쿼리 판정이 먼저 — 무엇도 드러내지 않는다). 페이지는 D-011
     * (크기 0·101·소수·음수 페이지·숫자 아님 400). 정렬 파라미터는 없다 — 보내도 무시되고 순서는 고정({@code createdAt desc → id desc}).
     */
    @Test
    @Tag("N-01")
    void notificationQueriesAreStrictAndTheOrderCannotBeChanged() {
        assigned(world.manager, world.member, world.project, "쿼리 1");
        assigned(world.manager, world.member, world.project, "쿼리 2");
        RegisteredUser empty = api.register("p6ntf-empty");
        SoftAssertions softly = new SoftAssertions();
        for (String query : List.of("unreadOnly=yes", "unreadOnly=1", "unreadOnly=TRUE", "unreadOnly=", "unreadOnly",
                "unreadOnly=true,false", "unreadOnly=on")) {
            ApiResponse withNotes = world.member.browser().get(NOTIFICATIONS + "?" + query);
            softly.assertThat(withNotes.code()).as(query).isEqualTo("VALIDATION_FAILED");
            softly.assertThat(SecurityWorld.fieldErrorPaths(withNotes)).as(query).containsExactly("unreadOnly");
            softly.assertThat(SecurityWorld.fieldErrorCodes(withNotes)).as(query).containsExactly("INVALID_FORMAT");
            softly.assertThat(withNotes.problemWithoutTraceAndInstance()).as("%s — 알림 유무와 무관", query)
                    .isEqualTo(empty.browser().get(NOTIFICATIONS + "?" + query).problemWithoutTraceAndInstance());
        }
        for (String query : List.of("size=0", "size=101", "size=1.5", "page=-1", "page=x", "page=2147483648")) {
            softly.assertThat(world.member.browser().get(NOTIFICATIONS + "?" + query).code()).as(query)
                    .isEqualTo("VALIDATION_FAILED");
        }
        List<String> fixed = world.member.browser().get(NOTIFICATIONS + "?size=100").expectStatus(200)
                .json("$.items[*].id");
        for (String sort : List.of("sort=createdAt,asc", "sort=id,asc", "sort=title", "sort=createdAt;drop")) {
            softly.assertThat(world.member.browser().get(NOTIFICATIONS + "?size=100&" + sort).expectStatus(200)
                    .<List<String>>json("$.items[*].id")).as("%s — 무시, 순서 고정", sort).isEqualTo(fixed);
        }
        softly.assertThat(world.member.browser().get(NOTIFICATIONS + "?page=2147483647").expectStatus(200)
                .<List<Object>>json("$.items")).as("아주 먼 페이지 — 빈 페이지(500 아님)").isEmpty();
        softly.assertAll();
    }

    // ── 마감 작업 (ADR-012 §3.3·§3.6) ───────────────────────────────────────────────────

    /**
     * 마감 임박 알림은 <b>작업이 도는 순간의 담당자</b>에게만 간다 — 마감일이 임박 창에 있어도 그 전에 VIEWER 로 강등돼 배정이 풀린 사람·
     * 프로젝트에서 제거된 사람·다른 사람에게 재배정된 이전 담당자는 받지 않고, 보관된 Task·보관된 프로젝트·완료(DONE) Task 에는 아무도 받지 않는다.
     * 대조군: 그대로인 담당자·새 담당자는 한 건씩.
     */
    @Test
    @Tag("ADR-012")
    void dueRemindersReachOnlyWhoeverHoldsTheTaskWhenTheJobRuns() {
        String due = SEOUL_TODAY.plusDays(1).toString();
        RegisteredUser demoted = joinProject("demoted");
        RegisteredUser removed = joinProject("removed");
        String demotedTask = dueTask(demoted, world.project, due, "강등");
        String removedTask = dueTask(removed, world.project, due, "제거");
        String reassignedTask = dueTask(world.member, world.project, due, "재배정");
        String archivedTask = dueTask(world.member, world.project, due, "보관");
        String doneTask = dueTask(world.member, world.project, due, "완료");
        String keptTask = dueTask(world.member, world.project, due, "그대로");
        String closed = world.freshProject(world.uniqueName("보관 프로젝트"), false);
        String closedTask = dueTask(world.member, closed, due, "보관 프로젝트");

        world.manager.browser().patch("/api/v1/projects/" + world.project + "/members/" + demoted.id(),
                Map.of("role", "VIEWER", "version", world.memberVersion(world.project, demoted.id(), jdbc)))
                .expectStatus(200);
        world.manager.browser().delete("/api/v1/projects/" + world.project + "/members/" + removed.id()).expectStatus(204);
        TaskApi.patch(world.manager, reassignedTask, Map.of("assigneeId", world.manager.id().toString()))
                .expectStatus(200);
        TaskApi.archive(world.manager, archivedTask).expectStatus(200);
        TaskApi.changeStatus(world.manager, doneTask, WorkflowApi.statusId(world.manager, world.project, "Done"))
                .expectStatus(200);
        world.manager.browser().post("/api/v1/projects/" + closed + "/archive",
                Map.of("version", ProjectWorld.projectVersion(world.manager, closed))).expectStatus(200);

        assertThat(dueReminders.run(DUE_RUN).failedChunks()).isZero();

        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(dueNotifications(demotedTask)).as("강등된 이전 담당자").isEmpty();
        softly.assertThat(dueNotifications(removedTask)).as("제거된 이전 담당자").isEmpty();
        softly.assertThat(dueNotifications(reassignedTask)).as("재배정 — 새 담당자만")
                .containsExactly(world.manager.id() + ":TASK_DUE_SOON");
        softly.assertThat(dueNotifications(archivedTask)).as("보관 Task").isEmpty();
        softly.assertThat(dueNotifications(doneTask)).as("완료 Task").isEmpty();
        softly.assertThat(dueNotifications(closedTask)).as("보관 프로젝트").isEmpty();
        softly.assertThat(dueNotifications(keptTask)).as("대조군 — 그대로인 담당자")
                .containsExactly(world.member.id() + ":TASK_DUE_SOON");
        softly.assertAll();
    }

    // ── 도구 ──────────────────────────────────────────────────────────────────────

    /** {@code actor} 가 {@code assignee} 에게 배정한 새 Task 의 {@code TASK_ASSIGNED} 알림 ID. */
    private String assigned(RegisteredUser actor, RegisteredUser assignee, String projectId, String title) {
        String task = TaskApi.createTask(actor, projectId, title, Map.of("assigneeId", assignee.id().toString()))
                .json("$.id");
        return idOfNotificationFor(assignee, task);
    }

    private String idOfNotificationFor(RegisteredUser recipient, String taskId) {
        return jdbc.sql("SELECT id FROM notifications WHERE recipient_id = :r AND task_id = :t AND type = 'TASK_ASSIGNED'")
                .param("r", recipient.id()).param("t", UUID.fromString(taskId)).query(String.class).single();
    }

    /** 담당자가 있는 마감 Task — 이 클래스의 먼 미래 날짜. */
    private String dueTask(RegisteredUser assignee, String projectId, String dueDate, String title) {
        return TaskApi.createTask(world.manager, projectId, "마감 " + title,
                Map.of("assigneeId", assignee.id().toString(), "dueDate", dueDate)).json("$.id");
    }

    /** 그 Task 의 마감 알림 — {@code 수신자:유형}. */
    private List<String> dueNotifications(String taskId) {
        return jdbc.sql("SELECT CONCAT(recipient_id, ':', type) FROM notifications WHERE task_id = :t"
                        + " AND type IN ('TASK_DUE_SOON', 'TASK_OVERDUE') ORDER BY recipient_id")
                .param("t", UUID.fromString(taskId)).query(String.class).list();
    }

    private RegisteredUser joinProject(String purpose) {
        RegisteredUser user = api.register("p6ntf-" + purpose);
        ProjectWorld.addWorkspaceMember(world.owner, world.w1, user, "MEMBER");
        ProjectWorld.addProjectMember(world.manager, world.project, user, "MEMBER");
        return user;
    }

    private void changeWorkspaceRole(RegisteredUser user, String role) {
        long version = jdbc.sql("SELECT version FROM workspace_members WHERE workspace_id = :w AND user_id = :u")
                .param("w", UUID.fromString(world.w1)).param("u", user.id()).query(Long.class).single();
        world.owner.browser().patch("/api/v1/workspaces/" + world.w1 + "/members/" + user.id(),
                Map.of("role", role, "version", version)).expectStatus(200);
    }

    /**
     * 댓글 행을 넣고 그 트랜잭션 안에서 이음매 이벤트 {@link CommentCreated} 를 발행한다(댓글 API 는 2단계 — P6-T02, 구현 작업자
     * {@code NotificationCommentIntegrationTest} 와 같은 방식). 알림 리스너는 이 트랜잭션에 합류한다(MANDATORY).
     */
    private CommentCreated comment(String taskId, RegisteredUser author, UUID parentId, UUID parentAuthorId) {
        UUID task = UUID.fromString(taskId);
        return transactions.execute(status -> {
            UUID id = ids.newId();
            jdbc.sql("""
                    INSERT INTO task_comments (id, task_id, parent_comment_id, author_id, body, version, created_at,
                                               updated_at)
                    VALUES (:id, :taskId, :parentId, :authorId, :body, 0, :now, :now)
                    """)
                    .param("id", id).param("taskId", task).param("parentId", parentId).param("authorId", author.id())
                    .param("body", "댓글 " + id).param("now", JdbcValues.utc(clock.instant())).update();
            CommentCreated event = new CommentCreated(id, task, UUID.fromString(world.project), author.id(), parentId,
                    parentAuthorId);
            events.publishEvent(event);
            return event;
        });
    }

    /** 그 알림의 {@code read_at}(미읽음이면 null — 행이 없으면 실패). */
    private Instant readAt(String notificationId) {
        List<Instant> rows = jdbc.sql("SELECT read_at FROM notifications WHERE id = :id")
                .param("id", UUID.fromString(notificationId))
                .query((rs, rowNum) -> JdbcValues.getInstant(rs, "read_at")).list();
        assertThat(rows).as("알림 행 %s", notificationId).hasSize(1);
        return rows.getFirst();
    }

    /** 이 세계의 사용자들이 받은 알림의 {@code read_at}(미읽음은 {@link Instant#EPOCH} 로). */
    private Map<UUID, Instant> readAts() {
        Map<UUID, Instant> readAts = new LinkedHashMap<>();
        jdbc.sql("SELECT id, read_at FROM notifications WHERE recipient_id IN (:users) ORDER BY id")
                .param("users", List.of(world.member.id(), world.manager.id(), world.viewer.id(), world.nonMember.id(),
                        world.outsider.id()))
                .query((rs, rowNum) -> {
                    Instant readAt = JdbcValues.getInstant(rs, "read_at");
                    readAts.put(JdbcValues.getUuid(rs, "id"), readAt == null ? Instant.EPOCH : readAt);
                    return null;
                }).list();
        return readAts;
    }
}
