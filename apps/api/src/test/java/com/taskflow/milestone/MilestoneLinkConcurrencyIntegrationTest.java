package com.taskflow.milestone;

import static com.taskflow.support.api.MilestoneApi.createMilestone;
import static com.taskflow.support.api.MilestoneApi.milestonePath;
import static com.taskflow.support.api.MilestoneApi.taskPath;
import static com.taskflow.support.api.MilestoneApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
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
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 연결·해제의 잠금 순서와 동시성 (D-064 — 프로젝트 공유 → 마일스톤 행 {@code FOR UPDATE} → Task 행 {@code FOR UPDATE}(id 순) → 기존
 * 연결 재확인 → INSERT, 기본 키 위반 = 409 최후 방어선, NFR-043·testing-strategy §13.6).
 *
 * <p>잠금 자체는 결정적으로 잰다(D-059): 별도 연결({@link RowLockBlocker})이 행을 쥔 동안 요청을 보내 그 행을 기다리는지 본다.
 * <ul>
 *   <li>잠금이 있는가 — 블로커는 <b>공유</b> 잠금(요청의 배타 잠금만 기다린다 — 빼면 기다리지 않아 실패).</li>
 *   <li>잠근 뒤 다시 읽는가 — 블로커가 Task 를 배타로 쥔 채 그 Task 의 연결을 커밋하면, 요청은 잠근 뒤 그 연결을 보고 판정한다.</li>
 *   <li>기본 키 위반을 409 로 바꾸는가 — 블로커가 Task 잠금 없이 연결을 넣은 채(커밋 전) 요청이 INSERT 에서 기다리다 중복이 된다.</li>
 * </ul>
 * 경쟁 자체(같은 Task 를 서로 다른 마일스톤 둘에 동시에)는 배리어로 20회 — 매회 200 하나·409 하나, 500 없음.
 */
class MilestoneLinkConcurrencyIntegrationTest extends IntegrationTest {

    private static final int ROUNDS = 20;
    private static final long RESPONSE_TIMEOUT_SECONDS = 90;
    private static final String TASK_SHARE_LOCK = "SELECT id FROM tasks WHERE id = ? LOCK IN SHARE MODE";
    private static final String TASK_EXCLUSIVE_LOCK = "SELECT id FROM tasks WHERE id = ? FOR UPDATE";
    private static final String MILESTONE_SHARE_LOCK = "SELECT id FROM milestones WHERE id = ? LOCK IN SHARE MODE";
    private static final String INSERT_LINK = """
            INSERT INTO milestone_tasks (task_id, milestone_id, project_id, created_at)
            VALUES (?, ?, ?, '2026-11-01 00:00:00')""";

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
    void stopPool() {
        pool.shutdownNow();
    }

    // ── 잠금이 있는가 ───────────────────────────────────────────────────────────────

    /** 연결은 Task 행을 배타 잠금한다 — 다른 연결이 그 Task 를 공유 잠금으로 쥐면 기다렸다가, 놓으면 연결한다. */
    @Test
    void linkingWaitsForTheTaskRowLock() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "mslocktask");
        String milestone = createMilestone(world.manager1(), world.p1(), "잠금", "2026-12-01");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "잠긴 Task");
        ApiResponse response;
        try (RowLockBlocker blocker = RowLockBlocker.lock(dataSource, TASK_SHARE_LOCK, task)) {
            Future<ApiResponse> link = pool.submit(() -> MilestoneApi.link(world.pmember1(), milestone, task));
            LockWaits.awaitAtLeast(1, "연결이 Task 행 배타 잠금을 기다려야 한다");
            blocker.release();
            response = link.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        response.expectStatus(200);
        assertThat(linkedMilestone(task)).isEqualTo(milestone);
    }

    /** 해제도 Task 행을 배타 잠금한다(보관과 직렬화 — 보관된 Task 의 연결을 끊지 않게). */
    @Test
    void unlinkingWaitsForTheTaskRowLock() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "msunlocktask");
        String milestone = createMilestone(world.manager1(), world.p1(), "잠금", "2026-12-01");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "잠긴 Task");
        MilestoneApi.link(world.pmember1(), milestone, task).expectStatus(200);
        ApiResponse response;
        try (RowLockBlocker blocker = RowLockBlocker.lock(dataSource, TASK_SHARE_LOCK, task)) {
            Future<ApiResponse> unlink = pool.submit(() -> MilestoneApi.unlink(world.pmember1(), milestone, task));
            LockWaits.awaitAtLeast(1, "해제가 Task 행 배타 잠금을 기다려야 한다");
            blocker.release();
            response = unlink.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        response.expectStatus(204);
        assertThat(linkedMilestone(task)).isNull();
    }

    /** 연결·수정·보관은 마일스톤 행을 배타 잠금한다 — 보관과 새 연결이 직렬화되어 MILESTONE_ARCHIVED 판정이 경쟁에 안전하다. */
    @Test
    void linkUpdateAndArchiveWaitForTheMilestoneRowLock() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "mslockms");
        String milestone = createMilestone(world.manager1(), world.p1(), "잠금", "2026-12-01");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "Task");
        List<Callable<ApiResponse>> requests = List.of(
                () -> MilestoneApi.link(world.pmember1(), milestone, task),
                () -> world.manager1().browser().patch(milestonePath(milestone), Map.of("version", 0, "name", "바뀜")),
                () -> world.manager1().browser().post(milestonePath(milestone) + "/archive", Map.of("version", 1)));
        List<Integer> statuses = new ArrayList<>();
        for (Callable<ApiResponse> request : requests) {
            try (RowLockBlocker blocker = RowLockBlocker.lock(dataSource, MILESTONE_SHARE_LOCK, milestone)) {
                Future<ApiResponse> pending = pool.submit(request);
                LockWaits.awaitAtLeast(1, "마일스톤 행 배타 잠금을 기다려야 한다");
                blocker.release();
                statuses.add(pending.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS).status());
            }
        }
        assertThat(statuses).containsExactly(200, 200, 200);
        assertThat(MilestoneApi.milestone(world.viewer1(), world.p1(), milestone)).containsEntry("archived", true)
                .containsEntry("name", "바뀜");
    }

    // ── 잠근 뒤 다시 읽는가 ──────────────────────────────────────────────────────────

    /**
     * 요청이 Task 행을 기다리는 동안 앞 트랜잭션이 그 Task 를 <b>같은</b> 마일스톤에 연결하고 커밋하면, 요청은 잠근 뒤 그 연결을 보고 멱등
     * 200(새 이력 없음)이다 — 잠그기 전에 읽은 값으로 INSERT 하면 기본 키 위반 409 가 된다(재확인을 빼면 실패).
     */
    @Test
    void aLinkCommittedWhileWaitingForTheTaskIsSeenAfterTheLock() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "msrecheck");
        String milestone = createMilestone(world.manager1(), world.p1(), "재확인", "2026-12-01");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "경쟁 Task");
        ApiResponse response;
        try (RowLockBlocker blocker = RowLockBlocker.lock(dataSource, TASK_EXCLUSIVE_LOCK, task)) {
            Future<ApiResponse> link = pool.submit(() -> MilestoneApi.link(world.pmember1(), milestone, task));
            LockWaits.awaitAtLeast(1, "연결이 Task 행을 기다려야 한다");
            blocker.execute(INSERT_LINK, task, milestone, world.p1());
            blocker.release();
            response = link.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        response.expectStatus(200);
        assertThat(response.<Integer>json("$.taskCounts.total")).isEqualTo(1);
        assertThat(milestoneActivities(task)).as("이미 연결돼 있었으므로 이 요청은 기록하지 않는다").isZero();
    }

    /** 같은 상황에서 앞 트랜잭션이 <b>다른</b> 마일스톤에 연결했으면 잠근 뒤 본 연결로 409 TASK_ALREADY_IN_MILESTONE(옮기지 않는다). */
    @Test
    void aLinkToAnotherMilestoneCommittedWhileWaitingIsAConflict() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "msrecheck2");
        String milestone = createMilestone(world.manager1(), world.p1(), "요청", "2026-12-01");
        String other = createMilestone(world.manager1(), world.p1(), "앞선 것", "2026-12-02");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "경쟁 Task");
        String bystander = TaskApi.createTask(world.pmember1(), world.p1(), "함께 보낸 Task");
        ApiResponse response;
        try (RowLockBlocker blocker = RowLockBlocker.lock(dataSource, TASK_EXCLUSIVE_LOCK, task)) {
            Future<ApiResponse> link = pool.submit(() -> MilestoneApi.link(world.pmember1(), milestone, bystander,
                    task));
            LockWaits.awaitAtLeast(1, "연결이 Task 행을 기다려야 한다");
            blocker.execute(INSERT_LINK, task, other, world.p1());
            blocker.release();
            response = link.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        response.expectProblem(409, "TASK_ALREADY_IN_MILESTONE");
        assertThat(linkedMilestone(task)).isEqualTo(other);
        assertThat(linkedMilestone(bystander)).as("전부 실패").isNull();
    }

    // ── 기본 키 위반 = 409 ─────────────────────────────────────────────────────────

    /**
     * 최후 방어선: Task 잠금을 거치지 않은 쓰기가 연결을 넣은 채(커밋 전) 요청이 INSERT 의 중복 검사에서 기다리다 그 쓰기가 커밋되면,
     * MariaDB 1062(기본 키 {@code task_id})가 500 이 아니라 409 TASK_ALREADY_IN_MILESTONE 이다(D-064·NFR-043). 아무것도 남기지 않는다.
     */
    @Test
    void aPrimaryKeyRaceIsReportedAsAConflictNotAServerError() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "mspkrace");
        String milestone = createMilestone(world.manager1(), world.p1(), "요청", "2026-12-01");
        String other = createMilestone(world.manager1(), world.p1(), "잠금 없이 넣은 것", "2026-12-02");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "경쟁 Task");
        ApiResponse response;
        try (RowLockBlocker blocker = RowLockBlocker.lock(dataSource,
                "SELECT id FROM milestones WHERE id = ? LOCK IN SHARE MODE", other)) {
            blocker.execute(INSERT_LINK, task, other, world.p1());
            Future<ApiResponse> link = pool.submit(() -> MilestoneApi.link(world.pmember1(), milestone, task));
            LockWaits.awaitAtLeast(1, "연결의 INSERT 가 커밋 전 중복 행을 기다려야 한다");
            blocker.release();
            response = link.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        response.expectProblem(409, "TASK_ALREADY_IN_MILESTONE");
        assertThat(response.body()).doesNotContain("Duplicate").doesNotContain("PRIMARY");
        assertThat(linkedMilestone(task)).isEqualTo(other);
        assertThat(milestoneActivities(task)).isZero();
    }

    // ── 경쟁 ─────────────────────────────────────────────────────────────────────

    /**
     * 같은 Task 를 서로 다른 마일스톤 둘에 동시에(배리어) 20회 — 매회 정확히 하나 200·하나 409 TASK_ALREADY_IN_MILESTONE, 500 없음.
     * Task 는 이긴 쪽 하나에만 연결되고 이력도 한 건이다.
     */
    @Test
    @Tag("NFR-043")
    void linkingOneTaskIntoTwoMilestonesAtOnceLetsExactlyOneWin() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "mslinkrace");
        String alpha = createMilestone(world.manager1(), world.p1(), "알파", "2026-12-01");
        String beta = createMilestone(world.manager1(), world.p1(), "베타", "2026-12-02");
        for (int round = 0; round < ROUNDS; round++) {
            String task = TaskApi.createTask(world.pmember1(), world.p1(), "경쟁 " + round);
            List<ApiResponse> responses = race(
                    () -> world.pmember1().browser().post(tasksPath(alpha), Map.of("taskIds", List.of(task))),
                    () -> world.manager1().browser().post(tasksPath(beta), Map.of("taskIds", List.of(task))));
            assertThat(responses).extracting(ApiResponse::status).as("라운드 %d", round)
                    .containsExactlyInAnyOrder(200, 409);
            ApiResponse loser = responses.stream().filter(r -> r.status() == 409).findFirst().orElseThrow();
            assertThat(loser.code()).isEqualTo("TASK_ALREADY_IN_MILESTONE");
            String winner = responses.get(0).status() == 200 ? alpha : beta;
            assertThat(linkedMilestone(task)).as("라운드 %d", round).isEqualTo(winner);
            assertThat(milestoneActivities(task)).as("성공한 1건만 기록").isEqualTo(1);
        }
    }

    /** 해제 ∥ 연결(같은 Task, 다른 마일스톤) — 직렬화되어 어느 쪽이든 Task 는 많아야 하나에 연결되고 500 이 없다. */
    @Test
    void unlinkingAndLinkingElsewhereAtOnceStayConsistent() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "msmoverace");
        String alpha = createMilestone(world.manager1(), world.p1(), "알파", "2026-12-01");
        String beta = createMilestone(world.manager1(), world.p1(), "베타", "2026-12-02");
        for (int round = 0; round < 8; round++) {
            String task = TaskApi.createTask(world.pmember1(), world.p1(), "옮기기 " + round);
            MilestoneApi.link(world.pmember1(), alpha, task).expectStatus(200);
            List<ApiResponse> responses = race(
                    () -> world.pmember1().browser().delete(taskPath(alpha, task)),
                    () -> world.manager1().browser().post(tasksPath(beta), Map.of("taskIds", List.of(task))));
            assertThat(responses.get(0).status()).as("해제는 항상 성공").isEqualTo(204);
            int link = responses.get(1).status();
            assertThat(link).as("라운드 %d 연결", round).isIn(200, 409);
            assertThat(linkedMilestone(task)).isEqualTo(link == 200 ? beta : null);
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

    private String linkedMilestone(String taskId) {
        return jdbc.sql("SELECT milestone_id FROM milestone_tasks WHERE task_id = :t")
                .param("t", UUID.fromString(taskId))
                .query((rs, rowNum) -> rs.getString("milestone_id")).optional().orElse(null);
    }

    private long milestoneActivities(String taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE task_id = :t AND field = 'MILESTONE'")
                .param("t", UUID.fromString(taskId)).query(Long.class).single();
    }
}
