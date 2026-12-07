package com.taskflow.task;

import static com.taskflow.support.api.MilestoneApi.createMilestone;
import static com.taskflow.support.api.TaskApi.boardPath;
import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.dependency;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static com.taskflow.support.api.TaskApi.timelinePath;
import static com.taskflow.support.api.TaskApi.treePath;
import static com.taskflow.support.api.WorkflowApi.createStatus;
import static com.taskflow.support.api.WorkflowApi.statusId;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.DashboardApi;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 리스트·칸반·간트·트리 간 데이터 일관성 (Phase 5 게이트 — 원본 §11, 테스트 전략 §13.6 "뷰 일관성"·TS-12, CLAUDE.md §2 "같은 Task 를
 * 다르게 보여 줄 뿐"). 같은 시드·같은 필터에서 {@code listTasks}(전 페이지)의 비보관 Task = {@code getBoard} 열의 합집합 = {@code getTimeline}
 * 항목(일정 없는 Task 포함) = {@code getTaskTree} 의 {@code matched=true} 노드(WBS-08 — {@code matched=false} 는 맞는 노드의 조상 맥락)이고,
 * Task 마다 요약({@code TaskSummary} — 상태·날짜·담당자·지연 표시까지)이 넷에서 같다. 보관된 Task 는 넷 다 빠진다. 보드 카드는 자기 상태의
 * 열에만 있고 열 개수의 합 = 리스트의 {@code totalElements}.
 *
 * <p>마일스톤 필터({@code milestoneId} — D-064: 조회 SPI 가 준 Task ID 집합으로 거른다)도 같다: 네 뷰가 같은 집합이고 그 집합은 마일스톤에
 * 연결된 Task 에서 보관된 것을 뺀 것이다(보관된 마일스톤의 연결도 그대로 거른다). 다른 프로젝트의 마일스톤·임의 UUID 는 넷 다 빈
 * 결과. 요약의 {@code milestone} 도 넷에서 같다.
 */
@Tag("TS-12")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TaskViewConsistencyIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    private ProjectWorld world;
    private final Set<String> archived = new LinkedHashSet<>();
    /** 마일스톤 → 연결한 Task(보관된 것 포함). */
    private final Map<String, Set<String>> linked = new LinkedHashMap<>();
    private String milestone;
    private String archivedMilestone;
    private String foreignMilestone;

    /**
     * 시드(읽기 전용 — DI-2): 상태 5(시드 4 + "검토"), 최상위 24 · 하위 4, 우선순위 5종 × 담당자 3종(pmember1·manager1·없음), 날짜는
     * 있음·시작일만·마감일만·없음이 섞이고, 지난 마감(지연)도 있다. 보관 4(하위를 가진 부모 → 하위 연쇄 1 포함, 따로 보관한 하위 1). 상태·
     * 일정은 일부를 Phase 5 전용 API({@code changeTaskStatus}·{@code changeTaskSchedule})로 바꿨고 의존성도 몇 개 있다. 마일스톤 둘 —
     * "일관성"(최상위 6 + 하위 3, 그중 4개는 나중에 보관된다)과 "보관된 마일스톤"(최상위 3, 마일스톤 자체를 보관) — 그리고 같은
     * 워크스페이스의 다른 프로젝트에 마일스톤 하나(연결 1).
     */
    @BeforeAll
    void seed() {
        world = ProjectWorld.create(new TestApi(mockMvc), "viewsame");
        RegisteredUser actor = world.pmember1();
        String review = createStatus(world.manager1(), world.p1(), "IN_PROGRESS", "검토");
        List<String> statuses = List.of(statusId(world.manager1(), world.p1(), "To Do"),
                statusId(world.manager1(), world.p1(), "In Progress"), statusId(world.manager1(), world.p1(), "Done"),
                statusId(world.manager1(), world.p1(), "Cancelled"), review);
        List<String> priorities = List.of("NONE", "LOW", "MEDIUM", "HIGH", "URGENT");
        List<String> assignees = List.of(actor.id().toString(), world.manager1().id().toString());
        List<String> titles = List.of("보고서", "회의", "Report", "점검");
        List<String> top = new ArrayList<>();
        for (int i = 0; i < 24; i++) {
            Map<String, Object> fields = new HashMap<>();
            fields.put("statusId", statuses.get(i % statuses.size()));
            fields.put("priority", priorities.get(i % priorities.size()));
            if (i % 3 != 2) {
                fields.put("assigneeId", assignees.get(i % 3));
            }
            switch (i % 4) {
                case 0 -> {
                    fields.put("startDate", "2026-10-%02d".formatted(10 + i));
                    fields.put("dueDate", "2026-11-%02d".formatted(1 + i));
                }
                case 1 -> fields.put("startDate", "2026-10-%02d".formatted(1 + i));
                case 2 -> fields.put("dueDate", i < 12 ? "2026-01-15" : "2099-06-15");
                default -> {
                }
            }
            top.add(createTask(actor, world.p1(), titles.get(i % titles.size()) + " " + i, fields).json("$.id"));
        }
        List<String> children = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            children.add(createSubtask(actor, world.p1(), top.get(i), "하위 보고서 " + i));
        }
        TaskApi.changeStatus(actor, children.get(1), statuses.get(1)).expectStatus(200);
        TaskApi.changeSchedule(actor, children.get(2), "2026-10-20", "2026-10-25").expectStatus(200);
        TaskApi.changeStatus(actor, top.get(5), statuses.get(2)).expectStatus(200);
        TaskApi.changeSchedule(actor, top.get(6), null, "2026-12-01").expectStatus(200);
        dependency(actor, top.get(0), top.get(4));
        dependency(actor, top.get(4), top.get(8));
        dependency(actor, top.get(2), children.get(1)); // 부모(top 1)–하위 간선은 WBS-03 뒤 422(D-131) — 관계없는 Task 에서

        milestone = createMilestone(world.manager1(), world.p1(), "일관성", "2026-12-01");
        linked.put(milestone, new LinkedHashSet<>(List.of(top.get(0), top.get(1), top.get(2), top.get(3), top.get(5),
                top.get(10), children.get(0), children.get(1), children.get(3))));
        archivedMilestone = createMilestone(world.manager1(), world.p1(), "보관된 마일스톤", "2026-12-02");
        linked.put(archivedMilestone, new LinkedHashSet<>(List.of(top.get(4), top.get(6), top.get(8))));
        linked.forEach((id, tasks) -> MilestoneApi.link(actor, id, List.copyOf(tasks)).expectStatus(200));
        MilestoneApi.archive(world.manager1(), world.p1(), archivedMilestone).expectStatus(200);
        String other = ProjectWorld.createProject(world.manager1(), world.w1(), "viewsame 다른 프로젝트");
        foreignMilestone = createMilestone(world.manager1(), other, "남의 마일스톤", "2026-12-03");
        MilestoneApi.link(world.manager1(), foreignMilestone, TaskApi.createTask(world.manager1(), other, "남의 보고서"))
                .expectStatus(200);

        TaskApi.archive(actor, top.get(3)).expectStatus(200); // 하위 children[3] 이 함께 보관된다
        TaskApi.archive(actor, top.get(10)).expectStatus(200);
        TaskApi.archive(actor, children.get(0)).expectStatus(200);
        archived.addAll(List.of(top.get(3), children.get(3), top.get(10), children.get(0)));
    }

    /**
     * AC-384 (WBS-07 — D-129): 잎이 DONE 2·IN_PROGRESS 1·CANCELLED 1·보관 1 인 요약 S → {@code progress = {2, 3}}, 잎이 모두 CANCELLED 인
     * 요약 C → {@code {0, 0}}, 잎 L → null — 리스트·트리({@code getTaskTree} — WBS-08)·보드·타임라인·상세(읽기)·상세를 돌려주는 쓰기
     * 응답이 같은 값이고, 보관된 잎은 어느 뷰에도 없다. 트리 노드는 리스트 항목(필드 값 포함) + {@code matched=true} 다.
     * AC-386(b): 코드는 보관되지 않은 형제의 ({@code wbs_position}, {@code id}) 순, 1.2 를 보관하면 1.3 이 1.2 가 된다, 보관된 Task 와
     * 대시보드 목록의 코드·깊이·진척은 null. 네 뷰의 다른 요약 필드는 아래 테스트가 같은 값임을 본다.
     */
    @Test
    @Tag("AC-384")
    @Tag("AC-386")
    void progressDepthAndWbsCodeAreTheSameInEveryView() {
        ProjectWorld tree = ProjectWorld.create(new TestApi(mockMvc), "wbsview");
        RegisteredUser actor = tree.pmember1();
        String p = tree.p1();
        Map<String, String> statuses = new HashMap<>();
        WorkflowApi.allStatuses(actor, p).forEach(status -> statuses.putIfAbsent((String) status.get("category"),
                (String) status.get("id")));
        String s = createTask(actor, p, "S 요약");
        List<String> leaves = new ArrayList<>();
        for (String category : List.of("DONE", "DONE", "IN_PROGRESS", "CANCELLED", "DONE")) {
            String leaf = createSubtask(actor, p, s, "S 잎 " + category);
            if (!category.equals("NOT_STARTED")) {
                TaskApi.changeStatus(actor, leaf, statuses.get(category)).expectStatus(200);
            }
            leaves.add(leaf);
        }
        TaskApi.archive(actor, leaves.getLast()).expectStatus(200); // 보관된 DONE 잎은 세지 않는다
        String c = createTask(actor, p, "C 모두 취소");
        for (int i = 0; i < 2; i++) {
            TaskApi.changeStatus(actor, createSubtask(actor, p, c, "C 잎 " + i), statuses.get("CANCELLED"))
                    .expectStatus(200);
        }
        String l = createTask(actor, p, "L 잎", Map.of("assigneeId", actor.id().toString())).json("$.id");

        Map<String, Object> summaryProgress = Map.of("done", 2, "total", 3);
        Map<String, Object> cancelledProgress = Map.of("done", 0, "total", 0);
        Map<String, Map<String, Object>> list = new HashMap<>();
        actor.browser().get(tasksPath(p) + "?size=100").expectStatus(200).<List<Map<String, Object>>>json("$.items")
                .forEach(item -> list.put((String) item.get("id"), item));
        Map<String, Map<String, Object>> board = new HashMap<>();
        TaskApi.board(actor, p).<List<Map<String, Object>>>json("$.columns[*].tasks[*]")
                .forEach(card -> board.put((String) card.get("id"), card));
        Map<String, Map<String, Object>> timeline = new HashMap<>();
        TaskApi.timeline(actor, p).<List<Map<String, Object>>>json("$.tasks[*]")
                .forEach(bar -> timeline.put((String) bar.get("id"), bar));
        Map<String, Map<String, Object>> treeView = new HashMap<>();
        TaskApi.tree(actor, p).<List<Map<String, Object>>>json("$.nodes[*]")
                .forEach(node -> treeView.put((String) node.get("id"), node));
        Map<String, Object> written = TaskApi.patch(actor, s, Map.of("version", TaskApi.version(actor, s),
                "priority", "HIGH")).expectStatus(200).json("$");

        SoftAssertions softly = new SoftAssertions();
        Map<String, Map<String, Map<String, Object>>> views = new LinkedHashMap<>();
        views.put("리스트", list);
        views.put("보드", board);
        views.put("타임라인", timeline);
        views.put("트리", treeView);
        views.forEach((name, view) -> {
            softly.assertThat(view.get(s)).as("%s S", name).containsEntry("progress", summaryProgress)
                    .containsEntry("depth", 0).containsEntry("wbsCode", "1").containsEntry("subtaskCount", 4);
            softly.assertThat(view.get(c)).as("%s C", name).containsEntry("progress", cancelledProgress)
                    .containsEntry("depth", 0).containsEntry("wbsCode", "2");
            softly.assertThat(view.get(l)).as("%s L", name).containsEntry("progress", null).containsEntry("depth", 0)
                    .containsEntry("wbsCode", "3").containsEntry("subtaskCount", 0);
            softly.assertThat(view.get(leaves.get(2))).as("%s S 잎 1.3", name).containsEntry("progress", null)
                    .containsEntry("depth", 1).containsEntry("wbsCode", "1.3");
            softly.assertThat(view).as("%s — 보관된 잎 없음", name).doesNotContainKey(leaves.getLast());
        });
        softly.assertThat(treeView.keySet()).as("필터 없는 트리 = 리스트(맥락 없음)").isEqualTo(list.keySet());
        list.forEach((id, item) -> softly.assertThat(treeView.get(id)).as("트리 노드 %s = 리스트 항목 + matched", id)
                .containsAllEntriesOf(item).containsEntry("matched", true));
        ApiResponse detail = TaskApi.get(actor, s);
        softly.assertThat(detail.<Map<String, Object>>json("$.progress")).as("상세(읽기)").isEqualTo(summaryProgress);
        softly.assertThat(detail.<List<String>>json("$.subtasks[*].wbsCode")).as("상세의 자식 — 보관된 자식은 null")
                .containsExactly("1.1", "1.2", "1.3", "1.4", null);
        softly.assertThat(written).as("쓰기 응답(사슬 문장 — D-131)").containsEntry("progress", summaryProgress)
                .containsEntry("wbsCode", "1").containsEntry("depth", 0).containsEntry("subtaskCount", 4);
        softly.assertThat(TaskApi.get(actor, c).<Map<String, Object>>json("$.progress")).isEqualTo(cancelledProgress);
        softly.assertThat(TaskApi.get(actor, l).<Object>json("$.progress")).isNull();

        // 1.2 를 보관하면 1.3 이 1.2 가 된다 — 보관된 1.2 는 셋 다 null(보관 응답도, 보관 목록도).
        Map<String, Object> archived = TaskApi.archive(actor, leaves.get(1)).expectStatus(200).json("$");
        softly.assertThat(archived).as("보관 응답").containsEntry("wbsCode", null).containsEntry("depth", null)
                .containsEntry("progress", null);
        softly.assertThat(TaskApi.get(actor, leaves.get(2)).<String>json("$.wbsCode")).isEqualTo("1.2");
        softly.assertThat(TaskApi.timeline(actor, p).<List<String>>json("$.tasks[?(@.id == '" + leaves.get(2)
                + "')].wbsCode")).containsExactly("1.2");
        ApiResponse treeAfter = TaskApi.tree(actor, p);
        softly.assertThat(treeAfter.<List<String>>json("$.nodes[?(@.id == '" + leaves.get(2) + "')].wbsCode"))
                .as("트리 — 1.3 이 1.2").containsExactly("1.2");
        softly.assertThat(treeAfter.<List<String>>json("$.nodes[*].id")).as("트리 — 보관된 1.2 없음")
                .doesNotContain(leaves.get(1), leaves.getLast());
        softly.assertThat(treeAfter.<List<Map<String, Object>>>json("$.nodes[?(@.id == '" + s + "')].progress"))
                .as("트리 — S 의 진척").containsExactly(Map.of("done", 1, "total", 2));
        softly.assertThat(actor.browser().get(tasksPath(p) + "?archived=true").expectStatus(200)
                .<List<String>>json("$.items[*].wbsCode")).as("보관 목록").isNotEmpty().containsOnlyNulls();
        softly.assertThat(TaskApi.get(actor, s).<Map<String, Object>>json("$.progress")).as("DONE 잎 하나가 보관됐다")
                .isEqualTo(Map.of("done", 1, "total", 2));

        // 대시보드 목록(프로젝트를 가로지르는 — 골격 없음)은 셋 다 null, 자식 수는 그대로 센다.
        List<Map<String, Object>> mine = DashboardApi.myTasks(actor, "").json("$.items");
        softly.assertThat(mine).extracting(item -> item.get("id")).contains(l);
        softly.assertThat(mine).allSatisfy(item -> assertThat(item).containsEntry("wbsCode", null)
                .containsEntry("depth", null).containsEntry("progress", null));
        softly.assertAll();
    }

    /**
     * 같은 필터면 네 뷰의 Task 집합과 요약이 같다 — 필터 없음·담당자·미배정·OR·우선순위·검색어·조합·마일스톤(+ 조합). 트리(WBS-08)는
     * {@code matched=true} 노드가 그 집합이고 요약도 같다. {@code matched=false} 노드는 리스트에 없는 맥락(트리에 있는 다른 노드의
     * 부모)이며 필터가 없으면 없다. 보관된 Task 는 맥락으로도 나오지 않는다.
     */
    @Test
    void theListTheBoardTheTimelineAndTheTreeShowTheSameTasks() {
        String pm = world.pmember1().id().toString();
        String mgr = world.manager1().id().toString();
        SoftAssertions softly = new SoftAssertions();
        int contextNodes = 0;
        for (String query : List.of("", "assigneeId=" + pm, "unassigned=true", "assigneeId=" + pm + "&unassigned=true",
                "assigneeId=" + pm + "&assigneeId=" + mgr, "priority=HIGH&priority=URGENT", "q=보고서", "q=report",
                "assigneeId=" + mgr + "&priority=LOW", "unassigned=true&q=점검", "milestoneId=" + UUID.randomUUID(),
                "milestoneId=" + milestone, "milestoneId=" + archivedMilestone, "milestoneId=" + foreignMilestone,
                "milestoneId=" + milestone + "&priority=NONE&priority=LOW&priority=HIGH",
                "milestoneId=" + milestone + "&q=보고서", "milestoneId=" + milestone + "&assigneeId=" + pm)) {
            Map<String, Map<String, Object>> list = listAllPages(query);
            Map<String, Map<String, Object>> board = boardCards(query, softly);
            Map<String, Map<String, Object>> timeline = timelineTasks(query);
            Map<String, Map<String, Object>> tree = treeNodes(query);
            Map<String, Map<String, Object>> matched = new LinkedHashMap<>();
            Set<String> context = new LinkedHashSet<>();
            Set<String> parents = new LinkedHashSet<>();
            tree.forEach((id, node) -> {
                parents.add((String) node.get("parentTaskId"));
                if (Boolean.TRUE.equals(node.get("matched"))) {
                    Map<String, Object> summary = new LinkedHashMap<>(node);
                    summary.remove("matched");
                    matched.put(id, summary);
                } else {
                    context.add(id);
                }
            });

            softly.assertThat(board.keySet()).as("[%s] 보드 = 리스트", query).isEqualTo(list.keySet());
            softly.assertThat(timeline.keySet()).as("[%s] 타임라인 = 리스트", query).isEqualTo(list.keySet());
            softly.assertThat(matched.keySet()).as("[%s] 트리 matched=true = 리스트", query).isEqualTo(list.keySet());
            softly.assertThat(list.keySet()).as("[%s] 보관 Task 제외", query).doesNotContainAnyElementsOf(archived);
            softly.assertThat(tree.keySet()).as("[%s] 트리 — 보관 Task 제외(맥락 포함)", query)
                    .doesNotContainAnyElementsOf(archived);
            softly.assertThat(context).as("[%s] 트리 맥락 = 트리에 있는 노드의 부모", query).isSubsetOf(parents);
            if (query.isEmpty()) {
                softly.assertThat(context).as("필터 없는 트리에는 맥락이 없다").isEmpty();
            }
            contextNodes += context.size();
            for (String id : list.keySet()) {
                softly.assertThat(board.get(id)).as("[%s] %s 의 보드 카드 = 리스트 요약", query, id).isEqualTo(list.get(id));
                softly.assertThat(timeline.get(id)).as("[%s] %s 의 타임라인 막대 = 리스트 요약", query, id)
                        .isEqualTo(list.get(id));
                softly.assertThat(matched.get(id)).as("[%s] %s 의 트리 노드 = 리스트 요약", query, id)
                        .isEqualTo(list.get(id));
            }
        }
        softly.assertAll();
        assertThat(contextNodes).as("전제: 어떤 필터는 맞지 않는 부모를 맥락(matched=false)으로 보인다").isPositive();
    }

    /**
     * 마일스톤 필터의 집합 = 그 마일스톤에 연결한 Task − 보관된 Task(네 뷰 모두 — 위 테스트가 넷이 같음을 본다), 보관된 마일스톤도
     * 연결대로. 다른 프로젝트의 마일스톤은 빈 결과. 필터 없는 리스트에서 Task 마다 {@code milestone} 이 연결한 마일스톤(이름 포함)이다.
     */
    @Test
    void theMilestoneFilterIsExactlyTheLinkedActiveTasks() {
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, Set<String>> entry : linked.entrySet()) {
            Set<String> expected = new LinkedHashSet<>(entry.getValue());
            expected.removeAll(archived);
            assertThat(expected).as("전제: 연결 중 남는 Task 가 있다").isNotEmpty();
            String query = "milestoneId=" + entry.getKey();
            softly.assertThat(listAllPages(query).keySet()).as("리스트 [%s]", query)
                    .containsExactlyInAnyOrderElementsOf(expected);
            softly.assertThat(boardCards(query, softly).keySet()).as("보드 [%s]", query)
                    .containsExactlyInAnyOrderElementsOf(expected);
            softly.assertThat(timelineTasks(query).keySet()).as("타임라인 [%s]", query)
                    .containsExactlyInAnyOrderElementsOf(expected);
        }
        softly.assertAll();
        assertThat(linked.get(milestone)).as("전제: 보관된 Task 도 연결돼 있다").containsAnyElementsOf(archived);
        assertThat(listAllPages("milestoneId=" + foreignMilestone)).isEmpty();
        Map<String, String> names = Map.of(milestone, "일관성", archivedMilestone, "보관된 마일스톤");
        for (Map.Entry<String, Map<String, Object>> task : listAllPages("").entrySet()) {
            Map<String, Object> expected = linked.entrySet().stream()
                    .filter(entry -> entry.getValue().contains(task.getKey())).findFirst()
                    .map(entry -> Map.<String, Object>of("id", entry.getKey(), "name", names.get(entry.getKey())))
                    .orElse(null);
            assertThat(task.getValue().get("milestone")).as("%s 의 milestone", task.getKey()).isEqualTo(expected);
        }
    }

    /** 기준선: 필터 없음의 집합은 보관되지 않은 Task 전부(최상위 22 + 하위 2)이고, 보관된 것은 리스트 {@code archived=true} 에만 있다. */
    @Test
    void archivedTasksAppearOnlyInTheArchivedList() {
        assertThat(listAllPages("")).hasSize(24);
        assertThat(listAllPages("archived=true").keySet()).containsExactlyInAnyOrderElementsOf(archived);
        assertThat(timelineTasks("").keySet()).doesNotContainAnyElementsOf(archived);
        assertThat(treeNodes("").keySet()).doesNotContainAnyElementsOf(archived);
    }

    // ── 네 뷰 읽기 ─────────────────────────────────────────────────────────────────

    /** 리스트 전 페이지(size 7 — 페이지 경계를 여러 번 넘긴다) → id → 요약({@code TaskListItem} 에서 필드 값을 뺀 {@code TaskSummary}). */
    private Map<String, Map<String, Object>> listAllPages(String query) {
        Map<String, Map<String, Object>> tasks = new LinkedHashMap<>();
        RegisteredUser viewer = world.viewer1();
        for (int page = 0; ; page++) {
            ApiResponse response = viewer.browser().get(tasksPath(world.p1()) + "?size=7&page=" + page + "&" + query)
                    .expectStatus(200);
            List<Map<String, Object>> items = response.json("$.items");
            for (Map<String, Object> item : items) {
                Map<String, Object> summary = new LinkedHashMap<>(item);
                summary.remove("customFieldValues");
                assertThat(tasks.put((String) item.get("id"), summary)).as("페이지 사이 중복 없음").isNull();
            }
            if (page + 1 >= response.<Integer>json("$.totalPages")) {
                assertThat(tasks).hasSize(response.<Integer>json("$.totalElements"));
                return tasks;
            }
        }
    }

    /** 보드 카드 — 카드는 자기 상태의 열에만, 열 개수 = 카드 수(잘리지 않음), 중복 없음. */
    private Map<String, Map<String, Object>> boardCards(String query, SoftAssertions softly) {
        ApiResponse board = world.viewer1().browser().get(boardPath(world.p1()) + "?" + query).expectStatus(200);
        softly.assertThat(board.<Boolean>json("$.truncated")).isFalse();
        Map<String, Map<String, Object>> cards = new LinkedHashMap<>();
        List<Map<String, Object>> columns = board.json("$.columns");
        for (Map<String, Object> column : columns) {
            String statusId = (String) ((Map<?, ?>) column.get("status")).get("id");
            List<Map<String, Object>> tasks = castList(column.get("tasks"));
            softly.assertThat(column.get("taskCount")).as("[%s] 열 %s 의 개수", query, statusId).isEqualTo(tasks.size());
            for (Map<String, Object> card : tasks) {
                softly.assertThat(card.get("statusId")).as("[%s] 카드는 자기 상태의 열에", query).isEqualTo(statusId);
                softly.assertThat(cards.put((String) card.get("id"), card)).as("[%s] 카드 중복 없음", query).isNull();
            }
        }
        return cards;
    }

    private Map<String, Map<String, Object>> timelineTasks(String query) {
        ApiResponse timeline = world.viewer1().browser().get(timelinePath(world.p1()) + "?" + query).expectStatus(200);
        assertThat(timeline.<Boolean>json("$.truncated")).isFalse();
        Map<String, Map<String, Object>> tasks = new LinkedHashMap<>();
        for (Map<String, Object> task : timeline.<List<Map<String, Object>>>json("$.tasks")) {
            assertThat(tasks.put((String) task.get("id"), task)).as("타임라인 중복 없음").isNull();
        }
        return tasks;
    }

    /**
     * 트리 노드(잘리지 않음, 중복 없음) → id → 노드({@code TaskTreeNode} 에서 필드 값을 뺀 {@code TaskSummary} + {@code matched}) — 리스트
     * 요약과 같은 모양으로 비교한다.
     */
    private Map<String, Map<String, Object>> treeNodes(String query) {
        ApiResponse tree = world.viewer1().browser().get(treePath(world.p1()) + "?" + query).expectStatus(200);
        assertThat(tree.<Boolean>json("$.truncated")).isFalse();
        Map<String, Map<String, Object>> nodes = new LinkedHashMap<>();
        for (Map<String, Object> node : tree.<List<Map<String, Object>>>json("$.nodes")) {
            Map<String, Object> summary = new LinkedHashMap<>(node);
            summary.remove("customFieldValues");
            assertThat(nodes.put((String) node.get("id"), summary)).as("트리 중복 없음").isNull();
        }
        return nodes;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> castList(Object value) {
        return (List<Map<String, Object>>) value;
    }
}
