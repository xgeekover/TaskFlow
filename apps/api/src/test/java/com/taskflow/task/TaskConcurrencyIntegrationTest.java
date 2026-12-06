package com.taskflow.task;

import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Task 동시성 — 실제 HTTP 요청 두 개를 같은 순간에 보낸다(MockMvc, 서로 다른 스레드·사용자). 낙관적 잠금(D-009 — 같은 행)과 잠금
 * 순서(ADR-011 §3.4 — 부모 행·프로젝트 행)가 경쟁에서도 불변식을 지키는지 매 라운드 단언한다. 500(교착·FK 1451)이 나오면 실패다.
 */
class TaskConcurrencyIntegrationTest extends IntegrationTest {

    private static final int ROUNDS = 12;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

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
     * AC-349: 같은 {@code version:0} 으로 서로 다른 PATCH 2건을 동시에 — 매번 정확히 1건 200·1건 409({@code currentVersion=1}),
     * 최종 version 1, 값은 200 받은 요청의 값(조용한 덮어쓰기 없음).
     */
    @Test
    @Tag("AC-349")
    void concurrentPatchesWithTheSameVersionLetExactlyOneWin() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "race");
        for (int round = 0; round < ROUNDS; round++) {
            String task = TaskApi.createTask(world.pmember1(), world.p1(), "경쟁 " + round);
            List<ApiResponse> responses = race(
                    () -> world.pmember1().browser().patch(taskPath(task), Map.of("title", "A", "version", 0)),
                    () -> world.manager1().browser().patch(taskPath(task), Map.of("title", "B", "version", 0)));
            assertThat(responses).extracting(ApiResponse::status).as("라운드 %d", round)
                    .containsExactlyInAnyOrder(200, 409);
            ApiResponse winner = responses.stream().filter(r -> r.status() == 200).findFirst().orElseThrow();
            ApiResponse loser = responses.stream().filter(r -> r.status() == 409).findFirst().orElseThrow();
            assertThat(loser.code()).isEqualTo("VERSION_CONFLICT");
            assertThat(loser.<Integer>json("$.currentVersion")).isEqualTo(1);
            Map<String, Object> stored = TaskApi.get(world.viewer1(), task).jsonMap();
            assertThat(stored).containsEntry("version", 1).containsEntry("title", winner.json("$.title"));
            assertThat(updateActivities(task)).as("성공한 1건만 기록").isEqualTo(1);
        }
    }

    /** 하위 199개인 부모 아래 동시에 2건 — 부모 행 잠금으로 직렬화되어 정확히 1건 201·1건 422, 하위는 정확히 200(D-049). */
    @Test
    void concurrentSubtaskCreationNeverExceedsTheLimit() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "racelimit");
        for (int round = 0; round < 3; round++) {
            String parent = TaskApi.createTask(world.pmember1(), world.p1(), "부모 " + round);
            insertSubtasks(world.p1Id(), UUID.fromString(parent), world.pmember1().id(), 199);
            List<ApiResponse> responses = race(
                    () -> world.pmember1().browser().post(tasksPath(world.p1()),
                            Map.of("title", "가", "parentTaskId", parent)),
                    () -> world.manager1().browser().post(tasksPath(world.p1()),
                            Map.of("title", "나", "parentTaskId", parent)));
            assertThat(responses).extracting(ApiResponse::status).as("라운드 %d", round)
                    .containsExactlyInAnyOrder(201, 422);
            assertThat(jdbc.sql("SELECT COUNT(*) FROM tasks WHERE parent_task_id = :p")
                    .param("p", UUID.fromString(parent)).query(Long.class).single()).isEqualTo(200);
        }
    }

    /**
     * 부모 보관 ↔ 그 아래 하위 생성 — 생성이 먼저면 함께 보관되고, 보관이 먼저면 생성이 409 {@code PARENT_ARCHIVED}. 어느 쪽이든
     * "보관된 부모 아래 활성 하위"는 남지 않는다(D-018, 부모 행 잠금).
     */
    @Test
    void archivingAParentRacesWithCreatingASubtask() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "racearch");
        for (int round = 0; round < ROUNDS; round++) {
            String parent = TaskApi.createTask(world.pmember1(), world.p1(), "부모 " + round);
            List<ApiResponse> responses = race(
                    () -> world.pmember1().browser().post(taskPath(parent) + "/archive", Map.of("version", 0)),
                    () -> world.manager1().browser().post(tasksPath(world.p1()),
                            Map.of("title", "하위", "parentTaskId", parent)));
            assertThat(responses.get(0).status()).as("보관은 항상 성공").isEqualTo(200);
            assertThat(responses.get(1).status()).as("라운드 %d 생성", round).isIn(201, 409);
            if (responses.get(1).status() == 409) {
                assertThat(responses.get(1).code()).isEqualTo("PARENT_ARCHIVED");
            }
            assertThat(jdbc.sql("""
                    SELECT COUNT(*) FROM tasks WHERE parent_task_id = :p AND archived_at IS NULL
                    """).param("p", UUID.fromString(parent)).query(Long.class).single())
                    .as("보관된 부모 아래 활성 하위 없음").isZero();
        }
    }

    /**
     * 구성원 제거 ↔ 그 사람을 담당자로 지정 — 프로젝트 행(제거: 배타, 지정: 공유 잠금)으로 직렬화된다. 지정이 먼저면 제거가 담당을
     * 해제하고, 제거가 먼저면 지정이 422. 어느 쪽이든 FK 1451(500)이 나지 않고 비구성원 담당자가 남지 않는다.
     */
    @Test
    void removingAMemberRacesWithAssigningThem() throws Exception {
        for (int round = 0; round < 6; round++) {
            ProjectWorld world = ProjectWorld.create(api, "raceassign" + round);
            String task = TaskApi.createTask(world.manager1(), world.p1(), "담당 경쟁");
            List<ApiResponse> responses = race(
                    () -> world.manager1().browser().delete("/api/v1/projects/" + world.p1() + "/members/"
                            + world.pmember1().id()),
                    () -> world.manager1().browser().patch(taskPath(task), Map.of("assigneeId",
                            world.pmember1().id().toString(), "version", 0)));
            assertThat(responses.get(0).status()).as("제거는 항상 성공").isEqualTo(204);
            assertThat(responses.get(1).status()).as("라운드 %d 지정", round).isIn(200, 422);
            assertThat(TaskApi.get(world.manager1(), task).<String>json("$.assigneeId")).isNull();
        }
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private List<ApiResponse> race(Callable<ApiResponse> one, Callable<ApiResponse> other) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        List<Future<ApiResponse>> futures = new ArrayList<>();
        for (Callable<ApiResponse> request : List.of(one, other)) {
            futures.add(pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return request.call();
            }));
        }
        List<ApiResponse> responses = new ArrayList<>();
        for (Future<ApiResponse> future : futures) {
            ApiResponse response = future.get(30, TimeUnit.SECONDS);
            assertThat(response.status()).as("500 없음 — 본문: %s", response.body()).isLessThan(500);
            responses.add(response);
        }
        return responses;
    }

    private long updateActivities(String taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE task_id = :t AND type = 'UPDATED'")
                .param("t", UUID.fromString(taskId)).query(Long.class).single();
    }

    private void insertSubtasks(UUID projectId, UUID parentId, UUID creator, int count) {
        UUID status = jdbc.sql("SELECT id FROM workflow_statuses WHERE project_id = :p AND is_default = 1")
                .param("p", projectId).query(UUID.class).single();
        LocalDateTime now = LocalDateTime.of(2026, 10, 25, 3, 0);
        for (int i = 0; i < count; i++) {
            jdbc.sql("""
                    INSERT INTO tasks (id, project_id, parent_task_id, status_id, status_category, title, position,
                                       wbs_position, created_by, created_at, updated_at)
                    VALUES (:id, :p, :parent, :s, 'NOT_STARTED', :title, :pos, :pos, :u, :now, :now)
                    """)
                    .param("id", UUID.randomUUID()).param("p", projectId).param("parent", parentId).param("s", status)
                    .param("title", "하위 " + i).param("pos", 2_000_000L + i).param("u", creator).param("now", now)
                    .update();
        }
    }
}
