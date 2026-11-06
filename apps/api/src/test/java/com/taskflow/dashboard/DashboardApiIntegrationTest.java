package com.taskflow.dashboard;

import static com.taskflow.support.api.DashboardApi.MY_TASKS;
import static com.taskflow.support.api.DashboardApi.OVERDUE;
import static com.taskflow.support.api.DashboardApi.OVERVIEW;
import static com.taskflow.support.api.DashboardApi.itemIds;
import static com.taskflow.support.api.DashboardApi.projectDashboardPath;
import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.DashboardApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 대시보드 4 오퍼레이션의 요청 규칙 (계약 {@code getDashboardOverview}·{@code listMyTasks}·{@code listOverdueTasks}·
 * {@code getProjectDashboard}, README §3·§4, D-081): 필터({@code statusCategory} 반복 OR·{@code dueBefore}·{@code dueAfter}·{@code dueSoon}·
 * {@code assigneeId})·정렬(기본·허용 목록·최대 개수)·페이지·범위 파라미터 404(없는 ID 와 같은 본문)·형식 400(범위 404 보다 먼저)·인증 401.
 * 집계 수치의 정확성은 {@link DashboardAggregationIntegrationTest}(고정 시계 오라클).
 *
 * <p>공용 컨텍스트(실제 시계)라 "오늘"은 서버가 준 {@code today}(요청자 시간대 — 기본 서울)로 정하고, 마감일은 경계에서 떨어뜨린다(오늘 − 3,
 * + 1, + 2, + 20) — 측정 중 날짜가 바뀌어도 판정이 같다. {@code dueBefore}·{@code dueAfter} 는 날짜 그대로라 오늘과 무관하다.
 */
@Tag("D-081")
class DashboardApiIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    @Test
    void everyOperationNeedsASession() {
        Client anonymous = api.anonymous();
        for (String path : List.of(OVERVIEW, MY_TASKS, OVERDUE, projectDashboardPath(UUID.randomUUID().toString()))) {
            anonymous.get(path).expectProblem(401, "AUTHENTICATION_REQUIRED");
        }
    }

    // ── 내 업무 ─────────────────────────────────────────────────────────────────────

    @Test
    void myTasksFiltersSortsAndPages() {
        MyTasksWorld w = myTasksWorld();
        RegisteredUser me = w.me();
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(ids(me, MY_TASKS + "?size=100")).as("기본 — dueDate,asc(없음은 뒤) → priority,desc → id(desc)")
                .containsExactly(w.m1(), w.m3(), w.m2(), w.m4(), w.m6(), w.m8(), w.m5());
        softly.assertThat(ids(me, MY_TASKS + "?statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS"))
                .as("카테고리 반복 = OR").containsExactly(w.m1(), w.m3(), w.m2(), w.m8(), w.m5());
        softly.assertThat(ids(me, MY_TASKS + "?dueBefore=" + w.today().plusDays(1)))
                .as("dueBefore 경계 포함·마감 없음 제외").containsExactly(w.m1(), w.m3(), w.m2());
        softly.assertThat(ids(me, MY_TASKS + "?dueAfter=" + w.today().plusDays(1)))
                .as("dueAfter 경계 포함·마감 없음 제외").containsExactly(w.m3(), w.m2(), w.m4(), w.m6());
        softly.assertThat(ids(me, MY_TASKS + "?dueAfter=" + w.today().plusDays(1) + "&dueBefore="
                + w.today().plusDays(2))).containsExactly(w.m3(), w.m2(), w.m4());
        softly.assertThat(ids(me, MY_TASKS + "?dueSoon=true")).as("마감 임박 — 끝나지 않은 것만")
                .containsExactly(w.m3(), w.m2());
        softly.assertThat(ids(me, MY_TASKS + "?workspaceId=" + w.workspace() + "&size=100")).as("팀 워크스페이스로 좁힘")
                .containsExactly(w.m1(), w.m3(), w.m2(), w.m4(), w.m6(), w.m8());
        softly.assertThat(ids(me, MY_TASKS + "?workspaceId=" + me.personalWorkspaceId())).as("개인 워크스페이스 — 개인 Todo")
                .containsExactly(w.m5());
        softly.assertThat(ids(me, MY_TASKS + "?projectId=" + w.pb())).containsExactly(w.m3(), w.m4());
        softly.assertThat(ids(me, MY_TASKS + "?projectId=" + w.pb() + "&workspaceId=" + me.personalWorkspaceId()))
                .as("범위 교집합이 비면 빈 결과(200)").isEmpty();

        softly.assertThat(ids(me, MY_TASKS + "?sort=title&size=100")).as("title → id")
                .containsExactly(w.m1(), w.m2(), w.m3(), w.m4(), w.m5(), w.m6(), w.m8());
        softly.assertThat(ids(me, MY_TASKS + "?sort=priority,desc&sort=title&size=100"))
                .containsExactly(w.m3(), w.m1(), w.m5(), w.m8(), w.m2(), w.m4(), w.m6());
        softly.assertThat(ids(me, MY_TASKS + "?sort=dueDate,desc&size=100")).as("날짜 null 은 방향과 관계없이 마지막, id 는 desc")
                .containsExactly(w.m6(), w.m4(), w.m3(), w.m2(), w.m1(), w.m8(), w.m5());
        softly.assertThat(ids(me, MY_TASKS + "?sort=createdAt,desc&sort=dueDate&sort=title&size=100"))
                .as("정렬 키 3개까지").hasSize(7);

        ApiResponse first = DashboardApi.myTasks(me, "?size=3");
        softly.assertThat(itemIds(first)).containsExactly(w.m1(), w.m3(), w.m2());
        softly.assertThat(first.<Integer>json("$.totalElements")).isEqualTo(7);
        softly.assertThat(first.<Integer>json("$.totalPages")).isEqualTo(3);
        softly.assertThat(first.<Integer>json("$.size")).isEqualTo(3);
        softly.assertThat(ids(me, MY_TASKS + "?size=3&page=1")).containsExactly(w.m4(), w.m6(), w.m8());
        softly.assertThat(ids(me, MY_TASKS + "?size=3&page=2")).containsExactly(w.m5());
        ApiResponse beyond = DashboardApi.myTasks(me, "?size=3&page=9");
        softly.assertThat(itemIds(beyond)).as("마지막 페이지를 넘으면 빈 items").isEmpty();
        softly.assertThat(beyond.<Integer>json("$.totalElements")).isEqualTo(7);
        softly.assertThat(DashboardApi.myTasks(me, "").<Integer>json("$.size")).as("기본 size").isEqualTo(20);
        softly.assertAll();
    }

    // ── 지연 업무 ───────────────────────────────────────────────────────────────────

    @Test
    void overdueListsOnlyUnfinishedPastDueTasksAndFiltersByAssignee() {
        MyTasksWorld w = myTasksWorld();
        RegisteredUser me = w.me();
        String random = UUID.randomUUID().toString();
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(ids(me, OVERDUE)).as("기본 dueDate,asc → id — 완료·취소·보관·미래 마감 제외")
                .containsExactly(w.u1(), w.m1(), w.c1());
        softly.assertThat(ids(me, OVERDUE + "?assigneeId=" + me.id())).as("내 담당만").containsExactly(w.m1());
        softly.assertThat(ids(me, OVERDUE + "?assigneeId=" + me.id() + "&assigneeId=" + w.colleague().id()))
                .as("담당자 반복 = OR").containsExactly(w.m1(), w.c1());
        softly.assertThat(ids(me, OVERDUE + "?assigneeId=" + random)).as("일치 없음 = 빈 결과").isEmpty();
        softly.assertThat(ids(me, OVERDUE + "?sort=priority,desc")).as("priority,desc → id(desc)")
                .containsExactly(w.m1(), w.u1(), w.c1());
        softly.assertThat(ids(me, OVERDUE + "?sort=dueDate,desc")).containsExactly(w.c1(), w.m1(), w.u1());
        softly.assertThat(ids(me, OVERDUE + "?sort=updatedAt")).as("updatedAt 허용").hasSize(3);
        softly.assertThat(ids(me, OVERDUE + "?projectId=" + w.pb())).containsExactly(w.u1());
        softly.assertThat(ids(me, OVERDUE + "?workspaceId=" + me.personalWorkspaceId())).isEmpty();
        ApiResponse second = DashboardApi.overdue(me, "?size=2&page=1");
        softly.assertThat(itemIds(second)).containsExactly(w.c1());
        softly.assertThat(second.<Integer>json("$.totalElements")).isEqualTo(3);
        softly.assertThat(second.<Integer>json("$.totalPages")).isEqualTo(2);
        softly.assertThat(DashboardApi.items(DashboardApi.overdue(me, ""))).allSatisfy(item -> assertThat(item)
                .containsEntry("overdue", true).containsEntry("dueSoon", false).containsEntry("archived", false));
        softly.assertAll();
    }

    // ── 범위 파라미터·형식 ────────────────────────────────────────────────────────────

    @Test
    void rangeParametersOutsideTheViewersAccessAreNotFoundLikeUnknownIds() {
        ProjectWorld world = ProjectWorld.create(api, "drange");
        RegisteredUser member = world.pmember1();
        String sameWorkspaceNonMember = createProject(world.manager1(), world.w1(), "drange 비구성원");
        String otherWorkspaceProject = createProject(world.outsider(), world.w2(), "drange 다른 워크스페이스");
        String random = UUID.randomUUID().toString();
        SoftAssertions softly = new SoftAssertions();
        for (String path : List.of(OVERVIEW, MY_TASKS, OVERDUE)) {
            Map<String, Object> unknownWorkspace = notFound(member, path + "?workspaceId=" + random);
            softly.assertThat(notFound(member, path + "?workspaceId=" + world.w2())).as("%s — 다른 워크스페이스", path)
                    .isEqualTo(unknownWorkspace);
        }
        for (String path : List.of(MY_TASKS, OVERDUE)) {
            Map<String, Object> unknownProject = notFound(member, path + "?projectId=" + random);
            for (String project : List.of(sameWorkspaceNonMember, otherWorkspaceProject)) {
                softly.assertThat(notFound(member, path + "?projectId=" + project)).as("%s — 읽을 수 없는 프로젝트", path)
                        .isEqualTo(unknownProject);
            }
            softly.assertThat(notFound(member, path + "?workspaceId=" + world.w1() + "&projectId="
                    + otherWorkspaceProject)).as("%s — 워크스페이스는 되지만 프로젝트가 아니면 404", path)
                    .isEqualTo(unknownProject);
        }
        Map<String, Object> unknown = notFound(member, projectDashboardPath(random));
        for (String project : List.of(sameWorkspaceNonMember, otherWorkspaceProject)) {
            softly.assertThat(notFound(member, projectDashboardPath(project))).isEqualTo(unknown);
        }
        softly.assertThat(member.browser().get(projectDashboardPath("not-a-uuid")).expectProblem(404,
                "RESOURCE_NOT_FOUND").<List<Object>>json("$.fieldErrors")).as("경로 ID 형식 오류도 404(fieldErrors 없음)")
                .isEmpty();
        softly.assertThat(DashboardApi.projectDashboard(world.viewer1(), world.p1()).<String>json("$.project.id"))
                .as("VIEWER 도 프로젝트 대시보드를 본다").isEqualTo(world.p1());
        softly.assertThat(DashboardApi.projectDashboard(world.admin1(), world.p1()).<String>json("$.project.id"))
                .as("워크스페이스 ADMIN(암묵 MANAGER)").isEqualTo(world.p1());
        softly.assertAll();
    }

    @Test
    void malformedQueryParametersAreRejectedBeforeTheRangeIsChecked() {
        RegisteredUser user = api.register("dformat");
        String random = UUID.randomUUID().toString();
        String id = UUID.randomUUID().toString();
        Map<String, String> bad = new LinkedHashMap<>();
        bad.put(OVERVIEW + "?workspaceId=nope", "workspaceId:INVALID_FORMAT");
        bad.put(MY_TASKS + "?workspaceId=" + random.substring(1), "workspaceId:INVALID_FORMAT");
        bad.put(MY_TASKS + "?projectId=" + random.replace('-', '_'), "projectId:INVALID_FORMAT");
        bad.put(MY_TASKS + "?statusCategory=FINISHED", "statusCategory:INVALID_VALUE");
        bad.put(MY_TASKS + "?statusCategory=done", "statusCategory:INVALID_VALUE");
        bad.put(MY_TASKS + "?statusCategory=DONE&statusCategory=DONE", "statusCategory:DUPLICATE");
        bad.put(MY_TASKS + "?dueBefore=2026-02-30", "dueBefore:INVALID_FORMAT");
        bad.put(MY_TASKS + "?dueAfter=26-01-01", "dueAfter:INVALID_FORMAT");
        bad.put(MY_TASKS + "?dueSoon=yes", "dueSoon:INVALID_FORMAT");
        bad.put(MY_TASKS + "?size=101", "size:OUT_OF_RANGE");
        bad.put(MY_TASKS + "?size=0", "size:OUT_OF_RANGE");
        bad.put(MY_TASKS + "?page=-1", "page:OUT_OF_RANGE");
        bad.put(MY_TASKS + "?sort=status", "sort:INVALID_VALUE");
        bad.put(MY_TASKS + "?sort=dueDate,sideways", "sort:INVALID_VALUE");
        bad.put(MY_TASKS + "?sort=title&sort=priority&sort=dueDate&sort=createdAt", "sort:TOO_LONG");
        bad.put(OVERDUE + "?sort=title", "sort:INVALID_VALUE");
        bad.put(OVERDUE + "?sort=createdAt", "sort:INVALID_VALUE");
        bad.put(OVERDUE + "?assigneeId=me", "assigneeId:INVALID_FORMAT");
        bad.put(OVERDUE + "?assigneeId=" + id + "&assigneeId=" + id, "assigneeId:DUPLICATE");
        bad.put(OVERDUE + "?size=101", "size:OUT_OF_RANGE");
        bad.put(OVERDUE + "?workspaceId=" + random + "&sort=title", "sort:INVALID_VALUE");
        bad.put(MY_TASKS + "?projectId=" + random + "&statusCategory=OPEN", "statusCategory:INVALID_VALUE");
        SoftAssertions softly = new SoftAssertions();
        bad.forEach((path, expected) -> {
            ApiResponse rejected = user.browser().get(path);
            softly.assertThat(rejected.status()).as(path).isEqualTo(400);
            softly.assertThat(rejected.code()).as(path).isEqualTo("VALIDATION_FAILED");
            softly.assertThat(fieldErrors(rejected)).as(path).containsExactly(expected);
        });
        softly.assertAll();
    }

    // ── 시드 ───────────────────────────────────────────────────────────────────────

    /**
     * 내 업무·지연 업무 시드 — 팀 워크스페이스(PA·PB, 나 = MEMBER)와 내 개인 프로젝트. 생성 순서 = id 순: m1 … m8(내 담당) → d1·x1·a1 → c1 →
     * u1. 오늘은 서버가 준 값(서울).
     */
    private MyTasksWorld myTasksWorld() {
        RegisteredUser lead = api.register("dapi-lead");
        RegisteredUser me = api.register("dapi-me");
        RegisteredUser colleague = api.register("dapi-colleague");
        String workspace = createWorkspace(lead, "dapi W");
        addWorkspaceMember(lead, workspace, me, "MEMBER");
        addWorkspaceMember(lead, workspace, colleague, "MEMBER");
        String pa = createProject(lead, workspace, "dapi PA");
        String pb = createProject(lead, workspace, "dapi PB");
        for (String project : List.of(pa, pb)) {
            addProjectMember(lead, project, me, "MEMBER");
            addProjectMember(lead, project, colleague, "MEMBER");
        }
        String personal = me.browser().get("/api/v1/projects?workspaceId=" + me.personalWorkspaceId())
                .expectStatus(200).<List<String>>json("$.items[*].id").getFirst();
        LocalDate today = LocalDate.parse(DashboardApi.overview(me).json("$.today"));

        String m1 = task(lead, pa, "m1", "To Do", today.minusDays(3), me, "HIGH");
        String m2 = task(lead, pa, "m2", "In Progress", today.plusDays(1), me, "LOW");
        String m3 = task(lead, pb, "m3", "To Do", today.plusDays(1), me, "URGENT");
        String m4 = task(lead, pb, "m4", "Done", today.plusDays(2), me, "NONE");
        String m5 = task(me, personal, "m5", "To Do", null, me, "MEDIUM");
        String m6 = task(lead, pa, "m6", "Cancelled", today.plusDays(20), me, "NONE");
        String m7 = task(lead, pa, "m7", "To Do", today.plusDays(20), me, "NONE");
        String m8 = task(lead, pa, "m8", "To Do", null, me, "MEDIUM");
        task(lead, pa, "d1", "Done", today.minusDays(5), colleague, "NONE");
        task(lead, pb, "x1", "Cancelled", today.minusDays(5), null, "NONE");
        String a1 = task(lead, pa, "a1", "To Do", today.minusDays(6), colleague, "NONE");
        String c1 = task(lead, pa, "c1", "To Do", today.minusDays(3), colleague, "NONE");
        String u1 = task(lead, pb, "u1", "To Do", today.minusDays(4), null, "NONE");
        TaskApi.archive(lead, m7).expectStatus(200);
        TaskApi.archive(lead, a1).expectStatus(200);
        return new MyTasksWorld(me, colleague, workspace, pa, pb, today, m1, m2, m3, m4, m5, m6, m8, c1, u1);
    }

    private record MyTasksWorld(RegisteredUser me, RegisteredUser colleague, String workspace, String pa, String pb,
            LocalDate today, String m1, String m2, String m3, String m4, String m5, String m6, String m8, String c1,
            String u1) {
    }

    private static String task(RegisteredUser actor, String projectId, String title, String status, LocalDate due,
            RegisteredUser assignee, String priority) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("statusId", WorkflowApi.statusId(actor, projectId, status));
        fields.put("priority", priority);
        if (due != null) {
            fields.put("dueDate", due.toString());
        }
        if (assignee != null) {
            fields.put("assigneeId", assignee.id().toString());
        }
        return TaskApi.createTask(actor, projectId, title, fields).json("$.id");
    }

    private static List<String> ids(RegisteredUser viewer, String path) {
        return itemIds(viewer.browser().get(path).expectStatus(200));
    }

    private static Map<String, Object> notFound(RegisteredUser viewer, String path) {
        return viewer.browser().get(path).expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();
    }

    /** {@code field:CODE} 목록. */
    private static List<String> fieldErrors(ApiResponse problem) {
        List<Map<String, Object>> errors = problem.json("$.fieldErrors");
        return errors.stream().map(error -> error.get("field") + ":" + error.get("code")).toList();
    }
}
