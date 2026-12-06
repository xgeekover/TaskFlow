package com.taskflow.security;

import static com.taskflow.support.api.DashboardApi.MY_TASKS;
import static com.taskflow.support.api.DashboardApi.OVERDUE;
import static com.taskflow.support.api.DashboardApi.OVERVIEW;
import static com.taskflow.support.api.DashboardApi.projectDashboardPath;
import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static com.taskflow.support.api.ProjectWorld.projectVersion;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.DashboardApi;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P7-T05 — 통합 대시보드의 접근 범위(테스트 전략 TS-14·§6.2 M-39·M-40·§6.8 V-14, D-013·D-018·D-081·D-083). 대상은 계약
 * {@code x-taskflow-phase: 7} 의 dashboard 4 오퍼레이션({@code getDashboardOverview}·{@code listMyTasks}·{@code listOverdueTasks}·
 * {@code getProjectDashboard})과 같은 화면이 쓰는 {@code listProjects} 의 {@code taskCounts}.
 *
 * <p>TS-14 시드(테스트마다 새 사용자 — 셀 순서와 무관): 요청자 U 는 W1 의 MEMBER 이고 P1·P4 의 MEMBER 다. P2 = 같은 워크스페이스의 비구성원
 * 프로젝트, P3 = 다른 워크스페이스(W2), P4 = U 가 구성원인 <b>보관</b> 프로젝트 — 모두 지연·임박 Task 가 있고 P1 에도 보관된 지연 Task 가
 * 있다. 기대값은 시드 정의에서 이 테스트가 직접 계산한다(제품의 SQL·판정식을 쓰지 않는다 — 오라클). 이름·제목에 카나리({@code secret-}·
 * {@code archived-})를 넣어 응답 본문 전체에서 찾는다. {@code getProjectDashboard} 의 P4 → 200 은 계약(D-081 — 누출 아님).
 *
 * <p>구현 작업자의 {@code dashboard.*IntegrationTest} 가 덮은 것(MEMBER 한 사람의 기본 제외·범위 404 몇 가지·형식 400)은 믿지 않고 다시
 * 친다: 같은 시드를 바꿔도 응답이 한 글자도 바뀌지 않는가(차분), 범위를 좁히고 넓혀 얻은 숫자의 차이로 비접근 데이터를 셀 수 있는가,
 * {@code assigneeId} 로 비접근 Task 를 셀 수 있는가.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DashboardAccessSecurityTest extends IntegrationTest {

    private static final String PROJECTS = "/api/v1/projects";
    private static final Set<String> CANARIES = Set.of("secret-", "archived-");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;
    private SecurityWorld world;
    private LocalDate worldToday;

    @BeforeAll
    void createApi() {
        api = new TestApi(mockMvc);
        world = SecurityWorld.create(api, "p7mx");
        worldToday = LocalDate.parse(DashboardApi.overview(world.manager).json("$.today"));
    }

    // ── M-39 · M-40 매트릭스 ────────────────────────────────────────────────────────────

    /** 셀 기대값(§6.1) — 401, 404(존재 은닉), 포함(200 + 대상이 범위에 든다), 제외(200 + 대상이 없다). */
    private enum Cell {
        UNAUTHENTICATED, HIDDEN, INCLUDED, EXCLUDED
    }

    /** 행 = operationId, 셀 = §6.2 M-39·M-40(+ 참여자 VIEWER·암묵 MANAGER 두 종류). */
    private static final Map<String, String> ROW_CELL_IDS = Map.of("getProjectDashboard", "M-39",
            "getDashboardOverview", "M-40", "listMyTasks", "M-40", "listOverdueTasks", "M-40");

    private static Map<SecurityWorld.Actor, Cell> columns(Cell outside) {
        Map<SecurityWorld.Actor, Cell> cells = new LinkedHashMap<>();
        cells.put(SecurityWorld.Actor.ANON, Cell.UNAUTHENTICATED);
        cells.put(SecurityWorld.Actor.OTHER, outside);
        cells.put(SecurityWorld.Actor.NONMEM, outside);
        for (SecurityWorld.Actor reader : List.of(SecurityWorld.Actor.VIEWER, SecurityWorld.Actor.PARTICIPANT_VIEWER,
                SecurityWorld.Actor.MEMBER, SecurityWorld.Actor.MANAGER, SecurityWorld.Actor.WS_ADMIN,
                SecurityWorld.Actor.WS_OWNER)) {
            cells.put(reader, Cell.INCLUDED);
        }
        return cells;
    }

    private static Map<String, Map<SecurityWorld.Actor, Cell>> matrixRows() {
        Map<String, Map<SecurityWorld.Actor, Cell>> rows = new LinkedHashMap<>();
        rows.put("getProjectDashboard", columns(Cell.HIDDEN));
        rows.put("getDashboardOverview", columns(Cell.EXCLUDED));
        rows.put("listMyTasks", columns(Cell.EXCLUDED));
        rows.put("listOverdueTasks", columns(Cell.EXCLUDED));
        return rows;
    }

    java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> matrix() {
        return matrixRows().entrySet().stream().flatMap(row -> row.getValue().entrySet().stream()
                .map(cell -> org.junit.jupiter.params.provider.Arguments.of(row.getKey() + " ("
                        + ROW_CELL_IDS.get(row.getKey()) + ") × " + cell.getKey() + " → " + cell.getValue(),
                        row.getKey(), cell.getKey(), cell.getValue())));
    }

    /**
     * M-39·M-40 — 행위자마다 셀마다 새 프로젝트 P(W1, manager 소유, member=MEMBER, viewer=VIEWER)에 지연 1·임박 1 Task 를 만들고(담당 =
     * 셀의 행위자가 담당자가 될 수 있으면 그 사람, 아니면 member — 참여자 VIEWER 열은 지연 Task 의 참여자), 만들기 <b>전후</b> 행위자의 응답을
     * 비교한다: 포함 = 범위에 든다(overview 의 Δ allTasks = 2·Δ overdue = 1·Δ dueSoon = 1·Δ projectCount = 1, Δ myTasks = 담당일 때만,
     * {@code projectId=P} 로 좁혀도 200, 지연 목록 Δ = 1·내 업무 Δ = 담당일 때만 — 참여는 담당이 아니다), 제외 = 모든 Δ 가 0 이고
     * {@code projectId=P} 는 무작위 UUID 와 같은 404, 담당자 필터로도 P 의 Task 를 세지 못한다. 프로젝트 대시보드는 200(카운트 = 2) 또는
     * 무작위 UUID 와 같은 404. 비로그인은 범위 파라미터가 있어도 401. 거부 셀마다 대조군(MANAGER 는 같은 P 를 본다), 본문에 내부 정보·
     * 이메일·카나리 없음.
     */
    @org.junit.jupiter.params.ParameterizedTest(name = "{0}")
    @org.junit.jupiter.params.provider.MethodSource("matrix")
    @Tag("TS-14")
    void everyDashboardOperationAnswersEveryActorAsTheMatrixSays(String label, String operationId,
            SecurityWorld.Actor actor, Cell expected) {
        Client client = world.client(actor);
        boolean assignable = actor == SecurityWorld.Actor.MEMBER || actor == SecurityWorld.Actor.MANAGER;
        RegisteredUser assignee = assignable ? world.user(actor) : world.member;
        Totals before = actor == SecurityWorld.Actor.ANON ? null : totals(client);

        String project = world.freshProject("secret-mx " + world.uniqueName(operationId), false);
        String overdueTask = task(world.manager, project, "secret-mx 지연 " + suffix(), "To Do",
                worldToday.minusDays(3), assignee, null);
        String soonTask = task(world.manager, project, "secret-mx 임박 " + suffix(), "In Progress",
                worldToday.plusDays(1), assignee, null);
        if (actor == SecurityWorld.Actor.PARTICIPANT_VIEWER) {
            TaskApi.replaceParticipants(world.manager, overdueTask, List.of(world.viewer.id())).expectStatus(200);
        }
        String random = UUID.randomUUID().toString();
        SoftAssertions softly = new SoftAssertions();
        List<ApiResponse> responses = new ArrayList<>();

        if (expected == Cell.UNAUTHENTICATED) {
            for (String path : List.of(pathOf(operationId, project), pathOf(operationId, project) + scopeQuery(operationId,
                    project), pathOf(operationId, project) + "?workspaceId=not-a-uuid")) {
                ApiResponse response = client.get(path);
                responses.add(response);
                softly.assertThat(response.status()).as("%s — %s", label, path).isEqualTo(401);
                softly.assertThat(response.code()).as("%s — %s", label, path).isEqualTo("AUTHENTICATION_REQUIRED");
            }
        } else if (operationId.equals("getProjectDashboard")) {
            ApiResponse response = client.get(projectDashboardPath(project));
            responses.add(response);
            if (expected == Cell.HIDDEN) {
                softly.assertThat(response.status()).as(label).isEqualTo(404);
                softly.assertThat(response.problemWithoutTraceAndInstance()).as("%s — 존재 은닉(§6.1 규칙 4)", label)
                        .isEqualTo(client.get(projectDashboardPath(random)).problemWithoutTraceAndInstance());
            } else {
                softly.assertThat(response.status()).as("%s — %s", label, response.body()).isEqualTo(200);
                if (response.status() == 200) {
                    softly.assertThat(response.<String>json("$.project.id")).as(label).isEqualTo(project);
                    softly.assertThat(response.<Integer>json("$.taskCounts.total")).as(label).isEqualTo(2);
                    softly.assertThat(response.<Integer>json("$.taskCounts.overdue")).as(label).isEqualTo(1);
                    softly.assertThat(response.<Integer>json("$.taskCounts.dueSoon")).as(label).isEqualTo(1);
                }
            }
        } else {
            Totals after = totals(client);
            boolean included = expected == Cell.INCLUDED;
            int mine = included && assignable ? 2 : 0;
            switch (operationId) {
                case "getDashboardOverview" -> {
                    softly.assertThat(after.allTotal() - before.allTotal()).as("%s — Δ allTasks.total", label)
                            .isEqualTo(included ? 2 : 0);
                    softly.assertThat(after.allOverdue() - before.allOverdue()).as("%s — Δ overdue", label)
                            .isEqualTo(included ? 1 : 0);
                    softly.assertThat(after.allDueSoon() - before.allDueSoon()).as("%s — Δ dueSoon", label)
                            .isEqualTo(included ? 1 : 0);
                    softly.assertThat(after.projectCount() - before.projectCount()).as("%s — Δ projectCount", label)
                            .isEqualTo(included ? 1 : 0);
                    softly.assertThat(after.myTotal() - before.myTotal()).as("%s — Δ myTasks.total", label)
                            .isEqualTo(mine);
                }
                case "listMyTasks" -> {
                    softly.assertThat(after.myTaskElements() - before.myTaskElements()).as("%s — Δ 내 업무", label)
                            .isEqualTo(mine);
                    ApiResponse scoped = client.get(MY_TASKS + "?projectId=" + project);
                    responses.add(scoped);
                    if (included) {
                        softly.assertThat(scoped.status()).as("%s — projectId=P 는 범위 안", label).isEqualTo(200);
                        softly.assertThat(scoped.status() == 200 ? Set.copyOf(DashboardApi.itemIds(scoped)) : Set.of())
                                .as("%s — 담당일 때만(참여 ≠ 담당)", label)
                                .isEqualTo(mine == 2 ? Set.of(overdueTask, soonTask) : Set.of());
                    } else {
                        assertHiddenLikeRandom(softly, label, client, MY_TASKS + "?projectId=", project);
                    }
                }
                default -> {
                    softly.assertThat(after.overdueElements() - before.overdueElements()).as("%s — Δ 지연", label)
                            .isEqualTo(included ? 1 : 0);
                    ApiResponse byAssignee = client.get(OVERDUE + "?size=100&assigneeId=" + assignee.id());
                    responses.add(byAssignee);
                    softly.assertThat(DashboardApi.itemIds(byAssignee).contains(overdueTask))
                            .as("%s — assigneeId 로 P 의 Task 를 셀 수 있는가", label).isEqualTo(included);
                    if (included) {
                        ApiResponse scoped = client.get(OVERDUE + "?projectId=" + project).expectStatus(200);
                        responses.add(scoped);
                        softly.assertThat(DashboardApi.itemIds(scoped)).as(label).containsExactly(overdueTask);
                    } else {
                        assertHiddenLikeRandom(softly, label, client, OVERDUE + "?projectId=", project);
                    }
                }
            }
        }
        if (expected != Cell.INCLUDED) {
            softly.assertThat(DashboardApi.itemIds(world.manager.browser().get(OVERDUE + "?projectId=" + project)
                    .expectStatus(200))).as("%s — 대조군: MANAGER 는 P 의 지연 Task 를 본다(§6.1 규칙 2)", label)
                    .containsExactly(overdueTask);
        }
        for (ApiResponse response : responses) {
            SecurityWorld.assertNoInternals(label, response);
            SecurityWorld.assertNoEmails(label, response);
            if (expected != Cell.INCLUDED) {
                softly.assertThat(response.body()).as("%s — 거부·제외 응답에 P 의 이름·제목 없음", label)
                        .doesNotContain("secret-mx");
            }
        }
        softly.assertAll();
    }

    /** 가드: 계약에서 Phase 7 로 구현된 dashboard 오퍼레이션이 모두 행이 있고(4), 각 행의 요청이 그 operationId 에 닿는다. */
    @Test
    void theMatrixCoversEveryPhase7DashboardOperation() {
        Map<String, Map<SecurityWorld.Actor, Cell>> rows = matrixRows();
        assertThat(rows.keySet()).containsExactlyInAnyOrderElementsOf(
                SecurityWorld.implementedOperations(7, Set.of("dashboard"))).hasSize(4);
        String id = UUID.randomUUID().toString();
        rows.forEach((operationId, cells) -> {
            assertThat(SecurityWorld.operationIdOf(org.springframework.http.HttpMethod.GET, pathOf(operationId, id)))
                    .as(operationId).isEqualTo(operationId);
            assertThat(cells).as(operationId).hasSize(9);
        });
    }

    private static String pathOf(String operationId, String projectId) {
        return switch (operationId) {
            case "getProjectDashboard" -> projectDashboardPath(projectId);
            case "getDashboardOverview" -> OVERVIEW;
            case "listMyTasks" -> MY_TASKS;
            case "listOverdueTasks" -> OVERDUE;
            default -> throw new IllegalArgumentException(operationId);
        };
    }

    private static String scopeQuery(String operationId, String projectId) {
        return switch (operationId) {
            case "listMyTasks", "listOverdueTasks" -> "?projectId=" + projectId;
            case "getDashboardOverview" -> "?workspaceId=" + projectId;
            default -> "";
        };
    }

    /** 행위자의 범위 전체 수 — overview 의 수·내 업무·지연 목록의 {@code totalElements}. */
    private record Totals(int projectCount, int allTotal, int allOverdue, int allDueSoon, int myTotal,
            long myTaskElements, long overdueElements) {
    }

    private static Totals totals(Client client) {
        ApiResponse overview = client.get(OVERVIEW).expectStatus(200);
        return new Totals(overview.json("$.projectCount"), overview.json("$.allTasks.total"),
                overview.json("$.allTasks.overdue"), overview.json("$.allTasks.dueSoon"), overview.json("$.myTasks.total"),
                DashboardApi.totalElements(client.get(MY_TASKS).expectStatus(200)),
                DashboardApi.totalElements(client.get(OVERDUE).expectStatus(200)));
    }

    private static void assertHiddenLikeRandom(SoftAssertions softly, String label, Client client, String prefix,
            String hiddenId) {
        ApiResponse hidden = client.get(prefix + hiddenId);
        ApiResponse random = client.get(prefix + UUID.randomUUID());
        softly.assertThat(hidden.status()).as("%s — %s", label, prefix).isEqualTo(404);
        softly.assertThat(hidden.code()).as("%s — %s", label, prefix).isEqualTo("RESOURCE_NOT_FOUND");
        softly.assertThat(hidden.problemWithoutTraceAndInstance()).as("%s — %s 존재 은닉(무작위 UUID 와 같은 본문)", label,
                prefix).isEqualTo(random.problemWithoutTraceAndInstance());
    }

    // ── 권한 변화 직후 (§6.1 규칙 5 — 캐시 없음) ─────────────────────────────────────────────

    /**
     * 같은 세션의 <b>다음 요청</b>부터: (a) U 를 P1 에서 제거 → overview·내 업무·지연 목록·{@code listProjects} 에서 P1 이 빠지고
     * {@code projectId=P1}·P1 대시보드는 무작위 UUID 와 같은 404, P1 의 기존 배정 알림도 목록·미읽음 수에서 빠진다(TS-14 — 행은 남는다)
     * (b) 동료를 VIEWER 로 강등 → 읽기는 그대로(전체 수·P1 범위·대시보드 200), 담당은 해제돼 내 담당 수만 준다(D-044) (c) 구성원 행 없는
     * 워크스페이스 ADMIN → MEMBER → 암묵 MANAGER 와 함께 P1·P2 가 빠지고 404 (d) 워크스페이스에서 제거 → {@code workspaceId=W1} 404,
     * W1 의 모든 프로젝트가 빠진다 (e) 다시 들이면 바로 다시 보인다.
     */
    @Test
    @Tag("TS-14")
    @Tag("AC-245")
    void revokedAccessDisappearsFromTheVeryNextDashboardRequest() {
        Ts14 s = ts14("p7ts14d");
        Client u = s.viewer().browser();
        SoftAssertions softly = new SoftAssertions();

        // (a) 프로젝트 구성원 제거
        long p1Notifications = notificationsOf(s.viewer(), s.p1());
        int unreadBefore = com.taskflow.support.api.NotificationApi.unreadCount(s.viewer());
        softly.assertThat(p1Notifications).as("전제 — P1 배정 알림이 있다").isPositive();
        s.lead().browser().delete(PROJECTS + "/" + s.p1() + "/members/" + s.viewer().id()).expectStatus(204);
        ApiResponse overview = u.get(OVERVIEW).expectStatus(200);
        softly.assertThat(overview.<Integer>json("$.projectCount")).as("(a) 개인만").isEqualTo(1);
        softly.assertThat(counts(overview, "$.allTasks")).as("(a) allTasks = 개인 프로젝트뿐")
                .isEqualTo(s.oracle(t -> t.projectId().equals(s.personal())));
        softly.assertThat(u.get(MY_TASKS + "?size=100").expectStatus(200).<List<String>>json("$.items[*].projectId"))
                .as("(a) 내 업무에 P1 없음").containsOnly(s.personal());
        softly.assertThat(DashboardApi.itemIds(u.get(OVERDUE + "?size=100").expectStatus(200))).as("(a) 지연 목록 비었다")
                .isEmpty();
        assertHiddenLikeRandom(softly, "(a) 제거 뒤", u, MY_TASKS + "?projectId=", s.p1());
        assertHiddenLikeRandom(softly, "(a) 제거 뒤", u, OVERDUE + "?projectId=", s.p1());
        assertHiddenLikeRandom(softly, "(a) 제거 뒤", u, "/api/v1/dashboard/projects/", s.p1());
        softly.assertThat(u.get(PROJECTS + "?size=100").expectStatus(200).<List<String>>json("$.items[*].id"))
                .as("(a) listProjects").doesNotContain(s.p1());
        softly.assertThat(u.get(OVERVIEW + "?workspaceId=" + s.w1()).expectStatus(200).<Integer>json("$.projectCount"))
                .as("(a) W1 구성원이라 범위는 200, 접근 가능한 프로젝트 0").isZero();
        softly.assertThat(notificationsOf(s.viewer(), s.p1())).as("(a) P1 알림이 목록에서 빠진다").isZero();
        softly.assertThat(com.taskflow.support.api.NotificationApi.unreadCount(s.viewer()))
                .as("(a) 미읽음 수도 준다").isEqualTo(unreadBefore - (int) p1Notifications);
        softly.assertThat(jdbc.sql("SELECT COUNT(*) FROM notifications WHERE recipient_id = :u AND project_id = :p")
                .param("u", s.viewer().id()).param("p", UUID.fromString(s.p1())).query(Long.class).single())
                .as("(a) 알림 행은 지우지 않는다(D-046)").isEqualTo(p1Notifications);

        // (b) VIEWER 강등 — 읽기 유지, 담당 해제
        Client colleague = s.colleague().browser();
        ApiResponse colleagueBefore = colleague.get(OVERVIEW + "?workspaceId=" + s.w1()).expectStatus(200);
        long version = jdbc.sql("SELECT version FROM project_members WHERE project_id = :p AND user_id = :u")
                .param("p", UUID.fromString(s.p1())).param("u", s.colleague().id()).query(Long.class).single();
        s.lead().browser().patch(PROJECTS + "/" + s.p1() + "/members/" + s.colleague().id(),
                Map.of("role", "VIEWER", "version", version)).expectStatus(200);
        ApiResponse colleagueAfter = colleague.get(OVERVIEW + "?workspaceId=" + s.w1()).expectStatus(200);
        softly.assertThat(counts(colleagueAfter, "$.allTasks")).as("(b) 강등 뒤에도 읽는 범위는 그대로")
                .isEqualTo(counts(colleagueBefore, "$.allTasks"));
        // P1 에서 colleague 가 맡은 Task 수(완료·나중·요약·하위 — WBS-06 이 요약을 더해 3 → 4)는 시드에서 센다
        long colleagueP1 = s.seeds().stream().filter(t -> t.projectId().equals(s.p1()) && !t.archived()
                && s.colleague().id().equals(t.assigneeId())).count();
        softly.assertThat(colleagueP1).as("전제 — colleague 의 P1 담당").isEqualTo(4);
        softly.assertThat(colleagueAfter.<Integer>json("$.myTasks.total")).as("(b) P1 담당은 해제(D-044) — P2 담당만")
                .isEqualTo(colleagueBefore.<Integer>json("$.myTasks.total") - (int) colleagueP1);
        softly.assertThat(colleague.get(MY_TASKS + "?projectId=" + s.p1()).expectStatus(200).<Integer>json(
                "$.totalElements")).as("(b) P1 은 범위 안(200), 담당 0").isZero();
        colleague.get(projectDashboardPath(s.p1())).expectStatus(200);

        // (c) 구성원 행 없는 워크스페이스 ADMIN → MEMBER
        RegisteredUser exAdmin = api.register("p7ts14d-exadmin");
        addWorkspaceMember(s.lead(), s.w1(), exAdmin, "ADMIN");
        Client admin = exAdmin.browser();
        softly.assertThat(admin.get(OVERVIEW).expectStatus(200).<Integer>json("$.projectCount"))
                .as("(c) 전제 — 암묵 MANAGER 로 P1·P2·개인(보관 P4 제외)").isEqualTo(3);
        admin.get(projectDashboardPath(s.p2())).expectStatus(200);
        long adminVersion = jdbc.sql("SELECT version FROM workspace_members WHERE workspace_id = :w AND user_id = :u")
                .param("w", UUID.fromString(s.w1())).param("u", exAdmin.id()).query(Long.class).single();
        s.lead().browser().patch("/api/v1/workspaces/" + s.w1() + "/members/" + exAdmin.id(),
                Map.of("role", "MEMBER", "version", adminVersion)).expectStatus(200);
        softly.assertThat(admin.get(OVERVIEW).expectStatus(200).<Integer>json("$.projectCount")).as("(c) 개인만")
                .isEqualTo(1);
        softly.assertThat(admin.get(OVERDUE + "?size=100").expectStatus(200).<List<String>>json("$.items[*].projectId"))
                .as("(c) 지연 목록에 W1 프로젝트 없음").doesNotContain(s.p1(), s.p2());
        assertHiddenLikeRandom(softly, "(c) 강등 뒤", admin, "/api/v1/dashboard/projects/", s.p2());
        assertHiddenLikeRandom(softly, "(c) 강등 뒤", admin, OVERDUE + "?projectId=", s.p1());

        // (d) 워크스페이스 구성원 제거 → (e) 다시 들이면 바로 보인다
        s.lead().browser().delete("/api/v1/workspaces/" + s.w1() + "/members/" + s.colleague().id()).expectStatus(204);
        assertHiddenLikeRandom(softly, "(d) 워크스페이스 제거 뒤", colleague, OVERVIEW + "?workspaceId=", s.w1());
        assertHiddenLikeRandom(softly, "(d) 워크스페이스 제거 뒤", colleague, "/api/v1/dashboard/projects/", s.p1());
        softly.assertThat(colleague.get(OVERVIEW).expectStatus(200).<Integer>json("$.projectCount")).as("(d) 개인만")
                .isEqualTo(1);
        addWorkspaceMember(s.lead(), s.w1(), s.colleague(), "MEMBER");
        addProjectMember(s.lead(), s.p1(), s.colleague(), "MEMBER");
        softly.assertThat(colleague.get(OVERVIEW + "?workspaceId=" + s.w1()).expectStatus(200)
                .<Integer>json("$.projectCount")).as("(e) 다시 들이면 다음 요청부터 P1").isEqualTo(1);
        colleague.get(projectDashboardPath(s.p1())).expectStatus(200);
        softly.assertAll();
    }

    private long notificationsOf(RegisteredUser recipient, String projectId) {
        return com.taskflow.support.api.NotificationApi.notifications(recipient).stream()
                .filter(item -> item.get("project") instanceof Map<?, ?> project && projectId.equals(project.get("id")))
                .count();
    }

    // ── V-14 — 범위 파라미터 ─────────────────────────────────────────────────────────────

    /**
     * V-14·README §3 — 범위 파라미터({@code workspaceId}·{@code projectId})가 읽을 수 없는 대상이면 <b>무작위 UUID 와 problem 필드 단위로
     * 같은</b> 404: 다른 워크스페이스·다른 사용자의 개인 워크스페이스·같은 워크스페이스의 비구성원 프로젝트(보관된 것 포함)·다른 워크스페이스
     * 프로젝트·다른 사람의 개인 프로젝트·다른 종류의 ID(프로젝트 ID 를 {@code workspaceId} 로, 워크스페이스·Task·사용자 ID 를 {@code projectId}
     * 로). 대조군: 읽을 수 있는 범위는 200, 대문자 UUID 는 소문자와 같은 응답, 보관됐지만 읽을 수 있는 P4 는 200 빈 결과(D-081). 형식 오류
     * (UUID 가 아님·반복)는 400 {@code INVALID_FORMAT}(위치 = 파라미터)이고 범위의 접근 판정보다 먼저, 비로그인은 형식보다 먼저 401.
     */
    @Test
    @Tag("V-14")
    void v14RangeParametersOutsideTheViewersAccessAreNotFoundExactlyLikeUnknownIds() {
        Ts14 s = ts14("p7v14");
        Client u = s.viewer().browser();
        String archivedHidden = createProject(s.lead(), s.w1(), "secret-보관 비구성원 " + suffix());
        s.lead().browser().post(PROJECTS + "/" + archivedHidden + "/archive",
                Map.of("version", projectVersion(s.lead(), archivedHidden))).expectStatus(200);
        String outsiderPersonalProject = s.outsider().browser().get(PROJECTS + "?workspaceId="
                + s.outsider().personalWorkspaceId()).expectStatus(200).<List<String>>json("$.items[*].id").getFirst();
        String someTask = s.idOf("P1 지연 U");
        SoftAssertions softly = new SoftAssertions();

        Map<String, List<String>> hidden = new LinkedHashMap<>();
        hidden.put("workspaceId", List.of(s.w2(), s.outsider().personalWorkspaceId().toString(), s.p1(), someTask,
                s.viewer().id().toString()));
        hidden.put("projectId", List.of(s.p2(), archivedHidden, s.p3(), outsiderPersonalProject, s.w1(), someTask,
                s.viewer().personalWorkspaceId().toString(), s.viewer().id().toString()));
        Map<String, List<String>> endpoints = Map.of("workspaceId", List.of(OVERVIEW, MY_TASKS, OVERDUE),
                "projectId", List.of(MY_TASKS, OVERDUE));
        hidden.forEach((parameter, values) -> {
            for (String endpoint : endpoints.get(parameter)) {
                String prefix = endpoint + "?" + parameter + "=";
                Map<String, Object> reference = u.get(prefix + UUID.randomUUID()).expectProblem(404, "RESOURCE_NOT_FOUND")
                        .problemWithoutTraceAndInstance();
                for (String value : values) {
                    ApiResponse response = u.get(prefix + value);
                    softly.assertThat(response.status()).as("%s%s", prefix, value).isEqualTo(404);
                    softly.assertThat(response.problemWithoutTraceAndInstance()).as("%s%s — 무작위 UUID 와 같은 본문", prefix,
                            value).isEqualTo(reference);
                    softly.assertThat(response.body()).as("%s%s — 카나리 없음", prefix, value).doesNotContain("secret-");
                    ApiResponse upper = u.get(prefix + value.toUpperCase(java.util.Locale.ROOT));
                    softly.assertThat(upper.problemWithoutTraceAndInstance()).as("%s%s 대문자", prefix, value)
                            .isEqualTo(reference);
                }
            }
        });

        for (String endpoint : List.of(OVERVIEW, MY_TASKS, OVERDUE)) {
            ApiResponse lower = u.get(endpoint + "?workspaceId=" + s.w1()).expectStatus(200);
            ApiResponse upper = u.get(endpoint + "?workspaceId=" + s.w1().toUpperCase(java.util.Locale.ROOT))
                    .expectStatus(200);
            softly.assertThat(upper.jsonMap()).as("%s 대문자 workspaceId = 소문자", endpoint).isEqualTo(lower.jsonMap());
        }
        for (String endpoint : List.of(MY_TASKS, OVERDUE)) {
            softly.assertThat(DashboardApi.totalElements(u.get(endpoint + "?projectId=" + s.p4()).expectStatus(200)))
                    .as("%s — 보관됐지만 읽을 수 있는 P4 → 200 빈 결과", endpoint).isZero();
            softly.assertThat(DashboardApi.totalElements(u.get(endpoint + "?projectId=" + s.p1().toUpperCase(
                    java.util.Locale.ROOT)).expectStatus(200))).as("%s 대문자 projectId", endpoint)
                    .isEqualTo(DashboardApi.totalElements(u.get(endpoint + "?projectId=" + s.p1()).expectStatus(200)));
        }

        String id = UUID.randomUUID().toString();
        List<String> malformed = List.of("not-a-uuid", id.replace("-", ""), "1-2-3-4-5", "urn:uuid:" + id, id + "0",
                id.substring(1), "%7B" + id + "%7D", id + "," + id);
        for (String parameter : List.of("workspaceId", "projectId")) {
            for (String endpoint : endpoints.get(parameter)) {
                for (String value : malformed) {
                    assertFormatError(softly, u.get(endpoint + "?" + parameter + "=" + value), parameter,
                            endpoint + " " + value);
                }
                String readable = parameter.equals("workspaceId") ? s.w1() : s.p1();
                assertFormatError(softly, u.get(endpoint + "?" + parameter + "=" + readable + "&" + parameter + "="
                        + readable), parameter, endpoint + " 같은 값 반복");
                String hiddenValue = parameter.equals("workspaceId") ? s.w2() : s.p2();
                assertFormatError(softly, u.get(endpoint + "?" + parameter + "=" + hiddenValue + "&" + parameter + "="
                        + readable), parameter, endpoint + " 숨은 값 + 읽을 수 있는 값");
                ApiResponse anonymous = api.anonymous().get(endpoint + "?" + parameter + "=not-a-uuid");
                softly.assertThat(anonymous.status()).as("%s — 비로그인은 형식보다 먼저 401", endpoint).isEqualTo(401);
            }
        }
        ApiResponse order = u.get(MY_TASKS + "?projectId=" + s.p2() + "&sort=bogus");
        softly.assertThat(order.status()).as("쿼리 형식(400)이 범위 접근(404)보다 먼저").isEqualTo(400);
        softly.assertThat(SecurityWorld.fieldErrorPaths(order)).containsExactly("sort");
        softly.assertAll();
    }

    private static void assertFormatError(SoftAssertions softly, ApiResponse response, String parameter, String label) {
        softly.assertThat(response.status()).as("%s — %s", label, response.body()).isEqualTo(400);
        softly.assertThat(response.code()).as(label).isEqualTo("VALIDATION_FAILED");
        softly.assertThat(SecurityWorld.fieldErrorPaths(response)).as(label).containsExactly(parameter);
        softly.assertThat(SecurityWorld.fieldErrorCodes(response)).as(label).containsExactly("INVALID_FORMAT");
    }

    // ── TS-14 — 비접근·보관 데이터가 어떤 대시보드 응답에도 없다 ─────────────────────────────────────

    /**
     * TS-14 핵심 단언 — overview·my-tasks·overdue 의 모든 항목이 P1·개인 프로젝트의 것이고, 수(8필드)·{@code totalElements}·항목 집합이 시드로
     * 계산한 오라클과 정확히 같다(보관 Task·보관 프로젝트 P4·비구성원 P2·다른 워크스페이스 P3 제외). {@code listProjects} 기본 목록에도
     * P2·P3·P4 가 없고 P1 의 {@code taskCounts} 는 오라클과 같다. {@code getProjectDashboard} 는 P2·P3 → 무작위 UUID 와 같은 404, P4 → 200
     * (계약), P1 → 오라클. 위 응답 본문 어디에도 P2·P3·P4 의 이름·Task 제목 카나리가 없다(P4 대시보드·보관 목록만 예외).
     */
    @Test
    @Tag("TS-14")
    @Tag("AC-244")
    void ts14InaccessibleAndArchivedDataReachNoDashboardResponse() {
        Ts14 s = ts14("p7ts14a");
        Client u = s.viewer().browser();
        SoftAssertions softly = new SoftAssertions();
        List<ApiResponse> mustBeClean = new ArrayList<>();

        ApiResponse overview = u.get(OVERVIEW).expectStatus(200);
        mustBeClean.add(overview);
        softly.assertThat(overview.<Integer>json("$.projectCount")).as("projectCount — P1·개인(P2·P3·보관 P4 제외)")
                .isEqualTo(2);
        softly.assertThat(overview.<Object>json("$.workspaceId")).as("범위를 좁히지 않음").isNull();
        softly.assertThat(counts(overview, "$.allTasks")).as("allTasks = 오라클").isEqualTo(s.oracle(t -> true));
        softly.assertThat(counts(overview, "$.myTasks")).as("myTasks = 오라클(담당 = U)")
                .isEqualTo(s.oracle(t -> s.viewer().id().equals(t.assigneeId())));

        Map<String, Predicate<Seed>> myTaskQueries = new LinkedHashMap<>();
        myTaskQueries.put("?size=100", t -> true);
        myTaskQueries.put("?dueSoon=true&size=100", t -> dueSoon(t, s.today(), s.dueSoonDays()));
        myTaskQueries.put("?statusCategory=NOT_STARTED&statusCategory=IN_PROGRESS&size=100", Ts14::open);
        myTaskQueries.put("?statusCategory=DONE&statusCategory=CANCELLED&size=100", t -> !open(t));
        myTaskQueries.put("?dueAfter=" + s.today().minusDays(30) + "&dueBefore=" + s.today().plusDays(30)
                + "&sort=title&size=100", t -> t.due() != null);
        myTaskQueries.put("?sort=updatedAt,desc&sort=priority&size=100", t -> true);
        myTaskQueries.forEach((query, filter) -> {
            ApiResponse page = u.get(MY_TASKS + query).expectStatus(200);
            mustBeClean.add(page);
            Set<String> expected = s.ids(t -> s.viewer().id().equals(t.assigneeId()) && filter.test(t));
            softly.assertThat(Set.copyOf(DashboardApi.itemIds(page))).as("my-tasks%s — 항목 = 오라클", query)
                    .isEqualTo(expected);
            softly.assertThat(DashboardApi.totalElements(page)).as("my-tasks%s — totalElements", query)
                    .isEqualTo(expected.size());
            softly.assertThat(page.<List<String>>json("$.items[*].projectId")).as("my-tasks%s — 프로젝트", query)
                    .allMatch(s.visibleProjects()::contains);
        });

        Map<String, Predicate<Seed>> overdueQueries = new LinkedHashMap<>();
        overdueQueries.put("?size=100", t -> true);
        overdueQueries.put("?sort=priority,desc&sort=updatedAt&size=100", t -> true);
        for (RegisteredUser assignee : List.of(s.viewer(), s.colleague(), s.lead(), s.outsider())) {
            overdueQueries.put("?assigneeId=" + assignee.id() + "&size=100", t -> assignee.id().equals(t.assigneeId()));
        }
        overdueQueries.put("?assigneeId=" + s.colleague().id() + "&assigneeId=" + s.outsider().id() + "&size=100",
                t -> s.colleague().id().equals(t.assigneeId()) || s.outsider().id().equals(t.assigneeId()));
        overdueQueries.forEach((query, filter) -> {
            ApiResponse page = u.get(OVERDUE + query).expectStatus(200);
            mustBeClean.add(page);
            Set<String> expected = s.ids(t -> overdue(t, s.today()) && filter.test(t));
            softly.assertThat(Set.copyOf(DashboardApi.itemIds(page))).as("overdue%s — 항목 = 오라클", query)
                    .isEqualTo(expected);
            softly.assertThat(DashboardApi.totalElements(page)).as("overdue%s — totalElements", query)
                    .isEqualTo(expected.size());
        });
        softly.assertThat(DashboardApi.totalElements(u.get(OVERDUE + "?assigneeId=" + s.colleague().id())
                .expectStatus(200))).as("동료의 지연 Task 는 P2 에만 있다 — assigneeId 로 비접근 Task 를 셀 수 없다").isZero();
        softly.assertThat(DashboardApi.totalElements(u.get(OVERDUE + "?assigneeId=" + s.outsider().id())
                .expectStatus(200))).as("외부인의 지연 Task 는 P3 에만 있다").isZero();

        ApiResponse projects = u.get(PROJECTS + "?size=100").expectStatus(200);
        mustBeClean.add(projects);
        softly.assertThat(projects.<List<String>>json("$.items[*].id")).as("listProjects 기본 — P1·개인만")
                .containsExactlyInAnyOrderElementsOf(s.visibleProjects());
        List<Map<String, Object>> p1Items = projects.json("$.items[?(@.id == '" + s.p1() + "')].taskCounts");
        softly.assertThat(p1Items).hasSize(1);
        if (p1Items.size() == 1) {
            softly.assertThat(normalize(p1Items.getFirst())).as("listProjects P1.taskCounts = 오라클")
                    .isEqualTo(s.oracle(t -> t.projectId().equals(s.p1())));
        }
        ApiResponse archived = u.get(PROJECTS + "?archived=true&size=100").expectStatus(200);
        softly.assertThat(archived.<List<String>>json("$.items[*].id")).as("listProjects archived=true — U 가 구성원인 P4 만")
                .containsExactly(s.p4());

        ApiResponse p1 = u.get(projectDashboardPath(s.p1())).expectStatus(200);
        mustBeClean.add(p1);
        softly.assertThat(counts(p1, "$.taskCounts")).as("P1 대시보드 = 오라클")
                .isEqualTo(s.oracle(t -> t.projectId().equals(s.p1())));
        Map<String, Object> missing = u.get(projectDashboardPath(UUID.randomUUID().toString()))
                .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();
        for (String hidden : List.of(s.p2(), s.p3())) {
            ApiResponse response = u.get(projectDashboardPath(hidden)).expectProblem(404, "RESOURCE_NOT_FOUND");
            mustBeClean.add(response);
            softly.assertThat(response.problemWithoutTraceAndInstance()).as("읽을 수 없는 프로젝트 = 무작위 UUID")
                    .isEqualTo(missing);
        }
        ApiResponse p4 = u.get(projectDashboardPath(s.p4())).expectStatus(200);
        softly.assertThat(counts(p4, "$.taskCounts")).as("보관 P4 의 대시보드는 200 — 그 프로젝트의 보관되지 않은 Task(계약)")
                .isEqualTo(s.oracleOf(s.p4()));
        for (Map.Entry<String, ApiResponse> dashboard : Map.of(s.p1(), p1, s.p4(), p4).entrySet()) {
            List<String> members = u.get(PROJECTS + "/" + dashboard.getKey() + "/members").expectStatus(200)
                    .json("$.items[*].userId");
            List<String> assignees = dashboard.getValue().json("$.byAssignee[*].assignee.id");
            softly.assertThat(assignees).as("byAssignee 의 사람 ⊆ 그 프로젝트의 구성원(U 가 이미 보는 사람뿐)")
                    .isNotEmpty().allMatch(members::contains);
            SecurityWorld.assertNoEmails("byAssignee", dashboard.getValue());
        }

        for (ApiResponse response : mustBeClean) {
            for (String canary : CANARIES) {
                softly.assertThat(response.body()).as("응답에 P2·P3·P4 의 이름·제목이 없다(%s)", canary)
                        .doesNotContain(canary);
            }
            SecurityWorld.assertNoInternals("TS-14", response);
            SecurityWorld.assertNoEmails("TS-14", response);
        }
        softly.assertAll();
    }

    /**
     * 차분 — U 가 볼 수 없는 데이터(P2·P3·보관 P4·새 비구성원 프로젝트·다른 워크스페이스)에 지연·임박·완료 Task 를 더하고, 상태를 바꾸고,
     * 보관하고, 보관 P4 를 잠깐 복원해 U 에게 지연·임박 Task 를 배정한 뒤 다시 보관해도 <b>U 의 모든 대시보드 응답이 바이트 단위로 같다</b>
     * ({@code traceId}·{@code instance} 제외). 대조군: 같은 변경을 P1 에 하면 응답이 바뀐다(스냅샷이 둔하지 않다). P4 를 직접 가리키는
     * 응답(P4 대시보드·보관 목록)은 계약상 P4 를 보여 주므로 뺀다.
     */
    @Test
    @Tag("TS-14")
    void ts14ChangingInaccessibleDataChangesNothingTheViewerSees() {
        Ts14 s = ts14("p7ts14b");
        List<String> paths = viewerPaths(s);
        Map<String, Object> before = snapshot(s.viewer(), paths);

        LocalDate today = s.today();
        task(s.lead(), s.p2(), "secret-추가 지연", "To Do", today.minusDays(1), s.colleague(), null);
        task(s.lead(), s.p2(), "secret-추가 임박", "In Progress", today, null, null);
        task(s.lead(), s.p2(), "secret-추가 완료", "Done", today.minusDays(9), s.colleague(), null);
        TaskApi.patch(s.lead(), s.idOf("secret-T2 임박"),
                Map.of("statusId", WorkflowApi.statusId(s.lead(), s.p2(), "In Progress"))).expectStatus(200);
        TaskApi.archive(s.lead(), s.idOf("secret-T2 완료")).expectStatus(200);
        task(s.outsider(), s.p3(), "secret-추가 W2 지연", "To Do", today.minusDays(7), s.outsider(), null);
        task(s.outsider(), s.p3(), "secret-추가 W2 임박", "To Do", today.plusDays(1), null, null);
        s.lead().browser().post(PROJECTS + "/" + s.p4() + "/restore",
                Map.of("version", projectVersion(s.lead(), s.p4()))).expectStatus(200);
        task(s.lead(), s.p4(), "archived-추가 지연 U", "To Do", today.minusDays(2), s.viewer(), null);
        task(s.lead(), s.p4(), "archived-추가 임박 U", "In Progress", today.plusDays(1), s.viewer(), null);
        s.lead().browser().post(PROJECTS + "/" + s.p4() + "/archive",
                Map.of("version", projectVersion(s.lead(), s.p4()))).expectStatus(200);
        String p5 = createProject(s.lead(), s.w1(), "secret-P5 " + suffix());
        task(s.lead(), p5, "secret-P5 지연", "To Do", today.minusDays(3), s.lead(), null);
        String w2b = createProject(s.outsider(), s.w2(), "secret-P3b " + suffix());
        task(s.outsider(), w2b, "secret-P3b 임박", "To Do", today.plusDays(2), s.outsider(), null);

        Map<String, Object> after = snapshot(s.viewer(), paths);
        assertThat(after).as("비접근 데이터를 바꿔도 U 의 응답은 그대로(추론 불가)").isEqualTo(before);

        task(s.lead(), s.p1(), "대조군 지연", "To Do", today.minusDays(1), s.viewer(), null);
        Map<String, Object> control = snapshot(s.viewer(), paths);
        assertThat(control).as("대조군 — P1 에 더하면 응답이 바뀐다").isNotEqualTo(before);
    }

    /**
     * 범위를 좁히고 넓혀 얻은 숫자의 차이로 비접근 데이터를 셀 수 없다: 전체 = W1 + 개인(8필드·{@code projectCount}·두 목록의
     * {@code totalElements}), W1 은 P2·P4 가 있어도 P1 하나와 같다({@code workspaceId=W1} ≡ {@code projectId=P1} ≡ P1 대시보드), 교집합이
     * 비면 200 빈 결과, 보관됐지만 읽을 수 있는 P4 를 {@code projectId} 로 주면 200 빈 결과(D-081 — 404 는 "없음·접근 불가"에만). 담당자
     * 필터는 어떤 사람(동료·리드·외부인·무작위)으로도 범위 밖 Task 를 세지 못한다.
     */
    @Test
    @Tag("TS-14")
    void ts14NarrowingOrWideningTheRangeOnlyEverSplitsWhatIsReadable() {
        Ts14 s = ts14("p7ts14c");
        Client u = s.viewer().browser();
        String personalWs = s.viewer().personalWorkspaceId().toString();
        SoftAssertions softly = new SoftAssertions();

        ApiResponse all = u.get(OVERVIEW).expectStatus(200);
        ApiResponse w1 = u.get(OVERVIEW + "?workspaceId=" + s.w1()).expectStatus(200);
        ApiResponse personal = u.get(OVERVIEW + "?workspaceId=" + personalWs).expectStatus(200);
        for (String part : List.of("$.allTasks", "$.myTasks")) {
            Map<String, Object> sum = sum(counts(w1, part), counts(personal, part));
            Map<String, Object> whole = counts(all, part);
            for (String field : List.of("total", "notStarted", "inProgress", "done", "cancelled", "overdue", "dueSoon")) {
                softly.assertThat(whole.get(field)).as("%s.%s — 전체 = W1 + 개인", part, field).isEqualTo(sum.get(field));
            }
        }
        softly.assertThat(all.<Integer>json("$.projectCount"))
                .isEqualTo(w1.<Integer>json("$.projectCount") + personal.<Integer>json("$.projectCount"));
        softly.assertThat(w1.<Integer>json("$.projectCount")).as("W1 — P2·보관 P4 는 세지 않는다").isEqualTo(1);
        softly.assertThat(w1.<String>json("$.workspaceId")).isEqualTo(s.w1());
        ApiResponse p1Dashboard = u.get(projectDashboardPath(s.p1())).expectStatus(200);
        softly.assertThat(counts(w1, "$.allTasks")).as("W1 의 allTasks ≡ P1 대시보드 — P2 의 수가 차이로 드러나지 않는다")
                .isEqualTo(counts(p1Dashboard, "$.taskCounts"));

        for (String list : List.of(MY_TASKS, OVERDUE)) {
            long whole = DashboardApi.totalElements(u.get(list).expectStatus(200));
            long inW1 = DashboardApi.totalElements(u.get(list + "?workspaceId=" + s.w1()).expectStatus(200));
            long inPersonal = DashboardApi.totalElements(u.get(list + "?workspaceId=" + personalWs).expectStatus(200));
            long inP1 = DashboardApi.totalElements(u.get(list + "?projectId=" + s.p1()).expectStatus(200));
            long both = DashboardApi.totalElements(u.get(list + "?workspaceId=" + s.w1() + "&projectId=" + s.p1())
                    .expectStatus(200));
            softly.assertThat(whole).as("%s — 전체 = W1 + 개인", list).isEqualTo(inW1 + inPersonal);
            softly.assertThat(inW1).as("%s — W1 ≡ P1", list).isEqualTo(inP1);
            softly.assertThat(both).as("%s — W1 ∩ P1 ≡ P1", list).isEqualTo(inP1);
            softly.assertThat(DashboardApi.totalElements(u.get(list + "?workspaceId=" + personalWs + "&projectId="
                    + s.p1()).expectStatus(200))).as("%s — 개인 ∩ P1 = 빈 교집합(200)", list).isZero();
            softly.assertThat(DashboardApi.totalElements(u.get(list + "?projectId=" + s.p4()).expectStatus(200)))
                    .as("%s — 보관된 P4(읽을 수 있음) → 200 빈 결과(D-081)", list).isZero();
        }

        List<UUID> people = List.of(s.viewer().id(), s.colleague().id(), s.lead().id(), s.outsider().id(),
                UUID.randomUUID());
        for (UUID person : people) {
            Set<String> expected = s.ids(t -> overdue(t, s.today()) && person.equals(t.assigneeId()));
            for (String range : List.of("", "&workspaceId=" + s.w1(), "&projectId=" + s.p1())) {
                ApiResponse page = u.get(OVERDUE + "?size=100&assigneeId=" + person + range).expectStatus(200);
                Set<String> scoped = range.isEmpty() ? expected
                        : s.ids(t -> overdue(t, s.today()) && person.equals(t.assigneeId())
                                && t.projectId().equals(s.p1()));
                softly.assertThat(Set.copyOf(DashboardApi.itemIds(page))).as("overdue assigneeId=%s%s", person, range)
                        .isEqualTo(scoped);
            }
        }
        softly.assertAll();
    }

    // ── 시드 ──────────────────────────────────────────────────────────────────────────

    /**
     * TS-14 시드. U(요청자) = W1 MEMBER, P1·P4 MEMBER. 동료 = W1 MEMBER, P1·P2·P4 MEMBER. 리드 = W1 OWNER, P1·P2·P4 를 만들었다(소유자 +
     * 명시적 MANAGER — U 를 담당자로 지정한다). 외부인 = W2 OWNER, P3 를 만들었다. U 의 개인 프로젝트에도 Task 하나.
     */
    private Ts14 ts14(String tag) {
        RegisteredUser lead = api.register(tag + "-lead", "ko", tag + " 리드");
        RegisteredUser viewer = api.register(tag + "-u", "ko", tag + " 요청자");
        RegisteredUser colleague = api.register(tag + "-colleague", "ko", tag + " 동료");
        RegisteredUser outsider = api.register(tag + "-outsider", "ko", tag + " 외부인");
        String w1 = createWorkspace(lead, tag + " W1");
        addWorkspaceMember(lead, w1, viewer, "MEMBER");
        addWorkspaceMember(lead, w1, colleague, "MEMBER");
        String w2 = createWorkspace(outsider, tag + " W2");
        String p1 = createProject(lead, w1, tag + " P1 " + suffix());
        String p2 = createProject(lead, w1, "secret-P2 " + tag + " " + suffix());
        String p3 = createProject(outsider, w2, "secret-P3 " + tag + " " + suffix());
        String p4 = createProject(lead, w1, "archived-P4 " + tag + " " + suffix());
        for (String project : List.of(p1, p4)) {
            addProjectMember(lead, project, viewer, "MEMBER");
            addProjectMember(lead, project, colleague, "MEMBER");
        }
        addProjectMember(lead, p2, colleague, "MEMBER");
        String personal = viewer.browser().get(PROJECTS + "?workspaceId=" + viewer.personalWorkspaceId())
                .expectStatus(200).<List<String>>json("$.items[*].id").getFirst();
        ApiResponse first = DashboardApi.overview(viewer);
        LocalDate today = LocalDate.parse(first.json("$.today"));
        int dueSoonDays = first.json("$.dueSoonDays");

        List<Seed> seeds = new ArrayList<>();
        Seed a1 = seed(seeds, lead, p1, "P1 지연 U", "To Do", today.minusDays(2), viewer, null);
        seed(seeds, lead, p1, "P1 임박 U", "In Progress", today.plusDays(1), viewer, null);
        seed(seeds, lead, p1, "P1 완료", "Done", today.minusDays(5), colleague, null);
        seed(seeds, lead, p1, "P1 취소", "Cancelled", today.minusDays(5), null, null);
        seed(seeds, lead, p1, "P1 나중", "To Do", today.plusDays(30), colleague, null);
        seed(seeds, lead, p1, "P1 마감 없음", "To Do", null, null, null);
        // 하위가 있는 Task 는 요약이라 마감을 자식에서 집계한다(D-129 — WBS-06): 하위를 "P1 지연 U" 아래에 두면 그 마감이 오늘로 바뀌어
        // U 의 지연이 사라진다. 그래서 a1 은 잎으로 두고 하위는 따로 둔 요약 아래에 — 요약의 저장된 마감 = 하위의 마감(오늘)이고,
        // 대시보드는 그 집계 마감을 다른 Task 처럼 읽으므로 오라클도 그 값을 쓴다.
        assertThat(a1.due()).as("a1 은 지연 잎").isBefore(today);
        Seed summary = seed(seeds, lead, p1, "P1 요약", "To Do", null, colleague, null);
        seed(seeds, lead, p1, "P1 하위 오늘", "In Progress", today, colleague, summary.id());
        seeds.replaceAll(t -> t.id().equals(summary.id()) ? new Seed(t.id(), t.title(), t.projectId(), t.category(), today,
                t.assigneeId(), t.archived()) : t);
        Seed archivedTask = seed(seeds, lead, p1, "P1 보관될 지연 U", "To Do", today.minusDays(1), viewer, null);
        seed(seeds, viewer, personal, "개인 임박", "To Do", today.plusDays(dueSoonDays), viewer, null);
        seed(seeds, lead, p2, "secret-T2 지연", "To Do", today.minusDays(3), colleague, null);
        seed(seeds, lead, p2, "secret-T2 임박", "To Do", today.plusDays(1), colleague, null);
        seed(seeds, lead, p2, "secret-T2 완료", "Done", today.minusDays(2), colleague, null);
        seed(seeds, outsider, p3, "secret-T3 지연", "To Do", today.minusDays(3), outsider, null);
        seed(seeds, outsider, p3, "secret-T3 임박", "In Progress", today.plusDays(2), outsider, null);
        seed(seeds, lead, p4, "archived-T4 지연 U", "To Do", today.minusDays(4), viewer, null);
        seed(seeds, lead, p4, "archived-T4 임박 U", "To Do", today.plusDays(1), viewer, null);
        seed(seeds, lead, p4, "archived-T4 완료", "Done", today.minusDays(1), colleague, null);
        TaskApi.archive(lead, archivedTask.id()).expectStatus(200);
        seeds.replaceAll(t -> t.id().equals(archivedTask.id()) ? t.archive() : t);
        lead.browser().post(PROJECTS + "/" + p4 + "/archive", Map.of("version", projectVersion(lead, p4)))
                .expectStatus(200);
        return new Ts14(lead, viewer, colleague, outsider, w1, w2, p1, p2, p3, p4, personal, today, dueSoonDays,
                List.copyOf(seeds));
    }

    /**
     * @param visibleProjects U 가 대시보드에서 볼 수 있는 프로젝트(접근 가능·보관되지 않음) — P1·개인
     */
    private record Ts14(RegisteredUser lead, RegisteredUser viewer, RegisteredUser colleague, RegisteredUser outsider,
            String w1, String w2, String p1, String p2, String p3, String p4, String personal, LocalDate today,
            int dueSoonDays, List<Seed> seeds) {

        Set<String> visibleProjects() {
            return Set.of(p1, personal);
        }

        /** U 의 범위 안(보이는 프로젝트의 보관되지 않은 Task) 중 {@code filter} 를 만족하는 Task 의 ID. */
        Set<String> ids(Predicate<Seed> filter) {
            Set<String> ids = new HashSet<>();
            for (Seed task : seeds) {
                if (!task.archived() && visibleProjects().contains(task.projectId()) && filter.test(task)) {
                    ids.add(task.id());
                }
            }
            return ids;
        }

        /** U 의 범위 안 Task 중 {@code filter} 의 집계 오라클. */
        Map<String, Object> oracle(Predicate<Seed> filter) {
            return counts(seeds.stream().filter(task -> !task.archived() && visibleProjects().contains(task.projectId())
                    && filter.test(task)).toList(), today, dueSoonDays);
        }

        /** 프로젝트 하나의 보관되지 않은 Task 집계 오라클(범위와 무관 — 프로젝트 대시보드). */
        Map<String, Object> oracleOf(String projectId) {
            return counts(seeds.stream().filter(task -> !task.archived() && task.projectId().equals(projectId)).toList(),
                    today, dueSoonDays);
        }

        String idOf(String title) {
            return seeds.stream().filter(task -> task.title().equals(title)).map(Seed::id).findFirst()
                    .orElseThrow(() -> new AssertionError("시드에 없는 제목: " + title));
        }

        static boolean open(Seed task) {
            return task.category().equals("NOT_STARTED") || task.category().equals("IN_PROGRESS");
        }
    }

    /** 시드 Task 하나 — 기대값 계산의 재료(제품 SQL 을 쓰지 않는다). */
    private record Seed(String id, String title, String projectId, String category, LocalDate due, UUID assigneeId,
            boolean archived) {

        Seed archive() {
            return new Seed(id, title, projectId, category, due, assigneeId, true);
        }
    }

    private static Seed seed(List<Seed> seeds, RegisteredUser actor, String projectId, String title, String status,
            LocalDate due, RegisteredUser assignee, String parentId) {
        String id = task(actor, projectId, title, status, due, assignee, parentId);
        Seed seed = new Seed(id, title, projectId, category(status), due, assignee == null ? null : assignee.id(), false);
        seeds.add(seed);
        return seed;
    }

    private static String task(RegisteredUser actor, String projectId, String title, String status, LocalDate due,
            RegisteredUser assignee, String parentId) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("statusId", WorkflowApi.statusId(actor, projectId, status));
        if (due != null) {
            fields.put("dueDate", due.toString());
        }
        if (assignee != null) {
            fields.put("assigneeId", assignee.id().toString());
        }
        if (parentId != null) {
            fields.put("parentTaskId", parentId);
        }
        return TaskApi.createTask(actor, projectId, title, fields).json("$.id");
    }

    private static String category(String status) {
        return switch (status) {
            case "To Do" -> "NOT_STARTED";
            case "In Progress" -> "IN_PROGRESS";
            case "Done" -> "DONE";
            case "Cancelled" -> "CANCELLED";
            default -> throw new IllegalArgumentException(status);
        };
    }

    // ── 오라클 ──────────────────────────────────────────────────────────────────────

    private static boolean open(Seed task) {
        return Ts14.open(task);
    }

    private static boolean overdue(Seed task, LocalDate today) {
        return open(task) && task.due() != null && task.due().isBefore(today);
    }

    private static boolean dueSoon(Seed task, LocalDate today, int days) {
        return open(task) && task.due() != null && !task.due().isBefore(today) && !task.due().isAfter(today.plusDays(days));
    }

    /** 계약 {@code TaskCounts} 의 기대값 — total = 네 카테고리의 합, progress = done ÷ (total − cancelled), 분모 0 이면 null. */
    private static Map<String, Object> counts(Collection<Seed> tasks, LocalDate today, int dueSoonDays) {
        int notStarted = 0;
        int inProgress = 0;
        int done = 0;
        int cancelled = 0;
        int overdue = 0;
        int dueSoon = 0;
        for (Seed task : tasks) {
            switch (task.category()) {
                case "NOT_STARTED" -> notStarted++;
                case "IN_PROGRESS" -> inProgress++;
                case "DONE" -> done++;
                default -> cancelled++;
            }
            overdue += overdue(task, today) ? 1 : 0;
            dueSoon += dueSoon(task, today, dueSoonDays) ? 1 : 0;
        }
        int total = notStarted + inProgress + done + cancelled;
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("total", total);
        counts.put("notStarted", notStarted);
        counts.put("inProgress", inProgress);
        counts.put("done", done);
        counts.put("cancelled", cancelled);
        counts.put("overdue", overdue);
        counts.put("dueSoon", dueSoon);
        counts.put("progress", total - cancelled == 0 ? null : (double) done / (total - cancelled));
        return counts;
    }

    /** 응답의 {@code TaskCounts} — {@code progress} 는 Double 로(0 도 0.0). */
    private static Map<String, Object> counts(ApiResponse response, String path) {
        return normalize(response.json(path));
    }

    private static Map<String, Object> normalize(Map<String, Object> raw) {
        Map<String, Object> counts = new LinkedHashMap<>(raw);
        Object progress = counts.get("progress");
        counts.put("progress", progress == null ? null : ((Number) progress).doubleValue());
        return counts;
    }

    /** 두 집계의 정수 필드 합(progress 는 비교하지 않는다). */
    private static Map<String, Object> sum(Map<String, Object> a, Map<String, Object> b) {
        Map<String, Object> sum = new LinkedHashMap<>();
        a.forEach((field, value) -> {
            if (value instanceof Integer left && b.get(field) instanceof Integer right) {
                sum.put(field, left + right);
            }
        });
        return sum;
    }

    // ── 스냅샷 ─────────────────────────────────────────────────────────────────────────

    /** U 가 대시보드로 볼 수 있는 응답 전부(P4 를 직접 가리키는 것 — P4 대시보드·보관 목록 — 은 뺀다). */
    private static List<String> viewerPaths(Ts14 s) {
        String random = UUID.randomUUID().toString();
        List<String> paths = new ArrayList<>(List.of(OVERVIEW, OVERVIEW + "?workspaceId=" + s.w1(),
                OVERVIEW + "?workspaceId=" + s.viewer().personalWorkspaceId(), OVERVIEW + "?workspaceId=" + s.w2(),
                MY_TASKS + "?size=100", MY_TASKS + "?dueSoon=true", MY_TASKS + "?workspaceId=" + s.w1(),
                MY_TASKS + "?projectId=" + s.p1(), MY_TASKS + "?projectId=" + s.p2(), MY_TASKS + "?projectId=" + s.p3(),
                MY_TASKS + "?projectId=" + s.p4(), MY_TASKS + "?statusCategory=DONE&statusCategory=CANCELLED",
                OVERDUE + "?size=100", OVERDUE + "?assigneeId=" + s.colleague().id(),
                OVERDUE + "?assigneeId=" + s.outsider().id(), OVERDUE + "?assigneeId=" + s.lead().id(),
                OVERDUE + "?assigneeId=" + s.viewer().id(), OVERDUE + "?workspaceId=" + s.w1(),
                OVERDUE + "?projectId=" + s.p2(), OVERDUE + "?projectId=" + s.p4(),
                projectDashboardPath(s.p1()), projectDashboardPath(s.p2()), projectDashboardPath(s.p3()),
                projectDashboardPath(random), PROJECTS + "?size=100", PROJECTS + "?workspaceId=" + s.w1()));
        return paths;
    }

    /** 경로 → 본문(problem 이면 {@code traceId}·{@code instance} 를 뺀 것, 아니면 JSON 전체). */
    private static Map<String, Object> snapshot(RegisteredUser viewer, List<String> paths) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        for (String path : paths) {
            ApiResponse response = viewer.browser().get(path);
            snapshot.put(path, response.status() + " " + (response.code() == null ? response.jsonMap()
                    : response.problemWithoutTraceAndInstance()));
        }
        return snapshot;
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
