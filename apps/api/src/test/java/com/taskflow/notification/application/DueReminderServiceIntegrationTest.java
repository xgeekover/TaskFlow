package com.taskflow.notification.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.notification.application.DueReminderService.DueReminderRun;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.FailureTrigger;
import com.taskflow.support.IntegrationTest;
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
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 마감 임박·지연 작업 (ADR-012 §3.6·§8, D-026a·D-073, testing-strategy §13.7). 트리거는 테스트에서 꺼져 있고(E-14) 서비스를 직접
 * 부른다. 후보 창은 DB 전체 Task 를 보므로 테스트마다 <b>다른 먼 미래의 날짜</b>(서로·다른 테스트와 겹치지 않는 해)를 쓴다 — 그 창에는
 * 그 테스트의 Task 만 있다. "오늘"은 인자 {@code now} 로, 알림의 {@code createdAt} 은 실제 시계로 정해진다.
 */
class DueReminderServiceIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DueReminderService dueReminders;

    @Autowired
    Clock clock;

    private ProjectWorld world;

    @BeforeEach
    void setUp() {
        world = ProjectWorld.create(new TestApi(mockMvc), "ndue");
    }

    /** 경계(서울 담당자, 오늘 = 2420-01-10): 오늘·오늘+3 → 임박, 오늘+4 → 없음, 어제·오늘−7 → 지연, 오늘−8 → 없음(회수 창 7일). */
    @Test
    @Tag("ADR-012")
    void boundariesOfDueSoonAndTheSevenDayOverdueWindow() {
        LocalDate today = LocalDate.of(2420, 1, 10);
        Map<String, String> tasks = new LinkedHashMap<>();
        for (int offset : new int[] {0, 3, 4, -1, -7, -8}) {
            tasks.put(String.valueOf(offset), dueTask(world.pmember1(), today.plusDays(offset)));
        }

        DueReminderRun run = dueReminders.run(Instant.parse("2420-01-10T03:00:00Z"));

        assertThat(run.failedChunks()).isZero();
        assertThat(run.candidates()).as("창 [U − 8, U + 4] — 여섯 다 후보").isEqualTo(6);
        assertThat(run.created()).isEqualTo(4);
        assertThat(types(tasks.get("0"))).containsExactly("TASK_DUE_SOON");
        assertThat(types(tasks.get("3"))).containsExactly("TASK_DUE_SOON");
        assertThat(types(tasks.get("4"))).isEmpty();
        assertThat(types(tasks.get("-1"))).containsExactly("TASK_OVERDUE");
        assertThat(types(tasks.get("-7"))).containsExactly("TASK_OVERDUE");
        assertThat(types(tasks.get("-8"))).isEmpty();
        assertThat(keys(tasks.get("0"))).containsExactly("due_soon:" + tasks.get("0") + ":" + today);
        assertThat(keys(tasks.get("-1"))).containsExactly("overdue:" + tasks.get("-1") + ":" + today.minusDays(1));

        Map<String, Object> row = jdbc.sql("""
                SELECT recipient_id, actor_id, project_id, comment_id, created_at FROM notifications
                 WHERE task_id = :t AND type = 'TASK_DUE_SOON'
                """).param("t", UUID.fromString(tasks.get("0"))).query().singleRow();
        assertThat(row.get("recipient_id")).hasToString(world.pmember1().id().toString());
        assertThat(row.get("actor_id")).as("스케줄 작업 — 행위자 없음").isNull();
        assertThat(row.get("comment_id")).isNull();
        assertThat(row.get("project_id")).hasToString(world.p1());
        assertThat(jdbc.sql("SELECT created_at FROM notifications WHERE task_id = :t AND type = 'TASK_DUE_SOON'")
                .param("t", UUID.fromString(tasks.get("0"))).query((rs, n) -> JdbcValues.getInstant(rs, "created_at"))
                .single()).as("createdAt 은 실제 시각(인자 now 가 아님)").isBefore(clock.instant().plusSeconds(1))
                .isAfter(clock.instant().minusSeconds(600));
    }

    /** 같은 UTC 시각, 서울(다음 날 05:00)과 LA(그날 12:00)의 오늘이 다르다 — 같은 마감일이 서울에는 지연, LA 에는 임박(D-007). */
    @Test
    @Tag("D-007")
    void theAssigneesTimeZoneDecidesToday() {
        RegisteredUser seoul = world.pmember1();
        RegisteredUser losAngeles = world.manager1();
        setTimeZone(losAngeles, "America/Los_Angeles");
        LocalDate due = LocalDate.of(2421, 2, 10);
        String seoulTask = dueTask(seoul, due);
        String laTask = dueTask(losAngeles, due);

        dueReminders.run(Instant.parse("2421-02-10T20:00:00Z"));

        assertThat(types(seoulTask)).containsExactly("TASK_OVERDUE");
        assertThat(types(laTask)).containsExactly("TASK_DUE_SOON");
    }

    /**
     * 후보 창의 양 끝(시간대 UTC−12·UTC+14): UTC−12 의 오늘은 U − 1 이라 마감 U − 1 은 임박, 마감 U − 8(그 사람의 오늘 − 7)은 지연. UTC+14 의
     * 오늘은 U + 1 이라 마감 U + 4(그 사람의 오늘 + 3)는 임박. 창을 [U − 7, U + N] 처럼 좁히면 빠진다(가드).
     */
    @Test
    @Tag("D-007")
    void extremeTimeZonesAtTheEdgesOfTheCandidateWindowAreCovered() {
        RegisteredUser west = world.pmember1();
        RegisteredUser east = world.manager1();
        setTimeZone(west, "Etc/GMT+12");
        setTimeZone(east, "Pacific/Kiritimati");
        LocalDate u = LocalDate.of(2422, 3, 20);
        String westDueSoon = dueTask(west, u.minusDays(1));
        String westOverdue = dueTask(west, u.minusDays(8));
        dueReminders.run(Instant.parse("2422-03-20T00:30:00Z"));

        LocalDate v = LocalDate.of(2422, 4, 20);
        String eastDueSoon = dueTask(east, v.plusDays(4));
        String eastTooFar = dueTask(east, v.plusDays(5));
        dueReminders.run(Instant.parse("2422-04-20T23:30:00Z"));

        assertThat(types(westDueSoon)).as("UTC−12: 오늘(U − 1) 마감").containsExactly("TASK_DUE_SOON");
        assertThat(types(westOverdue)).as("UTC−12: 오늘 − 7 = U − 8").containsExactly("TASK_OVERDUE");
        assertThat(types(eastDueSoon)).as("UTC+14: 오늘 + 3 = U + 4").containsExactly("TASK_DUE_SOON");
        assertThat(types(eastTooFar)).isEmpty();
    }

    /** 제외: 보관된 Task·보관된 프로젝트·DONE·CANCELLED·담당자 없음(D-015·D-018, ADR-012 §3.3). */
    @Test
    void archivedFinishedAndUnassignedTasksAreSkipped() {
        LocalDate due = LocalDate.of(2423, 5, 11);
        String open = dueTask(world.pmember1(), due);
        String archived = dueTask(world.pmember1(), due);
        TaskApi.archive(world.manager1(), archived).expectStatus(200);
        String done = dueTask(world.pmember1(), due);
        TaskApi.changeStatus(world.manager1(), done, WorkflowApi.statusId(world.manager1(), world.p1(), "Done"))
                .expectStatus(200);
        String cancelled = dueTask(world.pmember1(), due);
        TaskApi.changeStatus(world.manager1(), cancelled,
                WorkflowApi.statusId(world.manager1(), world.p1(), "Cancelled")).expectStatus(200);
        String unassigned = TaskApi.createTask(world.manager1(), world.p1(), "담당자 없음", Map.of("dueDate", due.toString()))
                .json("$.id");
        String p2 = ProjectWorld.createProject(world.manager1(), world.w1(), "보관될 프로젝트");
        ProjectWorld.addProjectMember(world.manager1(), p2, world.pmember1(), "MEMBER");
        String inArchivedProject = TaskApi.createTask(world.manager1(), p2, "보관 프로젝트의 Task",
                Map.of("assigneeId", world.pmember1().id().toString(), "dueDate", due.toString())).json("$.id");
        world.manager1().browser().post("/api/v1/projects/" + p2 + "/archive",
                Map.of("version", ProjectWorld.projectVersion(world.manager1(), p2))).expectStatus(200);

        DueReminderRun run = dueReminders.run(Instant.parse("2423-05-10T03:00:00Z"));

        assertThat(run.candidates()).isEqualTo(1);
        assertThat(types(open)).containsExactly("TASK_DUE_SOON");
        for (String skipped : List.of(archived, done, cancelled, unassigned, inArchivedProject)) {
            assertThat(types(skipped)).as(skipped).isEmpty();
        }
    }

    /** 멱등: 같은 시각 두 번 → 두 번째 생성 0, 마감일이 바뀌면 새 키로 새 알림 1건(ADR-012 §8). */
    @Test
    @Tag("NFR-043")
    void runningTwiceCreatesNothingNewButAMovedDueDateIsNotifiedAgain() {
        LocalDate today = LocalDate.of(2424, 6, 10);
        String task = dueTask(world.pmember1(), today.plusDays(1));
        Instant now = Instant.parse("2424-06-10T03:00:00Z");

        assertThat(dueReminders.run(now).created()).isEqualTo(1);
        DueReminderRun second = dueReminders.run(now);
        assertThat(second.candidates()).isEqualTo(1);
        assertThat(second.created()).as("두 번째 실행").isZero();
        assertThat(second.failedChunks()).as("중복은 실패가 아니라 무시").isZero();
        assertThat(keys(task)).hasSize(1);

        TaskApi.changeSchedule(world.manager1(), task, null, today.plusDays(2).toString()).expectStatus(200);
        DueReminderRun moved = dueReminders.run(now);
        assertThat(moved.created()).isEqualTo(1);
        assertThat(moved.failedChunks()).isZero();
        assertThat(keys(task)).containsExactlyInAnyOrder("due_soon:" + task + ":" + today.plusDays(1),
                "due_soon:" + task + ":" + today.plusDays(2));
    }

    /**
     * 청크마다 트랜잭션: 청크 2건씩 셋(2·2·1)에서 둘째 청크의 삽입을 실패시키면 그 청크만 롤백되고 첫째·셋째는 커밋된다 — 실패는 결과에
     * 남는다. 다음 실행이 빠진 둘만 만든다(중복 없음).
     */
    @Test
    void eachChunkIsItsOwnTransaction() {
        LocalDate today = LocalDate.of(2425, 7, 10);
        List<String> created = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            created.add(dueTask(world.pmember1(), today.plusDays(1)));
        }
        List<String> ordered = jdbc.sql("SELECT id FROM tasks WHERE id IN (:ids) ORDER BY id")
                .param("ids", created.stream().map(UUID::fromString).toList()).query(String.class).list();
        Instant now = Instant.parse("2425-07-10T03:00:00Z");

        DueReminderRun failing;
        try (FailureTrigger ignored = FailureTrigger.arm(jdbc, "BEFORE INSERT", "notifications",
                "NEW.task_id = '" + ordered.get(2) + "'")) {
            failing = dueReminders.run(now, 2);
        }

        assertThat(failing.chunks()).isEqualTo(3);
        assertThat(failing.candidates()).isEqualTo(5);
        assertThat(failing.created()).as("첫째(2)·셋째(1) 청크").isEqualTo(3);
        assertThat(failing.failures()).hasSize(1).first().satisfies(failure -> {
            assertThat(failure.chunk()).isEqualTo(2);
            assertThat(failure.firstTaskId()).hasToString(ordered.get(2));
            assertThat(failure.lastTaskId()).hasToString(ordered.get(3));
        });
        assertThat(ordered).extracting(task -> types(task).size()).containsExactly(1, 1, 0, 0, 1);

        DueReminderRun retry = dueReminders.run(now, 2);
        assertThat(retry.failedChunks()).isZero();
        assertThat(retry.created()).isEqualTo(2);
        assertThat(ordered).extracting(task -> types(task).size()).containsExactly(1, 1, 1, 1, 1);
    }

    /** 두 실행이 동시에 돌아도(두 인스턴스·겹친 실행) 키마다 1건 — 오류·교착 없음(NFR-043, ADR-012 §3.6 멱등). */
    @Test
    @Tag("NFR-043")
    void concurrentRunsNeitherFailNorDuplicate() throws Exception {
        LocalDate today = LocalDate.of(2426, 8, 10);
        List<String> tasks = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            tasks.add(dueTask(world.pmember1(), today.plusDays(i)));
        }
        Instant now = Instant.parse("2426-08-10T03:00:00Z");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CyclicBarrier barrier = new CyclicBarrier(2);
            List<Future<DueReminderRun>> runs = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                runs.add(pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return dueReminders.run(now);
                }));
            }
            int created = 0;
            for (Future<DueReminderRun> run : runs) {
                DueReminderRun result = run.get(30, TimeUnit.SECONDS);
                assertThat(result.failedChunks()).isZero();
                created += result.created();
            }
            assertThat(created).as("두 실행의 생성 합 = 키 수").isEqualTo(3);
            assertThat(tasks).allSatisfy(task -> assertThat(types(task)).containsExactly("TASK_DUE_SOON"));
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * 요약 Task 의 마감 알림(D-129 — WBS-06): 요약도 저장된(집계된) {@code due_date} 로 다른 Task 처럼 다룬다. 담당자가 있는 요약 S 의 자식
     * 일정이 바뀌면 S 의 마감이 자식의 마감으로 집계되고, 그 날짜로 임박 알림이 한 건 생긴다. 집계 자체는 알림 행을 만들지 않는다.
     */
    @Test
    @Tag("AC-383")
    void aSummaryTaskGetsADueReminderForItsRolledUpDueDate() {
        LocalDate today = LocalDate.of(2427, 9, 10);
        String summary = TaskApi.createTask(world.manager1(), world.p1(), "요약 마감",
                Map.of("assigneeId", world.pmember1().id().toString())).json("$.id");
        String child = TaskApi.createSubtask(world.manager1(), world.p1(), summary, "자식");
        long before = jdbc.sql("SELECT COUNT(*) FROM notifications").query(Long.class).single();
        TaskApi.changeSchedule(world.manager1(), child, null, today.plusDays(2).toString()).expectStatus(200);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM notifications").query(Long.class).single())
                .as("집계는 알림 행을 만들지 않는다").isEqualTo(before);
        assertThat(TaskApi.get(world.pmember1(), summary).jsonMap()).as("마감만 있는 자식 — 그날 하루")
                .containsEntry("startDate", today.plusDays(2).toString())
                .containsEntry("dueDate", today.plusDays(2).toString());

        dueReminders.run(Instant.parse("2427-09-10T03:00:00Z"));

        assertThat(types(summary)).as("요약의 집계된 마감으로 임박 알림").containsExactly("TASK_DUE_SOON");
        assertThat(keys(summary)).containsExactly("due_soon:" + summary + ":" + today.plusDays(2));
        assertThat(types(child)).as("자식은 담당자가 없어 알림 없음").isEmpty();
    }

    // ── 도움 ─────────────────────────────────────────────────────────────────────

    /** manager1 이 만든, {@code assignee} 담당·그 마감일의 Task. */
    private String dueTask(RegisteredUser assignee, LocalDate due) {
        return TaskApi.createTask(world.manager1(), world.p1(), "마감 " + due,
                Map.of("assigneeId", assignee.id().toString(), "dueDate", due.toString())).json("$.id");
    }

    /** 그 Task 의 마감 알림 유형. */
    private List<String> types(String task) {
        return jdbc.sql("""
                SELECT type FROM notifications
                 WHERE task_id = :t AND type IN ('TASK_DUE_SOON', 'TASK_OVERDUE') ORDER BY created_at, id
                """).param("t", UUID.fromString(task)).query(String.class).list();
    }

    private List<String> keys(String task) {
        return jdbc.sql("""
                SELECT dedupe_key FROM notifications
                 WHERE task_id = :t AND type IN ('TASK_DUE_SOON', 'TASK_OVERDUE') ORDER BY dedupe_key
                """).param("t", UUID.fromString(task)).query(String.class).list();
    }

    private static void setTimeZone(RegisteredUser user, String zone) {
        int version = user.browser().get("/api/v1/auth/me").expectStatus(200).json("$.version");
        user.browser().patch("/api/v1/auth/me", Map.of("timeZone", zone, "version", version)).expectStatus(200);
    }
}
