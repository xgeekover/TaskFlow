package com.taskflow.security;

import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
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
 * WBS-14 보안 검토 가설 1 (security-review WBS14-2 #1 — D-133·D-071·D-069 P5-S-02): 계층 쓰기·읽기가 요청이 준 <b>남의</b> Task ID
 * ({@code parentTaskId}·{@code afterTaskId}·{@code rootTaskId}) 의 행 잠금이나 그 Task 가 속한 프로젝트 행 잠금을 기다리지 않고, 답은 무작위
 * UUID 와 같다. 잠금 대기가 생기면 "그 ID 가 있고 지금 누가 쓰는 중"이라는 시간 오라클이 된다.
 *
 * <p>기존 {@code TaskHierarchyConcurrencyIntegrationTest#aForeignParentIsRejectedLikeARandomIdWithoutWaitingForItsRowLock} 은 같은
 * 워크스페이스의 다른 프로젝트 Task 행만 쥐고 쓰기만 본다. 여기는 그 빈칸 — <b>다른 워크스페이스</b> Task, 그 Task 의 <b>프로젝트 행</b>
 * ({@code moveTask}·의존성 변경이 {@code FOR UPDATE} 로 쥐는 행 — D-133 ⓐ)까지 함께 쥔 상태, 그리고 {@code rootTaskId} 를 받는 네 읽기
 * ({@code getTaskTree}·{@code listTasks}·{@code getBoard}·{@code getTimeline}) — 를 덮는다. 요청마다 끝날 때까지 잠금 대기 수
 * ({@link LockWaits#current})를 보고 0 이어야 한다(다른 테스트는 이 클래스와 동시에 돌지 않는다).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("AC-387")
class ForeignHierarchyIdLockSecurityTest extends IntegrationTest {

    private static final long RESPONSE_TIMEOUT_SECONDS = 90;

    /** 잠금을 기다리지 않아야 하는 요청의 넉넉한 상한 — 기다리면 blocker 가 놓을 때까지(이 상한보다 오래) 끝나지 않는다. */
    private static final long NO_WAIT_SECONDS = 15;

    private static final List<String> VIEWS = List.of("/task-tree", "/tasks", "/board", "/timeline");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    private SecurityWorld world;
    private ExecutorService pool;
    private String otherProject;
    private String sameWorkspaceTask;

    @BeforeAll
    void createWorld() throws SQLException {
        // 기다린 요청이 상한 안에 1205(잠금 대기 시간 초과)로 끝나면 "곧바로"처럼 보인다 — 대기 시간이 상한보다 길어야 한다(WBS-14 리뷰 R1).
        LockWaits.assertLockWaitTimeoutOutlasts(dataSource, Duration.ofSeconds(NO_WAIT_SECONDS));
        world = SecurityWorld.create(new TestApi(mockMvc), "hidlock");
        otherProject = world.freshProject(world.uniqueName("다른 프로젝트"), false);
        sameWorkspaceTask = TaskApi.createTask(world.manager, otherProject, "secret-hidlock 같은 워크스페이스 남의 Task");
    }

    @BeforeEach
    void startPool() {
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    /**
     * 생성·부모 변경·이동({@code parentTaskId}·{@code afterTaskId})이 남의 Task 를 가리키면, 다른 연결이 그 Task 행과 그 프로젝트 행을
     * {@code FOR UPDATE} 로 쥐고 있어도 곧바로(잠금 대기 0) 무작위 UUID 와 같은 422 {@code INVALID_PARENT_TASK} 본문이다. 본문에 남의 제목·
     * 내부 정보가 없고, 아무것도 바뀌지 않는다(내 Task 의 부모·version, 프로젝트의 Task 수, 남의 Task 의 자식 수).
     */
    @Test
    void writesNamingAForeignParentOrAfterTaskAnswerAtOnceWhileItsTaskAndProjectRowsAreLocked() throws Exception {
        String project = world.freshProject(world.uniqueName("내 프로젝트"), false);
        String mine = TaskApi.createTask(world.member, project, "옮길 Task");
        Map<String, Function<String, Callable<ApiResponse>>> writes = new LinkedHashMap<>();
        writes.put("createTask.parentTaskId", id -> () -> world.member.browser().post(tasksPath(project),
                Map.of("title", "남의 부모", "parentTaskId", id)));
        writes.put("updateTask.parentTaskId", id -> () -> world.member.browser().patch(taskPath(mine),
                Map.of("version", 0, "parentTaskId", id)));
        writes.put("moveTask.parentTaskId", id -> () -> world.member.browser().post(movePath(mine), moveBody(id, null)));
        writes.put("moveTask.afterTaskId", id -> () -> world.member.browser().post(movePath(mine), moveBody(null, id)));
        Map<String, Map<String, Object>> random = new LinkedHashMap<>();
        for (Map.Entry<String, Function<String, Callable<ApiResponse>>> write : writes.entrySet()) {
            random.put(write.getKey(), write.getValue().apply(UUID.randomUUID().toString()).call()
                    .expectProblem(422, "INVALID_PARENT_TASK").problemWithoutTraceAndInstance());
        }

        SoftAssertions softly = new SoftAssertions();
        for (Foreign foreign : foreignTasks()) {
            try (Blocker blocker = Blocker.lock(dataSource, foreign.taskId(), foreign.projectId())) {
                for (Map.Entry<String, Function<String, Callable<ApiResponse>>> write : writes.entrySet()) {
                    String label = write.getKey() + " ← " + foreign.label();
                    ApiResponse response = expectImmediately(softly, label, write.getValue().apply(foreign.taskId()));
                    if (response == null) {
                        continue;
                    }
                    softly.assertThat(response.status()).as("%s — %s", label, response.body()).isEqualTo(422);
                    softly.assertThat(response.problemWithoutTraceAndInstance()).as("%s — 무작위 UUID 와 같은 본문", label)
                            .isEqualTo(random.get(write.getKey()));
                    softly.assertThat(response.body()).as("%s — 남의 제목 없음", label).doesNotContain("secret-hidlock");
                    SecurityWorld.assertNoInternals(label, response);
                }
                blocker.release();
            }
        }
        softly.assertAll();
        assertThat(jdbc.sql("SELECT parent_task_id IS NULL AND version = 0 FROM tasks WHERE id = :t")
                .param("t", UUID.fromString(mine)).query(Boolean.class).single()).as("내 Task 그대로").isTrue();
        assertThat(count("SELECT COUNT(*) FROM tasks WHERE project_id = :x", project)).as("Task 미생성").isEqualTo(1);
        for (Foreign foreign : foreignTasks()) {
            assertThat(count("SELECT COUNT(*) FROM tasks WHERE parent_task_id = :x", foreign.taskId()))
                    .as("%s 아래 자식 없음", foreign.label()).isZero();
        }
    }

    /**
     * {@code rootTaskId} 가 남의 Task 면 네 읽기 모두 그 Task 행과 프로젝트 행이 잡혀 있어도 곧바로(잠금 대기 0) 무작위 UUID 와 같은 200
     * 본문(빈 결과)이고 남의 제목이 없다 — 하위 트리는 이 프로젝트의 골격에서만 푼다(D-131, {@code TaskViewAssembler#scope}).
     */
    @Test
    void viewsFilteredByAForeignRootTaskIdAnswerAtOnceWhileItsTaskAndProjectRowsAreLocked() throws Exception {
        String project = world.freshProject(world.uniqueName("읽기"), false);
        TaskApi.createTask(world.member, project, "보이는 Task");
        Map<String, Map<String, Object>> random = new LinkedHashMap<>();
        for (String view : VIEWS) {
            ApiResponse response = world.viewer.browser().get(viewPath(project, view, UUID.randomUUID().toString()))
                    .expectStatus(200);
            assertThat(response.body()).as("%s — 없는 rootTaskId 는 빈 결과", view).doesNotContain("보이는 Task");
            random.put(view, response.json("$"));
        }

        SoftAssertions softly = new SoftAssertions();
        for (Foreign foreign : foreignTasks()) {
            try (Blocker blocker = Blocker.lock(dataSource, foreign.taskId(), foreign.projectId())) {
                for (String view : VIEWS) {
                    String label = view + "?rootTaskId ← " + foreign.label();
                    ApiResponse response = expectImmediately(softly, label,
                            () -> world.viewer.browser().get(viewPath(project, view, foreign.taskId())));
                    if (response == null) {
                        continue;
                    }
                    softly.assertThat(response.status()).as("%s — %s", label, response.body()).isEqualTo(200);
                    softly.assertThat(response.<Map<String, Object>>json("$")).as("%s — 무작위 UUID 와 같은 본문", label)
                            .isEqualTo(random.get(view));
                    softly.assertThat(response.body()).as("%s — 남의 제목 없음", label).doesNotContain("secret-hidlock")
                            .doesNotContain("외부 Task");
                }
                blocker.release();
            }
        }
        softly.assertAll();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private record Foreign(String label, String taskId, String projectId) {
    }

    private List<Foreign> foreignTasks() {
        return List.of(new Foreign("다른 워크스페이스", world.outsiderTask, world.outsiderProject),
                new Foreign("같은 워크스페이스 다른 프로젝트", sameWorkspaceTask, otherProject));
    }

    /**
     * 요청을 보내고 {@link #NO_WAIT_SECONDS} 안에 끝나는지, 도는 동안 잠금 대기 수가 0 인지 본다({@link LockWaits#maxUntilDone} — 매 조회 전에
     * {@link LockWaits#POLL_INTERVAL} 만큼 쉰다, WBS-14 리뷰 R1). 끝나지 않았으면 단언을 남기고 null —
     * 호출자는 blocker 를 놓은 뒤에야 끝날 요청의 본문을 보지 않는다(놓으면 {@link Blocker#close} 가 끝낸다).
     */
    private ApiResponse expectImmediately(SoftAssertions softly, String label, Callable<ApiResponse> request)
            throws Exception {
        Future<ApiResponse> future = pool.submit(request);
        long maxWaits = LockWaits.maxUntilDone(future, Duration.ofSeconds(NO_WAIT_SECONDS));
        boolean done = future.isDone();
        softly.assertThat(done).as("%s — 남의 행 잠금을 기다리지 않고 %d초 안에 끝난다", label, NO_WAIT_SECONDS).isTrue();
        softly.assertThat(maxWaits).as("%s — 도는 동안 잠금 대기(LOCK WAIT) 0", label).isZero();
        return done ? future.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS) : null;
    }

    private static String movePath(String taskId) {
        return taskPath(taskId) + "/move";
    }

    private static Map<String, Object> moveBody(String parentTaskId, String afterTaskId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", 0);
        body.put("parentTaskId", parentTaskId);
        body.put("afterTaskId", afterTaskId);
        return body;
    }

    private static String viewPath(String projectId, String view, String rootTaskId) {
        return "/api/v1/projects/" + projectId + view + "?rootTaskId=" + rootTaskId;
    }

    private long count(String sql, String id) {
        return jdbc.sql(sql).param("x", UUID.fromString(id)).query(Long.class).single();
    }

    /** 다른 연결 — 남의 Task 행과 그 프로젝트 행을 {@code FOR UPDATE} 로 쥔다(그 Task 의 수정·그 프로젝트의 이동이 하듯). */
    private static final class Blocker implements AutoCloseable {

        private final Connection connection;

        private Blocker(Connection connection) {
            this.connection = connection;
        }

        static Blocker lock(DataSource dataSource, String taskId, String projectId) throws SQLException {
            Connection connection = dataSource.getConnection();
            Blocker blocker = new Blocker(connection);
            try {
                connection.setAutoCommit(false);
                blocker.lockOne("SELECT id FROM projects WHERE id = ? FOR UPDATE", projectId);
                blocker.lockOne("SELECT id FROM tasks WHERE id = ? FOR UPDATE", taskId);
            } catch (SQLException | RuntimeException | Error e) {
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

        private void lockOne(String sql, String id) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, id);
                int rows = 0;
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        rows++;
                    }
                }
                assertThat(rows).as("blocker 가 잠근 행 수: %s", sql).isEqualTo(1);
            }
        }
    }
}
