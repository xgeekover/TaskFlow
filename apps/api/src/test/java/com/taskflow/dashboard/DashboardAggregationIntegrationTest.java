package com.taskflow.dashboard;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.DashboardApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 대시보드 집계 정확성 오라클 (testing-strategy §13.8·TS-07·TS-12·TS-14 기본 부정, D-081). 기대값은 <b>시드 정의</b>(이 테스트가 만든 Task
 * 목록의 카테고리·마감일·담당자·보관 여부)에서 테스트 코드가 직접 계산한다 — 제품의 SQL·{@code TaskCounting}·{@code TaskPolicies} 를 쓰지
 * 않는다(계약 {@code TaskCounts}·{@code TaskSummary.overdue}·{@code dueSoon} 정의 그대로).
 *
 * <p><b>시각</b>: 주입 시계를 {@link #NOW}(2481-03-15T11:30Z)로 고정한다 — 같은 순간에 세 요청자의 "오늘"이 모두 다르다: 동쪽(UTC+14,
 * {@code Pacific/Kiritimati}) 03-16, 서울(UTC+9) 03-15, 서쪽(UTC−12, {@code Etc/GMT+12}) 03-14. 임박 창은 이 컨텍스트의
 * {@value DashboardClockIntegrationTest#DUE_SOON_DAYS} 일이고, 시드는 요청자마다 {@code today}·{@code today + N}·{@code today + N + 1}
 * 경계에 Task 를 둔다(Task 5·6·7·8).
 *
 * <p><b>범위</b>: 요청자(서울·서쪽·동쪽)는 W1 의 MEMBER 이고 P1·P2·P5·P6 의 구성원이다. 빠져야 하는 것 — 보관된 Task(14), 같은 워크스페이스의
 * 비구성원 프로젝트 P3(19), 다른 워크스페이스 P4(20), 구성원이지만 보관된 프로젝트 P5(21 — 프로젝트 대시보드로는 200 으로 보인다). 서울의 개인
 * 프로젝트(22 — 개인 Todo, D-014)는 서울에게만 들어간다. 상태는 기본 4종 + "이름만 완료"(IN_PROGRESS — 이름 ≠ 완료) + 빈 "검토 대기" +
 * 보관된 "보류"(그 Task 16 은 대체 상태 To Do 로 옮겨졌다).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("TS-07")
@Tag("TS-14")
@Tag("D-081")
class DashboardAggregationIntegrationTest extends DashboardClockIntegrationTest {

    /** 측정 순간 — UTC 날짜 2481-03-15. */
    private static final Instant NOW = Instant.parse("2481-03-15T11:30:00Z");
    private static final LocalDate D = LocalDate.of(2481, 3, 15);
    private static final Set<String> OPEN = Set.of("NOT_STARTED", "IN_PROGRESS");

    @Autowired
    MockMvc mockMvc;

    private RegisteredUser owner;
    private RegisteredUser p1Viewer;
    private RegisteredUser empty;
    private Viewer seoul;
    private Viewer west;
    private Viewer east;
    private RegisteredUser other;
    private RegisteredUser twin;
    private String w1;
    private String p1;
    private String p2;
    private String p3;
    private String p4;
    private String p5;
    private String p6;
    private List<String> p1ActiveStatuses;
    private final List<Seeded> seeds = new ArrayList<>();

    // ── 시드 ───────────────────────────────────────────────────────────────────────

    @BeforeAll
    void seed() {
        TestApi api = new TestApi(mockMvc);
        owner = api.register("dagg-owner", "ko", "dagg 소유자");
        // 가입 순서(= 사용자 id 순)와 표시 이름 순서를 다르게 둔다: 이름 순은 서쪽(가) → 동쪽(나) → 서울(다) → 기타·쌍둥이(라 — 같은 이름은 id 순)
        RegisteredUser seoulUser = api.register("dagg-seoul", "ko", "다 서울");
        RegisteredUser westUser = api.register("dagg-west", "ko", "가 서쪽");
        RegisteredUser eastUser = api.register("dagg-east", "ko", "나 동쪽");
        other = api.register("dagg-other", "ko", "라 같은 이름");
        twin = api.register("dagg-twin", "ko", "라 같은 이름");
        p1Viewer = api.register("dagg-viewer", "ko", "마 열람자");
        empty = api.register("dagg-empty", "ko", "바 빈 사용자");
        RegisteredUser outsider = api.register("dagg-outsider", "ko", "dagg 외부인");
        setTimeZone(westUser, "Etc/GMT+12");
        setTimeZone(eastUser, "Pacific/Kiritimati");
        seoul = new Viewer(seoulUser, "Asia/Seoul", personalProject(seoulUser));
        west = new Viewer(westUser, "Etc/GMT+12", personalProject(westUser));
        east = new Viewer(eastUser, "Pacific/Kiritimati", personalProject(eastUser));

        w1 = createWorkspace(owner, "dagg W1");
        for (RegisteredUser member : List.of(seoulUser, westUser, eastUser, other, twin, p1Viewer)) {
            addWorkspaceMember(owner, w1, member, "MEMBER");
        }
        p1 = createProject(owner, w1, "dagg P1");
        for (RegisteredUser member : List.of(seoulUser, westUser, eastUser, other, twin)) {
            addProjectMember(owner, p1, member, "MEMBER");
        }
        addProjectMember(owner, p1, p1Viewer, "VIEWER");
        p2 = createProject(owner, w1, "dagg P2");
        p5 = createProject(owner, w1, "dagg P5 보관될 프로젝트");
        p6 = createProject(owner, w1, "dagg P6 전부 취소");
        for (String project : List.of(p2, p5, p6)) {
            for (RegisteredUser member : List.of(seoulUser, westUser, eastUser)) {
                addProjectMember(owner, project, member, "MEMBER");
            }
        }
        p3 = createProject(owner, w1, "dagg P3 비구성원 프로젝트");
        addProjectMember(owner, p3, other, "MEMBER");
        String w2 = createWorkspace(outsider, "dagg W2");
        p4 = createProject(outsider, w2, "dagg P4 다른 워크스페이스");

        String todo = WorkflowApi.statusId(owner, p1, "To Do");
        String doing = WorkflowApi.statusId(owner, p1, "In Progress");
        String done = WorkflowApi.statusId(owner, p1, "Done");
        String cancelled = WorkflowApi.statusId(owner, p1, "Cancelled");
        String namedDone = WorkflowApi.createStatus(owner, p1, "IN_PROGRESS", "이름만 완료");
        String review = WorkflowApi.createStatus(owner, p1, "IN_PROGRESS", "검토 대기");
        String hold = WorkflowApi.createStatus(owner, p1, "NOT_STARTED", "보류");

        UUID s = seoulUser.id();
        UUID w = westUser.id();
        UUID e = eastUser.id();
        Seeded first = task("1 서쪽 지연", p1, todo, "NOT_STARTED", D.minusDays(2), w, null);
        task("2 서쪽의 오늘", p1, todo, "NOT_STARTED", D.minusDays(1), w, null);
        task("3 서울의 오늘", p1, doing, "IN_PROGRESS", D, s, null);
        task("4 동쪽의 오늘(이름만 완료)", p1, namedDone, "IN_PROGRESS", D.plusDays(1), e, null);
        task("5 서쪽 임박 끝", p1, todo, "NOT_STARTED", D.plusDays(4), s, null);
        task("6 서울 임박 끝", p1, todo, "NOT_STARTED", D.plusDays(5), null, null);
        task("7 동쪽 임박 끝", p1, todo, "NOT_STARTED", D.plusDays(6), other.id(), null);
        task("8 동쪽 임박 밖", p1, todo, "NOT_STARTED", D.plusDays(7), e, null);
        task("9 완료의 지난 마감", p1, done, "DONE", D.minusDays(5), s, null);
        task("10 취소의 임박 마감", p1, cancelled, "CANCELLED", D.plusDays(1), w, null);
        task("11 마감 없는 완료", p1, done, "DONE", null, null, null);
        task("12 마감 없음", p1, todo, "NOT_STARTED", null, s, null);
        task("13 하위 Task", p1, doing, "IN_PROGRESS", D.plusDays(2), e, first.id());
        Seeded archived = task("14 보관될 지연", p1, todo, "NOT_STARTED", D.minusDays(2), s, null);
        task("15 마감 없는 취소", p1, cancelled, "CANCELLED", null, e, null);
        Seeded moved = task("16 보류에서 옮겨질 지연", p1, hold, "NOT_STARTED", D.minusDays(3), twin.id(), null);
        task("17 P2 지연", p2, WorkflowApi.statusId(owner, p2, "To Do"), "NOT_STARTED", D.minusDays(3), s, null);
        task("18 P2 완료", p2, WorkflowApi.statusId(owner, p2, "Done"), "DONE", D, e, null);
        task("19 비구성원 프로젝트의 지연", p3, WorkflowApi.statusId(owner, p3, "To Do"), "NOT_STARTED", D.minusDays(1),
                other.id(), null);
        task(outsider, "20 다른 워크스페이스의 지연", p4, WorkflowApi.statusId(outsider, p4, "To Do"), "NOT_STARTED",
                D.minusDays(1), outsider.id(), null);
        task("21 보관된 프로젝트의 지연", p5, WorkflowApi.statusId(owner, p5, "To Do"), "NOT_STARTED", D.minusDays(1), s,
                null);
        task(seoulUser, "22 서울의 개인 Todo", seoul.personalProject(),
                WorkflowApi.statusId(seoulUser, seoul.personalProject(), "To Do"), "NOT_STARTED", D, s, null);
        task("23 취소뿐", p6, WorkflowApi.statusId(owner, p6, "Cancelled"), "CANCELLED", D.minusDays(1), null, null);

        TaskApi.archive(owner, archived.id()).expectStatus(200);
        replace(archived, archived.withArchived());
        WorkflowApi.archiveStatus(owner, p1, hold, todo).expectStatus(200);
        replace(moved, moved.withStatus(todo));
        long version = ProjectWorld.projectVersion(owner, p5);
        owner.browser().post("/api/v1/projects/" + p5 + "/archive", Map.of("version", version)).expectStatus(200);
        p1ActiveStatuses = List.of(todo, doing, done, cancelled, namedDone, review);
    }

    // ── 통합 대시보드 요약 ─────────────────────────────────────────────────────────

    @Test
    void overviewCountsMatchTheOracleForEachTimeZone() {
        assertThat(today(east)).as("시드 전제 — 같은 순간 세 사람의 오늘").isEqualTo("2481-03-16");
        assertThat(today(seoul)).isEqualTo("2481-03-15");
        assertThat(today(west)).isEqualTo("2481-03-14");
        settableClock.set(NOW);
        SoftAssertions softly = new SoftAssertions();
        for (Viewer viewer : List.of(seoul, west, east)) {
            ApiResponse overview = DashboardApi.overview(viewer.user());
            List<Seeded> scope = visibleTo(viewer, project -> true);
            softly.assertThat(overview.<String>json("$.today")).as("%s today", viewer).isEqualTo(today(viewer).toString());
            softly.assertThat(overview.<Integer>json("$.dueSoonDays")).isEqualTo(DUE_SOON_DAYS);
            softly.assertThat(overview.<String>json("$.workspaceId")).as("좁히지 않으면 null").isNull();
            softly.assertThat(overview.<Integer>json("$.projectCount")).as("%s — P1·P2·P6·개인(보관된 P5 제외)", viewer)
                    .isEqualTo(4);
            Map<String, Object> all = taskCounts(overview, "$.allTasks");
            Map<String, Object> mine = taskCounts(overview, "$.myTasks");
            softly.assertThat(all).as("%s allTasks", viewer).isEqualTo(oracle(scope, today(viewer)));
            softly.assertThat(mine).as("%s myTasks", viewer)
                    .isEqualTo(oracle(assignedTo(scope, viewer.user().id()), today(viewer)));
            for (String field : List.of("total", "notStarted", "inProgress", "done", "cancelled", "overdue", "dueSoon")) {
                softly.assertThat((Integer) mine.get(field)).as("%s — 한 시점: myTasks.%s ≤ allTasks.%s", viewer, field,
                        field).isLessThanOrEqualTo((Integer) all.get(field));
            }
        }
        softly.assertAll();
    }

    @Test
    void theWorkspaceRangeNarrowsTheCountedProjects() {
        settableClock.set(NOW);
        ApiResponse team = DashboardApi.overview(seoul.user(), w1);
        assertThat(team.<String>json("$.workspaceId")).isEqualTo(w1);
        assertThat(team.<Integer>json("$.projectCount")).as("W1 의 P1·P2·P6").isEqualTo(3);
        assertThat(taskCounts(team, "$.allTasks"))
                .isEqualTo(oracle(visibleTo(seoul, w1Projects()::contains), today(seoul)));

        String personalWorkspace = seoul.user().personalWorkspaceId().toString();
        ApiResponse personal = DashboardApi.overview(seoul.user(), personalWorkspace);
        assertThat(personal.<Integer>json("$.projectCount")).isEqualTo(1);
        assertThat(taskCounts(personal, "$.allTasks")).as("개인 Todo 하나")
                .isEqualTo(oracle(visibleTo(seoul, seoul.personalProject()::equals), today(seoul)));
        assertThat(taskCounts(personal, "$.myTasks")).isEqualTo(taskCounts(personal, "$.allTasks"));
    }

    @Test
    void anAccountWithoutTasksHasZeroCountsAndNoProgress() {
        settableClock.set(NOW);
        ApiResponse overview = DashboardApi.overview(empty);
        assertThat(overview.<Integer>json("$.projectCount")).as("개인 프로젝트 하나").isEqualTo(1);
        Map<String, Object> none = counts(0, 0, 0, 0, 0, 0, 0, null);
        assertThat(taskCounts(overview, "$.allTasks")).isEqualTo(none);
        assertThat(taskCounts(overview, "$.myTasks")).isEqualTo(none);
    }

    // ── 목록 ───────────────────────────────────────────────────────────────────────

    @Test
    void overdueListsEveryVisibleOverdueTaskOldestFirstAndAgreesWithTheCount() {
        settableClock.set(NOW);
        SoftAssertions softly = new SoftAssertions();
        for (Viewer viewer : List.of(seoul, west, east)) {
            List<Seeded> expected = visibleTo(viewer, project -> true).stream()
                    .filter(task -> isOverdue(task, today(viewer)))
                    .sorted(Comparator.comparing(Seeded::due).thenComparing(Seeded::id)).toList();
            ApiResponse page = DashboardApi.overdue(viewer.user(), "?size=100");
            softly.assertThat(DashboardApi.itemIds(page)).as("%s — 지연 목록(dueDate → id)", viewer)
                    .containsExactlyElementsOf(expected.stream().map(Seeded::id).toList());
            softly.assertThat(DashboardApi.items(page)).as("%s — 항목의 지연 표시", viewer)
                    .allSatisfy(item -> assertThat(item).containsEntry("overdue", true).containsEntry("dueSoon", false));
            Map<String, Object> all = DashboardApi.overview(viewer.user()).json("$.allTasks");
            softly.assertThat(DashboardApi.totalElements(page)).as("%s — 목록 총수 = allTasks.overdue(같은 정의)", viewer)
                    .isEqualTo(((Integer) all.get("overdue")).longValue());
            softly.assertThat(page.body()).as("%s — 비접근·보관 프로젝트의 이름·제목이 없다", viewer)
                    .doesNotContain("dagg P3", "dagg P4", "dagg P5", "19 비구성원", "20 다른 워크스페이스", "21 보관된 프로젝트",
                            "14 보관될");
        }
        String westId = west.user().id().toString();
        List<String> westsOverdueForSeoul = visibleTo(seoul, project -> true).stream()
                .filter(task -> isOverdue(task, today(seoul)) && west.user().id().equals(task.assigneeId()))
                .sorted(Comparator.comparing(Seeded::due).thenComparing(Seeded::id)).map(Seeded::id).toList();
        softly.assertThat(DashboardApi.itemIds(DashboardApi.overdue(seoul.user(), "?assigneeId=" + westId)))
                .as("담당자 필터 — 서쪽 담당만").isNotEmpty().containsExactlyElementsOf(westsOverdueForSeoul);
        softly.assertThat(DashboardApi.itemIds(DashboardApi.overdue(seoul.user(), "?assigneeId=" + UUID.randomUUID())))
                .as("일치하는 담당자가 없으면 빈 결과").isEmpty();
        softly.assertAll();
    }

    @Test
    void myDueSoonTasksFollowEachViewersTodayAndAgreeWithTheCount() {
        settableClock.set(NOW);
        SoftAssertions softly = new SoftAssertions();
        for (Viewer viewer : List.of(seoul, west, east)) {
            List<Seeded> mine = assignedTo(visibleTo(viewer, project -> true), viewer.user().id());
            List<String> dueSoon = mine.stream().filter(task -> isDueSoon(task, today(viewer))).map(Seeded::id).toList();
            ApiResponse page = DashboardApi.myTasks(viewer.user(), "?dueSoon=true&size=100");
            softly.assertThat(DashboardApi.itemIds(page)).as("%s — 내 마감 임박", viewer)
                    .containsExactlyInAnyOrderElementsOf(dueSoon);
            Map<String, Object> myTasks = DashboardApi.overview(viewer.user()).json("$.myTasks");
            softly.assertThat(DashboardApi.totalElements(page)).as("%s — 목록 총수 = myTasks.dueSoon(같은 정의)", viewer)
                    .isEqualTo(((Integer) myTasks.get("dueSoon")).longValue());

            ApiResponse all = DashboardApi.myTasks(viewer.user(), "?size=100");
            softly.assertThat(DashboardApi.itemIds(all)).as("%s — 내 업무 전체(보관 제외, 범위 안)", viewer)
                    .containsExactlyInAnyOrderElementsOf(mine.stream().map(Seeded::id).toList());
            for (Map<String, Object> item : DashboardApi.items(all)) {
                Seeded seed = seed((String) item.get("id"));
                softly.assertThat(item.get("overdue")).as("%s — %s 지연", viewer, seed.title())
                        .isEqualTo(isOverdue(seed, today(viewer)));
                softly.assertThat(item.get("dueSoon")).as("%s — %s 임박", viewer, seed.title())
                        .isEqualTo(isDueSoon(seed, today(viewer)));
            }
        }
        softly.assertAll();
    }

    @Test
    void anArchivedProjectInTheRangeGivesAnEmptyResultNotNotFound() {
        settableClock.set(NOW);
        ApiResponse mine = DashboardApi.myTasks(seoul.user(), "?projectId=" + p5);
        assertThat(DashboardApi.totalElements(mine)).isZero();
        assertThat(DashboardApi.items(mine)).isEmpty();
        assertThat(DashboardApi.items(DashboardApi.overdue(seoul.user(), "?projectId=" + p5))).isEmpty();
        assertThat(DashboardApi.itemIds(DashboardApi.overdue(seoul.user(), "?projectId=" + p1 + "&workspaceId=" + w1)))
                .as("교집합 — P1 ∩ W1 = P1").isNotEmpty();
        String personalWorkspace = seoul.user().personalWorkspaceId().toString();
        assertThat(DashboardApi.items(DashboardApi.overdue(seoul.user(),
                "?projectId=" + p1 + "&workspaceId=" + personalWorkspace))).as("교집합 — P1 ∩ 개인 워크스페이스 = 없음").isEmpty();
    }

    // ── 프로젝트 대시보드 ───────────────────────────────────────────────────────────

    @Test
    void projectDashboardMatchesTheOracleByStatusAndByAssignee() {
        settableClock.set(NOW);
        List<Seeded> p1Tasks = seeds.stream().filter(task -> task.projectId().equals(p1) && !task.archived()).toList();
        SoftAssertions softly = new SoftAssertions();
        for (Viewer viewer : List.of(seoul, west, east)) {
            ApiResponse dashboard = DashboardApi.projectDashboard(viewer.user(), p1);
            LocalDate today = today(viewer);
            softly.assertThat(dashboard.<Map<String, Object>>json("$.project"))
                    .isEqualTo(Map.of("id", p1, "name", "dagg P1", "workspaceId", w1));
            softly.assertThat(dashboard.<String>json("$.today")).isEqualTo(today.toString());
            softly.assertThat(dashboard.<Integer>json("$.dueSoonDays")).isEqualTo(DUE_SOON_DAYS);
            softly.assertThat(taskCounts(dashboard, "$.taskCounts")).as("%s taskCounts", viewer)
                    .isEqualTo(oracle(p1Tasks, today));

            softly.assertThat(dashboard.<List<String>>json("$.byStatus[*].status.id"))
                    .as("활성 상태 전부 position → id(보관된 '보류' 없음, 빈 '검토 대기' 포함)")
                    .containsExactlyElementsOf(p1ActiveStatuses);
            List<Integer> expectedByStatus = p1ActiveStatuses.stream()
                    .map(status -> (int) p1Tasks.stream().filter(task -> task.statusId().equals(status)).count()).toList();
            softly.assertThat(dashboard.<List<Integer>>json("$.byStatus[*].count")).as("상태별 수(0 포함)")
                    .containsExactlyElementsOf(expectedByStatus);

            List<UUID> expectedAssignees = List.of(west.user().id(), east.user().id(), seoul.user().id(), other.id(),
                    twin.id());
            List<Map<String, Object>> byAssignee = dashboard.json("$.byAssignee");
            List<Object> seenAssignees = byAssignee.stream().<Object>map(entry -> entry.get("assignee") == null ? null
                    : ((Map<?, ?>) entry.get("assignee")).get("id")).toList();
            List<Object> expectedOrder = new ArrayList<>(expectedAssignees.stream().map(UUID::toString).toList());
            expectedOrder.add(null);
            softly.assertThat(seenAssignees).as("표시 이름 → 사용자 id(같은 이름은 id 순), 담당자 없음은 마지막")
                    .containsExactlyElementsOf(expectedOrder);
            for (Map<String, Object> entry : byAssignee) {
                UUID assignee = entry.get("assignee") == null ? null
                        : UUID.fromString((String) ((Map<?, ?>) entry.get("assignee")).get("id"));
                softly.assertThat(normalized(entry.get("taskCounts"))).as("%s — 담당자 %s", viewer, assignee)
                        .isEqualTo(oracle(p1Tasks.stream().filter(task -> Objects.equals(task.assigneeId(), assignee))
                                .toList(), today));
            }
            softly.assertThat(byAssignee.getFirst().get("assignee"))
                    .isEqualTo(Map.of("id", west.user().id().toString(), "displayName", "가 서쪽"));

            int total = dashboard.<Integer>json("$.taskCounts.total");
            softly.assertThat(dashboard.<List<Integer>>json("$.byStatus[*].count").stream().mapToInt(Integer::intValue)
                    .sum()).as("한 시점 — Σ byStatus = total").isEqualTo(total);
            softly.assertThat(dashboard.<List<Integer>>json("$.byAssignee[*].taskCounts.total").stream()
                    .mapToInt(Integer::intValue).sum()).as("한 시점 — Σ byAssignee = total").isEqualTo(total);
        }
        softly.assertThat(DashboardApi.projectDashboard(p1Viewer, p1).body()).as("VIEWER 도 같은 집계(같은 시간대)")
                .isEqualTo(DashboardApi.projectDashboard(seoul.user(), p1).body());
        softly.assertAll();
    }

    @Test
    void anArchivedProjectsDashboardStillCountsItsUnarchivedTasks() {
        settableClock.set(NOW);
        ApiResponse dashboard = DashboardApi.projectDashboard(seoul.user(), p5);
        List<Seeded> p5Tasks = seeds.stream().filter(task -> task.projectId().equals(p5)).toList();
        assertThat(taskCounts(dashboard, "$.taskCounts")).isEqualTo(oracle(p5Tasks, today(seoul)));
        assertThat(dashboard.<List<Integer>>json("$.byStatus[*].count")).containsExactly(1, 0, 0, 0);
        assertThat(dashboard.<List<String>>json("$.byAssignee[*].assignee.id"))
                .containsExactly(seoul.user().id().toString());
    }

    @Test
    void progressIsNullWhenEveryTaskIsCancelled() {
        settableClock.set(NOW);
        ApiResponse dashboard = DashboardApi.projectDashboard(seoul.user(), p6);
        assertThat(taskCounts(dashboard, "$.taskCounts")).isEqualTo(counts(1, 0, 0, 0, 1, 0, 0, null));
        assertThat(dashboard.<List<Object>>json("$.byAssignee")).hasSize(1);
        assertThat(dashboard.<Object>json("$.byAssignee[0].assignee")).as("담당자 없음 묶음").isNull();
        assertThat(dashboard.<Object>json("$.byAssignee[0].taskCounts.progress")).isNull();
    }

    @Test
    void projectsOutsideTheViewersAccessAreNotFound() {
        settableClock.set(NOW);
        Map<String, Object> missing = seoul.user().browser().get(DashboardApi.projectDashboardPath(
                UUID.randomUUID().toString())).expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();
        for (String project : List.of(p3, p4)) {
            assertThat(seoul.user().browser().get(DashboardApi.projectDashboardPath(project))
                    .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance())
                    .as("없는 ID 와 같은 본문").isEqualTo(missing);
        }
    }

    // ── 오라클 (계약 TaskCounts·TaskSummary.overdue/dueSoon 정의 그대로 — 제품 코드를 쓰지 않는다) ─────────────────

    private static boolean isOverdue(Seeded task, LocalDate today) {
        return OPEN.contains(task.category()) && task.due() != null && task.due().isBefore(today);
    }

    private static boolean isDueSoon(Seeded task, LocalDate today) {
        return OPEN.contains(task.category()) && task.due() != null && !task.due().isBefore(today)
                && !task.due().isAfter(today.plusDays(DUE_SOON_DAYS));
    }

    /** total = 네 카테고리의 합, progress = done ÷ (total − cancelled), 분모 0 이면 null. */
    private static Map<String, Object> oracle(Collection<Seeded> tasks, LocalDate today) {
        Map<String, Integer> byCategory = new HashMap<>(Map.of("NOT_STARTED", 0, "IN_PROGRESS", 0, "DONE", 0,
                "CANCELLED", 0));
        int overdue = 0;
        int dueSoon = 0;
        for (Seeded task : tasks) {
            byCategory.merge(task.category(), 1, Integer::sum);
            overdue += isOverdue(task, today) ? 1 : 0;
            dueSoon += isDueSoon(task, today) ? 1 : 0;
        }
        int done = byCategory.get("DONE");
        int cancelled = byCategory.get("CANCELLED");
        int total = byCategory.values().stream().mapToInt(Integer::intValue).sum();
        Double progress = total - cancelled == 0 ? null : (double) done / (total - cancelled);
        return counts(total, byCategory.get("NOT_STARTED"), byCategory.get("IN_PROGRESS"), done, cancelled, overdue,
                dueSoon, progress);
    }

    /** 응답의 {@code TaskCounts} — {@link #normalized}. */
    private static Map<String, Object> taskCounts(ApiResponse response, String path) {
        return normalized(response.json(path));
    }

    /**
     * JSON 의 {@code TaskCounts} 를 오라클과 비교할 모양으로 — 진행률은 {@code double} 로 읽는다(JSON 파서는 자릿수가 긴 소수를
     * {@code BigDecimal} 로 준다. Jackson 이 쓴 가장 짧은 표현이라 {@code doubleValue()} 는 서버의 값과 같은 double 이다).
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> normalized(Object json) {
        Map<String, Object> counts = new HashMap<>((Map<String, Object>) json);
        Object progress = counts.get("progress");
        counts.put("progress", progress == null ? null : ((Number) progress).doubleValue());
        return counts;
    }

    private static Map<String, Object> counts(int total, int notStarted, int inProgress, int done, int cancelled,
            int overdue, int dueSoon, Double progress) {
        Map<String, Object> counts = new HashMap<>(Map.of("total", total, "notStarted", notStarted, "inProgress",
                inProgress, "done", done, "cancelled", cancelled, "overdue", overdue, "dueSoon", dueSoon));
        counts.put("progress", progress);
        return counts;
    }

    /** 그 요청자의 범위 — 접근 가능하고 보관되지 않은 프로젝트의 보관되지 않은 Task(시드 정의에서 직접). */
    private List<Seeded> visibleTo(Viewer viewer, Predicate<String> project) {
        Set<String> accessible = Set.of(p1, p2, p6, viewer.personalProject());
        return seeds.stream().filter(task -> !task.archived() && accessible.contains(task.projectId())
                && project.test(task.projectId())).toList();
    }

    private static List<Seeded> assignedTo(List<Seeded> tasks, UUID assigneeId) {
        return tasks.stream().filter(task -> assigneeId.equals(task.assigneeId())).toList();
    }

    private Set<String> w1Projects() {
        return Set.of(p1, p2, p3, p5, p6);
    }

    private static LocalDate today(Viewer viewer) {
        return LocalDate.ofInstant(NOW, ZoneId.of(viewer.zone()));
    }

    // ── 시드 도우미 ─────────────────────────────────────────────────────────────────

    /** 요청자 — 시간대와 개인 프로젝트. */
    private record Viewer(RegisteredUser user, String zone, String personalProject) {

        @Override
        public String toString() {
            return user.displayName() + "(" + zone + ")";
        }
    }

    /** 만든 Task 하나 — 오라클의 재료. */
    private record Seeded(String title, String id, String projectId, String statusId, String category, LocalDate due,
            UUID assigneeId, boolean archived) {

        Seeded withArchived() {
            return new Seeded(title, id, projectId, statusId, category, due, assigneeId, true);
        }

        Seeded withStatus(String newStatusId) {
            return new Seeded(title, id, projectId, newStatusId, category, due, assigneeId, archived);
        }
    }

    private Seeded task(String title, String projectId, String statusId, String category, LocalDate due,
            UUID assigneeId, String parentId) {
        return task(owner, title, projectId, statusId, category, due, assigneeId, parentId);
    }

    private Seeded task(RegisteredUser actor, String title, String projectId, String statusId, String category,
            LocalDate due, UUID assigneeId, String parentId) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("statusId", statusId);
        if (due != null) {
            fields.put("dueDate", due.toString());
        }
        if (assigneeId != null) {
            fields.put("assigneeId", assigneeId.toString());
        }
        if (parentId != null) {
            fields.put("parentTaskId", parentId);
        }
        String id = TaskApi.createTask(actor, projectId, title, fields).json("$.id");
        Seeded seed = new Seeded(title, id, projectId, statusId, category, due, assigneeId, false);
        if (parentId != null) {
            // 부모는 요약이 되어 날짜를 자식에서 집계한다(D-129 — WBS-06): 오라클도 저장된(집계된) 마감을 쓴다 — "1 서쪽 지연" 의 마감은
            // 이제 하위 Task 13 의 마감(D + 2)이다. 대시보드 집계는 다른 Task 처럼 저장된 due_date 를 읽는다.
            Seeded parent = seed(parentId);
            String rolledUp = TaskApi.get(actor, parentId).json("$.dueDate");
            assertThat(rolledUp).as("요약의 마감 = 유일한 자식의 마감").isEqualTo(due == null ? null : due.toString());
            replace(parent, new Seeded(parent.title(), parent.id(), parent.projectId(), parent.statusId(),
                    parent.category(), rolledUp == null ? null : LocalDate.parse(rolledUp), parent.assigneeId(),
                    parent.archived()));
        }
        seeds.add(seed);
        return seed;
    }

    private void replace(Seeded before, Seeded after) {
        seeds.set(seeds.indexOf(before), after);
    }

    private Seeded seed(String id) {
        return seeds.stream().filter(task -> task.id().equals(id)).findFirst()
                .orElseThrow(() -> new AssertionError("시드에 없는 Task: " + id));
    }

    private static String personalProject(RegisteredUser user) {
        List<String> ids = user.browser().get("/api/v1/projects?workspaceId=" + user.personalWorkspaceId())
                .expectStatus(200).json("$.items[*].id");
        assertThat(ids).as("가입 때 만든 개인 프로젝트").hasSize(1);
        return ids.getFirst();
    }

    private static void setTimeZone(RegisteredUser user, String zone) {
        long version = ((Number) user.browser().get("/api/v1/auth/me").expectStatus(200).json("$.version"))
                .longValue();
        user.browser().patch("/api/v1/auth/me", Map.of("version", version, "timeZone", zone)).expectStatus(200);
    }
}
