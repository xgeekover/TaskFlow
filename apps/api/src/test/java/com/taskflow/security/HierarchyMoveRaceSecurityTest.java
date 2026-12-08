package com.taskflow.security;

import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.TestApi;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
 * WBS-14 보안 검토 가설 3 (security-review WBS14-2 #3 — D-133 ⓐ, NFR-130): 순환·깊이 경쟁을 {@code moveTask} 경로로. 기존 50회 경쟁
 * ({@code TaskHierarchyConcurrencyIntegrationTest} 의 순환·최대 깊이)은 두 요청 모두 {@code updateTask.parentTaskId} 이고, {@code moveTask}
 * 는 4갈래 잠금 순서 경쟁({@code TaskLockOrderIntegrationTest})에만 들어 순환·깊이 불변식을 그 경로로 보지 않았다. 두 경로는 같은
 * {@code lockForShapeChange}({@code projects} 행 {@code FOR UPDATE})를 거치지만 {@code moveTask} 는 트리 규칙 사이에 {@code afterTaskId}
 * 판정을 끼우는 다른 진입점이라, 그 경로로도 늘 하나만 이긴다는 것을 고정한다.
 *
 * <ul>
 *   <li>순환 50회 — {@code a → d}, {@code c → b} 에서 "a 를 b 아래로" ∥ "c 를 d 아래로". 짝수 회는 이동 ∥ 이동, 홀수 회는 이동 ∥ 부모 변경
 *       (섞인 진입점). 늘 200 하나·422 {@code INVALID_PARENT_TASK} 하나, 네 Task 모두 사슬이 뿌리에서 끝나고 깊이 ≤ 4.</li>
 *   <li>최대 깊이 50회 — 깊이 3 인 {@code p} 아래 자식 생성 ∥ {@code p} 를 깊이 3 Task 아래로 이동. 늘 정확히 하나만 성공, 깊이 &gt; 4 없음.</li>
 * </ul>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("AC-381")
class HierarchyMoveRaceSecurityTest extends IntegrationTest {

    private static final long RESPONSE_TIMEOUT_SECONDS = 90;
    private static final int RACE_ROUNDS = 50;
    private static final long RACE_STAGGER_MS = 3;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private SecurityWorld world;
    private ExecutorService pool;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "hrace");
    }

    @BeforeEach
    void startPool() {
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    @Test
    void twoMovesThatWouldCloseACycleNeverBothCommitInFiftyRounds() throws Exception {
        String project = world.freshProject(world.uniqueName("순환"), false);
        Map<String, Integer> outcomes = new TreeMap<>();
        for (int i = 0; i < RACE_ROUNDS; i++) {
            int round = i;
            String a = createTask(world.member, project, "a " + round);
            String d = createSubtask(world.member, project, a, "d " + round);
            String c = createTask(world.member, project, "c " + round);
            String b = createSubtask(world.member, project, c, "b " + round);
            boolean mixed = round % 2 == 1;
            List<ApiResponse> responses = race(round,
                    () -> world.member.browser().post(movePath(a), moveBody(b, null)),
                    mixed
                            ? () -> world.manager.browser().patch(taskPath(c), Map.of("version", 0, "parentTaskId", d))
                            : () -> world.manager.browser().post(movePath(c), moveBody(d, null)));
            SoftAssertions softly = new SoftAssertions();
            softly.assertThat(responses).extracting(ApiResponse::status)
                    .as("라운드 %d(%s) — 500·1213 없음, 하나만 성공: %s", round, mixed ? "이동 ∥ 부모 변경" : "이동 ∥ 이동",
                            bodies(responses))
                    .containsExactlyInAnyOrder(200, 422);
            responses.stream().filter(response -> response.status() == 422).forEach(response -> softly
                    .assertThat(response.code()).as("라운드 %d — %s", round, response.body()).isEqualTo("INVALID_PARENT_TASK"));
            softly.assertAll();
            for (String task : List.of(a, b, c, d)) {
                assertThat(depth(task)).as("라운드 %d — %s 의 사슬은 뿌리에서 끝나고 5단계 안", round, task).isBetween(0, 4);
            }
            outcomes.merge((mixed ? "섞임 " : "이동 ") + (responses.get(0).status() == 200 ? "a→b" : "c→d"), 1, Integer::sum);
        }
        System.out.println("WBS14 moveTask 순환 경쟁 결과(" + RACE_ROUNDS + "회): " + outcomes); // 기록용 분포
    }

    @Test
    void creatingAChildAtMaxDepthWhileAMoveDeepensItsParentNeverExceedsFiveLevelsInFiftyRounds() throws Exception {
        String project = world.freshProject(world.uniqueName("깊이"), false);
        String r = createTask(world.member, project, "r");
        String r1 = createSubtask(world.member, project, r, "r1");
        String r2 = createSubtask(world.member, project, r1, "r2");
        String d0 = createTask(world.member, project, "d0");
        String d1 = createSubtask(world.member, project, d0, "d1");
        String d2 = createSubtask(world.member, project, d1, "d2");
        String d3 = createSubtask(world.member, project, d2, "d3");
        Map<String, Integer> outcomes = new TreeMap<>();
        for (int i = 0; i < RACE_ROUNDS; i++) {
            int round = i;
            String p = createSubtask(world.member, project, r2, "p " + round);
            List<ApiResponse> responses = race(round,
                    () -> world.member.browser().post(tasksPath(project), Map.of("title", "깊이 4 자식 " + round,
                            "parentTaskId", p)),
                    () -> world.manager.browser().post(movePath(p), moveBody(d3, null)));
            ApiResponse created = responses.get(0);
            ApiResponse moved = responses.get(1);
            SoftAssertions softly = new SoftAssertions();
            softly.assertThat(responses).extracting(ApiResponse::status).as("라운드 %d — 500 없음: %s", round,
                    bodies(responses)).allMatch(status -> status < 500);
            softly.assertThat(created.status() == 201 ^ moved.status() == 200)
                    .as("라운드 %d — 정확히 하나만 성공: %s", round, bodies(responses)).isTrue();
            for (ApiResponse response : responses) {
                if (response.status() >= 400) {
                    softly.assertThat(response.status()).as("라운드 %d — %s", round, response.body()).isEqualTo(422);
                    softly.assertThat(response.code()).as("라운드 %d — %s", round, response.body())
                            .isEqualTo("INVALID_PARENT_TASK");
                }
            }
            softly.assertAll();
            if (created.status() == 201) {
                assertThat(depth(created.json("$.id"))).as("라운드 %d", round).isEqualTo(4);
            } else {
                assertThat(depth(p)).as("라운드 %d — p 는 d3 아래 깊이 4", round).isEqualTo(4);
            }
            outcomes.merge(created.status() == 201 ? "생성 성공" : "이동 성공", 1, Integer::sum);
        }
        assertThat(maxDepth(project)).as("깊이 > 4 인 Task 가 없다").isLessThanOrEqualTo(4);
        System.out.println("WBS14 moveTask 최대 깊이 경쟁 결과(" + RACE_ROUNDS + "회): " + outcomes); // 기록용 분포
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /** 요청들을 배리어로 동시에 보내고 응답을 보낸 순서대로 돌려준다(출발을 회마다 돌아가며 조금씩 늦춘다). */
    @SafeVarargs
    private List<ApiResponse> race(int round, Callable<ApiResponse>... requests) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(requests.length);
        List<Future<ApiResponse>> futures = new ArrayList<>();
        for (int i = 0; i < requests.length; i++) {
            Callable<ApiResponse> request = requests[i];
            long stagger = (long) ((i + round) % requests.length) * RACE_STAGGER_MS;
            futures.add(pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                Thread.sleep(stagger);
                return request.call();
            }));
        }
        List<ApiResponse> responses = new ArrayList<>();
        for (Future<ApiResponse> future : futures) {
            responses.add(future.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        }
        return responses;
    }

    private static List<String> bodies(List<ApiResponse> responses) {
        return responses.stream().map(response -> response.status() + " " + response.body()).toList();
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

    /** 깊이(0 = 최상위) — 부모 사슬의 길이(순환이면 실패). */
    private int depth(String taskId) {
        int depth = -1;
        Set<UUID> seen = new HashSet<>();
        UUID current = UUID.fromString(taskId);
        while (current != null) {
            depth++;
            assertThat(seen.add(current)).as("부모 사슬에 순환이 없다: %s", taskId).isTrue();
            current = jdbc.sql("SELECT parent_task_id FROM tasks WHERE id = :t").param("t", current)
                    .query((rs, rowNum) -> rs.getObject(1, UUID.class)).list().getFirst();
        }
        return depth;
    }

    /** 프로젝트의 가장 깊은 깊이 — 최상위부터 단계별로 내려간다(6단계 이상이 있으면 5 이상). */
    private int maxDepth(String projectId) {
        List<UUID> level = jdbc.sql("SELECT id FROM tasks WHERE project_id = :p AND parent_task_id IS NULL")
                .param("p", UUID.fromString(projectId)).query(UUID.class).list();
        int depth = -1;
        while (!level.isEmpty() && depth < 10) {
            depth++;
            level = jdbc.sql("SELECT id FROM tasks WHERE parent_task_id IN (:ids)").param("ids", level)
                    .query(UUID.class).list();
        }
        return depth;
    }
}
