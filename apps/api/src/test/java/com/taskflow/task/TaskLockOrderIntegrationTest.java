package com.taskflow.task;

import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import com.taskflow.support.TaskTreeFixture;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.MilestoneApi;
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
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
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
 * Task 행 잠금 순서의 결정적 회귀 테스트 (P3-S-01 — ADR-011 §3.4, 경로별 순서는 {@code TaskService} 클래스 설명 "잠금").
 *
 * <p>방식은 모두 같다: 별도 연결({@link Blocker})이 행을 잠근 채로 요청을 차례로 보내고, 요청이 잠금 대기(LOCK WAIT)에 들어간 것을
 * {@link LockWaits} 로 확인한 뒤 놓는다 — 누가 어느 행을 먼저 얻는지가 타이밍이 아니라 잠금 큐로 정해진다. 잠금 순서가 어긋나 있으면
 * 이 순서에서 교착(MariaDB 1213 → 500)이 <b>반드시</b> 난다. 기다리지 않아야 하는 요청은 blocker 를 놓기 전에 끝나는지 본다(넉넉한
 * 상한 — 잠금을 기다리지 않는 요청은 곧바로 끝난다). 두 Task 의 부모 맞바꾸기는 {@code TaskAccessSecurityTest}.
 *
 * <ul>
 *   <li>(WBS-04 — D-133 ⓐ: 부모 변경의 첫 잠금은 {@code projects} 행 {@code FOR UPDATE}) 세 Task 의 고리 부모 지정(A→B·B→C·C→A) —
 *       차례로 판정되어 마지막 하나만 순환으로 422.</li>
 *   <li>새 부모 지정 ↔ 그 부모의 보관 연쇄. 하위를 다른 부모로 옮기기 ↔ 이전 부모의 보관 연쇄. "자기의 하위를 부모로"(순환) ↔ 자기의 보관
 *       연쇄 — 부모 변경은 보관이 쥔 {@code projects} 공유 잠금 뒤에서 Task 행을 하나도 쥐지 않고 기다린다.</li>
 *   <li>하위 Task 복원의 상태 행 공유 잠금 → Task 행 순서.</li>
 *   <li>(WBS-03 — D-133) 옮겨져 조상 {@code id} 가 자손보다 큰 쌍의 마일스톤 연결 ↔ 조상의 보관 연쇄(AC-381(c) — 깊이 단계마다 한 문장),
 *       옮겨진 4단계 사슬의 보관 연쇄 ∥ 잎 일정 변경 ∥ 마일스톤 연결 50회(AC-381(b) — 배리어 경쟁). WBS-05 가 같은 경쟁에
 *       {@code moveTask}(부모 바꾸기·묶음 전체 다시 매기기를 회마다 번갈아)를 더했다.</li>
 *   <li>(WBS-03 리뷰 R1 — D-133) 하위 X 를 {@code id} 가 더 큰 최상위 Q 아래로 옮기기 ∥ 마일스톤 연결 {Q, X} — 부모 변경도 (깊이,
 *       {@code id}) 순.</li>
 *   <li>(WBS-06 — D-129·D-133) 잎 일정 변경은 집계할 사슬을 자기보다 먼저 잠그고 조상 요약을 다시 집계한다: 옮겨진 쌍의 마일스톤 연결
 *       {A, B} ∥ B 아래 잎의 일정 변경(집계 사슬 A → B — AC-381(c)), 50회 경쟁의 잎 일정 변경이 사슬을 집계한다(AC-381(b) 완성).</li>
 * </ul>
 *
 * <p>Task 는 만든 순서대로 {@code id} 가 커진다(UUIDv7 — D-006). 시나리오가 기대는 {@code id} 순서는 DB 의 정렬로 다시 확인한다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TaskLockOrderIntegrationTest extends IntegrationTest {

    private static final long RESPONSE_TIMEOUT_SECONDS = 90;
    /** AC-381 경쟁 회수. */
    private static final int RACE_ROUNDS = 50;
    /** 경쟁의 출발 간격 단위(ms). */
    private static final long RACE_STAGGER_MS = 3;
    /** 형제 순서 간격(D-130) — 다시 매기면 형제가 65,536 × 순위가 된다. */
    private static final long WBS_STEP = 65_536L;
    /** 다시 매기기 회에 a 의 두 형제를 SQL 로 맞춰 두는 같은 {@code wbs_position}(둘 사이에 정수가 없다). */
    private static final long EQUAL_POSITION = 7;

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
        pool = Executors.newFixedThreadPool(4); // AC-381(b) 경쟁의 요청 넷이 배리어에 함께 닿게
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    /**
     * (P3-FIX-B1 c → WBS-04) 최상위 A·B·C 에 "A 를 B 아래로"·"B 를 C 아래로"·"C 를 A 아래로" 가 동시에 오면 500 없이 둘은 200, 마지막
     * 하나는 422 {@code INVALID_PARENT_TASK}(앞의 둘이 만든 사슬에서 새 부모가 자기 하위 트리 안 — 순환. 자기 행은 아무도 바꾸지 않으므로
     * 409 는 없다). 깊이 1 규칙(D-017)은 걷혔으므로(D-128) 끝에 세 Task 는 길이 3 의 사슬(깊이 0·1·2)이고 순환이 없다.
     *
     * <p>결정적 순서: blocker 가 세 행을 모두 쥔 채로 세 요청을 보낸다. 첫 요청은 {@code projects} 행 배타 잠금을 쥐고 자기 행(A)을 기다리고,
     * 나머지 둘은 {@code projects} 행을 기다린다(D-133 ⓐ — 모양 변경끼리 차례로). 옛 순서(새 부모 → 자기)라면 셋이 각자 새 부모를 쥐고
     * 자기를 기다려 고리 교착이 났다(P3-S-01).
     */
    @Test
    void threeTasksNamingEachOtherAsParentInACycleLeaveAChainWithoutACycle() throws Exception {
        String a = createTask(world.pmember1(), world.p1(), "고리 A");
        String b = createTask(world.pmember1(), world.p1(), "고리 B");
        String c = createTask(world.pmember1(), world.p1(), "고리 C");
        assertThat(idOrder(a, b, c)).as("전제: id 순서 A < B < C").containsExactly(a, b, c);

        List<ApiResponse> responses = new ArrayList<>();
        try (Blocker blocker = Blocker.lockTasks(dataSource, a, b, c)) {
            Future<ApiResponse> aUnderB = reparent(world.pmember1(), a, b);
            LockWaits.awaitAtLeast(1, "\"A 를 B 아래로\" 가 projects 배타 잠금을 쥐고 A 행(blocker)을 기다려야 한다");
            Future<ApiResponse> bUnderC = reparent(world.manager1(), b, c);
            LockWaits.awaitAtLeast(2, "\"B 를 C 아래로\" 가 projects 행을 기다려야 한다");
            Future<ApiResponse> cUnderA = reparent(world.owner1(), c, a);
            LockWaits.awaitAtLeast(3, "\"C 를 A 아래로\" 가 projects 행을 기다려야 한다");
            blocker.release();
            for (Future<ApiResponse> response : List.of(aUnderB, bUnderC, cUnderA)) {
                responses.add(response.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            }
        }

        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(responses).extracting(ApiResponse::status).as("500 없음 — 본문: %s", bodies(responses))
                .containsExactlyInAnyOrder(200, 200, 422);
        softly.assertThat(responses.getFirst().status()).as("A 를 B 아래로 — 먼저 잠근 요청").isEqualTo(200);
        responses.stream().filter(response -> response.status() == 422).forEach(response -> softly
                .assertThat(response.code()).as("본문: %s", response.body()).isEqualTo("INVALID_PARENT_TASK"));
        softly.assertAll();

        Map<String, String> parents = parentsOf(a, b, c);
        List<String> children = parents.entrySet().stream().filter(entry -> entry.getValue() != null)
                .map(Map.Entry::getKey).toList();
        assertThat(children).as("부모 링크는 정확히 둘 — 길이 3 의 사슬: %s", parents).hasSize(2);
        assertThat(List.of(depth(a), depth(b), depth(c))).as("깊이 0·1·2, 순환 없음: %s", parents)
                .containsExactlyInAnyOrder(0, 1, 2);
    }

    /**
     * (P3-FIX-B1 d → WBS-04) 새 부모 지정 ↔ 그 부모의 보관 연쇄(부모 → 하위): P 보관이 {@code projects} 공유 잠금을 쥐고 P 행(blocker)을
     * 기다리는 동안 X 를 P 아래로 옮기는 요청은 {@code projects} 행 배타 잠금을 기다리며 Task 행을 하나도 쥐지 않는다(blocker 가 X 를
     * {@code NOWAIT} 로 곧바로 잠근다 — D-133 ⓐ). 놓으면 보관 200(하위도 함께) 뒤 부모 변경이 보관된 P 를 보고 409 {@code PARENT_ARCHIVED},
     * X 는 최상위·활성 그대로.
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
            LockWaits.awaitAtLeast(2, "부모 변경이 projects 행(보관의 공유 잠금 뒤)을 기다려야 한다");
            blocker.lockTaskWithoutWaiting(x); // 부모 변경이 X 를 쥐고 기다린다면 즉시 실패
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
     * (P3-FIX-B1 d → WBS-04) "자기의 하위를 자기 부모로"(순환) ↔ 자기의 보관 연쇄: c(id 가 작다)가 P 의 하위일 때 "P 를 c 아래로" 와 P 보관이
     * 겹친다. WBS-03 까지는 자기·새 부모를 잠그기 전에 판정해(사전 판정) "하위 → 부모"·"부모 → 하위" 교착을 피했다. 지금은 부모 변경의 첫
     * 잠금이 {@code projects} 행 배타 잠금이라(D-133 ⓐ) 부모 변경은 보관의 공유 잠금 뒤에서 Task 행을 하나도 쥐지 않고 기다린다(blocker 가
     * c 를 {@code NOWAIT} 로 곧바로 잠근다) — 교착이 생길 수 없다. 놓으면 보관 200(c 도 함께), 부모 변경은 보관된 자기(P)를 보고 409
     * {@code TASK_ARCHIVED}.
     */
    @Test
    void makingATaskTheSubtaskOfItsOwnChildWhileItIsBeingArchivedWaitsWithoutHoldingTaskRows() throws Exception {
        String c = createTask(world.pmember1(), world.p1(), "하위가 될 c");
        String p = createTask(world.pmember1(), world.p1(), "부모 P");
        TaskApi.patch(world.pmember1(), c, Map.of("parentTaskId", p)).expectStatus(200);
        assertThat(idOrder(c, p)).as("전제: id 순서 c < P").containsExactly(c, p);
        long parentVersion = TaskApi.version(world.pmember1(), p);

        ApiResponse archived;
        ApiResponse rejected;
        try (Blocker blocker = Blocker.lockTasks(dataSource, p)) {
            Future<ApiResponse> archive = pool.submit(() -> world.manager1().browser()
                    .post(taskPath(p) + "/archive", Map.of("version", parentVersion)));
            LockWaits.awaitAtLeast(1, "P 보관이 P 행을 기다려야 한다");
            Future<ApiResponse> invalid = reparent(world.pmember1(), p, parentVersion, c);
            LockWaits.awaitAtLeast(2, "부모 변경이 projects 행(보관의 공유 잠금 뒤)을 기다려야 한다");
            blocker.lockTaskWithoutWaiting(c); // 부모 변경이 c 를 쥐고 기다린다면 즉시 실패 — 그 순서가 보관 연쇄와 교착이었다
            blocker.release();
            rejected = invalid.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            archived = archive.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(rejected.status()).as("부모 변경 — 본문: %s", rejected.body()).isEqualTo(409);
        softly.assertThat(rejected.code()).isEqualTo("TASK_ARCHIVED");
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
     * (P3-FIX-B1 d → WBS-04) X 가 P 의 하위일 때 "X 를 Q 아래로" 와 P 보관이 겹친다. 부모 변경은 {@code projects} 행 배타 잠금이 첫 잠금이라
     * (D-133 ⓐ) 보관의 공유 잠금 뒤에서 기다리고, 그동안 Task 행을 하나도 쥐지 않는다(blocker 가 X·Q 를 {@code NOWAIT} 로 곧바로 잠근다 —
     * WBS-03 까지는 자기·새 부모만 잠가 이전 부모 P 를 기다리지 않는 것이 핵심이었다). 놓으면 보관 200 이 먼저 커밋되어 X 는 P 와 함께
     * 보관되고({@code archivedViaParent}), 부모 변경은 보관된 X 를 보고 409 {@code TASK_ARCHIVED} — 교착·5xx 없음.
     */
    @Test
    void movingASubtaskAwayWhileItsOldParentIsBeingArchivedWaitsForTheArchiveWithoutHoldingTaskRows() throws Exception {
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
        try (Blocker blocker = Blocker.lockTasks(dataSource, p)) {
            Future<ApiResponse> archive = pool.submit(() -> world.manager1().browser()
                    .post(taskPath(p) + "/archive", Map.of("version", parentVersion)));
            LockWaits.awaitAtLeast(1, "P 보관이 P 행을 기다려야 한다");
            Future<ApiResponse> move = reparent(world.pmember1(), x, movingVersion, q);
            LockWaits.awaitAtLeast(2, "부모 변경이 projects 행(보관의 공유 잠금 뒤)을 기다려야 한다");
            blocker.lockTaskWithoutWaiting(x); // 부모 변경이 자기 행을 쥐고 기다린다면 즉시 실패
            blocker.lockTaskWithoutWaiting(q); // 새 부모 행도 쥐지 않는다
            blocker.release();
            moved = move.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            archived = archive.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(archived.status()).as("보관 — 본문: %s", archived.body()).isEqualTo(200);
        softly.assertThat(moved.status()).as("부모 변경 — 본문: %s", moved.body()).isEqualTo(409);
        softly.assertThat(moved.code()).as("부모 변경 — 본문: %s", moved.body()).isEqualTo("TASK_ARCHIVED");
        softly.assertAll();
        assertThat(TaskApi.get(world.pmember1(), x).jsonMap()).containsEntry("parentTaskId", p)
                .containsEntry("archived", true).containsEntry("archivedViaParent", true);
        assertThat(TaskApi.get(world.pmember1(), p).jsonMap()).containsEntry("archived", true);
    }

    /**
     * AC-381(c) (WBS-03 — D-133, {@code LockWaits} 결정적 경우): 옮겨져 조상 {@code id} 가 자손보다 큰 A(깊이 0)·B(A 의 자식 — SQL 픽스처)
     * 에서 A 의 보관 연쇄(A → B) ∥ 마일스톤 연결 {A, B}. blocker 가 A 를 쥔 채 보관을, 이어서 연결을 보내 둘 다 A 를 기다리게 한다. 연결은
     * 깊이 단계마다 한 문장(깊이 0 의 A 먼저)이라 A 를 기다리는 동안 B 를 쥐지 않는다 — blocker 가 B 를 {@code NOWAIT} 로 곧바로 잠근다.
     * 여러 깊이를 한 {@code IN} 목록({@code ORDER BY id})으로 잠그던 옛 순서라면 연결이 B 를 먼저 쥐고 A 를 기다려(NOWAIT 실패), blocker
     * 를 놓는 순간 A 를 얻은 보관 연쇄가 B 를 기다리며 1213 → 500 이 난다. 결정적 단언은 B 의 {@code NOWAIT} 다. 놓은 뒤 A 를 누가
     * 먼저 얻는지는 InnoDB 의 허가 순서에 달렸으므로(먼저 기다린 보관이 보통 먼저지만 보장되지 않는다 — WBS-03 리뷰 R4) 두 순서를 다
     * 받는다: 보관은 늘 200(B 도 함께), 연결은 보관 뒤면 409 {@code TASK_ARCHIVED}(연결 행 없음), 앞이면 200(A·B 둘 다 연결) — 5xx·1213
     * 없음.
     */
    @Test
    @Tag("AC-381")
    void linkingAMovedParentAndChildToAMilestoneLocksTheParentFirstSoTheParentsArchiveCascadeNeverDeadlocks()
            throws Exception {
        String b = createTask(world.pmember1(), world.p1(), "옮겨진 자식 B");
        String a = createTask(world.pmember1(), world.p1(), "부모 A");
        TaskTreeFixture.reparent(jdbc, b, a);
        assertThat(idOrder(a, b)).as("전제: 옮겨져 조상 id 가 자손보다 크다 — B < A").containsExactly(b, a);
        String milestone = MilestoneApi.createMilestone(world.manager1(), world.p1(), "AC-381(c)", "2026-12-31");

        ApiResponse archived;
        ApiResponse linked;
        try (Blocker blocker = Blocker.lockTasks(dataSource, a)) {
            Future<ApiResponse> archive = pool.submit(() -> world.manager1().browser()
                    .post(taskPath(a) + "/archive", Map.of("version", 0)));
            LockWaits.awaitAtLeast(1, "A 보관이 A 행을 기다려야 한다");
            Future<ApiResponse> link = pool.submit(() -> MilestoneApi.link(world.pmember1(), milestone, a, b));
            LockWaits.awaitAtLeast(2, "마일스톤 연결이 깊이 0 단계의 A 행을 기다려야 한다");
            blocker.lockTaskWithoutWaiting(b); // 연결이 B 를 먼저 쥐었다면(한 문장 id 순) 즉시 실패 — 그 순서는 보관 연쇄와 1213
            blocker.release();
            archived = archive.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            linked = link.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(archived.status()).as("보관 — 본문: %s", archived.body()).isEqualTo(200);
        softly.assertThat(linked.status()).as("연결 — 1213/5xx 없음, 보관 뒤면 409·앞이면 200 — 본문: %s", linked.body())
                .isIn(200, 409);
        if (linked.status() == 409) {
            softly.assertThat(linked.code()).as("본문: %s", linked.body()).isEqualTo("TASK_ARCHIVED");
        }
        softly.assertAll();
        assertThat(TaskApi.get(world.pmember1(), b).jsonMap()).containsEntry("archived", true)
                .containsEntry("archivedViaParent", true).containsEntry("version", 1); // 연결은 Task 행을 바꾸지 않는다(D-064)
        assertThat(jdbc.sql("SELECT COUNT(*) FROM milestone_tasks WHERE task_id IN (:ids)")
                .param("ids", List.of(UUID.fromString(a), UUID.fromString(b))).query(Long.class).single())
                .as("연결은 전부 아니면 없음 — 거부된 연결은 행을 남기지 않는다").isEqualTo(linked.status() == 200 ? 2L : 0L);
    }

    /**
     * AC-381(c) (WBS-06 — D-129·D-133, {@code LockWaits} 결정적 경우를 집계 사슬로 넓힘): 옮겨져 조상 {@code id} 가 자손보다 큰 A(깊이 0)·
     * B(A 의 자식 — SQL 픽스처)와 B 아래 잎 L. L 의 일정 변경은 집계할 사슬 A → B 를 자기보다 먼저 잠그고 B·A 의 날짜를 다시 집계한다
     * (D-133 — 조상 → 자손). blocker 가 A 를 쥔 채 일정 변경을, 이어서 마일스톤 연결 {A, B} 를 보내 둘 다 A 를 기다리게 한다. 연결은 깊이
     * 단계마다 한 문장(깊이 0 의 A 먼저)이고 일정 변경은 사슬을 위에서부터라, 둘 다 A 를 기다리는 동안 B 를 쥐지 않는다 — blocker 가 B 를
     * {@code NOWAIT} 로 곧바로 잠근다. 여러 깊이를 한 {@code IN} 목록({@code ORDER BY id} — B 먼저)으로 잠그던 옛 순서라면 연결이 B 를
     * 쥐고 A 를 기다려(NOWAIT 실패), 놓는 순간 A 를 얻은 일정 변경이 B 를 기다리며 1213 → 500 이 난다. 둘 다 200 — 연결은 Task 행을
     * 바꾸지 않고(D-064) 일정 변경은 L 의 구간으로 B·A 를 집계한다(활동 원인 {@code SUBTASK_ROLLUP}).
     */
    @Test
    @Tag("AC-381")
    void linkingAMovedParentAndChildToAMilestoneLocksTheParentFirstSoALeafScheduleRollupChainNeverDeadlocks()
            throws Exception {
        String b = createTask(world.pmember1(), world.p1(), "옮겨진 요약 B");
        String a = createTask(world.pmember1(), world.p1(), "뿌리 A");
        TaskTreeFixture.reparent(jdbc, b, a);
        String leaf = createSubtask(world.pmember1(), world.p1(), b, "B 아래 잎 L");
        assertThat(idOrder(a, b)).as("전제: 옮겨져 조상 id 가 자손보다 크다 — B < A").containsExactly(b, a);
        String milestone = MilestoneApi.createMilestone(world.manager1(), world.p1(), "AC-381(c) 집계", "2026-12-31");
        long aVersion = TaskApi.version(world.pmember1(), a);
        long bVersion = TaskApi.version(world.pmember1(), b);
        Map<String, Object> schedule = new HashMap<>();
        schedule.put("version", 0);
        schedule.put("startDate", "2026-12-07");
        schedule.put("dueDate", "2026-12-09");

        ApiResponse scheduled;
        ApiResponse linked;
        try (Blocker blocker = Blocker.lockTasks(dataSource, a)) {
            Future<ApiResponse> change = pool.submit(() -> world.pmember1().browser()
                    .patch(TaskApi.schedulePath(leaf), schedule));
            LockWaits.awaitAtLeast(1, "잎 일정 변경이 집계 사슬의 첫 행 A 를 기다려야 한다");
            Future<ApiResponse> link = pool.submit(() -> MilestoneApi.link(world.owner1(), milestone, a, b));
            LockWaits.awaitAtLeast(2, "마일스톤 연결이 깊이 0 단계의 A 행을 기다려야 한다");
            blocker.lockTaskWithoutWaiting(b); // 둘 중 하나라도 B 를 먼저 쥐었다면 즉시 실패 — 그 순서는 1213
            blocker.release();
            scheduled = change.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            linked = link.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(scheduled.status()).as("일정 변경 — 1213/5xx 없음, 본문: %s", scheduled.body()).isEqualTo(200);
        softly.assertThat(linked.status()).as("연결 — 1213/5xx 없음, 본문: %s", linked.body()).isEqualTo(200);
        softly.assertAll();
        assertThat(dates(b)).as("B 는 L 의 구간으로 집계").containsExactly("2026-12-07", "2026-12-09");
        assertThat(dates(a)).as("A 도 사슬 위로 집계").containsExactly("2026-12-07", "2026-12-09");
        assertThat(TaskApi.version(world.pmember1(), b)).as("바뀐 요약만 version +1").isEqualTo(bVersion + 1);
        assertThat(TaskApi.version(world.pmember1(), a)).isEqualTo(aVersion + 1);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE task_id IN (:ids) AND cause = 'SUBTASK_ROLLUP'")
                .param("ids", List.of(UUID.fromString(a), UUID.fromString(b))).query(Long.class).single())
                .as("A·B 마다 START_DATE·DUE_DATE 두 행").isEqualTo(4L);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM milestone_tasks WHERE milestone_id = :m AND task_id IN (:ids)")
                .param("m", UUID.fromString(milestone)).param("ids", List.of(UUID.fromString(a), UUID.fromString(b)))
                .query(Long.class).single()).as("연결은 A·B 둘 다").isEqualTo(2L);
    }

    /**
     * WBS-03 cycle 1 리뷰 R1 (D-133, {@code LockWaits} 결정적 경우): X 가 P 의 하위(깊이 1 — SQL 픽스처), Q 는 최상위, {@code id} 순서
     * X &lt; Q. "X 를 Q 아래로"(PATCH) ∥ 마일스톤 연결 {Q, X}. blocker 가 Q 를 쥔 채 연결을(연결은 {@code projects} 공유 잠금을 쥐고 Q 를
     * 기다린다), 이어서 부모 변경을 보낸다. WBS-04 부터 부모 변경의 첫 잠금은 {@code projects} 행 배타 잠금이라(D-133 ⓐ) 연결의 공유 잠금
     * 뒤에서 기다리고 X 를 쥐지 않는다 — blocker 가 X 를 {@code NOWAIT} 로 곧바로 잠근다(WBS-03 에서는 (깊이, {@code id}) 순 두 행 잠금이
     * 같은 성질을 냈다). 자기·새 부모를 한 문장({@code id} 순)으로 잠그던 옛 순서라면 부모 변경이 X 를 먼저 쥐고 Q 를 기다려 1213 → 500 이
     * 났다. 둘 다 200 — X 는 Q 의 하위, 연결은 Q·X 둘 다(연결은 Task 행을 바꾸지 않는다 — D-064).
     */
    @Test
    void movingASubtaskUnderATopLevelTaskWithALargerIdLocksTheNewParentFirstSoAMilestoneLinkOfBothNeverDeadlocks()
            throws Exception {
        String x = createTask(world.pmember1(), world.p1(), "옮길 하위 X");
        String p = createTask(world.pmember1(), world.p1(), "이전 부모 P");
        String q = createTask(world.pmember1(), world.p1(), "새 부모 Q");
        TaskTreeFixture.reparent(jdbc, x, p);
        assertThat(idOrder(x, q)).as("전제: id 순서 X < Q — 한 문장 id 순이면 X 를 먼저 잠근다").containsExactly(x, q);
        assertThat(depth(x)).as("전제: X 는 하위(깊이 1)").isEqualTo(1);
        assertThat(depth(q)).as("전제: Q 는 최상위").isZero();
        String milestone = MilestoneApi.createMilestone(world.manager1(), world.p1(), "R1 부모 변경 ∥ 연결", "2026-12-31");

        ApiResponse linked;
        ApiResponse moved;
        try (Blocker blocker = Blocker.lockTasks(dataSource, q)) {
            Future<ApiResponse> link = pool.submit(() -> MilestoneApi.link(world.owner1(), milestone, q, x));
            LockWaits.awaitAtLeast(1, "마일스톤 연결이 깊이 0 단계의 Q 행을 기다려야 한다");
            Future<ApiResponse> move = reparent(world.pmember1(), x, q);
            LockWaits.awaitAtLeast(2, "부모 변경이 projects 행(연결의 공유 잠금 뒤)을 기다려야 한다");
            blocker.lockTaskWithoutWaiting(x); // 부모 변경이 X 를 먼저 쥐었다면(한 문장 id 순) 즉시 실패 — 그 순서는 연결과 1213
            blocker.release();
            linked = link.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            moved = move.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(List.of(linked, moved)).extracting(ApiResponse::status)
                .as("1213/5xx 없음: %s", bodies(List.of(linked, moved))).allMatch(status -> status < 500);
        softly.assertThat(moved.status()).as("부모 변경 — 본문: %s", moved.body()).isEqualTo(200);
        softly.assertThat(linked.status()).as("연결 — 본문: %s", linked.body()).isEqualTo(200);
        softly.assertAll();
        assertThat(TaskApi.get(world.pmember1(), x).jsonMap()).containsEntry("parentTaskId", q)
                .containsEntry("archived", false).containsEntry("version", 1);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM milestone_tasks WHERE milestone_id = :m AND task_id IN (:ids)")
                .param("m", UUID.fromString(milestone)).param("ids", List.of(UUID.fromString(q), UUID.fromString(x)))
                .query(Long.class).single()).as("연결은 Q·X 둘 다").isEqualTo(2L);
    }

    /**
     * AC-381(b) (WBS-03 연쇄 경로 + WBS-05 {@code moveTask} — WBS-06 이 집계 사슬을 더한다, D-133): 옮겨진 4단계 사슬 root(0) → a(1) →
     * mid(2) → leaf(3)(SQL 픽스처 — {@code id} 순서는 leaf &lt; mid &lt; root &lt; a, 조상보다 작은 자손)에서 root 의 보관 연쇄 ∥ leaf 의
     * 일정 변경 ∥ 마일스톤 연결 {root, mid, leaf}(세 깊이) ∥ mid 의 {@code moveTask} 를 배리어로 동시에, 50회. 이동은 회마다 번갈아 —
     * 짝수 회는 부모 바꾸기(mid 를 다른 최상위 Task O 아래로 — 옛 사슬 root·a, 새 사슬 O), 홀수 회는 묶음 전체 다시 매기기를 일으키는
     * 순서 바꾸기(a 아래 형제 s1·s2 를 SQL 로 같은 값에 두고 mid 를 그 둘 사이로 — a 의 자식 묶음을 한 문장으로 다시 매긴다, D-130).
     * 매회 500·1213 이 없다: 보관은 늘 200, 일정 변경·연결은 보관보다 먼저면 200, 뒤면 409 {@code TASK_ARCHIVED}, 이동은 200 이거나 409
     * {@code TASK_ARCHIVED}·{@code VERSION_CONFLICT}. 연결이 200 이면 세 Task 가 모두 연결돼 있고 409 면 하나도 없다. 보관 연쇄는 보관
     * 시점의 자손을 모두 함께 보관한다 — 부모 바꾸기가 먼저(200)였으면 a 만(mid·leaf 는 O 아래에서 보관되지 않으므로 일정 변경은 200),
     * 아니면 a·mid·leaf(다시 매기기 회는 s1·s2 도). 다시 매기기가 200 이면 s1·s2 가 65,536·131,072 이고 mid 는 그 가운데, 409 면 둘 다
     * 같은 값 그대로.
     *
     * <p>WBS-06(D-129 — 집계 사슬, AC-381(b) 완성): 잎 일정 변경은 이제 사슬 root → a(또는 O) → mid 를 자기보다 먼저 잠그고 mid·그 부모의
     * 날짜를 잎의 구간으로 집계한다(version +1). root 아래 날짜 구간이 넓은 형제 z 를 두어 root 의 집계 값이 회 안에서 바뀌지 않게 한다 —
     * 그래서 보관은 늘 root 의 최신 version 으로 200 이고(집계가 root 를 올리면 보관이 409 가 되어 연쇄 경쟁이 빠진다) 연쇄는 z 도
     * 데려간다. 일정 변경이 200 이면 mid 와 그 부모의 날짜 = 잎의 구간, 아니면 mid 는 날짜 없음 그대로, root 는 늘 z 의 구간.
     * <b>이동의 409 {@code VERSION_CONFLICT}</b>(WBS-05 C2-I1 다시 봄): 이제 실제로 일어난다 — 일정 변경이 이동보다 먼저 커밋되면 집계가
     * mid 의 version 을 올려 version 0 으로 보낸 이동이 409 다. 그래서 허용을 남기고, 그때는 일정 변경이 200 이어야 한다고 고정한다(mid
     * 의 version 을 올리는 다른 쓰기는 보관 연쇄뿐인데 그때 이동은 {@code TASK_ARCHIVED} 가 먼저다).
     */
    @Test
    @Tag("AC-381")
    void archiveCascadeLeafScheduleChangeAndMilestoneLinkOnAMovedDeepTreeNeverDeadlockInFiftyRounds() throws Exception {
        String milestone = MilestoneApi.createMilestone(world.manager1(), world.p1(), "AC-381(b) 경쟁", "2026-12-31");
        Map<String, Integer> outcomes = new TreeMap<>();
        for (int round = 0; round < RACE_ROUNDS; round++) {
            String leaf = createTask(world.pmember1(), world.p1(), "잎 " + round);
            String mid = createTask(world.pmember1(), world.p1(), "가운데 " + round);
            String root = createTask(world.pmember1(), world.p1(), "뿌리 " + round);
            String a = createSubtask(world.pmember1(), world.p1(), root, "1단계 " + round);
            TaskTreeFixture.reparent(jdbc, mid, a);
            TaskTreeFixture.reparent(jdbc, leaf, mid);
            if (round == 0) {
                assertThat(idOrder(root, a, mid, leaf)).as("전제: 옮겨진 사슬 — 자손 id 가 조상보다 작다")
                        .containsExactly(leaf, mid, root, a);
            }
            // root 의 집계 구간을 덮는 형제 — 잎·mid 의 날짜가 바뀌어도 root 는 그대로라 보관의 version 이 회 안에서 맞다
            String z = createTask(world.pmember1(), world.p1(), "넓은 형제 z " + round,
                    Map.of("parentTaskId", root, "startDate", "2026-11-01", "dueDate", "2026-12-31")).json("$.id");
            long rootVersion = TaskApi.version(world.pmember1(), root);
            Map<String, Object> schedule = new HashMap<>();
            schedule.put("version", 0);
            schedule.put("startDate", "2026-12-01");
            schedule.put("dueDate", "2026-12-05");
            RaceMove move = raceMove(round, a);

            // 출발 간격 회전은 round / 2 — 회마다 번갈아 드는 두 이동이 각각 네 출발 자리를 모두 돈다
            List<ApiResponse> responses = race(round / 2,
                    () -> world.manager1().browser().post(taskPath(root) + "/archive", Map.of("version", rootVersion)),
                    () -> world.pmember1().browser().patch(TaskApi.schedulePath(leaf), schedule),
                    () -> world.owner1().browser().post(MilestoneApi.tasksPath(milestone),
                            Map.of("taskIds", List.of(root, mid, leaf))),
                    () -> world.admin1().browser().post(TaskMoveIntegrationTest.movePath(mid),
                            TaskMoveIntegrationTest.body(0, move.parentTaskId(), move.low())));

            ApiResponse archived = responses.get(0);
            ApiResponse scheduled = responses.get(1);
            ApiResponse linked = responses.get(2);
            ApiResponse moved = responses.get(3);
            SoftAssertions softly = new SoftAssertions();
            softly.assertThat(responses).extracting(ApiResponse::status).as("라운드 %d — 500·1213 없음: %s", round,
                    bodies(responses)).allMatch(status -> status < 500);
            softly.assertThat(archived.status()).as("라운드 %d 보관 — %s", round, archived.body()).isEqualTo(200);
            softly.assertThat(scheduled.status()).as("라운드 %d 일정 — %s", round, scheduled.body()).isIn(200, 409);
            softly.assertThat(linked.status()).as("라운드 %d 연결 — %s", round, linked.body()).isIn(200, 409);
            for (ApiResponse response : List.of(scheduled, linked)) {
                if (response.status() == 409) {
                    softly.assertThat(response.code()).as("라운드 %d — %s", round, response.body()).isEqualTo("TASK_ARCHIVED");
                }
            }
            softly.assertThat(moved.status()).as("라운드 %d 이동(%s) — %s", round, move.label(), moved.body()).isIn(200, 409);
            if (moved.status() == 409) {
                softly.assertThat(moved.code()).as("라운드 %d 이동 — %s", round, moved.body())
                        .isIn("TASK_ARCHIVED", "VERSION_CONFLICT");
                if ("VERSION_CONFLICT".equals(moved.code())) {
                    softly.assertThat(scheduled.status()).as("라운드 %d — 이동의 낡은 version 은 잎 일정 변경의 집계가 mid 를 올린 것뿐",
                            round).isEqualTo(200);
                }
            }
            softly.assertAll();
            long linkedRows = jdbc.sql("SELECT COUNT(*) FROM milestone_tasks WHERE task_id IN (:ids)")
                    .param("ids", List.of(UUID.fromString(root), UUID.fromString(mid), UUID.fromString(leaf)))
                    .query(Long.class).single();
            assertThat(linkedRows).as("라운드 %d — 연결은 전부 아니면 없음", round).isEqualTo(linked.status() == 200 ? 3 : 0);

            boolean movedAway = move.reparent() && moved.status() == 200; // 부모 바꾸기가 보관보다 먼저 커밋됐다
            List<String> cascaded = new ArrayList<>(movedAway ? List.of(a, z) : List.of(a, z, mid, leaf));
            if (!move.reparent()) {
                cascaded.addAll(List.of(move.low(), move.high()));
            }
            assertThat(countTasks("archived_at IS NOT NULL AND archived_via_parent = 1", cascaded))
                    .as("라운드 %d — 보관 시점의 모든 자손이 함께 보관(%s %d)", round, move.label(), moved.status())
                    .isEqualTo(cascaded.size());
            if (move.reparent()) {
                assertThat(parentOf(mid)).as("라운드 %d — 부모 바꾸기 %d", round, moved.status())
                        .isEqualTo(movedAway ? move.parentTaskId() : a);
            }
            if (movedAway) {
                assertThat(countTasks("archived_at IS NULL", List.of(mid, leaf)))
                        .as("라운드 %d — O 아래로 먼저 옮겨진 mid·leaf 는 보관되지 않는다", round).isEqualTo(2);
                assertThat(countTasks("archived_at IS NULL", List.of(move.parentTaskId())))
                        .as("라운드 %d — 새 부모 O(최상위)는 root 의 보관과 무관하다(WBS-05 C2-I2)", round).isEqualTo(1);
                assertThat(scheduled.status()).as("라운드 %d — 보관되지 않은 leaf 의 일정 — %s", round, scheduled.body())
                        .isEqualTo(200);
            }
            if (!move.reparent()) {
                List<Long> expected = moved.status() == 200
                        ? List.of(WBS_STEP, 2 * WBS_STEP, WBS_STEP + WBS_STEP / 2)
                        : List.of(EQUAL_POSITION, EQUAL_POSITION, WBS_STEP);
                assertThat(List.of(wbsPosition(move.low()), wbsPosition(move.high()), wbsPosition(mid)))
                        .as("라운드 %d — 다시 매기기 %d: (low, high, mid)", round, moved.status()).isEqualTo(expected);
            }
            // 집계 사슬(WBS-06): 일정 변경이 200 이면 mid 와 그 부모(a 또는 O)가 잎의 구간, 아니면 mid 는 날짜 없음. root 는 늘 z 의 구간.
            List<String> leafRange = scheduled.status() == 200 ? List.of("2026-12-01", "2026-12-05")
                    : Arrays.asList(null, null);
            assertThat(dates(mid)).as("라운드 %d — mid 의 집계(일정 %d)", round, scheduled.status()).isEqualTo(leafRange);
            if (scheduled.status() == 200) {
                assertThat(dates(parentOf(mid))).as("라운드 %d — mid 의 부모 집계", round).isEqualTo(leafRange);
            }
            assertThat(dates(root)).as("라운드 %d — root 는 z 가 덮어 그대로", round)
                    .isEqualTo(List.of("2026-11-01", "2026-12-31"));
            outcomes.merge(move.label() + " " + outcome(moved) + " · 일정 " + scheduled.status() + " · 연결 "
                    + linked.status(), 1, Integer::sum);
        }
        System.out.println("AC-381(b) 경쟁 결과(" + RACE_ROUNDS + "회): " + outcomes); // 어느 쪽이 먼저였는지의 분포 — 기록용
    }

    /**
     * AC-381(b) 경쟁의 이동 — 부모 바꾸기({@code parentTaskId} = 새 최상위 O, {@code afterTaskId} null) 또는 같은 값 두 형제
     * {@code low}·{@code high}((wbs_position, id) 순) 사이로({@code parentTaskId} = a, {@code afterTaskId} = low).
     */
    private record RaceMove(boolean reparent, String parentTaskId, String low, String high) {

        String label() {
            return reparent ? "부모 바꾸기" : "다시 매기기";
        }
    }

    /**
     * 짝수 회: 새 최상위 O 를 만든다. 홀수 회: a 아래 형제 둘을 만들어 SQL 로 같은 {@code wbs_position} 에 둔다 — mid(a 아래 첫 자식,
     * 65,536)는 그 둘 뒤가 되고, low 뒤로 옮기면 사이에 정수가 없어 a 의 자식 묶음(mid 빼고) 전체를 다시 매긴다.
     */
    private RaceMove raceMove(int round, String a) {
        if (round % 2 == 0) {
            return new RaceMove(true, createTask(world.pmember1(), world.p1(), "새 부모 O " + round), null, null);
        }
        String s1 = createSubtask(world.pmember1(), world.p1(), a, "형제 1 " + round);
        String s2 = createSubtask(world.pmember1(), world.p1(), a, "형제 2 " + round);
        jdbc.sql("UPDATE tasks SET wbs_position = :w WHERE id IN (:ids)").param("w", EQUAL_POSITION)
                .param("ids", List.of(UUID.fromString(s1), UUID.fromString(s2))).update();
        boolean s1First = TaskTreeFixture.idBefore(jdbc, s1, s2);
        return new RaceMove(false, a, s1First ? s1 : s2, s1First ? s2 : s1);
    }

    private static String outcome(ApiResponse response) {
        return response.status() == 409 ? "409 " + response.code() : String.valueOf(response.status());
    }

    private long countTasks(String condition, List<String> taskIds) {
        return jdbc.sql("SELECT COUNT(*) FROM tasks WHERE id IN (:ids) AND " + condition)
                .param("ids", taskIds.stream().map(UUID::fromString).toList()).query(Long.class).single();
    }

    private String parentOf(String taskId) {
        UUID parent = jdbc.sql("SELECT parent_task_id FROM tasks WHERE id = :t").param("t", UUID.fromString(taskId))
                .query((rs, rowNum) -> rs.getObject(1, UUID.class)).list().getFirst();
        return parent == null ? null : parent.toString();
    }

    /** 저장된 [시작, 마감](ISO 날짜 글 — 없으면 null). */
    private List<String> dates(String taskId) {
        return jdbc.sql("SELECT start_date, due_date FROM tasks WHERE id = :t").param("t", UUID.fromString(taskId))
                .query((rs, rowNum) -> {
                    java.sql.Date start = rs.getDate("start_date");
                    java.sql.Date due = rs.getDate("due_date");
                    return Arrays.asList(start == null ? null : start.toLocalDate().toString(),
                            due == null ? null : due.toLocalDate().toString());
                }).single();
    }

    private long wbsPosition(String taskId) {
        return jdbc.sql("SELECT wbs_position FROM tasks WHERE id = :t").param("t", UUID.fromString(taskId))
                .query(Long.class).single();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /**
     * 요청들을 배리어로 동시에 보내고 응답을 보낸 순서대로 돌려준다. 배리어 뒤 출발을 회마다 돌아가며 조금씩 늦춘다(요청 i 는
     * ((i + round) mod n) × {@value #RACE_STAGGER_MS} ms) — 매회 같은 요청이 앞서지 않게.
     */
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

    /** {@code task} 를 {@code newParent} 아래로 옮기는 PATCH({@code version} 0 — 새로 만든 Task)를 다른 스레드에서 보낸다. */
    private Future<ApiResponse> reparent(RegisteredUser actor, String task, String newParent) {
        return reparent(actor, task, 0, newParent);
    }

    private Future<ApiResponse> reparent(RegisteredUser actor, String task, long version, String newParent) {
        return pool.submit(() -> actor.browser().patch(taskPath(task),
                Map.of("version", version, "parentTaskId", newParent)));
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
