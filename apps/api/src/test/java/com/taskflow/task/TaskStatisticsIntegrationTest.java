package com.taskflow.task;

import static com.taskflow.support.api.TaskApi.createTask;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.project.application.spi.ProjectTaskCounts;
import com.taskflow.project.application.spi.ProjectTaskStatistics;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.task.application.StatusUsageProvider;
import com.taskflow.task.application.TaskStatisticsProvider;
import com.taskflow.workflow.application.spi.StatusUsageLookup;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 상향 조회 SPI 의 task 구현(overview §3.3 T11·T12) — 계약 {@code Project.taskCounts}·{@code WorkflowStatus.taskCount} 가 실제 값이다.
 * 보관된 Task 는 세지 않고(D-018), 완료 판정은 카테고리만(D-015), 지연·마감 임박은 DONE·CANCELLED 제외(D-026a — 범위 3일, 설정값).
 */
class TaskStatisticsIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ProjectTaskStatistics statistics;

    @Autowired
    StatusUsageLookup statusUsage;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    @Test
    void theSpiImplementationsAreTheTaskModulesOnlyBeans() {
        assertThat(statistics).isInstanceOf(TaskStatisticsProvider.class);
        assertThat(statusUsage).isInstanceOf(StatusUsageProvider.class);
    }

    /** {@code Project.taskCounts}: 카테고리별 수·total·progress(done ÷ (total − cancelled))·지연·임박 — 보관된 Task 제외. */
    @Test
    void projectTaskCountsReflectRealTasks() {
        ProjectWorld world = ProjectWorld.create(api, "scounts");
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        String done = statusId(world.p1Id(), "DONE");
        String cancelled = statusId(world.p1Id(), "CANCELLED");
        String doing = statusId(world.p1Id(), "IN_PROGRESS");
        createTask(world.pmember1(), world.p1(), "지연", Map.of("dueDate", today.minusDays(2).toString()));
        createTask(world.pmember1(), world.p1(), "임박", Map.of("dueDate", today.plusDays(1).toString(),
                "statusId", doing));
        createTask(world.pmember1(), world.p1(), "완료", Map.of("statusId", done,
                "dueDate", today.minusDays(5).toString()));
        createTask(world.pmember1(), world.p1(), "완료2", Map.of("statusId", done));
        createTask(world.pmember1(), world.p1(), "취소", Map.of("statusId", cancelled,
                "dueDate", today.minusDays(1).toString()));
        String archived = TaskApi.createTask(world.pmember1(), world.p1(), "보관",
                Map.of("dueDate", today.minusDays(9).toString())).json("$.id");
        TaskApi.archive(world.pmember1(), archived).expectStatus(200);

        Map<String, Object> counts = world.viewer1().browser().get("/api/v1/projects/" + world.p1()).expectStatus(200)
                .json("$.taskCounts");
        Map<String, Object> expected = new HashMap<>(Map.of("total", 5, "notStarted", 1, "inProgress", 1, "done", 2,
                "cancelled", 1, "overdue", 1, "dueSoon", 1));
        expected.put("progress", 0.5);
        assertThat(counts).isEqualTo(expected);
        // 목록 응답도 같은 SPI 로 묶어서(N+1 없이) 채운다
        List<Map<String, Object>> listed = world.viewer1().browser().get("/api/v1/projects?workspaceId=" + world.w1())
                .expectStatus(200).json("$.items");
        assertThat(listed).filteredOn(item -> item.get("id").equals(world.p1()))
                .singleElement().satisfies(item -> assertThat(item.get("taskCounts")).isEqualTo(expected));
    }

    /** SPI 를 고정한 "오늘"로 직접 — 경계: 어제(지연)·오늘·오늘+3(임박)·오늘+4(아님), DONE·CANCELLED 는 지연·임박이 아니다. */
    @Test
    void overdueAndDueSoonBoundariesInTheSpi() {
        ProjectWorld world = ProjectWorld.create(api, "sbound");
        LocalDate today = LocalDate.of(2026, 10, 25);
        String done = statusId(world.p1Id(), "DONE");
        String cancelled = statusId(world.p1Id(), "CANCELLED");
        for (String due : List.of("2026-10-24", "2026-10-25", "2026-10-28", "2026-10-29")) {
            createTask(world.pmember1(), world.p1(), due, Map.of("dueDate", due));
        }
        createTask(world.pmember1(), world.p1(), "완료 지연", Map.of("dueDate", "2026-10-01", "statusId", done));
        createTask(world.pmember1(), world.p1(), "취소 임박", Map.of("dueDate", "2026-10-26", "statusId", cancelled));
        TaskApi.createTask(world.pmember1(), world.p1(), "마감 없음");

        ProjectTaskCounts counts = statistics.countsByProject(List.of(world.p1Id()), today).get(world.p1Id());
        assertThat(counts).isEqualTo(new ProjectTaskCounts(5, 0, 1, 1, 1, 2));
        UUID empty = UUID.fromString(com.taskflow.support.api.ProjectWorld.createProject(world.manager1(), world.w1(),
                "빈 프로젝트"));
        assertThat(statistics.countsByProject(List.of(world.p1Id(), empty), today)).containsOnlyKeys(world.p1Id());
        assertThat(statistics.countsByProject(List.of(), today)).isEmpty();
    }

    /** {@code WorkflowStatus.taskCount}: 그 상태의 보관되지 않은 Task 수. */
    @Test
    void workflowStatusTaskCountsAreReal() {
        ProjectWorld world = ProjectWorld.create(api, "sstatus");
        String done = statusId(world.p1Id(), "DONE");
        TaskApi.createTask(world.pmember1(), world.p1(), "할 일 1");
        TaskApi.createTask(world.pmember1(), world.p1(), "할 일 2");
        createTask(world.pmember1(), world.p1(), "완료", Map.of("statusId", done));
        String archived = TaskApi.createTask(world.pmember1(), world.p1(), "보관");
        TaskApi.archive(world.pmember1(), archived).expectStatus(200);

        List<Map<String, Object>> statuses = world.viewer1().browser()
                .get("/api/v1/projects/" + world.p1() + "/workflow-statuses").expectStatus(200).json("$.items");
        Map<String, Object> byCategory = new HashMap<>();
        statuses.forEach(status -> byCategory.put((String) status.get("category"), status.get("taskCount")));
        assertThat(byCategory).containsEntry("NOT_STARTED", 2).containsEntry("IN_PROGRESS", 0)
                .containsEntry("DONE", 1).containsEntry("CANCELLED", 0);
    }

    private String statusId(UUID projectId, String category) {
        return jdbc.sql("SELECT id FROM workflow_statuses WHERE project_id = :p AND category = :c")
                .param("p", projectId).param("c", category).query(UUID.class).single().toString();
    }
}
