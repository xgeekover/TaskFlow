package com.taskflow.milestone;

import static com.taskflow.support.api.MilestoneApi.milestonePath;
import static com.taskflow.support.api.MilestoneApi.milestonesPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * 프로젝트당 활성 마일스톤 500 (testing-strategy L-09, D-048 A-23·D-049, README §4.1, AC-128) — 생성·복원 모두 검사하고, 보관된
 * 마일스톤은 세지 않으며 보관분 목록에는 상한이 없다. 대량 Given 은 SQL 픽스처(DI-4 예외 — D-053). 동시 요청이 경쟁해도 상한을 넘지
 * 않는다(ADR-011 §3.4 — 프로젝트 행 배타 잠금): 별도 연결이 프로젝트 행을 <b>공유</b> 잠금으로 쥔 동안 두 요청을 보내 둘 다 배타 잠금을
 * 기다리는 것을 본 뒤 놓는다 — 배타 잠금을 빼면 기다리지 않아 실패한다.
 */
class MilestoneLimitIntegrationTest extends IntegrationTest {

    private static final long RESPONSE_TIMEOUT_SECONDS = 90;
    private static final String PROJECT_SHARE_LOCK = "SELECT id FROM projects WHERE id = ? LOCK IN SHARE MODE";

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

    /**
     * L-09: 활성 499 + 보관 2 에서 500번째 생성 201 · 501번째 422 · 활성 500개일 때 복원 422(거부 뒤 개수 그대로). 하나 보관하면 다시 복원된다.
     * 보관된 것은 상한 밖이라 {@code archived=true} 목록은 활성 500 과 무관하게 나온다.
     */
    @Test
    @Tag("L-09")
    @Tag("AC-128")
    void aProjectHasAtMostFiveHundredActiveMilestones() {
        ProjectWorld world = ProjectWorld.create(api, "mslimit");
        insertMilestones(world.p1Id(), 499, false);
        List<UUID> archived = insertMilestones(world.p1Id(), 2, true);

        MilestoneApi.createMilestone(world.manager1(), world.p1(), "500번째", "2027-06-01");
        assertThat(activeCount(world.p1Id())).isEqualTo(500);
        world.manager1().browser().post(milestonesPath(world.p1()), Map.of("name", "501번째", "dueDate", "2027-06-02"))
                .expectProblem(422, "LIMIT_EXCEEDED");
        String firstArchived = archived.getFirst().toString();
        world.admin1().browser().post(milestonePath(firstArchived) + "/restore", Map.of("version", 0))
                .expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(activeCount(world.p1Id())).as("거부 뒤 개수 그대로").isEqualTo(500);
        assertThat(MilestoneApi.archived(world.viewer1(), world.p1())).hasSize(2);

        String someActive = MilestoneApi.active(world.viewer1(), world.p1()).getFirst().get("id").toString();
        MilestoneApi.archive(world.manager1(), world.p1(), someActive).expectStatus(200);
        world.admin1().browser().post(milestonePath(firstArchived) + "/restore", Map.of("version", 0))
                .expectStatus(200);
        assertThat(activeCount(world.p1Id())).isEqualTo(500);
        assertThat(MilestoneApi.active(world.viewer1(), world.p1())).hasSize(500);
        world.manager1().browser().post(milestonesPath(world.p1()), Map.of("name", "다시 501번째", "dueDate", "2027-06-03"))
                .expectProblem(422, "LIMIT_EXCEEDED");
        // 방금 보관한 것의 복원은 다시 활성 500 이라 422
        world.manager1().browser().post(milestonePath(someActive) + "/restore", Map.of("version", 1))
                .expectProblem(422, "LIMIT_EXCEEDED");
        // 이미 활성인 마일스톤의 복원은 멱등 200 — 상한과 무관하고 version 도 보지 않는다
        world.manager1().browser().post(milestonePath(firstArchived) + "/restore", Map.of("version", 0))
                .expectStatus(200);
    }

    /** 활성 499 에서 동시에 생성 둘 — 둘 다 프로젝트 행 배타 잠금을 기다리고, 하나 201·하나 422, 활성은 정확히 500. */
    @Test
    @Tag("L-09")
    void concurrentCreatesAtTheLimitWaitForTheProjectRowAndNeverExceedIt() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "mslimitrace");
        insertMilestones(world.p1Id(), 499, false);
        List<ApiResponse> responses;
        try (RowLockBlocker blocker = RowLockBlocker.lock(dataSource, PROJECT_SHARE_LOCK, world.p1())) {
            Future<ApiResponse> first = pool.submit(() -> world.manager1().browser().post(milestonesPath(world.p1()),
                    Map.of("name", "경쟁 A", "dueDate", "2027-01-01")));
            LockWaits.awaitAtLeast(1, "마일스톤 생성이 프로젝트 행 배타 잠금을 기다려야 한다");
            Future<ApiResponse> second = pool.submit(() -> world.admin1().browser().post(milestonesPath(world.p1()),
                    Map.of("name", "경쟁 B", "dueDate", "2027-01-02")));
            LockWaits.awaitAtLeast(2, "두 번째 생성도 프로젝트 행을 기다려야 한다");
            blocker.release();
            responses = List.of(first.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    second.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        }
        assertThat(responses).extracting(ApiResponse::status).containsExactlyInAnyOrder(201, 422);
        assertThat(responses).filteredOn(response -> response.status() == 422).singleElement()
                .satisfies(response -> assertThat(response.code()).isEqualTo("LIMIT_EXCEEDED"));
        assertThat(activeCount(world.p1Id())).isEqualTo(500);
    }

    /**
     * 활성 499 에서 생성 ∥ 복원 — 복원도 프로젝트 행 배타 잠금으로 생성과 직렬화되어 하나만 성공, 활성은 정확히 500. 생성을 먼저
     * 기다리게 해(잠금 대기열은 도착 순) 복원이 잠근 뒤 센 값으로 422 가 되는지를 본다 — 복원의 상한 검사를 빼면 501 이 된다.
     */
    @Test
    @Tag("L-09")
    void aRestoreRacingACreateAtTheLimitNeverExceedsIt() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "msrestorerace");
        insertMilestones(world.p1Id(), 499, false);
        String archived = insertMilestones(world.p1Id(), 1, true).getFirst().toString();
        List<ApiResponse> responses;
        try (RowLockBlocker blocker = RowLockBlocker.lock(dataSource, PROJECT_SHARE_LOCK, world.p1())) {
            Future<ApiResponse> create = pool.submit(() -> world.admin1().browser().post(milestonesPath(world.p1()),
                    Map.of("name", "경쟁 생성", "dueDate", "2027-01-02")));
            LockWaits.awaitAtLeast(1, "생성이 프로젝트 행 배타 잠금을 기다려야 한다");
            Future<ApiResponse> restore = pool.submit(() -> world.manager1().browser()
                    .post(milestonePath(archived) + "/restore", Map.of("version", 0)));
            LockWaits.awaitAtLeast(2, "복원도 프로젝트 행을 기다려야 한다");
            blocker.release();
            responses = new ArrayList<>(List.of(restore.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    create.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)));
        }
        List<Integer> statuses = responses.stream().map(ApiResponse::status).toList();
        assertThat(statuses).as("[복원, 생성] 중 하나만 성공").isIn(List.of(200, 422), List.of(422, 201));
        assertThat(responses).filteredOn(response -> response.status() == 422).singleElement()
                .satisfies(response -> assertThat(response.code()).isEqualTo("LIMIT_EXCEEDED"));
        assertThat(activeCount(world.p1Id())).isEqualTo(500);
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    /** SQL 로 마일스톤을 넣는다(상한 Given — DI-4 예외). 목표일은 2026-01-01 부터 하루씩. */
    private List<UUID> insertMilestones(UUID projectId, int count, boolean archived) {
        LocalDateTime now = LocalDateTime.of(2026, 10, 25, 3, 0);
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            UUID id = UUID.randomUUID();
            jdbc.sql("""
                    INSERT INTO milestones (id, project_id, name, due_date, archived_at, created_at, updated_at)
                    VALUES (:id, :p, :name, :due, :archivedAt, :now, :now)
                    """)
                    .param("id", id).param("p", projectId).param("name", (archived ? "보관 " : "픽스처 ") + i)
                    .param("due", java.time.LocalDate.of(2026, 1, 1).plusDays(i % 3000))
                    .param("archivedAt", archived ? now : null).param("now", now)
                    .update();
            ids.add(id);
        }
        return ids;
    }

    private long activeCount(UUID projectId) {
        return jdbc.sql("SELECT COUNT(*) FROM milestones WHERE project_id = :p AND archived_at IS NULL")
                .param("p", projectId).query(Long.class).single();
    }
}
