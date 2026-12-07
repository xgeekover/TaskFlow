package com.taskflow.task;

import static com.taskflow.support.api.TaskApi.boardPath;
import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static com.taskflow.support.api.WorkflowApi.archiveStatus;
import static com.taskflow.support.api.WorkflowApi.createStatus;
import static com.taskflow.support.api.WorkflowApi.replaceTransitions;
import static com.taskflow.support.api.WorkflowApi.statusId;
import static com.taskflow.support.api.WorkflowApi.transition;
import static com.taskflow.support.api.WorkflowApi.updateStatus;
import static com.taskflow.task.TaskDependencyIntegrationTest.assertField;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 칸반 보드 (계약 {@code getBoard}, D-011·D-015·D-016·D-018·D-057, FR-061~FR-068, AC-061·AC-062·AC-068 일부·AC-070, 테스트 전략 §13.6
 * "보드"·M-38). 열 = 활성 상태({@code position} → {@code id}), 카드 = 보관되지 않은 Task(하위 Task 포함), 필터는 리스트와 같은 의미, 열 안
 * 정렬은 {@code BoardSort}(기본 우선순위 높은 순 → 마감일 빠른 순(없음은 뒤) → 생성 순 → {@code id}). 응답 상한은
 * {@code TaskViewLimitIntegrationTest}.
 */
class TaskBoardIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    /**
     * AC-061: 활성 상태 4개(+보관 상태 1개), 활성 Task 5개, 보관 Task 1개 → 열 4개가 {@code position} 순(보관 상태 열 없음), 카드 합계 5,
     * 열별 {@code taskCount} = 카드 수, 기본 상태 열만 {@code isDefault}. 상태를 옮기면 열 순서가 따라간다.
     */
    @Test
    @Tag("AC-061")
    void columnsAreTheActiveStatusesInPositionOrder() {
        ProjectWorld world = ProjectWorld.create(api, "bdcols");
        RegisteredUser actor = world.pmember1();
        String toDo = statusId(world.manager1(), world.p1(), "To Do");
        String inProgress = statusId(world.manager1(), world.p1(), "In Progress");
        String done = statusId(world.manager1(), world.p1(), "Done");
        String cancelled = statusId(world.manager1(), world.p1(), "Cancelled");
        String retired = createStatus(world.manager1(), world.p1(), "IN_PROGRESS", "은퇴");
        archiveStatus(world.manager1(), world.p1(), retired, null).expectStatus(200);
        createTask(actor, world.p1(), "할 일 1");
        createTask(actor, world.p1(), "할 일 2");
        createTask(actor, world.p1(), "진행 1", Map.of("statusId", inProgress));
        createTask(actor, world.p1(), "완료 1", Map.of("statusId", done));
        createTask(actor, world.p1(), "취소 1", Map.of("statusId", cancelled));
        TaskApi.archive(actor, createTask(actor, world.p1(), "보관")).expectStatus(200);

        ApiResponse board = TaskApi.board(world.viewer1(), world.p1());
        assertThat(board.<String>json("$.projectId")).isEqualTo(world.p1());
        assertThat(board.<List<String>>json("$.columns[*].status.id")).containsExactly(toDo, inProgress, done, cancelled);
        assertThat(board.<List<Integer>>json("$.columns[*].taskCount")).containsExactly(2, 1, 1, 1);
        assertThat(board.<List<List<Object>>>json("$.columns[*].tasks").stream().map(List::size).toList())
                .containsExactly(2, 1, 1, 1);
        assertThat(board.<List<Boolean>>json("$.columns[*].isDefault")).containsExactly(true, false, false, false);
        assertThat(board.<List<String>>json("$.columns[*].tasks[*].title")).doesNotContain("보관").hasSize(5);
        assertThat(board.<Boolean>json("$.truncated")).isFalse();
        assertThat(board.<Map<String, Object>>json("$.columns[0].status")).containsEntry("nameEn", "To Do")
                .containsEntry("category", "NOT_STARTED").containsKey("color");

        updateStatus(world.manager1(), world.p1(), done, Map.of("position", 0)).expectStatus(200);
        assertThat(TaskApi.board(world.viewer1(), world.p1()).<List<String>>json("$.columns[*].status.id"))
                .containsExactly(done, toDo, inProgress, cancelled);
    }

    /** AC-062: 한 열 안 기본 순서 — (URGENT,10-27,먼저) → (URGENT,10-27,나중) → (URGENT,마감 없음) → (LOW,10-26). */
    @Test
    @Tag("AC-062")
    void cardsAreOrderedByPriorityThenDueDateThenCreation() {
        ProjectWorld world = ProjectWorld.create(api, "bdorder");
        RegisteredUser actor = world.pmember1();
        createTask(actor, world.p1(), "URGENT 없음", Map.of("priority", "URGENT"));
        createTask(actor, world.p1(), "URGENT 10-27 먼저", Map.of("priority", "URGENT", "dueDate", "2026-10-27"));
        createTask(actor, world.p1(), "LOW 10-26", Map.of("priority", "LOW", "dueDate", "2026-10-26"));
        createTask(actor, world.p1(), "URGENT 10-27 나중", Map.of("priority", "URGENT", "dueDate", "2026-10-27"));

        assertThat(TaskApi.board(actor, world.p1()).<List<String>>json("$.columns[0].tasks[*].title")).containsExactly(
                "URGENT 10-27 먼저", "URGENT 10-27 나중", "URGENT 없음", "LOW 10-26");
    }

    /**
     * {@code sort} 를 주면 기본 정렬 대신 그것 → 마지막 키 {@code id}(마지막 정렬 키의 방향 — D-048 A-22). 날짜의 null 은 방향과 관계없이
     * 마지막. 허용 목록 밖({@code status} 포함 — 열이 상태다)·형식 밖은 400 {@code INVALID_VALUE}, 4개 이상은 {@code TOO_LONG}.
     */
    @Test
    void aChosenSortReplacesTheDefaultAndEndsWithTheId() {
        ProjectWorld world = ProjectWorld.create(api, "bdsort");
        RegisteredUser actor = world.pmember1();
        String same1 = createTask(actor, world.p1(), "같음");
        String same2 = createTask(actor, world.p1(), "같음");
        createTask(actor, world.p1(), "가", Map.of("dueDate", "2026-11-02", "priority", "LOW"));
        createTask(actor, world.p1(), "하", Map.of("dueDate", "2026-11-01", "priority", "URGENT"));
        String path = boardPath(world.p1());

        assertThat(titles(actor, path + "?sort=title,asc")).containsExactly("가", "같음", "같음", "하");
        assertThat(ids(actor, path + "?sort=title,asc")).containsSubsequence(same1, same2);
        assertThat(ids(actor, path + "?sort=title,desc")).as("id 는 마지막 키의 방향").containsSubsequence(same2, same1);
        assertThat(titles(actor, path + "?sort=dueDate,desc")).as("null 은 방향과 관계없이 마지막")
                .containsExactly("가", "하", "같음", "같음");
        assertThat(titles(actor, path + "?sort=priority")).as("방향 생략 = asc").startsWith("같음", "같음", "가")
                .endsWith("하");

        assertField(actor.browser().get(path + "?sort=status"), "sort", "INVALID_VALUE");
        assertField(actor.browser().get(path + "?sort=title,up"), "sort", "INVALID_VALUE");
        assertField(actor.browser().get(path + "?sort=title&sort=priority&sort=dueDate&sort=createdAt"), "sort",
                "TOO_LONG");
    }

    /**
     * AC-070·뷰 간 일관성: 담당자·미배정·우선순위·검색어 필터는 리스트와 같은 의미다 — 같은 쿼리의 카드 집합 = 리스트 결과, 열
     * {@code taskCount} 도 필터 기준. 마일스톤 필터는 마일스톤 연결 전이라 빈 결과(D-057). 쿼리 형식 오류는 리스트와 같은 400.
     */
    @Test
    @Tag("AC-070")
    void filtersMeanTheSameAsInTheList() {
        ProjectWorld world = ProjectWorld.create(api, "bdfilter");
        RegisteredUser actor = world.pmember1();
        String inProgress = statusId(world.manager1(), world.p1(), "In Progress");
        String ta = createTask(actor, world.p1(), "보고서 A", Map.of("assigneeId", actor.id().toString(),
                "priority", "HIGH")).json("$.id");
        createTask(actor, world.p1(), "회의 B", Map.of("statusId", inProgress));
        createTask(actor, world.p1(), "보고서 C", Map.of("assigneeId", world.manager1().id().toString(),
                "priority", "URGENT", "statusId", inProgress));
        createSubtask(actor, world.p1(), ta, "보고서 하위 D");
        String me = actor.id().toString();

        for (String query : List.of("", "assigneeId=" + me, "unassigned=true", "assigneeId=" + me + "&unassigned=true",
                "priority=HIGH&priority=URGENT", "q=보고서", "q=REPORT", "unassigned=true&priority=HIGH",
                "assigneeId=" + world.manager1().id() + "&q=보고서")) {
            List<String> list = actor.browser().get(tasksPath(world.p1()) + "?size=100&" + query).expectStatus(200)
                    .json("$.items[*].id");
            ApiResponse board = actor.browser().get(boardPath(world.p1()) + "?" + query).expectStatus(200);
            assertThat(board.<List<String>>json("$.columns[*].tasks[*].id")).as("필터 [%s]", query)
                    .containsExactlyInAnyOrderElementsOf(list);
            assertThat(board.<List<Integer>>json("$.columns[*].taskCount").stream().mapToInt(Integer::intValue).sum())
                    .as("필터 [%s] 의 열 개수 합", query).isEqualTo(list.size());
        }
        ApiResponse byMilestone = actor.browser().get(boardPath(world.p1()) + "?milestoneId=" + UUID.randomUUID())
                .expectStatus(200);
        assertThat(byMilestone.<List<Object>>json("$.columns[*].tasks[*]")).isEmpty();
        assertThat(byMilestone.<List<Integer>>json("$.columns[*].taskCount")).containsOnly(0);

        String path = boardPath(world.p1());
        assertField(actor.browser().get(path + "?assigneeId=nope"), "assigneeId", "INVALID_FORMAT");
        assertField(actor.browser().get(path + "?assigneeId=" + me + "&assigneeId=" + me), "assigneeId", "DUPLICATE");
        assertField(actor.browser().get(path + "?priority=HUGE"), "priority", "INVALID_VALUE");
        assertField(actor.browser().get(path + "?priority=LOW&priority=LOW"), "priority", "DUPLICATE");
        assertField(actor.browser().get(path + "?unassigned=maybe"), "unassigned", "INVALID_FORMAT");
        assertField(actor.browser().get(path + "?milestoneId=1-2-3"), "milestoneId", "INVALID_FORMAT");
        assertField(actor.browser().get(path + "?q="), "q", "TOO_SHORT");
        assertField(actor.browser().get(path + "?q=" + "가".repeat(101)), "q", "TOO_LONG");
    }

    /**
     * 하위 Task 도 카드다 — 자기 상태 열에 부모 요약({@code parentTask})과 함께, 부모 카드의 {@code subtaskCount} 는 보관되지 않은 하위 수.
     * WBS-07: 카드의 {@code depth}·{@code wbsCode}·{@code progress}.
     */
    @Test
    void subtasksAreCardsInTheirOwnColumns() {
        ProjectWorld world = ProjectWorld.create(api, "bdsub");
        RegisteredUser actor = world.pmember1();
        String inProgress = statusId(world.manager1(), world.p1(), "In Progress");
        String parent = createTask(actor, world.p1(), "부모");
        String child = createSubtask(actor, world.p1(), parent, "하위");
        TaskApi.archive(actor, createSubtask(actor, world.p1(), parent, "보관된 하위")).expectStatus(200);
        TaskApi.changeStatus(actor, child, inProgress).expectStatus(200);

        ApiResponse board = TaskApi.board(actor, world.p1());
        assertThat(board.<List<Map<String, Object>>>json("$.columns[1].tasks")).singleElement().satisfies(card -> {
            assertThat(card).containsEntry("id", child).containsEntry("parentTaskId", parent)
                    .containsEntry("subtaskCount", 0);
            assertThat((Map<String, Object>) card.get("parentTask")).containsEntry("id", parent)
                    .containsEntry("title", "부모").containsEntry("archived", false);
        });
        assertThat(board.<List<Integer>>json("$.columns[0].tasks[?(@.id == '" + parent + "')].subtaskCount"))
                .containsExactly(1);
        // WBS-07(D-130): 카드마다 골격에서 채운 depth·wbsCode·progress — 보관된 하위는 형제 순번에 들지 않고(하위가 1.1) 진척에서도 빠진다.
        assertThat(board.<Map<String, Object>>json("$.columns[1].tasks[0]")).containsEntry("depth", 1)
                .containsEntry("wbsCode", "1.1").containsEntry("progress", null);
        assertThat(board.<List<Map<String, Object>>>json("$.columns[0].tasks[?(@.id == '" + parent + "')]")).singleElement()
                .satisfies(card -> assertThat(card).containsEntry("depth", 0).containsEntry("wbsCode", "1")
                        .containsEntry("progress", Map.of("done", 0, "total", 1)));
    }

    /** 전환 규칙이 함께 온다 — 기본은 강제 안 함·빈 목록, 교체하면 {@code enforceTransitions=true} 와 허용 전환({@code (from, to)} 순). */
    @Test
    void theBoardCarriesTheTransitionRules() {
        ProjectWorld world = ProjectWorld.create(api, "bdtrans");
        String toDo = statusId(world.manager1(), world.p1(), "To Do");
        String inProgress = statusId(world.manager1(), world.p1(), "In Progress");
        String done = statusId(world.manager1(), world.p1(), "Done");
        ApiResponse initial = TaskApi.board(world.viewer1(), world.p1());
        assertThat(initial.<Boolean>json("$.enforceTransitions")).isFalse();
        assertThat(initial.<List<Object>>json("$.transitions")).isEmpty();

        replaceTransitions(world.manager1(), world.p1(), true,
                List.of(transition(inProgress, done), transition(toDo, inProgress))).expectStatus(200);
        ApiResponse board = TaskApi.board(world.viewer1(), world.p1());
        assertThat(board.<Boolean>json("$.enforceTransitions")).isTrue();
        List<Map<String, Object>> rules = WorkflowApi.transitions(world.viewer1(), world.p1()).json("$.transitions");
        assertThat(rules).hasSize(2);
        assertThat(board.<List<Map<String, Object>>>json("$.transitions")).as("getWorkflowTransitions 와 같은 목록·순서")
                .isEqualTo(rules);
    }

    /**
     * M-38: 프로젝트를 읽을 수 있으면 200(VIEWER·워크스페이스 ADMIN 포함, 보관된 프로젝트도), 비구성원·다른 워크스페이스는 없는 프로젝트와
     * 같은 404, 세션 없음 401.
     */
    @Test
    @Tag("M-38")
    void anyoneWhoCanReadTheProjectSeesTheBoard() {
        ProjectWorld world = ProjectWorld.create(api, "bdauth");
        createTask(world.pmember1(), world.p1(), "카드");
        Map<String, Object> missing = world.wsmember2().browser().get(boardPath(UUID.randomUUID().toString()))
                .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();

        for (RegisteredUser reader : List.of(world.viewer1(), world.pmember1(), world.manager1(), world.admin1(),
                world.owner1())) {
            assertThat(TaskApi.board(reader, world.p1()).<List<Object>>json("$.columns[*].tasks[*]")).hasSize(1);
        }
        for (RegisteredUser stranger : List.of(world.wsmember2(), world.outsider())) {
            assertThat(stranger.browser().get(boardPath(world.p1())).expectProblem(404, "RESOURCE_NOT_FOUND")
                    .problemWithoutTraceAndInstance()).isEqualTo(missing);
        }
        api.anonymous().get(boardPath(world.p1())).expectProblem(401, "AUTHENTICATION_REQUIRED");
        world.viewer1().browser().get(boardPath("not-a-uuid")).expectProblem(404, "RESOURCE_NOT_FOUND");

        long version = ProjectWorld.projectVersion(world.manager1(), world.p1());
        world.manager1().browser().post("/api/v1/projects/" + world.p1() + "/archive", Map.of("version", version))
                .expectStatus(200);
        assertThat(TaskApi.board(world.viewer1(), world.p1()).<List<Object>>json("$.columns[*].tasks[*]"))
                .as("보관된 프로젝트는 읽기 전용으로 보인다").hasSize(1);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private static List<String> titles(RegisteredUser viewer, String path) {
        return viewer.browser().get(path).expectStatus(200).json("$.columns[0].tasks[*].title");
    }

    private static List<String> ids(RegisteredUser viewer, String path) {
        return viewer.browser().get(path).expectStatus(200).json("$.columns[0].tasks[*].id");
    }

    /**
     * WBS-08 (D-131): 보드의 {@code rootTaskId}·{@code leafOnly} 는 리스트와 같은 Task 집합이고 열의 {@code taskCount} 도 그 조건으로
     * 센다. 없는 ID 는 빈 보드(열은 그대로, 개수 0).
     */
    @Test
    @Tag("AC-386")
    void rootTaskIdAndLeafOnlyMeanTheSameAsInTheList() {
        ProjectWorld world = ProjectWorld.create(api, "bdroot");
        RegisteredUser actor = world.pmember1();
        String a = createTask(actor, world.p1(), "A");
        String a1 = createSubtask(actor, world.p1(), a, "A1");
        createSubtask(actor, world.p1(), a1, "A1a");
        createTask(actor, world.p1(), "B");
        for (String query : List.of("rootTaskId=" + a1, "leafOnly=true", "rootTaskId=" + a + "&leafOnly=true",
                "leafOnly=false", "rootTaskId=" + UUID.randomUUID())) {
            List<String> list = actor.browser().get(tasksPath(world.p1()) + "?size=100&" + query).expectStatus(200)
                    .json("$.items[*].id");
            ApiResponse board = actor.browser().get(boardPath(world.p1()) + "?" + query).expectStatus(200);
            assertThat(board.<List<String>>json("$.columns[*].tasks[*].id")).as("보드 [%s]", query)
                    .containsExactlyInAnyOrderElementsOf(list);
            assertThat(board.<List<Integer>>json("$.columns[*].taskCount").stream().mapToInt(Integer::intValue).sum())
                    .as("열 개수 [%s]", query).isEqualTo(list.size());
        }
    }
}
