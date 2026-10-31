package com.taskflow.workflow;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static com.taskflow.support.api.WorkflowApi.archiveStatus;
import static com.taskflow.support.api.WorkflowApi.createStatus;
import static com.taskflow.support.api.WorkflowApi.statusId;
import static com.taskflow.support.api.WorkflowApi.statusPath;
import static com.taskflow.support.api.WorkflowApi.statusVersion;
import static com.taskflow.support.api.WorkflowApi.statusesPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.sql.DataSource;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 상태 보관 ↔ 상태를 지정하는 쓰기의 경쟁 (D-048 A-07, ADR-011 §3.4, 테스트 전략 TS-04 ①②) 과 D-059 회귀(기본 상태 단건 잠금).
 *
 * <h2>① 결정적 잠금 검증</h2>
 * 별도 연결({@link Blocker})이 상태 행을 {@code FOR UPDATE} 로 쥐고 {@code archived_at} 을 채운 채 커밋을 미루는 동안, 그 상태를 지정하는
 * 쓰기(Task 생성·상태 변경·그 상태의 보관된 Task 복원)는 상태 행 공유 잠금에서 기다린다({@link LockWaits} 로 확인 — 타이밍 운 없음).
 * 커밋하면 생성·상태 변경은 422 {@code INVALID_STATUS}, 복원은 기본 상태로 옮겨진다(D-046). 공유 잠금 재검사를 빼면 기다리지 않고
 * 곧바로 201·200 이 나와(옛 값을 읽음) 이 테스트가 실패한다.
 *
 * <h2>② 경쟁</h2>
 * 상태 S 보관(대체 R)과 ⓐ {@code statusId = S} 인 Task 생성 ⓑ S 로의 상태 변경 ⓒ 상태가 S 인 보관된 Task 의 복원을 배리어로 동시에 20회씩
 * — 매회 "보관되지 않은 Task 가 보관된 상태를 가리키는 행" 0(SQL), 500 없음, 결과는 순서에 따라 정해진 둘 중 하나다.
 *
 * <h2>D-059</h2>
 * 상태 행 하나가 배타 잠금된 동안(상태 수정·보관이 하듯) 다른 상태를 지정하거나 기본 상태로 만드는 Task 쓰기는 그 행을 기다리지 않는다 —
 * 기본 상태 조회가 프로젝트의 상태 행을 모두 공유 잠금하며 훑던 문제(P3 에서 넘김)의 회귀 테스트.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StatusArchiveRaceIntegrationTest extends IntegrationTest {

    private static final long RESPONSE_TIMEOUT_SECONDS = 90;
    private static final int RACE_ROUNDS = 20;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    private ProjectWorld world;
    private ExecutorService pool;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "statusrace");
    }

    @BeforeEach
    void startPool() {
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    // ── ① 결정적 잠금 검증 ─────────────────────────────────────────────────────────

    @Test
    @Tag("TS-04")
    @Tag("AC-143")
    void creatingATaskOnAStatusBeingArchivedWaitsForTheStatusRowThenFails() throws Exception {
        String project = freshProject("생성 대기");
        String review = createStatus(world.manager1(), project, "IN_PROGRESS", "검토");
        long tasksBefore = taskCount(project);

        ApiResponse response;
        try (Blocker blocker = Blocker.archiveStatus(dataSource, review)) {
            Future<ApiResponse> create = pool.submit(() -> world.pmember1().browser()
                    .post(tasksPath(project), Map.of("title", "보관되는 상태로", "statusId", review)));
            LockWaits.awaitAtLeast(1, "Task 생성이 상태 행 공유 잠금을 기다려야 한다");
            assertThat(create.isDone()).as("보관이 커밋되기 전에는 끝나지 않는다").isFalse();
            blocker.release();
            response = create.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        response.expectProblem(422, "INVALID_STATUS");
        assertThat(taskCount(project)).as("Task 미생성").isEqualTo(tasksBefore);
        assertThat(activeTasksOnArchivedStatuses(project)).isZero();
    }

    @Test
    @Tag("TS-04")
    @Tag("AC-143")
    void changingATaskToAStatusBeingArchivedWaitsForTheStatusRowThenFails() throws Exception {
        String project = freshProject("변경 대기");
        String review = createStatus(world.manager1(), project, "IN_PROGRESS", "검토");
        String task = createTask(world.pmember1(), project, "옮겨질 뻔한 Task");
        String toDo = statusId(world.manager1(), project, "To Do");

        ApiResponse response;
        try (Blocker blocker = Blocker.archiveStatus(dataSource, review)) {
            Future<ApiResponse> change = pool.submit(() -> world.pmember1().browser()
                    .patch(taskPath(task), Map.of("version", 0, "statusId", review)));
            LockWaits.awaitAtLeast(1, "상태 변경이 상태 행 공유 잠금을 기다려야 한다");
            assertThat(change.isDone()).as("보관이 커밋되기 전에는 끝나지 않는다").isFalse();
            blocker.release();
            response = change.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        response.expectProblem(422, "INVALID_STATUS");
        assertThat(TaskApi.get(world.pmember1(), task).jsonMap()).containsEntry("version", 0)
                .extracting(body -> ((Map<?, ?>) body.get("status")).get("id")).isEqualTo(toDo);
    }

    @Test
    @Tag("TS-04")
    @Tag("AC-148")
    void restoringATaskWhoseStatusIsBeingArchivedWaitsThenMovesItToTheDefaultStatus() throws Exception {
        String project = freshProject("복원 대기");
        String review = createStatus(world.manager1(), project, "IN_PROGRESS", "검토");
        String task = createTask(world.pmember1(), project, "보관된 Task", Map.of("statusId", review)).json("$.id");
        TaskApi.archive(world.pmember1(), task).expectStatus(200);
        long version = TaskApi.version(world.pmember1(), task);
        String toDo = statusId(world.manager1(), project, "To Do");

        ApiResponse response;
        try (Blocker blocker = Blocker.archiveStatus(dataSource, review)) {
            Future<ApiResponse> restore = pool.submit(() -> world.pmember1().browser()
                    .post(taskPath(task) + "/restore", Map.of("version", version)));
            LockWaits.awaitAtLeast(1, "복원이 상태 행 공유 잠금을 기다려야 한다");
            assertThat(restore.isDone()).as("보관이 커밋되기 전에는 끝나지 않는다").isFalse();
            blocker.release();
            response = restore.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        response.expectStatus(200);
        assertThat(response.<String>json("$.status.id")).as("보관된 상태 → 기본 상태(D-046)").isEqualTo(toDo);
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM task_activities
                 WHERE task_id = :t AND type = 'UPDATED' AND field = 'STATUS' AND cause = 'STATUS_ARCHIVED'
                """).param("t", UUID.fromString(task)).query(Long.class).single()).isEqualTo(1);
        assertThat(activeTasksOnArchivedStatuses(project)).isZero();
    }

    // ── D-059 — 기본 상태·지정 상태는 그 행만 잠근다 ────────────────────────────────────

    /**
     * 기본 상태가 아닌 "In Progress" 행이 배타 잠금된 동안(그 상태의 수정·보관이 하듯): ⓐ 상태를 생략한 생성(기본 상태 — 옛
     * {@code findDefaultForShare} 는 프로젝트의 상태 행을 모두 공유 잠금하며 훑어 여기서 기다렸다) ⓑ 다른 상태("Done")를 지정한 생성
     * ⓒ 상태가 "Done" 인 보관된 Task 의 복원 — 모두 잠금을 기다리지 않고 끝난다.
     */
    @Test
    void taskWritesLockOnlyTheStatusRowsTheyNameNotOtherStatusRows() throws Exception {
        String project = freshProject("단건 잠금");
        String inProgress = statusId(world.manager1(), project, "In Progress");
        String done = statusId(world.manager1(), project, "Done");
        String toDo = statusId(world.manager1(), project, "To Do");
        String archived = createTask(world.pmember1(), project, "보관된 완료 Task", Map.of("statusId", done))
                .json("$.id");
        TaskApi.archive(world.pmember1(), archived).expectStatus(200);
        long archivedVersion = TaskApi.version(world.pmember1(), archived);

        ApiResponse byDefault;
        ApiResponse named;
        ApiResponse restored;
        try (Blocker blocker = Blocker.lockStatus(dataSource, inProgress)) {
            Future<ApiResponse> withoutStatus = pool.submit(() -> world.pmember1().browser()
                    .post(tasksPath(project), Map.of("title", "기본 상태로")));
            assertThat(finishesWithin(withoutStatus, 15)).as("기본 상태 조회가 다른 상태 행을 기다리지 않는다(D-059)").isTrue();
            Future<ApiResponse> withStatus = pool.submit(() -> world.pmember1().browser()
                    .post(tasksPath(project), Map.of("title", "완료로", "statusId", done)));
            assertThat(finishesWithin(withStatus, 15)).as("지정한 상태 행만 잠근다").isTrue();
            Future<ApiResponse> restore = pool.submit(() -> world.pmember1().browser()
                    .post(taskPath(archived) + "/restore", Map.of("version", archivedVersion)));
            assertThat(finishesWithin(restore, 15)).as("복원은 그 Task 의 상태 행만 잠근다").isTrue();
            byDefault = withoutStatus.get();
            named = withStatus.get();
            restored = restore.get();
            blocker.release();
        }

        assertThat(byDefault.expectStatus(201).<String>json("$.status.id")).isEqualTo(toDo);
        assertThat(named.expectStatus(201).<String>json("$.status.id")).isEqualTo(done);
        assertThat(restored.expectStatus(200).<String>json("$.status.id")).isEqualTo(done);
    }

    // ── ② 경쟁 ───────────────────────────────────────────────────────────────────

    /** ⓐ 생성: 먼저 커밋되면 201 → 보관 이동으로 R 로 옮겨진다, 늦으면 422 {@code INVALID_STATUS}(Task 없음). */
    @Test
    @Tag("TS-04")
    void archivingAStatusWhileTasksAreCreatedOnItNeverLeavesAnActiveTaskOnIt() throws Exception {
        String project = freshProject("경쟁 생성");
        String replacement = statusId(world.manager1(), project, "In Progress");
        SoftAssertions softly = new SoftAssertions();
        for (int round = 0; round < RACE_ROUNDS; round++) {
            String status = createStatus(world.manager1(), project, "IN_PROGRESS", "생성 경쟁 " + round);
            String title = "경쟁 생성 " + round + " " + UUID.randomUUID();
            Race race = race(archive(project, status, replacement),
                    () -> world.pmember1().browser().post(tasksPath(project), Map.of("title", title, "statusId", status)));

            softly.assertThat(race.archive().status()).as("보관 %d: %s", round, race.archive().body()).isEqualTo(200);
            ApiResponse create = race.other();
            if (create.status() == 201) {
                softly.assertThat(statusOfTask(create.json("$.id"))).as("먼저 만든 Task 는 R 로 옮겨진다")
                        .isEqualTo(replacement);
            } else {
                softly.assertThat(create.status()).as("생성 %d: %s", round, create.body()).isEqualTo(422);
                softly.assertThat(create.code()).isEqualTo("INVALID_STATUS");
                softly.assertThat(jdbc.sql("SELECT COUNT(*) FROM tasks WHERE project_id = :p AND title = :t")
                        .param("p", UUID.fromString(project)).param("t", title).query(Long.class).single()).isZero();
            }
            softly.assertThat(activeTasksOnArchivedStatuses(project)).as("라운드 %d 불변식", round).isZero();
        }
        softly.assertAll();
    }

    /** ⓑ 상태 변경: 먼저 커밋되면 200 → 보관 이동으로 R, 늦으면 422 {@code INVALID_STATUS}(원래 상태 그대로). */
    @Test
    @Tag("TS-04")
    void archivingAStatusWhileTasksMoveOntoItNeverLeavesAnActiveTaskOnIt() throws Exception {
        String project = freshProject("경쟁 변경");
        String replacement = statusId(world.manager1(), project, "In Progress");
        String toDo = statusId(world.manager1(), project, "To Do");
        SoftAssertions softly = new SoftAssertions();
        for (int round = 0; round < RACE_ROUNDS; round++) {
            String status = createStatus(world.manager1(), project, "IN_PROGRESS", "변경 경쟁 " + round);
            String task = createTask(world.pmember1(), project, "변경 경쟁 " + round);
            Race race = race(archive(project, status, replacement),
                    () -> world.pmember1().browser().patch(taskPath(task), Map.of("version", 0, "statusId", status)));

            softly.assertThat(race.archive().status()).as("보관 %d: %s", round, race.archive().body()).isEqualTo(200);
            ApiResponse change = race.other();
            if (change.status() == 200) {
                softly.assertThat(statusOfTask(task)).as("먼저 옮긴 Task 는 R 로 옮겨진다").isEqualTo(replacement);
            } else {
                softly.assertThat(change.status()).as("변경 %d: %s", round, change.body()).isEqualTo(422);
                softly.assertThat(change.code()).isEqualTo("INVALID_STATUS");
                softly.assertThat(statusOfTask(task)).isEqualTo(toDo);
            }
            softly.assertThat(activeTasksOnArchivedStatuses(project)).as("라운드 %d 불변식", round).isZero();
        }
        softly.assertAll();
    }

    /** ⓒ 복원: 먼저 커밋되면 S 로 복원된 뒤 보관 이동으로 R, 늦으면 기본 상태로 복원된다(D-046 — {@code cause = STATUS_ARCHIVED}). */
    @Test
    @Tag("TS-04")
    void archivingAStatusWhileArchivedTasksOnItAreRestoredNeverLeavesAnActiveTaskOnIt() throws Exception {
        String project = freshProject("경쟁 복원");
        String replacement = statusId(world.manager1(), project, "In Progress");
        String toDo = statusId(world.manager1(), project, "To Do");
        SoftAssertions softly = new SoftAssertions();
        for (int round = 0; round < RACE_ROUNDS; round++) {
            String status = createStatus(world.manager1(), project, "IN_PROGRESS", "복원 경쟁 " + round);
            String task = createTask(world.pmember1(), project, "복원 경쟁 " + round, Map.of("statusId", status))
                    .json("$.id");
            TaskApi.archive(world.pmember1(), task).expectStatus(200);
            long version = TaskApi.version(world.pmember1(), task);
            Race race = race(archive(project, status, replacement),
                    () -> world.pmember1().browser().post(taskPath(task) + "/restore", Map.of("version", version)));

            softly.assertThat(race.archive().status()).as("보관 %d: %s", round, race.archive().body()).isEqualTo(200);
            softly.assertThat(race.other().status()).as("복원 %d: %s", round, race.other().body()).isEqualTo(200);
            softly.assertThat(statusOfTask(task)).as("R(복원이 먼저) 또는 기본 상태(보관이 먼저)").isIn(replacement, toDo);
            softly.assertThat(jdbc.sql("""
                    SELECT COUNT(*) FROM task_activities
                     WHERE task_id = :t AND field = 'STATUS' AND cause = 'STATUS_ARCHIVED'
                    """).param("t", UUID.fromString(task)).query(Long.class).single())
                    .as("어느 순서든 상태 보관 때문에 한 번 옮겨졌다").isEqualTo(1);
            softly.assertThat(activeTasksOnArchivedStatuses(project)).as("라운드 %d 불변식", round).isZero();
        }
        softly.assertAll();
    }

    // ── 집합 불변식 경쟁 (ADR-011 §3.4·§8 — 프로젝트 행 배타 잠금) ──────────────────────────

    /**
     * 활성 상태 29개에서 추가 두 건을 동시에 → 매회 정확히 하나만 201, 다른 하나는 422 {@code LIMIT_EXCEEDED}, 끝에 활성 30개(상한을
     * 넘지 않는다 — 계약 README §4.1 "동시 요청이 경쟁해도"). 다음 라운드는 이긴 쪽을 보관해 다시 29개로.
     */
    @Test
    @Tag("AC-153")
    void twoConcurrentCreatesAtTwentyNineActiveStatusesLetExactlyOneIn() throws Exception {
        String project = freshProject("상한 경쟁");
        for (int i = 4; i < 29; i++) {
            createStatus(world.manager1(), project, "IN_PROGRESS", "채움 " + i);
        }
        SoftAssertions softly = new SoftAssertions();
        for (int round = 0; round < 5; round++) {
            String first = "경쟁 A " + round;
            String second = "경쟁 B " + round;
            Race race = race(() -> world.manager1().browser().post(statusesPath(project), newStatus(first)),
                    () -> world.owner1().browser().post(statusesPath(project), newStatus(second)));
            List<Integer> codes = List.of(race.archive().status(), race.other().status());
            softly.assertThat(codes).as("라운드 %d: %s | %s", round, race.archive().body(), race.other().body())
                    .containsExactlyInAnyOrder(201, 422);
            List<ApiResponse> responses = List.of(race.archive(), race.other());
            int current = round;
            responses.stream().filter(response -> response.status() == 422).forEach(loser ->
                    softly.assertThat(loser.code()).as("라운드 %d", current).isEqualTo("LIMIT_EXCEEDED"));
            softly.assertThat(activeStatusCount(project)).as("라운드 %d — 상한 30", round).isEqualTo(30);
            // 다음 라운드를 위해 만들어진 것을 모두 보관해 29개로 되돌린다(상한이 깨졌으면 둘 다)
            responses.stream().filter(response -> response.status() == 201).forEach(created ->
                    archiveStatus(world.manager1(), project, created.json("$.id"), null).expectStatus(200));
        }
        softly.assertAll();
    }

    /**
     * 서로 다른 두 상태를 동시에 기본으로 지정 → 매회 끝에 기본 상태 정확히 1개(NFR-044), 500 없음. 프로젝트 행 잠금으로 직렬화되어 뒤의
     * 요청이 앞의 기본을 해제한다 — 다만 지금 기본이 둘 중 하나면 앞의 요청이 그 상태를 해제하며 {@code version} 을 올리므로(계약
     * {@code updateWorkflowStatus}) 뒤의 요청은 409 {@code VERSION_CONFLICT} 일 수 있다(조용히 덮어쓰지 않는다). 그래서 응답은 200 둘 또는
     * 200 + 409 다.
     */
    @Test
    @Tag("AC-147")
    void makingTwoStatusesTheDefaultAtOnceAlwaysLeavesExactlyOneDefault() throws Exception {
        String project = freshProject("기본 경쟁");
        String inProgress = statusId(world.manager1(), project, "In Progress");
        String backlog = createStatus(world.manager1(), project, "NOT_STARTED", "Backlog");
        SoftAssertions softly = new SoftAssertions();
        for (int round = 0; round < RACE_ROUNDS; round++) {
            long inProgressVersion = statusVersion(world.manager1(), project, inProgress);
            long backlogVersion = statusVersion(world.manager1(), project, backlog);
            Race race = race(
                    () -> world.manager1().browser().patch(statusPath(inProgress),
                            Map.of("version", inProgressVersion, "isDefault", true)),
                    () -> world.owner1().browser().patch(statusPath(backlog),
                            Map.of("version", backlogVersion, "isDefault", true)));
            for (ApiResponse response : List.of(race.archive(), race.other())) {
                softly.assertThat(response.status()).as("라운드 %d: %s", round, response.body()).isIn(200, 409);
                if (response.status() == 409) {
                    softly.assertThat(response.code()).isEqualTo("VERSION_CONFLICT");
                }
            }
            softly.assertThat(List.of(race.archive().status(), race.other().status())).as("라운드 %d", round)
                    .contains(200);
            softly.assertThat(jdbc.sql("""
                    SELECT COUNT(*) FROM workflow_statuses WHERE project_id = :p AND is_default = 1 AND archived_at IS NULL
                    """).param("p", UUID.fromString(project)).query(Long.class).single())
                    .as("라운드 %d — 기본 상태 정확히 1개", round).isEqualTo(1);
        }
        softly.assertAll();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private static Map<String, Object> newStatus(String name) {
        return Map.of("category", "IN_PROGRESS", "nameKo", name, "nameEn", name);
    }

    private long activeStatusCount(String project) {
        return jdbc.sql("SELECT COUNT(*) FROM workflow_statuses WHERE project_id = :p AND archived_at IS NULL")
                .param("p", UUID.fromString(project)).query(Long.class).single();
    }


    /** W1 의 새 프로젝트 — manager1 소유, pmember1=MEMBER(다른 테스트의 상태 보관과 섞이지 않게). */
    private String freshProject(String name) {
        String project = createProject(world.manager1(), world.w1(), name + " " + UUID.randomUUID().toString().substring(0, 8));
        addProjectMember(world.manager1(), project, world.pmember1(), "MEMBER");
        return project;
    }

    /** 보관 요청(버전은 지금 읽어 둔다 — 배리어 뒤에는 요청만 보낸다). */
    private Callable<ApiResponse> archive(String project, String status, String replacement) {
        long version = statusVersion(world.manager1(), project, status);
        return () -> world.manager1().browser().post(statusPath(status) + "/archive",
                Map.of("version", version, "replacementStatusId", replacement));
    }

    private record Race(ApiResponse archive, ApiResponse other) {
    }

    /** 두 요청을 배리어로 함께 출발시킨다. */
    private Race race(Callable<ApiResponse> archive, Callable<ApiResponse> other) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        Future<ApiResponse> first = pool.submit(() -> {
            barrier.await(30, TimeUnit.SECONDS);
            return archive.call();
        });
        Future<ApiResponse> second = pool.submit(() -> {
            barrier.await(30, TimeUnit.SECONDS);
            return other.call();
        });
        return new Race(first.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                second.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
    }

    /** D-048 A-07 이 막는 상태: 보관되지 않은 Task 가 보관된 상태를 가리킨다. */
    private long activeTasksOnArchivedStatuses(String project) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM tasks t JOIN workflow_statuses s ON s.id = t.status_id
                 WHERE t.project_id = :p AND t.archived_at IS NULL AND s.archived_at IS NOT NULL
                """).param("p", UUID.fromString(project)).query(Long.class).single();
    }

    private String statusOfTask(String task) {
        return jdbc.sql("SELECT status_id FROM tasks WHERE id = :t").param("t", UUID.fromString(task))
                .query(UUID.class).single().toString();
    }

    private long taskCount(String project) {
        return jdbc.sql("SELECT COUNT(*) FROM tasks WHERE project_id = :p").param("p", UUID.fromString(project))
                .query(Long.class).single();
    }

    private static boolean finishesWithin(Future<ApiResponse> response, long seconds)
            throws InterruptedException, ExecutionException {
        try {
            response.get(seconds, TimeUnit.SECONDS);
            return true;
        } catch (TimeoutException waiting) {
            return false;
        }
    }

    /**
     * 상태 행 잠금을 쥔 별도 연결(앱 풀의 연결 — READ COMMITTED). {@link #release()} 가 커밋해 잠금을 놓고, 닫으면 남은 것을 롤백한다
     * (단언이 실패해도 요청들이 끝나게).
     */
    private static final class Blocker implements AutoCloseable {

        private final Connection connection;

        private Blocker(Connection connection) {
            this.connection = connection;
        }

        /** 상태 행을 {@code FOR UPDATE} 로 쥔다(그 상태의 수정·보관이 하듯). */
        static Blocker lockStatus(DataSource dataSource, String statusId) throws SQLException {
            Blocker blocker = open(dataSource);
            blocker.lock(statusId);
            return blocker;
        }

        /** 상태 보관처럼: 상태 행을 {@code FOR UPDATE} 로 쥐고 {@code archived_at} 을 채운 채 커밋을 미룬다. */
        static Blocker archiveStatus(DataSource dataSource, String statusId) throws SQLException {
            Blocker blocker = lockStatus(dataSource, statusId);
            try (PreparedStatement update = blocker.connection.prepareStatement(
                    "UPDATE workflow_statuses SET archived_at = ?, version = version + 1 WHERE id = ?")) {
                update.setObject(1, LocalDateTime.of(2026, 10, 31, 0, 0));
                update.setString(2, statusId);
                assertThat(update.executeUpdate()).isEqualTo(1);
            }
            return blocker;
        }

        void release() throws SQLException {
            connection.commit();
        }

        @Override
        public void close() throws SQLException {
            try {
                connection.rollback();
            } finally {
                connection.close();
            }
        }

        private static Blocker open(DataSource dataSource) throws SQLException {
            Connection connection = dataSource.getConnection();
            try {
                connection.setAutoCommit(false);
                return new Blocker(connection);
            } catch (SQLException e) {
                connection.close();
                throw e;
            }
        }

        private void lock(String statusId) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT id FROM workflow_statuses WHERE id = ? FOR UPDATE")) {
                statement.setString(1, statusId);
                List<String> rows = new ArrayList<>();
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        rows.add(resultSet.getString(1));
                    }
                }
                assertThat(rows).as("blocker 가 잠근 상태 행").hasSize(1);
            }
        }
    }
}
