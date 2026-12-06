package com.taskflow.task;

import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.TaskTreeFixture;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.DashboardApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 수용 기준을 그 글자대로 — 보관된 Task 가 기본 목록·보드·타임라인·대시보드 집계에서 빠지고 {@code archived=true} 에만 나온다
 * (AC-049, TS-12). 부분은 {@code TaskHierarchyIntegrationTest}(목록 두 개)·{@code TaskSubtaskCountIntegrationTest}(보드·타임라인)
 * 가 보고, 여기서는 AC 문서의 여섯 요청을 한 시나리오로 본다(P8-FIX-B4 R3 — P-12 추적성). AC-382(a)(WBS-03 — 어느 깊이든 보관·복원
 * 연쇄)도 그 글자대로 한 시나리오 — 단계별 묶음 쓰기·잠금 순서의 세부는 {@code TaskSubtreeCascadeIntegrationTest}.
 */
class TaskArchiveAcceptanceIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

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

    /**
     * AC-382(a) (WBS-03 — D-128 어느 깊이든 연쇄): 5단계 트리 L1 → L2 → L3 → L4 → L5 와 3단계 형제 M3(하위 M4 → M5)·2단계 형제 K2 — M3
     * 는 사용자가 먼저 보관해 둔다(M4·M5 는 M3 를 따라 보관). 최상위 L1 보관 → 보관되지 않았던 모든 자손(L2~L5·K2)이
     * {@code archivedViaParent=true}·활동 원인 {@code PARENT_ARCHIVED} 이고 M3·M4·M5 는 그대로 · L1 복원 → 바로 그 행들만 복원되고 version
     * 이 오르며 M3 와 그 하위 트리에서 멈춘다 · (따로) 부모(M3)가 보관된 4단계 M4 의 단독 복원은 409 {@code PARENT_ARCHIVED}(변화 없음).
     * 트리는 API 로 만든 Task 를 SQL 로 엮는다(앱 규칙은 WBS-04 전 깊이 1 — V11 은 막지 않는다).
     */
    @Test
    @Tag("AC-382")
    void archivingAndRestoringATopLevelTaskCascadesThroughEveryLevelAndStopsAtASelfArchivedSubtree() {
        ProjectWorld world = ProjectWorld.create(api, "tac382");
        RegisteredUser member = world.pmember1();
        String l1 = createTask(member, world.p1(), "L1");
        String l2 = createSubtask(member, world.p1(), l1, "L2");
        String k2 = createSubtask(member, world.p1(), l1, "K2");
        String l3 = createTask(member, world.p1(), "L3");
        String m3 = createTask(member, world.p1(), "M3");
        String l4 = createTask(member, world.p1(), "L4");
        String m4 = createTask(member, world.p1(), "M4");
        String l5 = createTask(member, world.p1(), "L5");
        String m5 = createTask(member, world.p1(), "M5");
        TaskTreeFixture.reparent(jdbc, l3, l2);
        TaskTreeFixture.reparent(jdbc, m3, l2);
        TaskTreeFixture.reparent(jdbc, l4, l3);
        TaskTreeFixture.reparent(jdbc, m4, m3);
        TaskTreeFixture.reparent(jdbc, l5, l4);
        TaskTreeFixture.reparent(jdbc, m5, m4);
        TaskApi.archive(member, m3).expectStatus(200);
        List<String> cascaded = List.of(l2, k2, l3, l4, l5);
        List<String> selfArchived = List.of(m3, m4, m5);
        Map<String, Map<String, Object>> stopped = states(member, selfArchived);
        assertThat(stopped.get(m4)).as("전제: M4 는 M3 를 따라 보관").containsEntry("archived", true)
                .containsEntry("archivedViaParent", true);
        assertThat(stopped.get(m5)).as("전제: M5 도(어느 깊이든)").containsEntry("archived", true)
                .containsEntry("archivedViaParent", true);

        member.browser().post(taskPath(l1) + "/archive", Map.of("version", 0)).expectStatus(200);

        for (String id : cascaded) {
            assertThat(TaskApi.get(member, id).jsonMap()).as("보관 연쇄 — %s", id).containsEntry("archived", true)
                    .containsEntry("archivedViaParent", true).containsEntry("version", 1);
            assertThat(causes(id, "ARCHIVED")).as("활동 원인 — %s", id).containsExactly("PARENT_ARCHIVED");
        }
        assertThat(states(member, selfArchived)).as("먼저 보관한 M3 와 그 하위 트리는 그대로").isEqualTo(stopped);

        ApiResponse alone = member.browser().post(taskPath(m4) + "/restore",
                Map.of("version", ((Number) stopped.get(m4).get("version")).longValue()));
        assertThat(alone.status()).as("부모가 보관된 4단계 단독 복원 — 본문: %s", alone.body()).isEqualTo(409);
        assertThat(alone.code()).isEqualTo("PARENT_ARCHIVED");
        assertThat(states(member, selfArchived)).as("거부는 변화 없음").isEqualTo(stopped);

        TaskApi.restore(member, l1).expectStatus(200);

        for (String id : cascaded) {
            assertThat(TaskApi.get(member, id).jsonMap()).as("복원 연쇄 — %s", id).containsEntry("archived", false)
                    .containsEntry("archivedViaParent", false).containsEntry("version", 2);
            assertThat(causes(id, "RESTORED")).as("활동 원인 — %s", id).containsExactly("PARENT_RESTORED");
        }
        assertThat(TaskApi.get(member, l1).jsonMap()).containsEntry("archived", false).containsEntry("version", 2);
        assertThat(states(member, selfArchived)).as("복원은 스스로 보관된 M3 에서 멈춘다").isEqualTo(stopped);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /** Task 마다 보관 상태·version(GET). */
    private static Map<String, Map<String, Object>> states(RegisteredUser viewer, List<String> taskIds) {
        Map<String, Map<String, Object>> states = new LinkedHashMap<>();
        for (String id : taskIds) {
            Map<String, Object> task = TaskApi.get(viewer, id).jsonMap();
            Map<String, Object> state = new LinkedHashMap<>();
            for (String key : List.of("archived", "archivedViaParent", "archivedAt", "version", "updatedAt")) {
                state.put(key, task.get(key));
            }
            states.put(id, state);
        }
        return states;
    }

    /** 그 Task 의 활동 이력 중 {@code type} 행의 원인(만든 순서). */
    private List<String> causes(String taskId, String type) {
        return jdbc.sql("SELECT cause FROM task_activities WHERE task_id = :t AND type = :type ORDER BY created_at, id")
                .param("t", UUID.fromString(taskId)).param("type", type).query(String.class).list();
    }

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
