package com.taskflow.task;

import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Task 행 잠금 순서의 결정적 회귀 테스트 (P3-S-01 — ADR-011 §3.4, 경로별 순서는 {@code TaskService} 클래스 설명 "잠금").
 *
 * <p>방식은 모두 같다: 별도 연결({@link Blocker})이 행을 잠근 채로 요청을 차례로 보내고, 요청이 잠금 대기(LOCK WAIT)에 들어간 것을
 * {@link LockWaits} 로 확인한 뒤 놓는다 — 누가 어느 행을 먼저 얻는지가 타이밍이 아니라 잠금 큐로 정해진다. 잠금 순서가 어긋나 있으면
 * 이 순서에서 교착(MariaDB 1213 → 500)이 <b>반드시</b> 난다. 기다리지 않아야 하는 요청은 blocker 를 놓기 전에 끝나는지 본다(넉넉한
 * 상한 — 잠금을 기다리지 않는 요청은 곧바로 끝난다). 두 Task 의 부모 맞바꾸기는 {@code TaskAccessSecurityTest}.
 *
 * <ul>
 *   <li>세 Task 의 고리 부모 지정(A→B·B→C·C→A).</li>
 *   <li>새 부모 지정 ↔ 그 부모의 보관 연쇄. 하위를 다른 부모로 옮기기 ↔ 이전 부모의 보관 연쇄(잠금 집합 = 자기 + 새 부모).</li>
 *   <li>"자기의 하위를 부모로"(잘못된 요청) ↔ 자기의 보관 연쇄 — 새 부모 사전 판정.</li>
 *   <li>하위 Task 복원의 상태 행 공유 잠금 → Task 행 순서.</li>
 * </ul>
 *
 * <p>Task 는 만든 순서대로 {@code id} 가 커진다(UUIDv7 — D-006). 시나리오가 기대는 {@code id} 순서는 DB 의 정렬로 다시 확인한다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TaskLockOrderIntegrationTest extends IntegrationTest {

    private static final long RESPONSE_TIMEOUT_SECONDS = 90;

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
        world = ProjectWorld.create(new TestApi(mockMvc), "lockorder");
    }

    @BeforeEach
    void startPool() {
        pool = Executors.newFixedThreadPool(3);
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    /**
     * (P3-FIX-B1 c) 최상위 A·B·C 에 "A 를 B 아래로"·"B 를 C 아래로"·"C 를 A 아래로" 가 동시에 오면 정확히 하나만 200 이고,
     * 나머지 둘은 422 {@code INVALID_PARENT_TASK}(먼저 커밋된 쪽 때문에 새 부모가 하위가 됐거나 자기가 하위를 갖게 됐다 — 자기 행은
     * 아무도 바꾸지 않으므로 409 는 없다) — 500 은 없다. 끝난 뒤 부모 링크는 정확히 하나, 그 부모는 최상위다(깊이 1 — D-017, 순환 없음).
     *
     * <p>결정적 순서: blocker 가 세 행을 모두 쥔 채로 세 요청을 보낸다. 옛 순서(새 부모 → 자기)라면 셋이 각자 새 부모(B·C·A)를 기다리다
     * blocker 가 놓는 순간 함께 얻고, 이어서 자기(A·B·C) — 서로가 쥔 행 — 를 기다려 고리 교착이 난다. 지금은 셋 모두 자기·새 부모 중
     * 작은 {@code id} 부터 잠그므로 고리가 생기지 않는다.
     */
    @Test
    void threeTasksNamingEachOtherAsParentInACycleLeaveExactlyOneLink() throws Exception {
        String a = createTask(world.pmember1(), world.p1(), "고리 A");
        String b = createTask(world.pmember1(), world.p1(), "고리 B");
        String c = createTask(world.pmember1(), world.p1(), "고리 C");
        assertThat(idOrder(a, b, c)).as("전제: id 순서 A < B < C").containsExactly(a, b, c);

        List<ApiResponse> responses = new ArrayList<>();
        try (Blocker blocker = Blocker.lockTasks(dataSource, a, b, c)) {
            Future<ApiResponse> aUnderB = reparent(world.pmember1(), a, b);
            LockWaits.awaitAtLeast(1, "\"A 를 B 아래로\" 가 blocker 를 기다려야 한다");
            Future<ApiResponse> bUnderC = reparent(world.manager1(), b, c);
            LockWaits.awaitAtLeast(2, "\"B 를 C 아래로\" 가 blocker 를 기다려야 한다");
            Future<ApiResponse> cUnderA = reparent(world.owner1(), c, a);
            LockWaits.awaitAtLeast(3, "\"C 를 A 아래로\" 가 blocker 를 기다려야 한다");
            blocker.release();
            for (Future<ApiResponse> response : List.of(aUnderB, bUnderC, cUnderA)) {
                responses.add(response.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            }
        }

        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(responses).extracting(ApiResponse::status).as("500 없음 — 본문: %s", bodies(responses))
                .containsExactlyInAnyOrder(200, 422, 422);
        responses.stream().filter(response -> response.status() == 422).forEach(response -> softly
                .assertThat(response.code()).as("본문: %s", response.body()).isEqualTo("INVALID_PARENT_TASK"));
        softly.assertAll();

        Map<String, String> parents = parentsOf(a, b, c);
        List<String> children = parents.entrySet().stream().filter(entry -> entry.getValue() != null)
                .map(Map.Entry::getKey).toList();
        assertThat(children).as("부모 링크는 정확히 하나: %s", parents).hasSize(1);
        String parent = parents.get(children.getFirst());
        assertThat(parents.get(parent)).as("그 부모는 최상위 — 깊이 1, 순환 없음: %s", parents).isNull();
        assertThat(depth(children.getFirst())).isEqualTo(1);
        assertThat(depth(parent)).isZero();
    }

    /**
     * (P3-FIX-B1 d) 새 부모 지정 ↔ 그 부모의 보관 연쇄(부모 → 하위): X(id 가 작다)를 P 아래로 옮기는 요청이 X 를 쥔 채 P 를 기다리고,
     * 먼저 P 를 얻은 보관은 P 의 하위를 잠근다. X 는 아직 P 의 하위가 아니므로 보관 연쇄가 X 를 기다리지 않아 고리가 생기지 않는다 —
     * 보관 200(하위도 함께), 부모 변경 409 {@code PARENT_ARCHIVED}, X 는 최상위·활성 그대로.
     */
    @Test
    void assigningANewParentWhileThatParentIsBeingArchivedNeverDeadlocks() throws Exception {
        String x = createTask(world.pmember1(), world.p1(), "옮길 X");
        String p = createTask(world.pmember1(), world.p1(), "보관될 P");
        String child = createSubtask(world.pmember1(), world.p1(), p, "P 의 하위");
        assertThat(idOrder(x, p)).as("전제: id 순서 X < P").containsExactly(x, p);
        long parentVersion = TaskApi.version(world.pmember1(), p);

        ApiResponse archived;
        ApiResponse moved;
        try (Blocker blocker = Blocker.lockTasks(dataSource, p)) {
            Future<ApiResponse> archive = pool.submit(() -> world.manager1().browser()
                    .post(taskPath(p) + "/archive", Map.of("version", parentVersion)));
            LockWaits.awaitAtLeast(1, "P 보관이 P 행을 기다려야 한다");
            Future<ApiResponse> move = reparent(world.pmember1(), x, p);
            LockWaits.awaitAtLeast(2, "부모 변경이 P 행을 기다려야 한다(X 를 쥔 채로)");
            blocker.release();
            archived = archive.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            moved = move.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        assertThat(archived.status()).as("보관 — 본문: %s", archived.body()).isEqualTo(200);
        assertThat(moved.status()).as("부모 변경 — 본문: %s", moved.body()).isEqualTo(409);
        assertThat(moved.code()).isEqualTo("PARENT_ARCHIVED");
        assertThat(TaskApi.get(world.pmember1(), x).jsonMap()).containsEntry("parentTaskId", null)
                .containsEntry("archived", false).containsEntry("version", 0);
        assertThat(TaskApi.get(world.pmember1(), child).jsonMap()).containsEntry("archived", true)
                .containsEntry("archivedViaParent", true);
    }

    /**
     * (P3-FIX-B1 d) "자기의 하위를 자기 부모로"(잘못된 요청 — 하위 Task 는 부모가 될 수 없다) ↔ 자기의 보관 연쇄: c(id 가 작다)가 P 의
     * 하위일 때 "P 를 c 아래로" 와 P 보관이 겹친다. 자기·새 부모를 {@code id} 오름차순으로 잠근 <b>뒤에야</b> 판정한다면 부모 변경이 c 를 쥔
     * 채 P 를 기다리고, 먼저 P 를 얻은 보관 연쇄는 c 를 기다려 교착이 난다("하위 → 부모"와 "부모 → 하위"). 새 부모 사전 판정이 잠금
     * 없이 422 로 끝내므로 교착이 없다 — 부모 변경은 보관이 P 를 기다리는 동안 이미 422 {@code INVALID_PARENT_TASK}, 보관 200.
     */
    @Test
    void makingATaskTheSubtaskOfItsOwnChildWhileItIsBeingArchivedFailsWithoutWaiting() throws Exception {
        String c = createTask(world.pmember1(), world.p1(), "하위가 될 c");
        String p = createTask(world.pmember1(), world.p1(), "부모 P");
        TaskApi.patch(world.pmember1(), c, Map.of("parentTaskId", p)).expectStatus(200);
        assertThat(idOrder(c, p)).as("전제: id 순서 c < P").containsExactly(c, p);
        long parentVersion = TaskApi.version(world.pmember1(), p);

        ApiResponse archived;
        ApiResponse rejected;
        boolean finishedWithoutWaiting;
        try (Blocker blocker = Blocker.lockTasks(dataSource, p)) {
            Future<ApiResponse> archive = pool.submit(() -> world.manager1().browser()
                    .post(taskPath(p) + "/archive", Map.of("version", parentVersion)));
            LockWaits.awaitAtLeast(1, "P 보관이 P 행을 기다려야 한다");
            Future<ApiResponse> invalid = reparent(world.pmember1(), p, c);
            finishedWithoutWaiting = finishesWithin(invalid, 15);
            blocker.release(); // 기다리고 있었다면(사전 판정이 없다면) 여기서 교착이 드러난다
            rejected = invalid.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            archived = archive.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(finishedWithoutWaiting).as("잘못된 부모 변경은 잠금을 기다리지 않고 끝난다(사전 판정)").isTrue();
        softly.assertThat(rejected.status()).as("부모 변경 — 본문: %s", rejected.body()).isEqualTo(422);
        softly.assertThat(rejected.code()).isEqualTo("INVALID_PARENT_TASK");
        softly.assertThat(archived.status()).as("보관 — 본문: %s", archived.body()).isEqualTo(200);
        softly.assertAll();
        assertThat(TaskApi.get(world.pmember1(), c).jsonMap()).containsEntry("parentTaskId", p)
                .containsEntry("archived", true).containsEntry("archivedViaParent", true);
        assertThat(TaskApi.get(world.pmember1(), p).jsonMap()).containsEntry("parentTaskId", null);
    }

    /**
     * 하위 Task 복원은 Task 행(부모 → 자기)보다 상태 행 공유 잠금을 먼저 잡는다(ADR-011 §3.4 "상태 행 → Task 행") — 상태 보관(상태 행
     * 배타 잠금 → 그 상태의 Task 행 이동, Phase 4)과 반대 순서로 기다리지 않게. blocker 가 상태 보관처럼 그 상태 행을 배타 잠금한 동안
     * 복원은 상태 행을 기다리고, 그동안 부모 행은 잠겨 있지 않다(blocker 가 {@code NOWAIT} 로 곧바로 잠근다 — 옛 순서라면 복원이 부모
     * 행을 쥐고 있어 1205). blocker 를 놓으면 복원 200.
     */
    @Test
    void restoringASubtaskWaitsForItsStatusRowBeforeLockingAnyTaskRow() throws Exception {
        String parent = createTask(world.pmember1(), world.p1(), "복원 부모");
        String subtask = createSubtask(world.pmember1(), world.p1(), parent, "복원될 하위");
        TaskApi.archive(world.pmember1(), subtask).expectStatus(200);
        String statusId = jdbc.sql("SELECT status_id FROM tasks WHERE id = :t").param("t", UUID.fromString(subtask))
                .query(UUID.class).single().toString();
        long version = TaskApi.version(world.pmember1(), subtask);

        ApiResponse restored;
        try (Blocker blocker = Blocker.lockStatus(dataSource, statusId)) {
            Future<ApiResponse> restore = pool.submit(() -> world.pmember1().browser()
                    .post(taskPath(subtask) + "/restore", Map.of("version", version)));
            LockWaits.awaitAtLeast(1, "복원이 상태 행 공유 잠금을 기다려야 한다");
            blocker.lockTaskWithoutWaiting(parent); // 상태 보관이라면 다음에 할 일 — 복원이 부모 행을 쥐고 있으면 즉시 실패
            blocker.release();
            restored = restore.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        assertThat(restored.status()).as("복원 — 본문: %s", restored.body()).isEqualTo(200);
        assertThat(restored.jsonMap()).containsEntry("archived", false).containsEntry("parentTaskId", parent);
    }

    /**
     * (P3-FIX-B1 d) 부모 변경이 잠그는 Task 행은 자기와 새 부모뿐이다 — 이전 부모도, 같은 프로젝트의 다른 Task 도 잠그지 않는다. X 가 P
     * 의 하위일 때 "X 를 Q 아래로" 와 P 보관이 겹쳐도 부모 변경은 blocker 가 쥔 P 를 기다리지 않고 200 으로 끝난다. 잠금 문장이 프로젝트의
     * Task 를 훑으며 잠근다면({@code project_id} 앞부분 {@code ref} 계획 — {@code JdbcTaskRepository.lockByIds}) X 를 쥔 채 P 를
     * 기다리고, 먼저 P 를 얻은 보관 연쇄는 X 를 기다려 교착이 난다. 이어서 보관 200 — X 는 이미 P 의 하위가 아니므로 함께 보관되지 않는다.
     */
    @Test
    void movingASubtaskAwayWhileItsOldParentIsBeingArchivedLocksOnlyItselfAndTheNewParent() throws Exception {
        String x = createTask(world.pmember1(), world.p1(), "옮겨 갈 X");
        String p = createTask(world.pmember1(), world.p1(), "이전 부모 P");
        String q = createTask(world.pmember1(), world.p1(), "새 부모 Q");
        TaskApi.patch(world.pmember1(), x, Map.of("parentTaskId", p)).expectStatus(200);
        assertThat(idOrder(x, p, q)).as("전제: id 순서 X < P < Q — 훑는 잠금이라면 X 다음에 P 에 닿는다")
                .containsExactly(x, p, q);
        long movingVersion = TaskApi.version(world.pmember1(), x);
        long parentVersion = TaskApi.version(world.pmember1(), p);

        ApiResponse moved;
        ApiResponse archived;
        boolean finishedWithoutWaiting;
        try (Blocker blocker = Blocker.lockTasks(dataSource, p)) {
            Future<ApiResponse> archive = pool.submit(() -> world.manager1().browser()
                    .post(taskPath(p) + "/archive", Map.of("version", parentVersion)));
            LockWaits.awaitAtLeast(1, "P 보관이 P 행을 기다려야 한다");
            Future<ApiResponse> move = reparent(world.pmember1(), x, movingVersion, q);
            finishedWithoutWaiting = finishesWithin(move, 15);
            blocker.release(); // 기다리고 있었다면(잠금 집합이 넓다면) 여기서 교착이 드러난다
            moved = move.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            archived = archive.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(finishedWithoutWaiting).as("부모 변경은 이전 부모 P 를 기다리지 않는다").isTrue();
        softly.assertThat(moved.status()).as("부모 변경 — 본문: %s", moved.body()).isEqualTo(200);
        softly.assertThat(archived.status()).as("보관 — 본문: %s", archived.body()).isEqualTo(200);
        softly.assertAll();
        assertThat(TaskApi.get(world.pmember1(), x).jsonMap()).containsEntry("parentTaskId", q)
                .containsEntry("archived", false);
        assertThat(TaskApi.get(world.pmember1(), p).jsonMap()).containsEntry("archived", true);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /** {@code task} 를 {@code newParent} 아래로 옮기는 PATCH({@code version} 0 — 새로 만든 Task)를 다른 스레드에서 보낸다. */
    private Future<ApiResponse> reparent(RegisteredUser actor, String task, String newParent) {
        return reparent(actor, task, 0, newParent);
    }

    private Future<ApiResponse> reparent(RegisteredUser actor, String task, long version, String newParent) {
        return pool.submit(() -> actor.browser().patch(taskPath(task),
                Map.of("version", version, "parentTaskId", newParent)));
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

    /** DB 가 정렬한 {@code id} 순서(MariaDB {@code UUID} 정렬 — 잠금 문장의 {@code ORDER BY id} 와 같다). */
    private List<String> idOrder(String... taskIds) {
        return jdbc.sql("SELECT id FROM tasks WHERE id IN (:ids) ORDER BY id")
                .param("ids", Arrays.stream(taskIds).map(UUID::fromString).toList())
                .query(UUID.class).list().stream().map(UUID::toString).toList();
    }

    private Map<String, String> parentsOf(String... taskIds) {
        Map<String, String> parents = new HashMap<>();
        for (String taskId : taskIds) {
            parents.put(taskId, TaskApi.get(world.pmember1(), taskId).json("$.parentTaskId"));
        }
        return parents;
    }

    /** 깊이(0 = 최상위) — 부모 사슬의 길이. V11 이 {@code depth} 컬럼을 지워 {@code parent_task_id} 를 따라 센다(순환이면 실패). */
    private int depth(String taskId) {
        int depth = -1;
        UUID current = UUID.fromString(taskId);
        while (current != null) {
            depth++;
            assertThat(depth).as("부모 사슬에 순환이 없다").isLessThan(10);
            current = jdbc.sql("SELECT parent_task_id FROM tasks WHERE id = :t").param("t", current)
                    .query((rs, rowNum) -> rs.getObject(1, UUID.class)).list().getFirst();
        }
        return depth;
    }

    private static String bodies(List<ApiResponse> responses) {
        return responses.stream().map(response -> response.status() + " " + response.body())
                .collect(Collectors.joining(" | "));
    }

    /**
     * 행 잠금을 쥔 별도 연결(앱 풀의 연결 — READ COMMITTED). {@link #release()} 가 커밋해 잠금을 놓고, 닫으면 남은 것을 롤백한다
     * (단언이 실패해도 요청들이 끝나게).
     */
    private static final class Blocker implements AutoCloseable {

        private final Connection connection;

        private Blocker(Connection connection) {
            this.connection = connection;
        }

        /** Task 행들을 {@code FOR UPDATE} 로 쥔다. */
        static Blocker lockTasks(DataSource dataSource, String... taskIds) throws SQLException {
            Blocker blocker = open(dataSource);
            String marks = String.join(", ", Collections.nCopies(taskIds.length, "?"));
            blocker.lock("SELECT id FROM tasks WHERE id IN (" + marks + ") ORDER BY id FOR UPDATE", taskIds.length,
                    taskIds);
            return blocker;
        }

        /** 상태 행을 {@code FOR UPDATE} 로 쥔다 — 상태 보관이 상태 행을 배타 잠금하는 것처럼. */
        static Blocker lockStatus(DataSource dataSource, String statusId) throws SQLException {
            Blocker blocker = open(dataSource);
            blocker.lock("SELECT id FROM workflow_statuses WHERE id = ? FOR UPDATE", 1, statusId);
            return blocker;
        }

        /** 같은 연결에서 Task 행 하나를 {@code FOR UPDATE NOWAIT} — 누가 쥐고 있으면 기다리지 않고 단언 실패. */
        void lockTaskWithoutWaiting(String taskId) {
            try {
                lock("SELECT id FROM tasks WHERE id = ? FOR UPDATE NOWAIT", 1, taskId);
            } catch (SQLException held) {
                throw new AssertionError("다른 트랜잭션이 Task 행 " + taskId + " 를 쥐고 있다(" + held.getErrorCode() + ")",
                        held);
            }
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

        private void lock(String sql, int expectedRows, String... ids) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                for (int i = 0; i < ids.length; i++) {
                    statement.setString(i + 1, ids[i]);
                }
                int rows = 0;
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        rows++;
                    }
                }
                assertThat(rows).as("blocker 가 잠근 행 수: %s", sql).isEqualTo(expectedRows);
            }
        }
    }
}
