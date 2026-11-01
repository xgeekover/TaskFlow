package com.taskflow.task;

import static com.taskflow.support.api.TaskApi.addDependency;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.dependency;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.SqlStatementCounter.Measured;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 의존성 추가가 판정에 필요한 간선만 읽는다 (D-069 P5-S-04 (b), ADR-009 §3.2). 예전에는 추가마다 프로젝트의 간선 전부를 행 전체로 읽었다
 * (간선 98,725 그래프에서 추가 한 건 약 190 ms·할당 109 MB — 그동안 프로젝트 행 배타 잠금). 이제:
 * <ul>
 *   <li>중복·Task 당 개수 — 두 Task 에 닿는 간선 한 문장(두 열).</li>
 *   <li>순환 — 새 간선의 후행에서 도달 가능한 부분만 단계별로(한 단계 = 후행 열 하나의 한 문장). 후행에서 닿는 곳이 없으면 한 문장.</li>
 *   <li>깊은 사슬 — 단계가 32 를 넘으면(application {@code ReachableSuccessors.STEPWISE_LEVELS}) 남은 탐색은 프로젝트 간선(두 열)을 한 번
 *       읽어 메모리에서 잇는다: 문장 수가 사슬 깊이만큼 늘지 않고, 판정은 깊이와 무관하게 정확하다(보관된 Task 의 간선 포함).</li>
 * </ul>
 * 사슬은 32 단계를 넘는 40개(t0 → t1 → … → t39)로 만든다(공개 API — DI-4).
 */
@Tag("TS-08")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TaskDependencyGraphReadIntegrationTest extends IntegrationTest {

    private static final int CHAIN = 40;
    private static final int STEPWISE_LEVELS = 32;
    private static final String STEP = "SELECT DISTINCT successor_task_id FROM task_dependencies";
    private static final String WHOLE = "SELECT predecessor_task_id, successor_task_id FROM task_dependencies WHERE"
            + " project_id = ?";
    private static final String TOUCHING = WHOLE + " AND predecessor_task_id IN";

    @Autowired
    MockMvc mockMvc;

    private ProjectWorld world;
    private RegisteredUser actor;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "depread");
        actor = world.pmember1();
    }

    /** 막 만든 두 Task 사이 — 후행에서 닿는 곳이 없어 순환 판정은 한 문장, 전체 읽기 없음. */
    @Test
    void aDependencyBetweenFreshTasksReadsOneStep() throws Exception {
        String predecessor = createTask(actor, world.p1(), "새 선행");
        String successor = createTask(actor, world.p1(), "새 후행");
        Measured<ApiResponse> added = SqlStatementCounter.measure(() -> addDependency(actor, successor, predecessor));
        added.result().expectStatus(201);
        assertThat(count(added, STEP)).as("순환 판정 한 단계").isEqualTo(1);
        assertThat(countExact(added, WHOLE)).as("프로젝트 간선 전체 읽기 없음").isZero();
        assertThat(count(added, TOUCHING)).as("두 Task 에 닿는 간선 한 문장").isEqualTo(1);
    }

    /** 얕은 순환(t5 → t0, 사슬 t0 → … → t5) — 닿는 순간 멈춘다: 단계 다섯, 전체 읽기 없음. */
    @Test
    void aShallowCycleStopsAtTheStepThatReachesThePredecessor() throws Exception {
        List<String> chain = chain("얕은");
        Measured<ApiResponse> cycle = SqlStatementCounter.measure(() -> addDependency(actor, chain.get(0), chain.get(5)));
        cycle.result().expectProblem(422, "DEPENDENCY_CYCLE");
        assertThat(count(cycle, STEP)).isEqualTo(5);
        assertThat(countExact(cycle, WHOLE)).isZero();
    }

    /**
     * 깊은 순환(t39 → t0 — 깊이 39) — 32 단계를 묻고 남은 탐색은 전체 읽기 한 번. 사슬 가운데 Task 를 보관해도 그 간선은 그래프에 남아
     * 순환이다(복원은 간선을 만들지 않는다 — ADR-009 §3.2). 순환이 아닌 깊은 추가(새 Task → t0: t0 에서 39 Task 도달)도 같은 상한으로 201.
     */
    @Test
    void deepChainsAreJudgedExactlyWithABoundedNumberOfStatements() throws Exception {
        List<String> chain = chain("깊은");
        Measured<ApiResponse> cycle = SqlStatementCounter.measure(
                () -> addDependency(actor, chain.getFirst(), chain.getLast()));
        cycle.result().expectProblem(422, "DEPENDENCY_CYCLE");
        assertThat(count(cycle, STEP)).as("단계 조회는 상한까지").isEqualTo(STEPWISE_LEVELS);
        assertThat(countExact(cycle, WHOLE)).as("남은 탐색은 전체 읽기 한 번").isEqualTo(1);

        TaskApi.archive(actor, chain.get(CHAIN / 2)).expectStatus(200);
        addDependency(actor, chain.getFirst(), chain.getLast()).expectProblem(422, "DEPENDENCY_CYCLE");
        addDependency(actor, chain.get(1), chain.get(CHAIN - 2)).expectProblem(422, "DEPENDENCY_CYCLE");

        String outside = createTask(actor, world.p1(), "사슬 밖 선행");
        Measured<ApiResponse> added = SqlStatementCounter.measure(
                () -> addDependency(actor, chain.getFirst(), outside));
        added.result().expectStatus(201);
        assertThat(count(added, STEP)).isEqualTo(STEPWISE_LEVELS);
        assertThat(countExact(added, WHOLE)).isEqualTo(1);
        assertThat(added.count()).as("요청 하나의 문장 수 — 사슬 깊이와 무관(단계 상한 + 전체 읽기 + 판정·쓰기)")
                .isLessThan(STEPWISE_LEVELS + 40);
    }

    /** t0 → t1 → … → t39 (공개 API). */
    private List<String> chain(String label) {
        List<String> chain = new ArrayList<>();
        for (int i = 0; i < CHAIN; i++) {
            chain.add(createTask(actor, world.p1(), label + " 사슬 " + i));
        }
        for (int i = 0; i + 1 < CHAIN; i++) {
            dependency(actor, chain.get(i), chain.get(i + 1));
        }
        return chain;
    }

    private static long count(Measured<?> measured, String prefix) {
        return measured.statements().stream().filter(sql -> sql.startsWith(prefix)).count();
    }

    private static long countExact(Measured<?> measured, String sql) {
        return measured.statements().stream().filter(sql::equals).count();
    }
}
