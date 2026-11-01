package com.taskflow.task;

import static com.taskflow.support.api.TaskApi.addDependency;
import static com.taskflow.support.api.TaskApi.createTask;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.task.domain.DependencyGraph;
import com.taskflow.task.domain.DependencyGraph.Edge;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
 * 의존성 추가의 프로젝트 행 잠금 (D-022, ADR-009 §3.2 ①·§8, 테스트 전략 TS-08 "잠금 검증(결정적)"·"경쟁", AC-106·AC-107, NFR-042).
 *
 * <h2>① 결정적 잠금 검증</h2>
 * 별도 연결({@link Blocker})이 프로젝트 행을 <b>공유</b> 잠금({@code LOCK IN SHARE MODE})으로 쥔 동안 의존성 추가는 프로젝트 행 배타 잠금
 * ({@code FOR UPDATE})에서 기다린다({@link LockWaits} 로 확인 — 타이밍 운 없음) — 놓으면 끝난다. blocker 가 공유 잠금인 이유: 추가 요청의
 * 다른 문장(접근 판정의 프로젝트 행 공유 잠금 {@code requireWritable}, INSERT 의 FK 검사)은 공유 잠금과 충돌하지 않으므로, 운영 코드에서
 * 배타 잠금을 빼면 기다리지 않고 곧바로 끝나 이 테스트가 실패한다(배타 blocker 는 공유 잠금까지 막아 가드를 빼도 기다려 초록이 된다 —
 * D-062 실측 교훈). 같은 blocker 아래 A→B·B→A 를 함께 기다리게 하면 놓았을 때 정확히 하나만 201, 다른 하나는 잠근 뒤 다시 읽은 그래프로
 * 422 {@code DEPENDENCY_CYCLE} 이다(READ COMMITTED — 잠금 뒤 읽기가 최신 커밋을 본다, D-042).
 *
 * <h2>② 경쟁</h2>
 * A→B 와 B→A 를 배리어로 동시에 50회(AC-107 은 50회, TS-08 은 20회 — 둘 다 만족) → 매회 정확히 하나 201·하나 422
 * {@code DEPENDENCY_CYCLE}, 500 없음, 그래프는 매회 비순환.
 */
@Tag("TS-08")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TaskDependencyLockIntegrationTest extends IntegrationTest {

    private static final long RESPONSE_TIMEOUT_SECONDS = 90;
    private static final int RACE_ROUNDS = 50;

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
        world = ProjectWorld.create(new TestApi(mockMvc), "deplock");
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
    void addingADependencyWaitsForTheProjectRowThenSucceeds() throws Exception {
        String a = createTask(world.pmember1(), world.p1(), "잠금 A");
        String b = createTask(world.pmember1(), world.p1(), "잠금 B");

        ApiResponse response;
        try (Blocker blocker = Blocker.shareProjectRow(dataSource, world.p1())) {
            Future<ApiResponse> add = pool.submit(() -> addDependency(world.pmember1(), b, a));
            LockWaits.awaitAtLeast(1, "의존성 추가가 프로젝트 행 배타 잠금을 기다려야 한다(ADR-009 §3.2 ①)");
            assertThat(add.isDone()).as("프로젝트 행 잠금을 놓기 전에는 끝나지 않는다").isFalse();
            blocker.release();
            response = add.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        response.expectStatus(201);
    }

    /** AC-106 보조: 같은 blocker 아래 A→B·B→A 를 함께 기다리게 한 뒤 놓으면 하나만 201, 다른 하나는 최신 그래프를 보고 422. */
    @Test
    @Tag("AC-106")
    void twoOppositeDependenciesWaitingForTheProjectRowLetExactlyOneIn() throws Exception {
        String a = createTask(world.pmember1(), world.p1(), "대기 A");
        String b = createTask(world.pmember1(), world.p1(), "대기 B");

        List<ApiResponse> responses;
        try (Blocker blocker = Blocker.shareProjectRow(dataSource, world.p1())) {
            Future<ApiResponse> forward = pool.submit(() -> addDependency(world.pmember1(), b, a));
            LockWaits.awaitAtLeast(1, "A→B 추가가 프로젝트 행을 기다려야 한다");
            Future<ApiResponse> backward = pool.submit(() -> addDependency(world.manager1(), a, b));
            LockWaits.awaitAtLeast(2, "B→A 추가도 프로젝트 행을 기다려야 한다");
            blocker.release();
            responses = List.of(forward.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    backward.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        }
        assertThat(responses).extracting(ApiResponse::status).containsExactlyInAnyOrder(201, 422);
        assertThat(responses).filteredOn(response -> response.status() == 422).singleElement()
                .satisfies(response -> assertThat(response.code()).isEqualTo("DEPENDENCY_CYCLE"));
        assertThat(edgesBetween(a, b)).hasSize(1);
    }

    // ── ② 경쟁 ───────────────────────────────────────────────────────────────────

    /** AC-107: A→B 와 B→A 를 동시에 50회 — 매번 정확히 하나만 201, 나머지는 422 {@code DEPENDENCY_CYCLE}, 그래프에 순환 0. */
    @Test
    @Tag("AC-107")
    void concurrentOppositeDependenciesNeverBothSucceed() throws Exception {
        SoftAssertions softly = new SoftAssertions();
        for (int round = 0; round < RACE_ROUNDS; round++) {
            String a = createTask(world.pmember1(), world.p1(), "경쟁 A " + round);
            String b = createTask(world.pmember1(), world.p1(), "경쟁 B " + round);
            List<ApiResponse> responses = race(() -> addDependency(world.pmember1(), b, a),
                    () -> addDependency(world.manager1(), a, b));
            softly.assertThat(responses).extracting(ApiResponse::status).as("라운드 %d: %s", round,
                    responses.stream().map(ApiResponse::body).toList()).containsExactlyInAnyOrder(201, 422);
            responses.stream().filter(response -> response.status() == 422).forEach(loser ->
                    softly.assertThat(loser.code()).isEqualTo("DEPENDENCY_CYCLE"));
            softly.assertThat(edgesBetween(a, b)).as("라운드 %d — 간선 하나", round).hasSize(1);
        }
        softly.assertAll();
        assertThat(projectGraphIsAcyclic()).as("프로젝트 그래프 전체가 비순환").isTrue();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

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

    private List<Edge> edgesBetween(String a, String b) {
        return jdbc.sql("""
                SELECT predecessor_task_id, successor_task_id FROM task_dependencies
                 WHERE (predecessor_task_id = :a AND successor_task_id = :b)
                    OR (predecessor_task_id = :b AND successor_task_id = :a)
                """).param("a", UUID.fromString(a)).param("b", UUID.fromString(b))
                .query((rs, rowNum) -> new Edge(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class))).list();
    }

    /** 간선마다 "그것을 빼고 다시 넣으면 순환인가"를 본다 — 하나라도 그렇다면 그래프에 순환이 있다. */
    private boolean projectGraphIsAcyclic() {
        List<Edge> edges = jdbc.sql("SELECT predecessor_task_id, successor_task_id FROM task_dependencies WHERE project_id = :p")
                .param("p", world.p1Id())
                .query((rs, rowNum) -> new Edge(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class))).list();
        for (Edge edge : edges) {
            List<Edge> others = edges.stream().filter(other -> !other.equals(edge)).toList();
            if (DependencyGraph.wouldCreateCycle(others, edge.predecessorId(), edge.successorId())) {
                return false;
            }
        }
        return true;
    }

    /** 프로젝트 행을 공유 잠금으로 쥔 별도 연결(앱 풀의 연결 — READ COMMITTED). 닫으면 롤백한다(단언이 실패해도 요청들이 끝나게). */
    private static final class Blocker implements AutoCloseable {

        private final Connection connection;

        private Blocker(Connection connection) {
            this.connection = connection;
        }

        static Blocker shareProjectRow(DataSource dataSource, String projectId) throws SQLException {
            Connection connection = dataSource.getConnection();
            connection.setAutoCommit(false);
            Blocker blocker = new Blocker(connection);
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT id FROM projects WHERE id = ? LOCK IN SHARE MODE")) {
                statement.setString(1, projectId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    assertThat(resultSet.next()).as("blocker 가 잠근 프로젝트 행").isTrue();
                }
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
