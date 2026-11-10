package com.taskflow.dashboard;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.projectVersion;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.DashboardApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 수용 기준을 그 글자대로 — 프로젝트 대시보드의 완료·취소 구분과 진행률(AC-144·AC-243, TS-07), 보관·구성원 제거가 다음 대시보드
 * 요청부터 바로 빠짐(AC-245, TS-14). 집계 전체의 오라클 대조는 {@code DashboardAggregationIntegrationTest}·
 * {@code security.DashboardAccessSecurityTest} 가 하고, 여기서는 AC 문서의 데이터와 기대값을 그대로 쓴다(P8-FIX-B4 — P-12 추적성).
 */
class DashboardAcceptanceIntegrationTest extends IntegrationTest {

    private static final String PROJECTS = "/api/v1/projects/";

    @Autowired
    MockMvc mockMvc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    /**
     * AC-144: 보관되지 않은 Task 10개를 상태 변경으로 DONE 3·CANCELLED 2·NOT_STARTED 3·IN_PROGRESS 2 로 만들면 진행률 = 3 ÷ (10 − 2) =
     * 0.375, DONE 3개는 {@code completedAt} 있음·CANCELLED 2개는 null, 카테고리별 수에서 DONE 과 CANCELLED 가 따로 나온다. AC-243: 같은
     * 데이터의 {@code GET /dashboard/projects/P1} — 상태별 수(각 상태 id·이름 ko/en·카테고리)와 카테고리별 수, {@code progress=0.375} ·
     * 모든 Task 가 CANCELLED 인 프로젝트는 {@code progress=null}.
     */
    @Test
    @Tag("TS-07")
    @Tag("AC-144")
    @Tag("AC-243")
    void theProjectDashboardSeparatesDoneFromCancelledAndProgressIsDoneOverNonCancelled() {
        ProjectWorld world = ProjectWorld.create(api, "dac243");
        RegisteredUser actor = world.pmember1();
        Map<String, String> statusByCategory = Map.of("NOT_STARTED", "To Do", "IN_PROGRESS", "In Progress", "DONE", "Done",
                "CANCELLED", "Cancelled");
        Map<String, Integer> distribution = new LinkedHashMap<>();
        distribution.put("DONE", 3);
        distribution.put("CANCELLED", 2);
        distribution.put("NOT_STARTED", 3);
        distribution.put("IN_PROGRESS", 2);
        Map<String, List<String>> tasksByCategory = new LinkedHashMap<>();
        Map<String, Integer> expectedByStatusId = new LinkedHashMap<>();
        int n = 0;
        for (Map.Entry<String, Integer> entry : distribution.entrySet()) {
            String statusId = WorkflowApi.statusId(world.manager1(), world.p1(), statusByCategory.get(entry.getKey()));
            expectedByStatusId.put(statusId, entry.getValue());
            List<String> ids = new ArrayList<>();
            for (int i = 0; i < entry.getValue(); i++) {
                String task = TaskApi.createTask(actor, world.p1(), "AC-144 " + (++n));
                if (!entry.getKey().equals("NOT_STARTED")) {
                    TaskApi.changeStatus(actor, task, statusId).expectStatus(200);
                }
                ids.add(task);
            }
            tasksByCategory.put(entry.getKey(), ids);
        }

        for (String done : tasksByCategory.get("DONE")) {
            assertThat(TaskApi.get(actor, done).<String>json("$.completedAt")).as("DONE 은 completedAt 있음").isNotNull();
        }
        for (String cancelled : tasksByCategory.get("CANCELLED")) {
            assertThat(TaskApi.get(actor, cancelled).<String>json("$.completedAt")).as("CANCELLED 는 완료 아님").isNull();
        }

        ApiResponse dashboard = DashboardApi.projectDashboard(world.viewer1(), world.p1());
        Map<String, Object> counts = dashboard.json("$.taskCounts");
        assertThat(counts).containsEntry("total", 10).containsEntry("notStarted", 3).containsEntry("inProgress", 2)
                .containsEntry("done", 3).containsEntry("cancelled", 2);
        assertThat(dashboard.<Number>json("$.taskCounts.progress").doubleValue()).as("3 ÷ (10 − 2)").isEqualTo(0.375);

        List<Map<String, Object>> statuses = WorkflowApi.allStatuses(world.viewer1(), world.p1());
        List<Map<String, Object>> byStatus = dashboard.json("$.byStatus");
        assertThat(byStatus).as("활성 상태마다 한 항목").hasSameSizeAs(statuses);
        for (int i = 0; i < statuses.size(); i++) {
            Map<String, Object> expected = statuses.get(i);
            Map<?, ?> status = (Map<?, ?>) byStatus.get(i).get("status");
            assertThat(status.get("id")).isEqualTo(expected.get("id"));
            assertThat(status.get("nameKo")).as("이름 ko").isEqualTo(expected.get("nameKo"));
            assertThat(status.get("nameEn")).as("이름 en").isEqualTo(expected.get("nameEn"));
            assertThat(status.get("category")).as("카테고리").isEqualTo(expected.get("category"));
            assertThat(byStatus.get(i).get("count")).as("%s 의 수", expected.get("nameEn"))
                    .isEqualTo(expectedByStatusId.get((String) expected.get("id")));
        }

        String allCancelled = createProject(world.manager1(), world.w1(), "dac243 모두 취소");
        String cancelledStatus = WorkflowApi.statusId(world.manager1(), allCancelled, "Cancelled");
        for (int i = 0; i < 2; i++) {
            String task = TaskApi.createTask(world.manager1(), allCancelled, "취소 " + i);
            TaskApi.changeStatus(world.manager1(), task, cancelledStatus).expectStatus(200);
        }
        ApiResponse cancelledOnly = DashboardApi.projectDashboard(world.manager1(), allCancelled);
        assertThat(cancelledOnly.<Map<String, Object>>json("$.taskCounts")).containsEntry("total", 2)
                .containsEntry("cancelled", 2).containsEntry("done", 0).containsEntry("progress", null);
    }

    /**
     * AC-245: pmember1 이 볼 수 있는 P1 — P1 보관 → 다음 대시보드 조회에서 P1 의 수·목록이 빠진다 · (복원하면 돌아온다) · pmember1 을 P1
     * 에서 제거 → 다음 조회에서 빠지고 P1 대시보드는 404. 캐시로 남지 않는다.
     */
    @Test
    @Tag("TS-14")
    @Tag("AC-245")
    void archivingOrLeavingAProjectDropsItFromTheVeryNextDashboardRequest() {
        ProjectWorld world = ProjectWorld.create(api, "dac245");
        RegisteredUser viewer = world.pmember1();
        String assigned = TaskApi.createTask(viewer, world.p1(), "AC-245 내 업무",
                Map.of("assigneeId", viewer.id().toString())).json("$.id");
        TaskApi.createTask(world.manager1(), world.p1(), "AC-245 다른 업무");

        ApiResponse before = DashboardApi.overview(viewer);
        int projects = before.json("$.projectCount");
        int allTasks = before.json("$.allTasks.total");
        assertThat(DashboardApi.itemIds(DashboardApi.myTasks(viewer, "?size=100"))).as("전제 — P1 담당 업무가 보인다")
                .contains(assigned);
        assertThat(allTasks).as("전제 — P1 의 2건이 집계에 들어 있다").isGreaterThanOrEqualTo(2);

        world.manager1().browser().post(PROJECTS + world.p1() + "/archive",
                Map.of("version", projectVersion(world.manager1(), world.p1()))).expectStatus(200);
        ApiResponse archived = DashboardApi.overview(viewer);
        assertThat(archived.<Integer>json("$.projectCount")).as("보관 → 바로 빠진다").isEqualTo(projects - 1);
        assertThat(archived.<Integer>json("$.allTasks.total")).isEqualTo(allTasks - 2);
        assertThat(DashboardApi.itemIds(DashboardApi.myTasks(viewer, "?size=100"))).doesNotContain(assigned);

        world.manager1().browser().post(PROJECTS + world.p1() + "/restore",
                Map.of("version", projectVersion(world.manager1(), world.p1()))).expectStatus(200);
        ApiResponse restored = DashboardApi.overview(viewer);
        assertThat(restored.<Integer>json("$.projectCount")).as("대조군 — 복원하면 다시 보인다").isEqualTo(projects);
        assertThat(restored.<Integer>json("$.allTasks.total")).isEqualTo(allTasks);

        world.manager1().browser().delete(PROJECTS + world.p1() + "/members/" + viewer.id()).expectStatus(204);
        ApiResponse removed = DashboardApi.overview(viewer);
        assertThat(removed.<Integer>json("$.projectCount")).as("구성원 제거 → 바로 빠진다").isEqualTo(projects - 1);
        assertThat(removed.<Integer>json("$.allTasks.total")).isEqualTo(allTasks - 2);
        assertThat(DashboardApi.itemIds(DashboardApi.myTasks(viewer, "?size=100"))).doesNotContain(assigned);
        viewer.browser().get(DashboardApi.projectDashboardPath(world.p1())).expectProblem(404, "RESOURCE_NOT_FOUND");
    }
}
