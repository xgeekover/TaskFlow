package com.taskflow.task;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.statusPath;
import static com.taskflow.support.api.WorkflowApi.archiveStatus;
import static com.taskflow.support.api.WorkflowApi.createStatus;
import static com.taskflow.support.api.WorkflowApi.replaceTransitions;
import static com.taskflow.support.api.WorkflowApi.statusId;
import static com.taskflow.support.api.WorkflowApi.transition;
import static com.taskflow.task.TaskDependencyIntegrationTest.assertField;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Task 상태 변경 (계약 {@code changeTaskStatus} — 칸반 이동, D-015·D-055·D-061·D-064, AC-064·AC-065·AC-066·AC-069, 테스트 전략 TS-04
 * 완결·TS-07·TS-09·TS-12·M-11). {@code updateTask} 의 {@code statusId} 변경과 같은 규칙·같은 코드 경로다 — 판정 순서 404 → 403 → 409
 * {@code PROJECT_ARCHIVED} → 409 {@code TASK_ARCHIVED} → 409 {@code VERSION_CONFLICT} → 422 {@code INVALID_STATUS} → 422
 * {@code TRANSITION_NOT_ALLOWED}.
 */
class TaskStatusChangeIntegrationTest extends IntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final long RESPONSE_TIMEOUT_SECONDS = 90;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    private TestApi api;
    private ExecutorService pool;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    /**
     * AC-064: {@code PATCH /tasks/T1/status {statusId:<진행 중>, version:0}} 200 — 계약 {@code Task}, {@code version} +1, 활동 이력
     * {@code UPDATED}/{@code STATUS}(스냅샷 {@code {"id","category","nameKo","nameEn"}}). 보드·리스트·상세 모두 "진행 중"(뷰 간 일관성).
     */
    @Test
    @Tag("AC-064")
    void changingTheStatusMovesTheTaskEverywhere() {
        ProjectWorld world = ProjectWorld.create(api, "stmove");
        String t1 = createTask(world.pmember1(), world.p1(), "T1");
        String toDo = statusId(world.manager1(), world.p1(), "To Do");
        String inProgress = statusId(world.manager1(), world.p1(), "In Progress");

        ApiResponse moved = world.pmember1().browser().patch(statusPath(t1), Map.of("statusId", inProgress, "version", 0))
                .expectStatus(200);
        assertThat(moved.jsonMap()).containsEntry("statusId", inProgress).containsEntry("version", 1);
        assertThat(moved.<String>json("$.status.category")).isEqualTo("IN_PROGRESS");
        assertThat(moved.<String>json("$.completedAt")).isNull();

        List<Map<String, Object>> updates = jdbc.sql("""
                SELECT field, cause, old_value, new_value FROM task_activities WHERE task_id = :t AND type = 'UPDATED'
                """).param("t", UUID.fromString(t1)).query().listOfRows();
        assertThat(updates).singleElement().satisfies(row -> {
            assertThat(row).containsEntry("field", "STATUS").containsEntry("cause", "USER");
            JsonNode before = JSON.readTree(row.get("old_value").toString());
            JsonNode after = JSON.readTree(row.get("new_value").toString());
            assertThat(before.path("id").asString()).isEqualTo(toDo);
            assertThat(before.path("category").asString()).isEqualTo("NOT_STARTED");
            assertThat(after.path("id").asString()).isEqualTo(inProgress);
            assertThat(after.path("nameEn").asString()).isEqualTo("In Progress");
            assertThat(after.propertyNames()).containsExactlyInAnyOrder("id", "category", "nameKo", "nameEn");
        });

        assertThat(TaskApi.get(world.viewer1(), t1).<String>json("$.statusId")).isEqualTo(inProgress);
        assertThat(world.viewer1().browser().get(TaskApi.tasksPath(world.p1())).expectStatus(200)
                .<List<String>>json("$.items[?(@.id == '" + t1 + "')].statusId")).containsExactly(inProgress);
        ApiResponse board = TaskApi.board(world.viewer1(), world.p1());
        assertThat(board.<List<String>>json("$.columns[?(@.status.id == '" + inProgress + "')].tasks[*].id"))
                .containsExactly(t1);
        assertThat(board.<List<Object>>json("$.columns[?(@.status.id == '" + toDo + "')].tasks[*]")).isEmpty();
    }

    /**
     * AC-065·TS-07: DONE 으로 들어가면 {@code completedAt} = 지금, 다른 DONE 상태로 옮겨도 처음 완료 시각 그대로, 나오면 null, CANCELLED
     * 도 null(완료 아님). 이름이 "완료"인 IN_PROGRESS 상태는 완료가 아니다(이름 ≠ 완료 여부). 이동마다 {@code version} +1.
     */
    @Test
    @Tag("AC-065")
    @Tag("TS-07")
    void completedAtFollowsTheDoneCategoryOnly() {
        ProjectWorld world = ProjectWorld.create(api, "stdone");
        RegisteredUser actor = world.pmember1();
        String t1 = createTask(actor, world.p1(), "T1");
        String inProgress = statusId(world.manager1(), world.p1(), "In Progress");
        String done = statusId(world.manager1(), world.p1(), "Done");
        String cancelled = statusId(world.manager1(), world.p1(), "Cancelled");
        String shipped = createStatus(world.manager1(), world.p1(), "DONE", "Shipped");
        String namedDone = createStatus(world.manager1(), world.p1(), "IN_PROGRESS", "완료");

        Instant before = Instant.now();
        ApiResponse completed = TaskApi.changeStatus(actor, t1, done).expectStatus(200);
        Instant completedAt = Instant.parse(completed.json("$.completedAt"));
        assertThat(completedAt).isBetween(before.minus(Duration.ofSeconds(5)), Instant.now().plus(Duration.ofSeconds(5)));
        assertThat(completed.<Integer>json("$.version")).isEqualTo(1);

        ApiResponse otherDone = TaskApi.changeStatus(actor, t1, shipped).expectStatus(200);
        assertThat(Instant.parse(otherDone.json("$.completedAt"))).as("DONE → DONE 은 처음 완료 시각 유지")
                .isEqualTo(completedAt);
        assertThat(TaskApi.changeStatus(actor, t1, inProgress).expectStatus(200).<String>json("$.completedAt")).isNull();
        assertThat(TaskApi.changeStatus(actor, t1, cancelled).expectStatus(200).<String>json("$.completedAt")).isNull();
        ApiResponse named = TaskApi.changeStatus(actor, t1, namedDone).expectStatus(200);
        assertThat(named.<String>json("$.completedAt")).as("이름이 '완료'여도 IN_PROGRESS").isNull();
        assertThat(named.<Integer>json("$.version")).isEqualTo(5);
    }

    /** 같은 상태면 변경 없이 200 — {@code version}·{@code updatedAt} 유지, 이력 없음(D-055). {@code version} 판정은 먼저라 오래된 판은 409. */
    @Test
    void theSameStatusIsANoOpButTheVersionStillMatters() {
        ProjectWorld world = ProjectWorld.create(api, "stsame");
        String t1 = createTask(world.pmember1(), world.p1(), "T1");
        String toDo = statusId(world.manager1(), world.p1(), "To Do");
        Map<String, Object> before = TaskApi.get(world.pmember1(), t1).jsonMap();

        ApiResponse same = world.pmember1().browser().patch(statusPath(t1), Map.of("statusId", toDo, "version", 0))
                .expectStatus(200);
        assertThat(same.jsonMap()).isEqualTo(before);
        assertThat(updateCount(t1)).isZero();
        world.pmember1().browser().patch(statusPath(t1), Map.of("statusId", toDo, "version", 7))
                .expectProblem(409, "VERSION_CONFLICT");
    }

    /**
     * TS-04 완결: 없는 상태·같은 사용자가 읽을 수 있는 다른 프로젝트의 상태·다른 워크스페이스의 상태·이 프로젝트의 보관된 상태 → 모두 같은
     * 본문의 422 {@code INVALID_STATUS}(존재 은닉), Task 불변.
     */
    @Test
    @Tag("TS-04")
    @Tag("AC-142")
    void theStatusMustBeAnActiveStatusOfThisProject() {
        ProjectWorld world = ProjectWorld.create(api, "ststatus");
        RegisteredUser actor = world.pmember1();
        String t1 = createTask(actor, world.p1(), "T1");
        String p2 = createProject(world.manager1(), world.w1(), "ststatus P2");
        addProjectMember(world.manager1(), p2, actor, "MEMBER");
        String otherProject = statusId(world.manager1(), p2, "In Progress");
        String foreignProject = createProject(world.outsider(), world.w2(), "ststatus W2");
        String otherWorkspace = statusId(world.outsider(), foreignProject, "In Progress");
        String retired = createStatus(world.manager1(), world.p1(), "IN_PROGRESS", "은퇴");
        archiveStatus(world.manager1(), world.p1(), retired, null).expectStatus(200);
        Map<String, Object> before = TaskApi.get(actor, t1).jsonMap();

        Map<String, Object> missing = change(actor, t1, UUID.randomUUID().toString(), 0)
                .expectProblem(422, "INVALID_STATUS").problemWithoutTraceAndInstance();
        for (String status : List.of(otherProject, otherWorkspace, retired)) {
            assertThat(change(actor, t1, status, 0).expectProblem(422, "INVALID_STATUS").problemWithoutTraceAndInstance())
                    .as("상태 %s — 없는 상태와 같은 본문", status).isEqualTo(missing);
        }
        assertThat(TaskApi.get(actor, t1).jsonMap()).isEqualTo(before);
        assertThat(updateCount(t1)).isZero();
    }

    /**
     * AC-069: {@code enforceTransitions=true} 이고 허용 전환이 할 일→진행 중, 진행 중→완료 뿐이면 할 일→완료는 422
     * {@code TRANSITION_NOT_ALLOWED}(상태 그대로), 허용 전환은 200. 끄면 같은 이동이 200. 같은 상태로의 "이동"은 전환이 아니다.
     */
    @Test
    @Tag("AC-069")
    void transitionsAreEnforcedOnlyWhenTheProjectSaysSo() {
        ProjectWorld world = ProjectWorld.create(api, "sttrans");
        RegisteredUser actor = world.pmember1();
        String toDo = statusId(world.manager1(), world.p1(), "To Do");
        String inProgress = statusId(world.manager1(), world.p1(), "In Progress");
        String done = statusId(world.manager1(), world.p1(), "Done");
        replaceTransitions(world.manager1(), world.p1(), true,
                List.of(transition(toDo, inProgress), transition(inProgress, done))).expectStatus(200);
        String t1 = createTask(actor, world.p1(), "T1");
        String t2 = createTask(actor, world.p1(), "T2");

        change(actor, t1, done, 0).expectProblem(422, "TRANSITION_NOT_ALLOWED");
        assertThat(TaskApi.get(actor, t1).jsonMap()).containsEntry("statusId", toDo).containsEntry("version", 0);
        change(actor, t1, toDo, 0).expectStatus(200);
        change(actor, t1, inProgress, 0).expectStatus(200);
        change(actor, t1, done, 1).expectStatus(200);
        change(actor, t1, toDo, 2).expectProblem(422, "TRANSITION_NOT_ALLOWED");

        replaceTransitions(world.manager1(), world.p1(), false, List.of()).expectStatus(200);
        change(actor, t2, done, 0).expectStatus(200);
    }

    /** TS-09: 오래된 {@code version} 은 409 {@code VERSION_CONFLICT} + {@code currentVersion}, 아무것도 바꾸지 않는다. */
    @Test
    @Tag("TS-09")
    @Tag("AC-346")
    void aStaleVersionConflicts() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "stversion");
        String t1 = createTask(world.pmember1(), world.p1(), "T1");
        String inProgress = statusId(world.manager1(), world.p1(), "In Progress");
        String done = statusId(world.manager1(), world.p1(), "Done");
        TaskApi.patch(world.pmember1(), t1, Map.of("title", "다른 사람이 먼저")).expectStatus(200);

        ApiResponse conflict = change(world.pmember1(), t1, inProgress, 0).expectProblem(409, "VERSION_CONFLICT");
        assertThat(conflict.<Integer>json("$.currentVersion")).isEqualTo(1);
        assertThat(TaskApi.get(world.pmember1(), t1).<String>json("$.status.nameEn")).isEqualTo("To Do");
        // 같은 version 으로 동시에 둘 — 하나만 200, 다른 하나는 409(500 없음)
        List<ApiResponse> responses = race(() -> change(world.pmember1(), t1, inProgress, 1),
                () -> change(world.manager1(), t1, done, 1));
        assertThat(responses).extracting(ApiResponse::status).containsExactlyInAnyOrder(200, 409);
        assertThat(TaskApi.version(world.pmember1(), t1)).isEqualTo(2);
    }

    /** TS-12: 보관된 Task 409 {@code TASK_ARCHIVED}, 보관된 프로젝트 409 {@code PROJECT_ARCHIVED}(바깥이 먼저). */
    @Test
    @Tag("TS-12")
    void archivedTasksAndProjectsAreReadOnly() {
        ProjectWorld world = ProjectWorld.create(api, "starch");
        String t1 = createTask(world.pmember1(), world.p1(), "T1");
        String t2 = createTask(world.pmember1(), world.p1(), "T2");
        String inProgress = statusId(world.manager1(), world.p1(), "In Progress");
        TaskApi.archive(world.pmember1(), t1).expectStatus(200);

        change(world.pmember1(), t1, inProgress, 1).expectProblem(409, "TASK_ARCHIVED");
        long version = ProjectWorld.projectVersion(world.manager1(), world.p1());
        world.manager1().browser().post("/api/v1/projects/" + world.p1() + "/archive", Map.of("version", version))
                .expectStatus(200);
        change(world.pmember1(), t2, inProgress, 0).expectProblem(409, "PROJECT_ARCHIVED");
        change(world.pmember1(), t1, inProgress, 1).expectProblem(409, "PROJECT_ARCHIVED");
    }

    /**
     * M-11: MEMBER 이상(워크스페이스 OWNER·ADMIN 은 암묵적 MANAGER), VIEWER 는 참여자로 등록돼 있어도 403(AC-066 — 참여는 권한을 주지
     * 않는다). 비구성원·다른 워크스페이스는 없는 Task 와 같은 404, 세션 없음 401. VIEWER 의 보관 Task 상태 변경은 403(409 아님 — V-19).
     */
    @Test
    @Tag("M-11")
    @Tag("AC-066")
    void onlyMembersAndAboveChangeTheStatus() {
        ProjectWorld world = ProjectWorld.create(api, "stauth");
        String t1 = createTask(world.pmember1(), world.p1(), "T1",
                Map.of("participantIds", List.of(world.viewer1().id().toString()))).json("$.id");
        String inProgress = statusId(world.manager1(), world.p1(), "In Progress");
        String toDo = statusId(world.manager1(), world.p1(), "To Do");
        Map<String, Object> missing = change(world.wsmember2(), UUID.randomUUID().toString(), inProgress, 0)
                .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();

        change(world.viewer1(), t1, inProgress, 0).expectProblem(403, "ACCESS_DENIED");
        for (RegisteredUser stranger : List.of(world.wsmember2(), world.outsider())) {
            assertThat(change(stranger, t1, inProgress, 0).expectProblem(404, "RESOURCE_NOT_FOUND")
                    .problemWithoutTraceAndInstance()).isEqualTo(missing);
        }
        api.anonymous().patch(statusPath(t1), Map.of("statusId", inProgress, "version", 0))
                .expectProblem(401, "AUTHENTICATION_REQUIRED");
        world.pmember1().browser().withoutCsrfHeader().patch(statusPath(t1), Map.of("statusId", inProgress, "version", 0))
                .expectProblem(403, "CSRF_INVALID");
        assertThat(TaskApi.version(world.pmember1(), t1)).isZero();

        change(world.admin1(), t1, inProgress, 0).expectStatus(200);
        change(world.owner1(), t1, toDo, 1).expectStatus(200);
        TaskApi.archive(world.pmember1(), t1).expectStatus(200);
        change(world.viewer1(), t1, inProgress, 3).expectProblem(403, "ACCESS_DENIED");
    }

    /**
     * 본문은 계약 그대로만(400 {@code VALIDATION_FAILED}): {@code version}·{@code statusId} 누락·null = {@code REQUIRED}, UUID 가 아니면
     * {@code INVALID_FORMAT}, 문자열 {@code version} 은 {@code INVALID_FORMAT}(D-063), 알 수 없는 속성 {@code UNKNOWN_FIELD}. 경로가 UUID
     * 가 아니면 404(본문 오류보다 먼저 — D-049).
     */
    @Test
    void theRequestBodyIsStrict() {
        ProjectWorld world = ProjectWorld.create(api, "stbody");
        RegisteredUser actor = world.pmember1();
        String t1 = createTask(actor, world.p1(), "T1");
        String inProgress = statusId(world.manager1(), world.p1(), "In Progress");
        String path = statusPath(t1);

        assertField(actor.browser().patch(path, Map.of("statusId", inProgress)), "version", "REQUIRED");
        assertField(actor.browser().patch(path, Map.of("version", 0)), "statusId", "REQUIRED");
        Map<String, Object> nullStatus = new HashMap<>();
        nullStatus.put("version", 0);
        nullStatus.put("statusId", null);
        assertField(actor.browser().patch(path, nullStatus), "statusId", "REQUIRED");
        assertField(actor.browser().patch(path, Map.of("version", 0, "statusId", "진행 중")), "statusId",
                "INVALID_FORMAT");
        assertField(actor.browser().patch(path, Map.of("version", "0", "statusId", inProgress)), "version",
                "INVALID_FORMAT");
        assertField(actor.browser().patch(path, Map.of("version", 0, "statusId", inProgress, "title", "x")), "title",
                "UNKNOWN_FIELD");
        actor.browser().patch(TaskApi.taskPath("not-a-uuid") + "/status", Map.of("version", "x"))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(TaskApi.version(actor, t1)).isZero();
    }

    /**
     * TS-04 ①(D-048 A-07) — {@code changeTaskStatus} 도 {@code updateTask} 와 같이 지정한 상태 행을 공유 잠금으로 다시 읽는다: 별도 연결이
     * 그 상태 행을 {@code FOR UPDATE} 로 쥐고 {@code archived_at} 을 채운 채 커밋을 미루는 동안 상태 변경은 기다리고({@link LockWaits}),
     * 커밋되면 422 {@code INVALID_STATUS} — Task 는 그대로다.
     */
    @Test
    @Tag("TS-04")
    @Tag("AC-143")
    void changingToAStatusBeingArchivedWaitsForTheStatusRowThenFails() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "stlock");
        String review = createStatus(world.manager1(), world.p1(), "IN_PROGRESS", "검토");
        String t1 = createTask(world.pmember1(), world.p1(), "옮겨질 뻔한 Task");

        ApiResponse response;
        try (StatusBlocker blocker = StatusBlocker.archive(dataSource, review)) {
            Future<ApiResponse> change = pool.submit(() -> change(world.pmember1(), t1, review, 0));
            LockWaits.awaitAtLeast(1, "상태 변경이 상태 행 공유 잠금을 기다려야 한다");
            assertThat(change.isDone()).as("보관이 커밋되기 전에는 끝나지 않는다").isFalse();
            blocker.release();
            response = change.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        response.expectProblem(422, "INVALID_STATUS");
        assertThat(TaskApi.get(world.pmember1(), t1).jsonMap()).containsEntry("version", 0);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private static ApiResponse change(RegisteredUser actor, String taskId, String statusId, long version) {
        return actor.browser().patch(statusPath(taskId), Map.of("statusId", statusId, "version", version));
    }

    private long updateCount(String taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE task_id = :t AND type = 'UPDATED'")
                .param("t", UUID.fromString(taskId)).query(Long.class).single();
    }

    private List<ApiResponse> race(Callable<ApiResponse> one, Callable<ApiResponse> other) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        List<Future<ApiResponse>> futures = new ArrayList<>();
        for (Callable<ApiResponse> request : List.of(one, other)) {
            futures.add(pool.submit(() -> {
                barrier.await(30, TimeUnit.SECONDS);
                return request.call();
            }));
        }
        List<ApiResponse> responses = new ArrayList<>();
        for (Future<ApiResponse> future : futures) {
            ApiResponse response = future.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertThat(response.status()).as("500 없음 — 본문: %s", response.body()).isLessThan(500);
            responses.add(response);
        }
        return responses;
    }

    /** 상태 보관처럼: 상태 행을 {@code FOR UPDATE} 로 쥐고 {@code archived_at} 을 채운 채 커밋을 미루는 별도 연결. 닫으면 롤백. */
    private static final class StatusBlocker implements AutoCloseable {

        private final Connection connection;

        private StatusBlocker(Connection connection) {
            this.connection = connection;
        }

        static StatusBlocker archive(DataSource dataSource, String statusId) throws SQLException {
            Connection connection = dataSource.getConnection();
            connection.setAutoCommit(false);
            StatusBlocker blocker = new StatusBlocker(connection);
            try (PreparedStatement lock = connection.prepareStatement(
                    "SELECT id FROM workflow_statuses WHERE id = ? FOR UPDATE");
                 PreparedStatement update = connection.prepareStatement(
                         "UPDATE workflow_statuses SET archived_at = ?, version = version + 1 WHERE id = ?")) {
                lock.setString(1, statusId);
                try (ResultSet resultSet = lock.executeQuery()) {
                    assertThat(resultSet.next()).as("blocker 가 잠근 상태 행").isTrue();
                }
                update.setObject(1, LocalDateTime.of(2026, 10, 31, 0, 0));
                update.setString(2, statusId);
                assertThat(update.executeUpdate()).isEqualTo(1);
            } catch (SQLException | RuntimeException e) {
                blocker.close();
                throw e;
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
    }
}
