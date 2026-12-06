package com.taskflow.task;

import static com.taskflow.support.api.MilestoneApi.createMilestone;
import static com.taskflow.support.api.TaskApi.boardPath;
import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static com.taskflow.support.api.TaskApi.timelinePath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 마일스톤 배선 (P5-T02 2단계 — D-064, overview §3.3 T9·§4.2 E8): task 응답의 마일스톤은 milestone 이 구현한 조회 SPI
 * {@code TaskMilestoneLookup} 으로만 채운다(task 의 SQL 은 마일스톤 테이블을 읽지 않는다 — R1).
 *
 * <ul>
 *   <li>{@code TaskSummary.milestone}: 연결 전 null → 연결 뒤 {@code {id, name}} → 이름을 바꾸면 바로 → 마일스톤을 보관해도 그대로
 *       (FR-123) → 해제 뒤 null. 리스트·보드·타임라인·상세·상세의 하위 Task 목록·쓰기 응답이 모두 같다.</li>
 *   <li>{@code milestoneId} 필터: 연결된 비보관 Task 만(보관된 마일스톤도 연결대로), 다른 프로젝트·다른 워크스페이스의 마일스톤 ID 와
 *       임의 UUID 는 빈 결과이고 응답이 서로 같다(존재 비노출 — README §3).</li>
 *   <li>{@code Timeline.milestones}: 보관되지 않은 마일스톤, {@code dueDate} → {@code id}, 항목은 {@code listMilestones} 의 항목과 같다
 *       ({@code taskCounts} 포함), 타임라인 필터와 무관.</li>
 * </ul>
 */
class TaskMilestoneWiringIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    /** 연결 → 이름 변경 → 마일스톤 보관 → 해제의 각 단계에서 다섯 투영이 같은 {@code milestone} 을 보인다. */
    @Test
    void taskSummaryMilestoneFollowsTheLinkInEveryView() {
        ProjectWorld world = ProjectWorld.create(api, "mswire");
        RegisteredUser member = world.pmember1();
        String parent = createTask(member, world.p1(), "부모", Map.of("startDate", "2026-11-02", "dueDate", "2026-11-09"))
                .json("$.id");
        String child = createSubtask(member, world.p1(), parent, "하위");
        String loose = createTask(member, world.p1(), "연결 안 함");
        String milestone = createMilestone(world.manager1(), world.p1(), "베타", "2026-12-01");

        assertMilestoneEverywhere(world, parent, null);
        assertMilestoneEverywhere(world, child, null);

        MilestoneApi.link(member, milestone, parent, child).expectStatus(200);
        Map<String, Object> beta = ref(milestone, "베타");
        assertMilestoneEverywhere(world, parent, beta);
        assertMilestoneEverywhere(world, child, beta);
        assertMilestoneEverywhere(world, loose, null);
        // 쓰기 응답(Task 상세)도 같은 조립을 거친다
        assertThat(TaskApi.patch(member, parent, Map.of("title", "부모 2")).expectStatus(200)
                .<Map<String, Object>>json("$.milestone")).isEqualTo(beta);
        String doing = WorkflowApi.statusId(world.manager1(), world.p1(), "In Progress");
        assertThat(TaskApi.changeStatus(member, child, doing).expectStatus(200).<Map<String, Object>>json("$.milestone"))
                .isEqualTo(beta);
        // 부모는 하위가 있어 요약이다 — 날짜는 읽기 전용(D-129 — WBS-06)이라 일정 변경 쓰기 응답은 잎인 하위로 본다
        assertThat(TaskApi.changeSchedule(member, child, "2026-11-03", "2026-11-10").expectStatus(200)
                .<Map<String, Object>>json("$.milestone")).isEqualTo(beta);

        MilestoneApi.update(world.manager1(), world.p1(), milestone, Map.of("name", "베타 2")).expectStatus(200);
        Map<String, Object> renamed = ref(milestone, "베타 2");
        assertMilestoneEverywhere(world, parent, renamed);

        MilestoneApi.archive(world.manager1(), world.p1(), milestone).expectStatus(200);
        assertMilestoneEverywhere(world, parent, renamed);
        assertMilestoneEverywhere(world, child, renamed);
        assertThat(TaskApi.timeline(world.viewer1(), world.p1()).<List<Object>>json("$.milestones"))
                .as("보관된 마일스톤은 타임라인에 없다(연결은 그대로)").isEmpty();

        MilestoneApi.unlink(member, milestone, parent).expectStatus(204); // 보관된 마일스톤에서도 해제할 수 있다(D-065)
        assertMilestoneEverywhere(world, parent, null);
        assertMilestoneEverywhere(world, child, renamed);
        MilestoneApi.unlink(member, milestone, child).expectStatus(204);
        assertMilestoneEverywhere(world, child, null);
    }

    /**
     * {@code milestoneId} 필터 — 연결된 비보관 Task 만(하위 Task 포함, 보관된 Task 는 {@code archived=true} 리스트에만), 보관된 마일스톤도
     * 연결대로 거른다. 다른 프로젝트·다른 워크스페이스의 마일스톤과 임의 UUID 는 빈 결과이고 세 뷰 모두 임의 UUID 와 같은 응답이다.
     */
    @Test
    void theMilestoneFilterKeepsTheLinkedTasksAndHidesForeignMilestones() {
        ProjectWorld world = ProjectWorld.create(api, "msfilter");
        RegisteredUser member = world.pmember1();
        String a = createTask(member, world.p1(), "보고서 A", Map.of("priority", "HIGH")).json("$.id");
        String aChild = createSubtask(member, world.p1(), a, "보고서 A 하위");
        String b = createTask(member, world.p1(), "회의 B");
        String c = createTask(member, world.p1(), "연결 없음 C");
        String gone = createTask(member, world.p1(), "보관될 D");
        String target = createMilestone(world.manager1(), world.p1(), "대상", "2026-12-01");
        String archivedMilestone = createMilestone(world.manager1(), world.p1(), "보관될 마일스톤", "2026-12-02");
        MilestoneApi.link(member, target, a, aChild, gone).expectStatus(200);
        MilestoneApi.link(member, archivedMilestone, b).expectStatus(200);
        TaskApi.archive(member, gone).expectStatus(200);
        MilestoneApi.archive(world.manager1(), world.p1(), archivedMilestone).expectStatus(200);
        String sameWorkspace = ProjectWorld.createProject(world.manager1(), world.w1(), "같은 워크스페이스의 다른 프로젝트");
        String sameWorkspaceMilestone = createMilestone(world.manager1(), sameWorkspace, "남의 마일스톤", "2026-12-03");
        MilestoneApi.link(world.manager1(), sameWorkspaceMilestone, createTask(world.manager1(), sameWorkspace, "남의 Task"))
                .expectStatus(200);
        String otherWorkspace = ProjectWorld.createProject(world.outsider(), world.w2(), "다른 워크스페이스");
        String otherWorkspaceMilestone = createMilestone(world.outsider(), otherWorkspace, "외부 마일스톤", "2026-12-04");
        MilestoneApi.link(world.outsider(), otherWorkspaceMilestone, createTask(world.outsider(), otherWorkspace, "외부"))
                .expectStatus(200);

        RegisteredUser viewer = world.viewer1();
        assertThat(ids(viewer, world, "milestoneId=" + target)).as("연결된 비보관 Task(하위 포함)")
                .containsExactlyInAnyOrder(a, aChild);
        assertThat(listIds(viewer, world, "archived=true&milestoneId=" + target)).containsExactly(gone);
        assertThat(ids(viewer, world, "milestoneId=" + archivedMilestone)).as("보관된 마일스톤도 연결대로").containsExactly(b);
        assertThat(ids(viewer, world, "milestoneId=" + target + "&priority=HIGH")).as("다른 필터와 AND").containsExactly(a);
        assertThat(ids(viewer, world, "milestoneId=" + target + "&q=하위")).containsExactly(aChild);
        assertThat(ids(viewer, world, "")).contains(c);

        String random = UUID.randomUUID().toString();
        Map<String, Map<String, Object>> unknown = responses(viewer, world, "milestoneId=" + random);
        assertThat(unknown.get("list")).containsEntry("totalElements", 0);
        for (String foreign : List.of(sameWorkspaceMilestone, otherWorkspaceMilestone)) {
            assertThat(responses(viewer, world, "milestoneId=" + foreign)).as("다른 프로젝트의 마일스톤 %s = 임의 UUID", foreign)
                    .isEqualTo(unknown);
        }
        assertThat(ids(viewer, world, "milestoneId=" + random)).isEmpty();
    }

    /**
     * {@code Timeline.milestones} = {@code listMilestones}(기본 — 보관 제외) 항목 그대로({@code dueDate} → {@code id}, 상태 코드·설명·
     * version·{@code taskCounts}), 타임라인 필터({@code milestoneId} 포함)와 무관하다.
     */
    @Test
    void timelineMilestonesAreTheActiveMilestonesInDueDateOrderWhateverTheFilter() {
        ProjectWorld world = ProjectWorld.create(api, "mstimeline");
        RegisteredUser member = world.pmember1();
        String late = createMilestone(world.manager1(), world.p1(), "늦음", "2026-12-10");
        String early = createMilestone(world.manager1(), world.p1(), "이름", "2026-11-20",
                Map.of("description", "설명")).json("$.id");
        String sameDay = createMilestone(world.manager1(), world.p1(), "같은 날", "2026-12-10");
        String archived = createMilestone(world.manager1(), world.p1(), "보관", "2026-11-01");
        String done = WorkflowApi.statusId(world.manager1(), world.p1(), "Done");
        MilestoneApi.link(member, early, createTask(member, world.p1(), "할 일"),
                createTask(member, world.p1(), "완료", Map.of("statusId", done)).json("$.id")).expectStatus(200);
        String urgent = createTask(member, world.p1(), "늦은 할 일", Map.of("priority", "URGENT")).json("$.id");
        MilestoneApi.link(member, late, urgent).expectStatus(200);
        MilestoneApi.update(world.manager1(), world.p1(), late, Map.of("status", "COMPLETED")).expectStatus(200);
        MilestoneApi.archive(world.manager1(), world.p1(), archived).expectStatus(200);

        List<Map<String, Object>> listed = MilestoneApi.active(world.viewer1(), world.p1());
        assertThat(listed).extracting(item -> item.get("id")).containsExactly(early, late, sameDay);
        for (String query : List.of("", "priority=URGENT", "milestoneId=" + late, "milestoneId=" + UUID.randomUUID(),
                "q=없는제목")) {
            ApiResponse timeline = world.viewer1().browser().get(timelinePath(world.p1()) + "?" + query)
                    .expectStatus(200);
            assertThat(timeline.<List<Map<String, Object>>>json("$.milestones")).as("필터 [%s]", query)
                    .isEqualTo(listed);
        }
        Map<String, Object> first = listed.getFirst();
        assertThat(first).containsEntry("description", "설명").containsEntry("status", "OPEN")
                .containsEntry("archived", false).containsEntry("archivedAt", null);
        assertThat(first.get("taskCounts").toString()).contains("total=2").contains("done=1")
                .contains("progress=0.5");
        assertThat(listed.get(1)).containsEntry("status", "COMPLETED").containsEntry("version", 1);
    }

    // ── 다섯 투영 ───────────────────────────────────────────────────────────────────

    /**
     * {@code taskId} 의 {@code milestone} 이 리스트·보드·타임라인·상세에서(하위 Task 면 부모 상세의 {@code subtasks[]} 에서도) 기대값과
     * 같다.
     */
    private static void assertMilestoneEverywhere(ProjectWorld world, String taskId, Map<String, Object> expected) {
        RegisteredUser viewer = world.viewer1();
        Map<String, Object> seen = new LinkedHashMap<>();
        seen.put("list", find(viewer.browser().get(tasksPath(world.p1()) + "?size=100").expectStatus(200)
                .json("$.items"), taskId).get("milestone"));
        seen.put("board", find(TaskApi.board(viewer, world.p1()).json("$.columns[*].tasks[*]"), taskId)
                .get("milestone"));
        seen.put("timeline", find(TaskApi.timeline(viewer, world.p1()).json("$.tasks"), taskId).get("milestone"));
        ApiResponse detail = TaskApi.get(viewer, taskId);
        seen.put("detail", detail.json("$.milestone"));
        String parentId = detail.json("$.parentTaskId");
        if (parentId != null) {
            seen.put("parent.subtasks", find(TaskApi.get(viewer, parentId).json("$.subtasks"), taskId).get("milestone"));
        }
        assertThat(seen).as("Task %s 의 milestone", taskId)
                .allSatisfy((view, milestone) -> assertThat(milestone).as(view).isEqualTo(expected));
    }

    private static Map<String, Object> find(List<Map<String, Object>> tasks, String taskId) {
        return tasks.stream().filter(task -> taskId.equals(task.get("id"))).findFirst()
                .orElseThrow(() -> new AssertionError("응답에 없는 Task: " + taskId + " — " + tasks));
    }

    private static Map<String, Object> ref(String id, String name) {
        return Map.of("id", id, "name", name);
    }

    // ── 세 뷰의 필터 결과 ─────────────────────────────────────────────────────────────

    /** 같은 필터의 리스트·보드·타임라인 Task ID 가 같으면 그 집합(다르면 실패). */
    private static List<String> ids(RegisteredUser viewer, ProjectWorld world, String query) {
        List<String> list = listIds(viewer, world, query);
        assertThat(viewer.browser().get(boardPath(world.p1()) + "?" + query).expectStatus(200)
                .<List<String>>json("$.columns[*].tasks[*].id")).as("보드 [%s]", query)
                .containsExactlyInAnyOrderElementsOf(list);
        assertThat(viewer.browser().get(timelinePath(world.p1()) + "?" + query).expectStatus(200)
                .<List<String>>json("$.tasks[*].id")).as("타임라인 [%s]", query).containsExactlyInAnyOrderElementsOf(list);
        return list;
    }

    private static List<String> listIds(RegisteredUser viewer, ProjectWorld world, String query) {
        return viewer.browser().get(tasksPath(world.p1()) + "?size=100&" + query).expectStatus(200)
                .json("$.items[*].id");
    }

    /** 세 뷰의 응답 본문 전체(존재 비노출 비교용). */
    private static Map<String, Map<String, Object>> responses(RegisteredUser viewer, ProjectWorld world,
            String query) {
        Map<String, Map<String, Object>> bodies = new LinkedHashMap<>();
        bodies.put("list", viewer.browser().get(tasksPath(world.p1()) + "?" + query).expectStatus(200).jsonMap());
        bodies.put("board", viewer.browser().get(boardPath(world.p1()) + "?" + query).expectStatus(200).jsonMap());
        bodies.put("timeline", viewer.browser().get(timelinePath(world.p1()) + "?" + query).expectStatus(200)
                .jsonMap());
        return bodies;
    }
}
