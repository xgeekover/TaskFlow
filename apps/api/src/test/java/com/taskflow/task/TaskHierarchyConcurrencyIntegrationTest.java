package com.taskflow.task;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import com.taskflow.support.TaskTreeFixture;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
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
 * 다단계 트리의 모양 변경 경쟁 (WBS-04 — AC-381(a), D-133 ⓐ: 부모 변경의 첫 잠금은 {@code projects} 행 {@code FOR UPDATE}). V11 이 깊이 1
 * 을 DB 로 막던 장치를 지웠으므로(D-128) 깊이·순환 규칙은 잠금 아래의 앱 불변식이다 — 그 앱 쪽 경쟁 회귀 테스트(WBS-02 리뷰 R3)이기도 하다.
 *
 * <ul>
 *   <li>두 이동의 순환 경쟁 50회 — {@code a} 를 {@code b} 아래로 ∥ {@code c} 를 {@code d} 아래로({@code b} 는 {@code c} 의 자식,
 *       {@code d} 는 {@code a} 의 자식): 둘 다 커밋되면 고리 a → b → c → d → a. 늘 하나만 200, 다른 하나는 422.</li>
 *   <li>최대 깊이 경쟁 50회 — 깊이 3 Task {@code p} 아래 자식 생성 ∥ {@code p} 를 깊이 3 Task 아래로(깊이 4 로) 옮기기: 둘 다 커밋되면
 *       깊이 5(6단계). 늘 하나만 성공.</li>
 *   <li>WBS-03 리뷰 c2 N1 의 세 요청(결정적 — {@link LockWaits}): 잠그기 전에 읽은 깊이가 낡아 마일스톤 연결과 1213 이 나던 순서가
 *       {@code projects} 행 배타 잠금으로 닫혔다 — 1213·5xx 없음. 그 변형(T2 가 Q 를 옮김).</li>
 *   <li>보안 부정(D-133·D-071): 다른 프로젝트 부모는 무작위 UUID 와 같은 422 이고, 그 행을 다른 연결이 쥐고 있어도 기다리지 않는다
 *       (생성·부모 변경).</li>
 * </ul>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TaskHierarchyConcurrencyIntegrationTest extends IntegrationTest {

    private static final long RESPONSE_TIMEOUT_SECONDS = 90;
    /** AC-381 경쟁 회수. */
    private static final int RACE_ROUNDS = 50;
    /** 경쟁의 출발 간격 단위(ms). */
    private static final long RACE_STAGGER_MS = 3;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    private ProjectWorld world;
    private ExecutorService pool;

    @BeforeAll
    void createWorld() throws SQLException {
        // 남의 행 잠금을 기다린 요청이 15초 상한 안에 1205 로 끝나 "기다리지 않았다"처럼 보이지 않게(WBS-14 리뷰 R1).
        LockWaits.assertLockWaitTimeoutOutlasts(dataSource, Duration.ofSeconds(15));
        world = ProjectWorld.create(new TestApi(mockMvc), "hconc");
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
     * AC-381(a) 순환 경쟁: 매회 새 트리 a(최상위) → d, c(최상위) → b. "a 를 b 아래로"(높이 1 → 깊이 1 아래 = 최대 깊이 3, 규칙 안) ∥ "c 를 d
     * 아래로". 둘의 사슬 판정이 서로를 보지 못하면 둘 다 커밋되어 고리가 생긴다(D-133 "왜 바꾸나" ①). 매회: 500 없음, 정확히 하나 200·다른
     * 하나 422 {@code INVALID_PARENT_TASK}(나중 것이 순환을 본다), 끝에 네 Task 모두 사슬이 뿌리에서 끝나고(순환 없음) 깊이 ≤ 4.
     */
    @Test
    @Tag("AC-381")
    void twoMovesThatWouldCloseACycleNeverBothCommitInFiftyRounds() throws Exception {
        Map<String, Integer> outcomes = new TreeMap<>();
        for (int i = 0; i < RACE_ROUNDS; i++) {
            int round = i;
            String a = createTask(world.pmember1(), world.p1(), "순환 a " + round);
            String d = createSubtask(world.pmember1(), world.p1(), a, "순환 d " + round);
            String c = createTask(world.pmember1(), world.p1(), "순환 c " + round);
            String b = createSubtask(world.pmember1(), world.p1(), c, "순환 b " + round);
            List<ApiResponse> responses = race(round,
                    () -> world.pmember1().browser().patch(taskPath(a), Map.of("version", 0, "parentTaskId", b)),
                    () -> world.manager1().browser().patch(taskPath(c), Map.of("version", 0, "parentTaskId", d)));
            SoftAssertions softly = new SoftAssertions();
            softly.assertThat(responses).extracting(ApiResponse::status).as("라운드 %d — 500·1213 없음, 하나만 성공: %s",
                    round, bodies(responses)).containsExactlyInAnyOrder(200, 422);
            responses.stream().filter(response -> response.status() == 422).forEach(response -> softly
                    .assertThat(response.code()).as("라운드 %d — %s", round, response.body()).isEqualTo("INVALID_PARENT_TASK"));
            softly.assertAll();
            for (String task : List.of(a, b, c, d)) {
                assertThat(depth(task)).as("라운드 %d — %s 의 사슬은 뿌리에서 끝나고 5단계 안", round, task).isBetween(0, 4);
            }
            outcomes.merge(responses.get(0).status() == 200 ? "a→b 성공" : "c→d 성공", 1, Integer::sum);
        }
        System.out.println("AC-381(a) 순환 경쟁 결과(" + RACE_ROUNDS + "회): " + outcomes); // 기록용 분포
    }

    /**
     * AC-381(a) 최대 깊이 경쟁(WBS-02 리뷰 R3 — DB 장치가 없어진 뒤의 앱 규칙): 공유 사슬 r(0) → r1(1) → r2(2) 와 d0(0) → d1 → d2 →
     * d3(3). 매회 r2 아래 새 p(깊이 3)를 만들고 "p 아래 자식 생성" ∥ "p 를 d3 아래로"(깊이 4 로) 를 동시에. 생성이 먼저면 p 는 높이 1 이라 이동은
     * 3 + 1 + 1 = 5 → 422, 이동이 먼저면 p 는 깊이 4 라 생성은 6단계 → 422. 매회: 500 없음, 정확히 하나만 성공, 끝에 깊이 > 4 인 Task 없음.
     */
    @Test
    @Tag("AC-381")
    void creatingAChildAtMaxDepthAndDeepeningItsParentNeverBothSucceedInFiftyRounds() throws Exception {
        String r = createTask(world.pmember1(), world.p1(), "깊이 경쟁 r");
        String r1 = createSubtask(world.pmember1(), world.p1(), r, "r1");
        String r2 = createSubtask(world.pmember1(), world.p1(), r1, "r2");
        String d0 = createTask(world.pmember1(), world.p1(), "깊이 경쟁 d0");
        String d1 = createSubtask(world.pmember1(), world.p1(), d0, "d1");
        String d2 = createSubtask(world.pmember1(), world.p1(), d1, "d2");
        String d3 = createSubtask(world.pmember1(), world.p1(), d2, "d3");
        Map<String, Integer> outcomes = new TreeMap<>();
        for (int i = 0; i < RACE_ROUNDS; i++) {
            int round = i;
            String p = createSubtask(world.pmember1(), world.p1(), r2, "p " + round);
            List<ApiResponse> responses = race(round,
                    () -> world.pmember1().browser().post(tasksPath(world.p1()),
                            Map.of("title", "깊이 4 자식 " + round, "parentTaskId", p)),
                    () -> world.manager1().browser().patch(taskPath(p), Map.of("version", 0, "parentTaskId", d3)));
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
        assertThat(maxDepthInProject()).as("깊이 > 4 인 Task 가 없다").isLessThanOrEqualTo(4);
        System.out.println("AC-381(a) 최대 깊이 경쟁 결과(" + RACE_ROUNDS + "회): " + outcomes); // 기록용 분포
    }

    /**
     * WBS-02 리뷰 R3 — 같은 경쟁의 두 순서를 결정적으로({@link LockWaits}): 깊이 3 인 p 아래 자식 생성 ∥ p 를 d3(깊이 3) 아래로 옮기기.
     * blocker 가 p 행을 쥔 채로 보낸다. ① 이동이 먼저: 이동은 {@code projects} 행 배타 잠금을 쥐고 p 를 기다리고, 생성은 {@code projects}
     * 공유 잠금을 기다린다 → 이동 200(p 깊이 4), 생성 422 {@code INVALID_PARENT_TASK}(6단계). ② 생성이 먼저: 생성은 공유 잠금과 사슬
     * r → r1 → r2 를 쥐고 p 를 기다리고, 이동은 배타 잠금을 기다리며 Task 행을 쥐지 않는다({@code NOWAIT}) → 생성 201, 이동 422(p 높이
     * 1 — 3 + 1 + 1 &gt; 4). 두 순서 모두 1213·5xx 없음, 깊이 &gt; 4 없음.
     */
    @Test
    @Tag("AC-381")
    void childCreationAndDeepeningTheSameParentAreDecidedInLockOrderWithoutDeadlock() throws Exception {
        String r = createTask(world.pmember1(), world.p1(), "R3 r");
        String r1 = createSubtask(world.pmember1(), world.p1(), r, "R3 r1");
        String r2 = createSubtask(world.pmember1(), world.p1(), r1, "R3 r2");
        String d0 = createTask(world.pmember1(), world.p1(), "R3 d0");
        String d1 = createSubtask(world.pmember1(), world.p1(), d0, "R3 d1");
        String d2 = createSubtask(world.pmember1(), world.p1(), d1, "R3 d2");
        String d3 = createSubtask(world.pmember1(), world.p1(), d2, "R3 d3");

        String moveFirst = createSubtask(world.pmember1(), world.p1(), r2, "R3 p ①");
        ApiResponse moved;
        ApiResponse rejectedCreate;
        try (Blocker blocker = Blocker.lockTasks(dataSource, moveFirst)) {
            Future<ApiResponse> move = pool.submit(() -> world.manager1().browser()
                    .patch(taskPath(moveFirst), Map.of("version", 0, "parentTaskId", d3)));
            LockWaits.awaitAtLeast(1, "① 이동이 projects 배타 잠금을 쥐고 p 행을 기다려야 한다");
            Future<ApiResponse> create = pool.submit(() -> world.pmember1().browser().post(tasksPath(world.p1()),
                    Map.of("title", "R3 ① 자식", "parentTaskId", moveFirst)));
            LockWaits.awaitAtLeast(2, "① 생성이 projects 공유 잠금을 기다려야 한다");
            blocker.lockTaskWithoutWaiting(r); // 생성은 아직 사슬의 어느 행도 쥐지 않았다
            blocker.release();
            moved = move.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            rejectedCreate = create.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(moved.status()).as("① 이동 — %s", moved.body()).isEqualTo(200);
        softly.assertThat(rejectedCreate.status()).as("① 생성 — %s", rejectedCreate.body()).isEqualTo(422);
        softly.assertThat(rejectedCreate.code()).as("① 생성 — %s", rejectedCreate.body()).isEqualTo("INVALID_PARENT_TASK");
        softly.assertAll();
        assertThat(depth(moveFirst)).isEqualTo(4);
        assertThat(TaskApi.get(world.pmember1(), moveFirst).<Integer>json("$.subtaskCount")).isZero();

        String createFirst = createSubtask(world.pmember1(), world.p1(), r2, "R3 p ②");
        ApiResponse created;
        ApiResponse rejectedMove;
        try (Blocker blocker = Blocker.lockTasks(dataSource, createFirst)) {
            Future<ApiResponse> create = pool.submit(() -> world.pmember1().browser().post(tasksPath(world.p1()),
                    Map.of("title", "R3 ② 자식", "parentTaskId", createFirst)));
            LockWaits.awaitAtLeast(1, "② 생성이 사슬 r → r1 → r2 를 쥐고 p 행을 기다려야 한다");
            Future<ApiResponse> move = pool.submit(() -> world.manager1().browser()
                    .patch(taskPath(createFirst), Map.of("version", 0, "parentTaskId", d3)));
            LockWaits.awaitAtLeast(2, "② 이동이 projects 배타 잠금(생성의 공유 잠금 뒤)을 기다려야 한다");
            blocker.lockTaskWithoutWaiting(d3); // 이동은 새 부모 행을 쥐지 않고 기다린다
            blocker.release();
            created = create.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            rejectedMove = move.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        softly = new SoftAssertions();
        softly.assertThat(created.status()).as("② 생성 — %s", created.body()).isEqualTo(201);
        softly.assertThat(rejectedMove.status()).as("② 이동 — %s", rejectedMove.body()).isEqualTo(422);
        softly.assertThat(rejectedMove.code()).as("② 이동 — %s", rejectedMove.body()).isEqualTo("INVALID_PARENT_TASK");
        softly.assertAll();
        assertThat(TaskApi.get(world.pmember1(), createFirst).jsonMap()).containsEntry("parentTaskId", r2)
                .containsEntry("version", 0);
        assertThat(depth(created.json("$.id"))).isEqualTo(4);
        assertThat(maxDepthInProject()).as("깊이 > 4 인 Task 가 없다").isLessThanOrEqualTo(4);
    }

    /**
     * WBS-03 리뷰 c2 N1 — 정확한 세 요청(결정적): X 는 P 의 하위(SQL 픽스처), Q 는 최상위, {@code id} 순서 X &lt; Q. blocker 가 X 행을 쥔
     * 채로 ① T2 "X → 최상위" 를 보내면 T2 는 {@code projects} 행 배타 잠금을 쥐고 X 를 기다린다. ② T1 "X → Q" 는 {@code projects} 행을
     * 기다리며 <b>어떤 Task 행도 쥐지 않는다</b>(blocker 가 Q 를 {@code NOWAIT} 로 곧바로 잠근다 — WBS-03 까지는 T1 이 Q 를 쥔 채 X 를
     * 기다렸다). ③ T3 마일스톤 연결 {Q, X} 도 {@code projects} 행(공유)을 기다린다. 놓으면 T2 200 이 먼저 커밋되고, T1 은 잠근 뒤의 X 가
     * version 1 이라 409 {@code VERSION_CONFLICT}, T3 는 T1 뒤에 새 깊이로 잠가 200 — 1213·5xx 없음.
     */
    @Test
    @Tag("AC-381")
    void reviewN1ThreeRequestRaceAfterAMoveToTopLevelEndsWithoutDeadlock() throws Exception {
        String x = createTask(world.pmember1(), world.p1(), "N1 X");
        String p = createTask(world.pmember1(), world.p1(), "N1 P");
        String q = createTask(world.pmember1(), world.p1(), "N1 Q");
        TaskTreeFixture.reparent(jdbc, x, p);
        assertThat(TaskTreeFixture.idBefore(jdbc, x, q)).as("전제: X.id < Q.id").isTrue();
        String milestone = MilestoneApi.createMilestone(world.manager1(), world.p1(), "N1", "2026-12-31");

        List<ApiResponse> responses = new ArrayList<>();
        try (Blocker blocker = Blocker.lockTasks(dataSource, x)) {
            Map<String, Object> toTop = new HashMap<>();
            toTop.put("version", 0);
            toTop.put("parentTaskId", null);
            Future<ApiResponse> t2 = pool.submit(() -> world.pmember1().browser().patch(taskPath(x), toTop));
            LockWaits.awaitAtLeast(1, "T2(X → 최상위)가 projects 배타 잠금을 쥐고 X 행을 기다려야 한다");
            Future<ApiResponse> t1 = pool.submit(() -> world.manager1().browser()
                    .patch(taskPath(x), Map.of("version", 0, "parentTaskId", q)));
            LockWaits.awaitAtLeast(2, "T1(X → Q)이 projects 행을 기다려야 한다");
            Future<ApiResponse> t3 = pool.submit(() -> MilestoneApi.link(world.owner1(), milestone, q, x));
            LockWaits.awaitAtLeast(3, "T3(연결 {Q, X})이 projects 행을 기다려야 한다");
            blocker.lockTaskWithoutWaiting(q); // T1 이 Q 를 쥐고 기다린다면 즉시 실패 — 그 순서가 T3 과 1213 이었다
            blocker.release();
            for (Future<ApiResponse> response : List.of(t2, t1, t3)) {
                responses.add(response.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            }
        }

        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(responses).extracting(ApiResponse::status).as("1213/5xx 없음: %s", bodies(responses))
                .allMatch(status -> status < 500);
        softly.assertThat(responses.get(0).status()).as("T2 — %s", responses.get(0).body()).isEqualTo(200);
        softly.assertThat(responses.get(1).status()).as("T1 — %s", responses.get(1).body()).isEqualTo(409);
        softly.assertThat(responses.get(1).code()).as("T1 — %s", responses.get(1).body()).isEqualTo("VERSION_CONFLICT");
        softly.assertThat(responses.get(2).status()).as("T3 — %s", responses.get(2).body()).isEqualTo(200);
        softly.assertAll();
        assertThat(TaskApi.get(world.pmember1(), x).jsonMap()).containsEntry("parentTaskId", null)
                .containsEntry("version", 1);
        assertThat(linkedCount(milestone, q, x)).isEqualTo(2);
    }

    /**
     * N1 변형 — T2 가 Q 를 옮긴다(결정적): blocker 가 Q 를 쥔 채 ① T2 "Q → P 아래"(Q 의 깊이 0 → 1) ② T1 "X → Q"(X 는 P 의 하위) ③ T3 연결
     * {Q, X}. WBS-03 까지는 T1 이 낡은 깊이(Q 0)로 Q → X 를 계획하고 T3 은 새 깊이(Q·X 모두 1)로 X·Q 를 한 문장({@code id} 순 — X 먼저)에
     * 잠가 1213 이 날 수 있었다. 지금은 셋 다 {@code projects} 행에서 차례로 — T2 200, T1 200(X 는 깊이 2), T3 200, 1213·5xx 없음.
     */
    @Test
    @Tag("AC-381")
    void reviewN1VariantWhereTheFirstRequestMovesTheNewParentEndsWithoutDeadlock() throws Exception {
        String x = createTask(world.pmember1(), world.p1(), "N1′ X");
        String p = createTask(world.pmember1(), world.p1(), "N1′ P");
        String q = createTask(world.pmember1(), world.p1(), "N1′ Q");
        TaskTreeFixture.reparent(jdbc, x, p);
        assertThat(TaskTreeFixture.idBefore(jdbc, x, q)).as("전제: X.id < Q.id").isTrue();
        String milestone = MilestoneApi.createMilestone(world.manager1(), world.p1(), "N1 변형", "2026-12-31");

        List<ApiResponse> responses = new ArrayList<>();
        try (Blocker blocker = Blocker.lockTasks(dataSource, q)) {
            Future<ApiResponse> t2 = pool.submit(() -> world.pmember1().browser()
                    .patch(taskPath(q), Map.of("version", 0, "parentTaskId", p)));
            LockWaits.awaitAtLeast(1, "T2(Q → P)가 projects 배타 잠금을 쥐고 Q 행을 기다려야 한다");
            Future<ApiResponse> t1 = pool.submit(() -> world.manager1().browser()
                    .patch(taskPath(x), Map.of("version", 0, "parentTaskId", q)));
            LockWaits.awaitAtLeast(2, "T1(X → Q)이 projects 행을 기다려야 한다");
            Future<ApiResponse> t3 = pool.submit(() -> MilestoneApi.link(world.owner1(), milestone, q, x));
            LockWaits.awaitAtLeast(3, "T3(연결 {Q, X})이 projects 행을 기다려야 한다");
            blocker.lockTaskWithoutWaiting(x); // T1 이 X 를 쥐고 기다린다면 즉시 실패
            blocker.release();
            for (Future<ApiResponse> response : List.of(t2, t1, t3)) {
                responses.add(response.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            }
        }

        assertThat(responses).extracting(ApiResponse::status).as("1213/5xx 없음, 셋 다 성공: %s", bodies(responses))
                .containsExactly(200, 200, 200);
        assertThat(TaskApi.get(world.pmember1(), q).<String>json("$.parentTaskId")).isEqualTo(p);
        assertThat(TaskApi.get(world.pmember1(), x).<String>json("$.parentTaskId")).isEqualTo(q);
        assertThat(depth(x)).isEqualTo(2);
        assertThat(linkedCount(milestone, q, x)).isEqualTo(2);
    }

    /**
     * 보안 부정(D-133·D-071 — AC-380(b) 의 생성·부모 변경 쪽): 다른 프로젝트 P2 의 Task F 를 {@code parentTaskId} 로 주면 무작위 UUID 와
     * 같은 422 {@code INVALID_PARENT_TASK} 본문이고, 다른 연결이 F 행을 {@code FOR UPDATE} 로 쥐고 있어도 기다리지 않는다(소속 사전 판정이
     * 잠그지 않는 읽기 — 잠금 대기로 존재가 드러나지 않는다). 생성·부모 변경 모두. 변화 없음.
     */
    @Test
    @Tag("AC-380")
    void aForeignParentIsRejectedLikeARandomIdWithoutWaitingForItsRowLock() throws Exception {
        String p2 = createProject(world.manager1(), world.w1(), "외부 P2 " + UUID.randomUUID());
        String foreign = createTask(world.manager1(), p2, "외부 F");
        String mine = createTask(world.pmember1(), world.p1(), "내 Task");
        ApiResponse randomOnCreate = world.pmember1().browser().post(tasksPath(world.p1()),
                Map.of("title", "무작위", "parentTaskId", UUID.randomUUID().toString())).expectProblem(422, "INVALID_PARENT_TASK");
        ApiResponse randomOnUpdate = world.pmember1().browser().patch(taskPath(mine),
                Map.of("version", 0, "parentTaskId", UUID.randomUUID().toString())).expectProblem(422, "INVALID_PARENT_TASK");

        ApiResponse randomParentOnMove = world.pmember1().browser().post(taskPath(mine) + "/move",
                TaskMoveIntegrationTest.body(0, UUID.randomUUID().toString(), null)).expectProblem(422, "INVALID_PARENT_TASK");
        ApiResponse randomAfterOnMove = world.pmember1().browser().post(taskPath(mine) + "/move",
                TaskMoveIntegrationTest.body(0, null, UUID.randomUUID().toString())).expectProblem(422, "INVALID_PARENT_TASK");

        Map<String, Callable<ApiResponse>> requests = new LinkedHashMap<>();
        requests.put("생성", () -> world.pmember1().browser().post(tasksPath(world.p1()),
                Map.of("title", "외부 부모", "parentTaskId", foreign)));
        requests.put("부모 변경", () -> world.pmember1().browser().patch(taskPath(mine),
                Map.of("version", 0, "parentTaskId", foreign)));
        requests.put("이동 parentTaskId", () -> world.pmember1().browser().post(taskPath(mine) + "/move",
                TaskMoveIntegrationTest.body(0, foreign, null)));
        requests.put("이동 afterTaskId", () -> world.pmember1().browser().post(taskPath(mine) + "/move",
                TaskMoveIntegrationTest.body(0, null, foreign)));
        Map<String, ApiResponse> responses = new LinkedHashMap<>();
        Map<String, Long> lockWaits = new LinkedHashMap<>();
        Map<String, Boolean> finished = new LinkedHashMap<>();
        try (Blocker blocker = Blocker.lockTasks(dataSource, foreign)) {
            Map<String, Future<ApiResponse>> futures = new LinkedHashMap<>();
            for (Map.Entry<String, Callable<ApiResponse>> request : requests.entrySet()) {
                Future<ApiResponse> future = pool.submit(request.getValue());
                lockWaits.put(request.getKey(), maxLockWaitsUntilDone(future, 15));
                finished.put(request.getKey(), future.isDone());
                futures.put(request.getKey(), future);
            }
            blocker.release();
            for (Map.Entry<String, Future<ApiResponse>> future : futures.entrySet()) {
                responses.put(future.getKey(), future.getValue().get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            }
        }

        Map<String, ApiResponse> randoms = Map.of("생성", randomOnCreate, "부모 변경", randomOnUpdate,
                "이동 parentTaskId", randomParentOnMove, "이동 afterTaskId", randomAfterOnMove);
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, ApiResponse> entry : responses.entrySet()) {
            String label = entry.getKey();
            softly.assertThat(finished.get(label)).as("%s 는 남의 행 잠금을 기다리지 않는다", label).isTrue();
            softly.assertThat(lockWaits.get(label)).as("%s — 도는 동안 LockWaits 0(WBS-04 리뷰 R1)", label).isZero();
            softly.assertThat(entry.getValue().status()).as("%s — %s", label, entry.getValue().body()).isEqualTo(422);
            softly.assertThat(entry.getValue().problemWithoutTraceAndInstance()).as("%s — 무작위 UUID 와 같은 본문", label)
                    .isEqualTo(randoms.get(label).problemWithoutTraceAndInstance());
        }
        softly.assertAll();
        assertThat(TaskApi.get(world.pmember1(), mine).jsonMap()).containsEntry("parentTaskId", null)
                .containsEntry("version", 0);
        assertThat(TaskApi.get(world.manager1(), foreign).<Integer>json("$.subtaskCount")).isZero();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /** 요청들을 배리어로 동시에 보내고 응답을 보낸 순서대로 돌려준다(출발을 회마다 돌아가며 조금씩 늦춘다 — {@code TaskLockOrderIntegrationTest} 와 같다). */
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

    /**
     * 요청이 끝날 때까지(최대 {@code seconds}) 잠금 대기 수의 가장 큰 값 — {@link LockWaits#maxUntilDone}(매 조회 전에
     * {@link LockWaits#POLL_INTERVAL} 만큼 쉰다; 50 ms 마다 물으면 InnoDB 캐시가 첫 조회의 0 을 계속 돌려준다 — WBS-14 리뷰 R1). 다른
     * 테스트는 이 클래스와 동시에 돌지 않으므로 0 이 아니면 이 요청이 기다린 것이다.
     */
    private static long maxLockWaitsUntilDone(Future<ApiResponse> response, long seconds) throws Exception {
        return LockWaits.maxUntilDone(response, Duration.ofSeconds(seconds));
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

    /** 프로젝트 P1 의 가장 깊은 깊이 — 최상위부터 단계별로 내려간다(6단계 이상이 있으면 5 이상). */
    private int maxDepthInProject() {
        List<UUID> level = jdbc.sql("SELECT id FROM tasks WHERE project_id = :p AND parent_task_id IS NULL")
                .param("p", world.p1Id()).query(UUID.class).list();
        int depth = -1;
        while (!level.isEmpty() && depth < 10) {
            depth++;
            level = jdbc.sql("SELECT id FROM tasks WHERE parent_task_id IN (:ids)").param("ids", level)
                    .query(UUID.class).list();
        }
        return depth;
    }

    private long linkedCount(String milestone, String... taskIds) {
        return jdbc.sql("SELECT COUNT(*) FROM milestone_tasks WHERE milestone_id = :m AND task_id IN (:ids)")
                .param("m", UUID.fromString(milestone))
                .param("ids", List.of(taskIds).stream().map(UUID::fromString).toList())
                .query(Long.class).single();
    }

    private static String bodies(List<ApiResponse> responses) {
        return responses.stream().map(response -> response.status() + " " + response.body())
                .collect(Collectors.joining(" | "));
    }

    /** 행 잠금을 쥔 별도 연결(READ COMMITTED). {@link #release()} 가 커밋해 잠금을 놓고, 닫으면 남은 것을 롤백한다. */
    private static final class Blocker implements AutoCloseable {

        private final Connection connection;

        private Blocker(Connection connection) {
            this.connection = connection;
        }

        static Blocker lockTasks(DataSource dataSource, String... taskIds) throws SQLException {
            Connection connection = dataSource.getConnection();
            try {
                connection.setAutoCommit(false);
            } catch (SQLException e) {
                connection.close();
                throw e;
            }
            Blocker blocker = new Blocker(connection);
            for (String taskId : taskIds) {
                blocker.lock("SELECT id FROM tasks WHERE id = ? FOR UPDATE", taskId);
            }
            return blocker;
        }

        /** 같은 연결에서 Task 행 하나를 {@code FOR UPDATE NOWAIT} — 누가 쥐고 있으면 기다리지 않고 단언 실패. */
        void lockTaskWithoutWaiting(String taskId) {
            try {
                lock("SELECT id FROM tasks WHERE id = ? FOR UPDATE NOWAIT", taskId);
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

        private void lock(String sql, String taskId) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, taskId);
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
