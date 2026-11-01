package com.taskflow.security;

import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.WorkflowApi;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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
 * P5-FIX-B2 회귀(D-071 — D-069 P5-S-02 와 같은 종류): 요청 본문이 준 상태 ID 를 공유 잠금하는 쓰기 — Task 생성·수정·상태 변경의
 * {@code statusId}, 상태 보관의 {@code replacementStatusId} — 는 그 ID 가 이 프로젝트의 상태인지 잠그기 <b>전에</b> 잠그지 않는 읽기로
 * 본다. 고치기 전에는 잠금 문장이 기본 키로 남의 상태 행을 찾아 공유 잠금을 요청한 뒤 프로젝트로 걸러, 다른 워크스페이스에서 그 상태를
 * 수정·보관하는 동안(행 배타 잠금) 요청이 기다렸다("그 상태가 있고 지금 쓰이는 중"이라는 오라클 — 실측). 이제 남의 상태(다른 워크스페이스,
 * 같은 워크스페이스의 다른 프로젝트)는 그 행이 잡혀 있어도 곧바로 422 {@code INVALID_STATUS} 이고 본문은 없는 ID 와 같다.
 *
 * <p>대조군 — D-048 A-07 의 방어선은 그대로다: 이 프로젝트의 상태는 여전히 공유 잠금으로 읽는다. 그 상태를 보관하는 트랜잭션(행 배타
 * 잠금 + {@code archived_at})이 커밋될 때까지 기다리고, 잠근 뒤 다시 본 값(보관됨)으로 422 를 낸다. 상태 보관의 대체 상태도 이 프로젝트의
 * 것이면 잠근다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ForeignStatusLockSecurityTest extends IntegrationTest {

    private static final long RESPONSE_TIMEOUT_SECONDS = 90;

    /** 잠금을 기다리지 않아야 하는 요청의 넉넉한 상한 — 기다리면 잡은 행을 놓을 때까지(이 상한보다 오래) 끝나지 않는다. */
    private static final long NO_WAIT_SECONDS = 15;

    private static final String LOCK_STATUS = "SELECT id FROM workflow_statuses WHERE id = ? FOR UPDATE";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    private SecurityWorld world;
    private ExecutorService pool;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "statuslock");
    }

    @BeforeEach
    void startPool() {
        // 한 행을 쥔 동안 보내는 요청은 최대 3개 — 고치기 전처럼 모두 기다려도 뒤 요청이 스레드를 못 얻어 늦는 일이 없게
        pool = Executors.newFixedThreadPool(4);
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    /**
     * Task 생성·수정·상태 변경이 다른 워크스페이스(W2)·같은 워크스페이스의 다른 프로젝트 상태를 지정하면, 그 상태 행을 다른 연결이
     * {@code FOR UPDATE} 로 쥐고 있어도(그 상태의 수정·보관이 하듯) 기다리지 않고 곧바로 422 {@code INVALID_STATUS} — 본문은 무작위
     * UUID 와 같다({@code traceId}·{@code instance} 제외). 아무것도 바뀌지 않는다.
     */
    @Test
    void taskWritesNamingAForeignStatusFailAtOnceWhileItsRowIsLocked() throws Exception {
        String project = world.freshProject(world.uniqueName("남의 상태 지정"), false);
        String task = createTask(world.member, project, "상태를 바꿀 Task");
        Map<String, Object> before = taskRow(task);
        List<Map<String, Object>> missing = new ArrayList<>();
        for (StatusWrite write : taskWrites(project, task, UUID.randomUUID().toString())) {
            missing.add(write.request().call().expectProblem(422, "INVALID_STATUS").problemWithoutTraceAndInstance());
        }

        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, String> status : foreignStatuses().entrySet()) {
            List<StatusWrite> writes = taskWrites(project, task, status.getValue());
            try (HeldRow held = HeldRow.lock(dataSource, LOCK_STATUS, status.getValue())) {
                for (int i = 0; i < writes.size(); i++) {
                    expectImmediately(softly, writes.get(i).label() + " ← " + status.getKey(), writes.get(i).request(),
                            missing.get(i));
                }
            }
        }
        softly.assertAll();
        assertThat(taskRow(task)).as("거부된 쓰기로 바뀐 것 없음").isEqualTo(before);
        assertThat(taskCount(project)).as("Task 미생성").isEqualTo(1);
    }

    /**
     * 상태 보관의 대체 상태가 다른 워크스페이스·같은 워크스페이스의 다른 프로젝트 상태면, 그 행이 잡혀 있어도 기다리지 않고 곧바로 422
     * {@code INVALID_STATUS}(무작위 UUID 와 같은 본문). 보관은 프로젝트 행·보관할 상태 행을 배타 잠금한 채 대체 상태를 판정하므로, 기다리면 그
     * 프로젝트의 모든 Task 쓰기까지 남의 트랜잭션에 묶였다. 상태는 보관되지 않는다.
     */
    @Test
    void archivingWithAForeignReplacementFailsAtOnceWhileItsRowIsLocked() throws Exception {
        String project = world.freshProject(world.uniqueName("남의 대체 상태"), false);
        String review = WorkflowApi.createStatus(world.manager, project, "IN_PROGRESS", "검토");
        TaskApi.createTask(world.member, project, "남은 Task", Map.of("statusId", review));
        Map<String, Object> missing = archive(review, UUID.randomUUID().toString()).call()
                .expectProblem(422, "INVALID_STATUS").problemWithoutTraceAndInstance();

        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, String> replacement : foreignStatuses().entrySet()) {
            try (HeldRow held = HeldRow.lock(dataSource, LOCK_STATUS, replacement.getValue())) {
                expectImmediately(softly, "archiveWorkflowStatus.replacementStatusId ← " + replacement.getKey(),
                        archive(review, replacement.getValue()), missing);
            }
        }
        softly.assertAll();
        assertThat(jdbc.sql("SELECT archived_at IS NULL AND version = 0 FROM workflow_statuses WHERE id = :s")
                .param("s", UUID.fromString(review)).query(Boolean.class).single()).as("상태는 그대로").isTrue();
    }

    /**
     * 대조군(D-048 A-07 유지) — ⓐ 이 프로젝트의 상태를 지정하는 생성·수정·상태 변경은 그 상태를 보관하는 트랜잭션(행 배타 잠금 +
     * {@code archived_at}, 미커밋)을 기다리고, 커밋되면 잠근 뒤 다시 본 값으로 422 {@code INVALID_STATUS} 다(잠그지 않는 사전 판정은 보관
     * 전의 값을 보지만 결정은 잠근 값으로 한다). ⓑ 상태 보관의 대체 상태도 이 프로젝트의 것이면 공유 잠금으로 읽는다(잡혀 있으면 기다린 뒤
     * 200).
     */
    @Test
    void ownStatusesAreStillShareLockedAndDecidedOnTheLockedValue() throws Exception {
        String project = world.freshProject(world.uniqueName("내 상태 잠금"), false);
        String task = createTask(world.member, project, "상태를 바꿀 Task");
        Map<String, Object> before = taskRow(task);
        for (int i = 0; i < 3; i++) {
            String status = WorkflowApi.createStatus(world.manager, project, "IN_PROGRESS", "보관될 상태 " + i);
            StatusWrite write = taskWrites(project, task, status).get(i);
            try (HeldRow held = HeldRow.archiving(dataSource, status)) {
                Future<ApiResponse> response = pool.submit(write.request());
                LockWaits.awaitAtLeast(1, write.label() + " — 이 프로젝트 상태 행의 공유 잠금을 기다려야 한다(D-048 A-07)");
                assertThat(response.isDone()).as("%s — 보관이 커밋되기 전에는 끝나지 않는다", write.label()).isFalse();
                held.release();
                response.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS).expectProblem(422, "INVALID_STATUS");
            }
        }
        assertThat(taskRow(task)).as("보관된 상태로 옮겨지지 않았다").isEqualTo(before);
        assertThat(taskCount(project)).isEqualTo(1);

        String review = WorkflowApi.createStatus(world.manager, project, "IN_PROGRESS", "보관할 상태");
        String replacement = WorkflowApi.createStatus(world.manager, project, "IN_PROGRESS", "대체 상태");
        try (HeldRow held = HeldRow.lock(dataSource, LOCK_STATUS, replacement)) {
            Future<ApiResponse> archive = pool.submit(archive(review, replacement));
            LockWaits.awaitAtLeast(1, "보관이 이 프로젝트 대체 상태 행의 공유 잠금을 기다려야 한다");
            assertThat(archive.isDone()).isFalse();
            held.release();
            archive.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS).expectStatus(200);
        }
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /** 상태를 지정하는 쓰기 하나 — 오류 위치 이름(보고용)과 요청. */
    private record StatusWrite(String label, Callable<ApiResponse> request) {
    }

    /** 그 상태를 지정하는 Task 쓰기 3종 — 생성, 수정의 {@code statusId}, 상태 변경(모두 {@code version} 0 — 거부되면 그대로다). */
    private List<StatusWrite> taskWrites(String project, String task, String statusId) {
        return List.of(
                new StatusWrite("createTask.statusId", () -> world.member.browser().post(tasksPath(project),
                        Map.of("title", "지정한 상태로", "statusId", statusId))),
                new StatusWrite("updateTask.statusId", () -> world.member.browser().patch(taskPath(task),
                        Map.of("version", 0, "statusId", statusId))),
                new StatusWrite("changeTaskStatus.statusId", () -> world.member.browser().patch(TaskApi.statusPath(task),
                        Map.of("version", 0, "statusId", statusId))));
    }

    /**
     * 남의 상태 행이 잡혀 있어도 {@link #NO_WAIT_SECONDS} 안에 끝나고 본문이 {@code expected}(없는 ID 의 422)와 같아야 한다. 끝나지 않으면
     * (그 행 잠금을 기다리면) 실패로 적고 다음 요청으로 넘어간다 — 모든 쓰기의 결과를 한 번에 보이게. 기다리던 요청은 잡은 행을 놓을 때 끝난다.
     */
    private void expectImmediately(SoftAssertions softly, String label, Callable<ApiResponse> request,
            Map<String, Object> expected) throws Exception {
        Future<ApiResponse> response = pool.submit(request);
        try {
            softly.assertThat(response.get(NO_WAIT_SECONDS, TimeUnit.SECONDS).problemWithoutTraceAndInstance())
                    .as("%s — 없는 ID 와 같은 본문", label).isEqualTo(expected);
        } catch (TimeoutException waiting) {
            softly.fail("%s — %d초 안에 끝나지 않았다: 잡힌 남의 상태 행 잠금을 기다린다(D-071)", label, NO_WAIT_SECONDS);
        }
    }

    /** {@code manager} 의 상태 보관 요청(version 0). */
    private Callable<ApiResponse> archive(String status, String replacementStatusId) {
        return () -> world.manager.browser().post(WorkflowApi.statusPath(status) + "/archive",
                Map.of("version", 0, "replacementStatusId", replacementStatusId));
    }

    /**
     * 이 프로젝트의 상태가 아닌 것 — 다른 워크스페이스(W2) 프로젝트의 상태(요청자가 읽을 수 없다)와 같은 워크스페이스(W1)의 다른 프로젝트
     * 상태(요청자가 읽을 수 있어도 이 프로젝트의 상태가 아니다). 이름 → 상태 ID.
     */
    private Map<String, String> foreignStatuses() {
        String sibling = world.freshProject(world.uniqueName("다른 프로젝트"), false);
        Map<String, String> statuses = new LinkedHashMap<>();
        statuses.put("다른 워크스페이스", WorkflowApi.statusId(world.outsider, world.outsiderProject, "In Progress"));
        statuses.put("같은 워크스페이스의 다른 프로젝트", WorkflowApi.statusId(world.manager, sibling, "In Progress"));
        return statuses;
    }

    private Map<String, Object> taskRow(String task) {
        return jdbc.sql("""
                SELECT status_id, status_category, position, completed_at, version, updated_at FROM tasks WHERE id = :t
                """).param("t", UUID.fromString(task)).query().singleRow();
    }

    private long taskCount(String project) {
        return jdbc.sql("SELECT COUNT(*) FROM tasks WHERE project_id = :p").param("p", UUID.fromString(project))
                .query(Long.class).single();
    }

    /** 행을 쥔 별도 연결(앱 풀 — READ COMMITTED). 닫으면 롤백한다(단언이 실패해도 요청들이 끝나게). */
    private static final class HeldRow implements AutoCloseable {

        private final Connection connection;

        private HeldRow(Connection connection) {
            this.connection = connection;
        }

        static HeldRow lock(DataSource dataSource, String sql, String id) throws SQLException {
            Connection connection = dataSource.getConnection();
            connection.setAutoCommit(false);
            HeldRow held = new HeldRow(connection);
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, id);
                try (ResultSet rs = statement.executeQuery()) {
                    assertThat(rs.next()).as("잡을 행이 있다: %s", sql).isTrue();
                }
            } catch (SQLException | RuntimeException e) {
                held.close();
                throw e;
            }
            return held;
        }

        /** 상태 보관처럼: 상태 행을 {@code FOR UPDATE} 로 쥐고 {@code archived_at} 을 채운 채 커밋을 미룬다. */
        static HeldRow archiving(DataSource dataSource, String statusId) throws SQLException {
            HeldRow held = lock(dataSource, LOCK_STATUS, statusId);
            try (PreparedStatement update = held.connection.prepareStatement(
                    "UPDATE workflow_statuses SET archived_at = ?, version = version + 1 WHERE id = ?")) {
                update.setObject(1, LocalDateTime.of(2026, 11, 1, 0, 0));
                update.setString(2, statusId);
                assertThat(update.executeUpdate()).isEqualTo(1);
            } catch (SQLException | RuntimeException e) {
                held.close();
                throw e;
            }
            return held;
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
