package com.taskflow.task;

import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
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
 * Task 목록 (계약 {@code listTasks}, AC-081~AC-088·AC-091·AC-341·AC-342, D-011·D-045 P-09·D-048 A-22) — 필터(서로 다르면 AND, 같은
 * 필터 반복은 OR)·정렬(허용 목록, 마지막 키 {@code id})·페이지·{@code q} 이스케이프·지연/마감 임박 표시.
 */
class TaskListIntegrationTest extends IntegrationTest {

    private static final List<String> PRIORITY_RANK = List.of("NONE", "LOW", "MEDIUM", "HIGH", "URGENT");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    /** AC-081: 기본 = 보관 제외·createdAt 내림차순·20개·전체 수, 하위 Task 행에는 부모 제목이 함께. */
    @Test
    @Tag("AC-081")
    void theDefaultPageIsNewestFirstWithoutArchivedTasks() {
        ProjectWorld world = ProjectWorld.create(api, "ldefault");
        RegisteredUser actor = world.pmember1();
        List<String> created = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            created.add(TaskApi.createTask(actor, world.p1(), "Task " + i));
        }
        TaskApi.archive(actor, created.get(3)).expectStatus(200);
        TaskApi.archive(actor, created.get(7)).expectStatus(200);
        String child = TaskApi.createSubtask(actor, world.p1(), created.get(0), "하위");

        ApiResponse page = actor.browser().get(tasksPath(world.p1())).expectStatus(200);
        assertThat(page.jsonMap()).containsEntry("page", 0).containsEntry("size", 20).containsEntry("totalElements", 24)
                .containsEntry("totalPages", 2);
        List<String> ids = page.json("$.items[*].id");
        List<String> expected = new ArrayList<>(created);
        expected.add(child);
        expected.remove(created.get(7));
        expected.remove(created.get(3));
        List<String> newestFirst = expected.reversed();
        assertThat(ids).containsExactlyElementsOf(newestFirst.subList(0, 20));
        assertThat(page.<String>json("$.items[0].parentTask.title")).isEqualTo("Task 0");
        assertThat(page.<List<Object>>json("$.items[0].customFieldValues")).isEmpty();
        assertThat(page.<String>json("$.items[0].project.name")).isNotBlank();
        // WBS-07(D-130): 리스트 정렬(최신 먼저)은 그대로이고 항목마다 골격의 depth·wbsCode·progress — 코드는 보관되지 않은 형제 순(3·7 보관 → 23개
        // 최상위의 마지막 Task 24 는 "23"), 하위는 Task 0 아래 1.1.
        assertThat(page.<Map<String, Object>>json("$.items[0]")).containsEntry("depth", 1).containsEntry("wbsCode", "1.1")
                .containsEntry("progress", null);
        assertThat(page.<Map<String, Object>>json("$.items[1]")).containsEntry("depth", 0).containsEntry("wbsCode", "23")
                .containsEntry("progress", null).containsEntry("subtaskCount", 0);
        ApiResponse second = actor.browser().get(tasksPath(world.p1()) + "?page=1").expectStatus(200);
        assertThat(second.<List<String>>json("$.items[*].id")).containsExactlyElementsOf(newestFirst.subList(20, 24));
    }

    /** AC-082: size 100 까지, 101·0 은 400(size), page -1 은 400(page). */
    @Test
    @Tag("AC-082")
    void pageAndSizeAreBounded() {
        ProjectWorld world = ProjectWorld.create(api, "lsize");
        String path = tasksPath(world.p1());
        assertThat(world.viewer1().browser().get(path + "?size=100").expectStatus(200).<Integer>json("$.size"))
                .isEqualTo(100);
        assertQueryError(world.viewer1().browser().get(path + "?size=101"), "size", "OUT_OF_RANGE");
        assertQueryError(world.viewer1().browser().get(path + "?size=0"), "size", "OUT_OF_RANGE");
        assertQueryError(world.viewer1().browser().get(path + "?page=-1"), "page", "OUT_OF_RANGE");
        assertQueryError(world.viewer1().browser().get(path + "?page=x"), "page", "INVALID_FORMAT");
    }

    /**
     * AC-083: {@code priority,desc → dueDate,asc}(null 은 마지막) → {@code id} 오름차순(마지막 지정 키의 방향). size 2 로 넘겨 본 페이지를
     * 이어 붙이면 한 번에 받은 순서와 같고 빠지거나 겹치지 않는다. 허용 밖 필드·4개 이상은 400.
     */
    @Test
    @Tag("AC-083")
    void sortingIsDeterministicAcrossPages() {
        ProjectWorld world = ProjectWorld.create(api, "lsort");
        RegisteredUser actor = world.pmember1();
        String[][] specs = {
                {"HIGH", "2026-11-05"}, {"HIGH", "2026-11-05"}, {"HIGH", null}, {"LOW", "2026-11-01"},
                {"URGENT", "2026-12-01"}, {"HIGH", "2026-11-01"}, {"NONE", null}, {"LOW", "2026-11-01"}};
        List<Map<String, Object>> tasks = new ArrayList<>();
        for (int i = 0; i < specs.length; i++) {
            Map<String, Object> extra = new HashMap<>();
            extra.put("priority", specs[i][0]);
            if (specs[i][1] != null) {
                extra.put("dueDate", specs[i][1]);
            }
            tasks.add(createTask(actor, world.p1(), "정렬 " + i, extra).jsonMap());
        }
        List<String> expected = tasks.stream()
                .sorted(Comparator.<Map<String, Object>>comparingInt(
                                task -> -PRIORITY_RANK.indexOf((String) task.get("priority")))
                        .thenComparing(task -> (String) task.get("dueDate"),
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(task -> (String) task.get("id")))
                .map(task -> (String) task.get("id"))
                .toList();
        String query = "?sort=priority,desc&sort=dueDate,asc";
        assertThat(actor.browser().get(tasksPath(world.p1()) + query).expectStatus(200)
                .<List<String>>json("$.items[*].id")).containsExactlyElementsOf(expected);
        List<String> paged = new ArrayList<>();
        for (int page = 0; page < 4; page++) {
            paged.addAll(actor.browser().get(tasksPath(world.p1()) + query + "&size=2&page=" + page).expectStatus(200)
                    .<List<String>>json("$.items[*].id"));
        }
        assertThat(paged).containsExactlyElementsOf(expected);

        // title 오름차순 → id, status(position) 정렬도 허용 목록에 있다
        assertThat(actor.browser().get(tasksPath(world.p1()) + "?sort=title,desc").expectStatus(200)
                .<List<String>>json("$.items[*].title")).first().isEqualTo("정렬 7");
        actor.browser().get(tasksPath(world.p1()) + "?sort=status&sort=updatedAt,desc").expectStatus(200);
        assertQueryError(actor.browser().get(tasksPath(world.p1()) + "?sort=description,asc"), "sort", "INVALID_VALUE");
        assertQueryError(actor.browser().get(tasksPath(world.p1()) + "?sort=title,up"), "sort", "INVALID_VALUE");
        assertQueryError(actor.browser().get(tasksPath(world.p1())
                + "?sort=title&sort=priority&sort=dueDate&sort=createdAt"), "sort", "TOO_LONG");
    }

    /** AC-084: (상태가 둘 중 하나) AND HIGH AND (담당 pmember1 또는 manager1). 상태 카테고리 필터도 같은 규칙. */
    @Test
    @Tag("AC-084")
    void differentFiltersAreAndedAndRepeatedValuesAreOred() {
        ProjectWorld world = ProjectWorld.create(api, "lfilter");
        RegisteredUser actor = world.pmember1();
        String todo = statusId(world.p1Id(), "NOT_STARTED");
        String doing = statusId(world.p1Id(), "IN_PROGRESS");
        String done = statusId(world.p1Id(), "DONE");
        String member = actor.id().toString();
        String manager = world.manager1().id().toString();
        String match1 = create(actor, world, "맞음1", todo, "HIGH", member);
        String match2 = create(actor, world, "맞음2", doing, "HIGH", manager);
        create(actor, world, "상태 다름", done, "HIGH", member);
        create(actor, world, "우선순위 다름", todo, "LOW", member);
        create(actor, world, "담당 없음", doing, "HIGH", null);

        String query = "?statusId=" + todo + "&statusId=" + doing + "&priority=HIGH&assigneeId=" + member
                + "&assigneeId=" + manager;
        assertThat(ids(actor, world, query)).containsExactlyInAnyOrder(match1, match2);
        assertThat(ids(actor, world, "?statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS&priority=HIGH"))
                .hasSize(3);
        assertThat(ids(actor, world, "?statusCategory=DONE")).hasSize(1);
        assertThat(ids(actor, world, "?statusId=" + UUID.randomUUID())).as("일치 없음 = 빈 결과(404 아님)").isEmpty();
        assertThat(ids(actor, world, "?assigneeId=" + world.outsider().id())).isEmpty();
        assertThat(ids(actor, world, "?milestoneId=" + UUID.randomUUID())).as("없는 마일스톤 = 빈 결과(404 아님)").isEmpty();
    }

    /** AC-085: dueAfter·dueBefore 는 경계 포함이고 마감일 없는 Task 는 빠진다. */
    @Test
    @Tag("AC-085")
    void dueDateRangeIsInclusiveAndSkipsUndatedTasks() {
        ProjectWorld world = ProjectWorld.create(api, "ldue");
        RegisteredUser actor = world.pmember1();
        for (String due : List.of("2026-10-24", "2026-10-25", "2026-10-31", "2026-11-01")) {
            createTask(actor, world.p1(), due, Map.of("dueDate", due));
        }
        createTask(actor, world.p1(), "마감 없음", Map.of());
        assertThat(titles(actor, world, "?dueAfter=2026-10-25&dueBefore=2026-10-31"))
                .containsExactlyInAnyOrder("2026-10-25", "2026-10-31");
        assertThat(titles(actor, world, "?dueBefore=2026-10-24")).containsExactly("2026-10-24");
        assertThat(titles(actor, world, "?dueAfter=2026-11-01")).containsExactly("2026-11-01");
        assertQueryError(actor.browser().get(tasksPath(world.p1()) + "?dueBefore=2026-02-30"), "dueBefore",
                "INVALID_FORMAT");
        assertQueryError(actor.browser().get(tasksPath(world.p1()) + "?dueAfter=yesterday"), "dueAfter",
                "INVALID_FORMAT");
    }

    /** AC-086: q 는 제목 부분 일치·대소문자 무시, 101자 400. {@code % _ \} 는 글자 그대로(이스케이프 — 스키마 명세 §5). */
    @Test
    @Tag("AC-086")
    void searchMatchesTitlesCaseInsensitivelyAndEscapesWildcards() {
        ProjectWorld world = ProjectWorld.create(api, "lsearch");
        RegisteredUser actor = world.pmember1();
        for (String title : List.of("주간 보고서 작성", "Weekly Report", "회의", "100% 완료", "1000 완료", "a_b", "ab",
                "C:\\temp")) {
            TaskApi.createTask(actor, world.p1(), title);
        }
        assertThat(titles(actor, world, "?q=보고서")).containsExactly("주간 보고서 작성");
        assertThat(titles(actor, world, "?q=REPORT")).containsExactly("Weekly Report");
        assertThat(titles(actor, world, "?q=100%")).containsExactly("100% 완료"); // 요청 빌더가 % 를 인코딩한다
        assertThat(titles(actor, world, "?q=_")).containsExactly("a_b");
        assertThat(titles(actor, world, "?q=\\")).containsExactly("C:\\temp");
        assertQueryError(actor.browser().get(tasksPath(world.p1()) + "?q=" + "가".repeat(101)), "q", "TOO_LONG");
        assertQueryError(actor.browser().get(tasksPath(world.p1()) + "?q="), "q", "TOO_SHORT");
    }

    /** AC-088 · AC-091: archived=true 는 보관된 것만(다른 필터와 AND), unassigned 는 담당자 차원의 OR. */
    @Test
    @Tag("AC-091")
    void archivedAndUnassignedFilters() {
        ProjectWorld world = ProjectWorld.create(api, "lunassigned");
        RegisteredUser actor = world.pmember1();
        String member = actor.id().toString();
        String ta = createTask(actor, world.p1(), "Ta", Map.of("assigneeId", member)).json("$.id");
        String tb = TaskApi.createTask(actor, world.p1(), "Tb");
        String tc = createTask(actor, world.p1(), "Tc", Map.of("assigneeId", world.manager1().id().toString()))
                .json("$.id");
        assertThat(ids(actor, world, "?unassigned=true")).containsExactly(tb);
        assertThat(ids(actor, world, "?assigneeId=" + member + "&unassigned=true")).containsExactlyInAnyOrder(ta, tb);
        assertThat(ids(actor, world, "?assigneeId=" + member)).containsExactly(ta);
        assertThat(ids(actor, world, "?unassigned=true&priority=HIGH")).isEmpty();
        assertThat(ids(actor, world, "?unassigned=false")).containsExactlyInAnyOrder(ta, tb, tc);

        String archivedHigh = createTask(actor, world.p1(), "보관 HIGH", Map.of("priority", "HIGH")).json("$.id");
        String archivedLow = TaskApi.createTask(actor, world.p1(), "보관 NONE");
        TaskApi.archive(actor, archivedHigh).expectStatus(200);
        TaskApi.archive(actor, archivedLow).expectStatus(200);
        assertThat(ids(actor, world, "?archived=true")).containsExactlyInAnyOrder(archivedHigh, archivedLow);
        assertThat(ids(actor, world, "?archived=true&priority=HIGH")).containsExactly(archivedHigh);
        assertThat(ids(actor, world, "")).doesNotContain(archivedHigh, archivedLow);
    }

    /** 반복 쿼리 파라미터의 형식·중복·개수(계약 schema — uniqueItems·maxItems·format) — 400, field = 파라미터 이름. */
    @Test
    void filterParametersAreValidatedStrictly() {
        ProjectWorld world = ProjectWorld.create(api, "lparams");
        String path = tasksPath(world.p1());
        RegisteredUser viewer = world.viewer1();
        String id = UUID.randomUUID().toString();
        assertQueryError(viewer.browser().get(path + "?statusId=nope"), "statusId", "INVALID_FORMAT");
        assertQueryError(viewer.browser().get(path + "?statusId=" + id + "&statusId=" + id.toUpperCase()), "statusId",
                "DUPLICATE");
        assertQueryError(viewer.browser().get(path + "?assigneeId=" + id + "," + UUID.randomUUID()), "assigneeId",
                "INVALID_FORMAT");
        assertQueryError(viewer.browser().get(path + "?statusCategory=FINISHED"), "statusCategory", "INVALID_VALUE");
        assertQueryError(viewer.browser().get(path + "?priority=HIGH&priority=HIGH"), "priority", "DUPLICATE");
        assertQueryError(viewer.browser().get(path + "?unassigned=maybe"), "unassigned", "INVALID_FORMAT");
        assertQueryError(viewer.browser().get(path + "?archived=2"), "archived", "INVALID_FORMAT");
        assertQueryError(viewer.browser().get(path + "?milestoneId=1-2-3-4-5"), "milestoneId", "INVALID_FORMAT");
        StringBuilder many = new StringBuilder("?");
        for (int i = 0; i < 51; i++) {
            many.append("statusId=").append(UUID.randomUUID()).append('&');
        }
        assertQueryError(viewer.browser().get(path + many), "statusId", "TOO_LONG");
    }

    /** AC-341·AC-342: 다른 워크스페이스·같은 워크스페이스 비구성원 모두 404(없는 프로젝트와 같은 본문), VIEWER 200, 익명 401. */
    @Test
    @Tag("AC-342")
    void onlyProjectReadersCanList() {
        ProjectWorld world = ProjectWorld.create(api, "lperm");
        TaskApi.createTask(world.pmember1(), world.p1(), "비밀 제목");
        ApiResponse absent = world.outsider().browser().get(tasksPath(UUID.randomUUID().toString()))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        for (RegisteredUser stranger : List.of(world.outsider(), world.wsmember2())) {
            ApiResponse hidden = stranger.browser().get(tasksPath(world.p1())).expectProblem(404, "RESOURCE_NOT_FOUND");
            assertThat(hidden.problemWithoutTraceAndInstance()).isEqualTo(absent.problemWithoutTraceAndInstance());
            assertThat(hidden.body()).doesNotContain("비밀 제목");
        }
        assertThat(world.viewer1().browser().get(tasksPath(world.p1())).expectStatus(200)
                .<Integer>json("$.totalElements")).isEqualTo(1);
        assertThat(world.owner1().browser().get(tasksPath(world.p1())).expectStatus(200)
                .<Integer>json("$.totalElements")).as("암묵적 MANAGER").isEqualTo(1);
        api.anonymous().get(tasksPath(world.p1())).expectProblem(401, "AUTHENTICATION_REQUIRED");
        world.viewer1().browser().get("/api/v1/projects/nope/tasks").expectProblem(404, "RESOURCE_NOT_FOUND");
    }

    /**
     * 지연·마감 임박(D-026a — 사용자 시간대 Asia/Seoul 기준 오늘): 지연 = 마감 < 오늘, 임박 = 오늘 ≤ 마감 ≤ 오늘+3, 둘 다 DONE·CANCELLED
     * 제외, 동시에 참이 되지 않는다.
     */
    @Test
    void overdueAndDueSoonUseTheViewersToday() {
        ProjectWorld world = ProjectWorld.create(api, "lsoon");
        RegisteredUser actor = world.pmember1();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        String done = statusId(world.p1Id(), "DONE");
        Map<String, String> tasks = Map.of(
                "어제", TaskApi.createTask(actor, world.p1(), "어제", Map.of("dueDate", today.minusDays(1).toString()))
                        .json("$.id"),
                "오늘", createTask(actor, world.p1(), "오늘", Map.of("dueDate", today.toString())).json("$.id"),
                "사흘 뒤", createTask(actor, world.p1(), "사흘 뒤", Map.of("dueDate", today.plusDays(3).toString()))
                        .json("$.id"),
                "나흘 뒤", createTask(actor, world.p1(), "나흘 뒤", Map.of("dueDate", today.plusDays(4).toString()))
                        .json("$.id"),
                "끝난 어제", createTask(actor, world.p1(), "끝난 어제", Map.of("dueDate", today.minusDays(1).toString(),
                        "statusId", done)).json("$.id"));
        List<Map<String, Object>> items = actor.browser().get(tasksPath(world.p1())).expectStatus(200).json("$.items");
        Map<String, List<Object>> flags = new HashMap<>();
        for (Map<String, Object> item : items) {
            flags.put((String) item.get("title"), List.of(item.get("overdue"), item.get("dueSoon")));
        }
        assertThat(flags).containsEntry("어제", List.of(true, false)).containsEntry("오늘", List.of(false, true))
                .containsEntry("사흘 뒤", List.of(false, true)).containsEntry("나흘 뒤", List.of(false, false))
                .containsEntry("끝난 어제", List.of(false, false));
        assertThat(TaskApi.get(actor, tasks.get("어제")).<Boolean>json("$.overdue")).isTrue();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private String create(RegisteredUser actor, ProjectWorld world, String title, String statusId, String priority,
            String assignee) {
        Map<String, Object> extra = new HashMap<>();
        extra.put("statusId", statusId);
        extra.put("priority", priority);
        if (assignee != null) {
            extra.put("assigneeId", assignee);
        }
        return createTask(actor, world.p1(), title, extra).json("$.id");
    }

    private List<String> ids(RegisteredUser viewer, ProjectWorld world, String query) {
        return viewer.browser().get(tasksPath(world.p1()) + query).expectStatus(200).json("$.items[*].id");
    }

    private List<String> titles(RegisteredUser viewer, ProjectWorld world, String query) {
        return viewer.browser().get(tasksPath(world.p1()) + query).expectStatus(200).json("$.items[*].title");
    }

    private String statusId(UUID projectId, String category) {
        return jdbc.sql("SELECT id FROM workflow_statuses WHERE project_id = :p AND category = :c")
                .param("p", projectId).param("c", category).query(UUID.class).single().toString();
    }

    private static void assertQueryError(ApiResponse response, String field, String code) {
        TaskCreateIntegrationTest.assertField(response, field, code);
    }

    /**
     * WBS-08 (D-131): {@code rootTaskId} = 그 Task 와 하위 트리(보관된 자식 빼고), {@code leafOnly=true} = 보관되지 않은 자식이 없는 Task
     * (유일한 자식이 보관된 부모도 잎). 둘을 함께 걸면 하위 트리의 잎. 없는·다른 프로젝트 ID 는 빈 페이지(개수 0), 보관 범위
     * ({@code archived=true})와 함께면 골격이 보관되지 않은 트리라 빈 페이지. 필터로 걸러도 항목의 깊이·코드는 트리의 값이다.
     */
    @Test
    @Tag("AC-386")
    void rootTaskIdAndLeafOnlyFilterTheList() {
        ProjectWorld world = ProjectWorld.create(api, "lsroot");
        RegisteredUser actor = world.pmember1();
        String a = createTask(actor, world.p1(), "A");
        String a1 = TaskApi.createSubtask(actor, world.p1(), a, "A1");
        String a1a = TaskApi.createSubtask(actor, world.p1(), a1, "A1a");
        String a1gone = TaskApi.createSubtask(actor, world.p1(), a1, "A1 보관");
        String b = createTask(actor, world.p1(), "B");
        String bGone = TaskApi.createSubtask(actor, world.p1(), b, "B 보관");
        TaskApi.archive(actor, a1gone).expectStatus(200);
        TaskApi.archive(actor, bGone).expectStatus(200);
        String base = tasksPath(world.p1()) + "?size=100&sort=title,asc";

        ApiResponse subtree = actor.browser().get(base + "&rootTaskId=" + a1).expectStatus(200);
        assertThat(subtree.<List<String>>json("$.items[*].id")).containsExactly(a1, a1a);
        assertThat(subtree.<List<String>>json("$.items[*].wbsCode")).containsExactly("1.1", "1.1.1");
        assertThat(actor.browser().get(base + "&leafOnly=true").expectStatus(200).<List<String>>json("$.items[*].id"))
                .containsExactly(a1a, b);
        assertThat(actor.browser().get(base + "&rootTaskId=" + a + "&leafOnly=true").expectStatus(200)
                .<List<String>>json("$.items[*].id")).containsExactly(a1a);
        assertThat(actor.browser().get(base + "&leafOnly=false").expectStatus(200).<Integer>json("$.totalElements"))
                .isEqualTo(4);
        for (String empty : List.of(UUID.randomUUID().toString(), a1gone)) {
            ApiResponse none = actor.browser().get(base + "&rootTaskId=" + empty).expectStatus(200);
            assertThat(none.<List<Object>>json("$.items")).isEmpty();
            assertThat(none.<Integer>json("$.totalElements")).isZero();
        }
        assertThat(actor.browser().get(base + "&archived=true&rootTaskId=" + a).expectStatus(200)
                .<List<Object>>json("$.items")).as("골격은 보관되지 않은 트리").isEmpty();
        assertThat(actor.browser().get(base + "&archived=true&leafOnly=true").expectStatus(200)
                .<List<String>>json("$.items[*].id")).as("보관된 잎").containsExactlyInAnyOrder(a1gone, bGone);
    }
}
