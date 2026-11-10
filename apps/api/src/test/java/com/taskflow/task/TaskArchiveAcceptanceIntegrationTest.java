package com.taskflow.task;

import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.DashboardApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 수용 기준을 그 글자대로 — 보관된 Task 가 기본 목록·보드·타임라인·대시보드 집계에서 빠지고 {@code archived=true} 에만 나온다
 * (AC-049, TS-12). 부분은 {@code TaskHierarchyIntegrationTest}(목록 두 개)·{@code TaskSubtaskCountIntegrationTest}(보드·타임라인)
 * 가 보고, 여기서는 AC 문서의 여섯 요청을 한 시나리오로 본다(P8-FIX-B4 R3 — P-12 추적성).
 */
class TaskArchiveAcceptanceIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    /**
     * AC-049: T1(하위 S1, 담당 pmember1)과 대조군 T2 — T1 보관 뒤 {@code GET /projects/P1/tasks}(기본)·{@code /board}·
     * {@code /timeline}·{@code /dashboard/overview}·{@code /dashboard/projects/P1} 의 응답·집계 수에 T1·S1 없음(T2 는 그대로) ·
     * {@code GET /projects/P1/tasks?archived=true} 에는 T1 과 S1 만. 보관 전 같은 요청에 T1·S1 이 들어 있음을 먼저 확인한다.
     */
    @Test
    @Tag("TS-12")
    @Tag("AC-049")
    void anArchivedTaskLeavesEveryActiveViewAndCountAndOnlyTheArchivedListShowsIt() {
        ProjectWorld world = ProjectWorld.create(api, "tac049");
        RegisteredUser member = world.pmember1();
        String t1 = createTask(member, world.p1(), "T1", Map.of("assigneeId", member.id().toString())).json("$.id");
        String s1 = createSubtask(member, world.p1(), t1, "S1");
        String t2 = createTask(member, world.p1(), "T2 대조군");

        assertThat(listed(member, world, "")).as("전제 — 기본 목록").containsExactlyInAnyOrder(t1, s1, t2);
        assertThat(boardIds(member, world)).as("전제 — 보드").containsExactlyInAnyOrder(t1, s1, t2);
        assertThat(timelineIds(member, world)).as("전제 — 타임라인").containsExactlyInAnyOrder(t1, s1, t2);
        ApiResponse overviewBefore = DashboardApi.overview(member, world.w1());
        assertThat(overviewBefore.<Map<String, Object>>json("$.allTasks")).as("전제 — 요약 전체")
                .containsEntry("total", 3).containsEntry("notStarted", 3);
        assertThat(overviewBefore.<Map<String, Object>>json("$.myTasks")).as("전제 — 요약 내 업무")
                .containsEntry("total", 1).containsEntry("notStarted", 1);
        ApiResponse projectBefore = DashboardApi.projectDashboard(member, world.p1());
        assertThat(projectBefore.<Map<String, Object>>json("$.taskCounts")).as("전제 — 프로젝트 대시보드")
                .containsEntry("total", 3).containsEntry("notStarted", 3);
        assertThat(statusCountSum(projectBefore)).isEqualTo(3);
        assertThat(assigneeTotal(projectBefore, member)).isEqualTo(1);
        assertThat(listed(member, world, "archived=true")).as("전제 — 보관 목록").isEmpty();

        member.browser().post(taskPath(t1) + "/archive", Map.of("version", 0)).expectStatus(200);

        assertThat(listed(member, world, "")).as("기본 목록").containsExactly(t2);
        assertThat(boardIds(member, world)).as("보드").containsExactly(t2);
        assertThat(timelineIds(member, world)).as("타임라인").containsExactly(t2);
        ApiResponse overview = DashboardApi.overview(member, world.w1());
        assertThat(overview.<Map<String, Object>>json("$.allTasks")).as("요약 전체")
                .containsEntry("total", 1).containsEntry("notStarted", 1);
        assertThat(overview.<Map<String, Object>>json("$.myTasks")).as("요약 내 업무 — T1 이 빠짐")
                .containsEntry("total", 0).containsEntry("notStarted", 0);
        ApiResponse project = DashboardApi.projectDashboard(member, world.p1());
        assertThat(project.<Map<String, Object>>json("$.taskCounts")).as("프로젝트 대시보드")
                .containsEntry("total", 1).containsEntry("notStarted", 1);
        assertThat(statusCountSum(project)).as("상태별 수의 합").isEqualTo(1);
        assertThat(assigneeTotal(project, member)).as("담당자별 수 — T1 이 빠짐").isZero();
        assertThat(listed(member, world, "archived=true")).as("보관 목록 — T1 과 S1 만").containsExactlyInAnyOrder(t1, s1);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /** 프로젝트 Task 목록의 ID — {@code query} 는 {@code ""}(기본) 또는 {@code "archived=true"}. */
    private static List<String> listed(RegisteredUser viewer, ProjectWorld world, String query) {
        String path = tasksPath(world.p1()) + "?size=100" + (query.isEmpty() ? "" : "&" + query);
        return viewer.browser().get(path).expectStatus(200).json("$.items[*].id");
    }

    private static List<String> boardIds(RegisteredUser viewer, ProjectWorld world) {
        return TaskApi.board(viewer, world.p1()).json("$.columns[*].tasks[*].id");
    }

    private static List<String> timelineIds(RegisteredUser viewer, ProjectWorld world) {
        return TaskApi.timeline(viewer, world.p1()).json("$.tasks[*].id");
    }

    private static int statusCountSum(ApiResponse dashboard) {
        return dashboard.<List<Integer>>json("$.byStatus[*].count").stream().mapToInt(Integer::intValue).sum();
    }

    /** 담당자별 수에서 {@code user} 의 total(항목이 없으면 0). */
    private static int assigneeTotal(ApiResponse dashboard, RegisteredUser user) {
        List<Map<String, Object>> rows = dashboard.json("$.byAssignee");
        return rows.stream()
                .filter(row -> row.get("assignee") instanceof Map<?, ?> assignee
                        && user.id().toString().equals(assignee.get("id")))
                .mapToInt(row -> ((Number) ((Map<?, ?>) row.get("taskCounts")).get("total")).intValue())
                .sum();
    }
}
