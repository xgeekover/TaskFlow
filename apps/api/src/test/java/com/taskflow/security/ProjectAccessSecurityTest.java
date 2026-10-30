package com.taskflow.security;

import static com.taskflow.security.SecurityWorld.Actor.ANON;
import static com.taskflow.security.SecurityWorld.Actor.MANAGER;
import static com.taskflow.security.SecurityWorld.Actor.MEMBER;
import static com.taskflow.security.SecurityWorld.Actor.NONMEM;
import static com.taskflow.security.SecurityWorld.Actor.OTHER;
import static com.taskflow.security.SecurityWorld.Actor.VIEWER;
import static com.taskflow.security.SecurityWorld.Actor.WS_ADMIN;
import static com.taskflow.security.SecurityWorld.Actor.WS_OWNER;
import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addTeamMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createTeam;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.security.SecurityWorld.Actor;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Phase 3 프로젝트 범위 오퍼레이션의 보안 부정 테스트 (P3-T05 — 테스트 전략 §6.2 M-01 ~ M-07·M-16, §6.3 W-11·W-14, 반증 가설
 * 1·2·4·5·6·7·8·9·11·12).
 *
 * <h2>매트릭스 ({@link #matrix()})</h2>
 * 행 = 계약 {@code operationId}(+ 대상 변형), 열 = §6.1 행위자. 오퍼레이션이 늘면 {@link #rows()} 에 행만 더한다 — 계약에서 이 단계의
 * {@code project}·{@code workflow} 오퍼레이션이 빠짐없이 행으로 있는지는 {@link #theMatrixCoversEveryPhase3ProjectOperation} 가
 * 강제한다. 모든 셀에 §6.1 의 규칙을 적용한다:
 * <ol>
 *   <li>상태 + 계약 오류 {@code code} 를 함께 단언(경로 오타의 404 와 구분 — 각 행의 경로가 그 operationId 에 닿는지도 가드가 본다).</li>
 *   <li>대조군: 거부된 셀마다 <b>같은 요청</b>을 행의 대조 행위자(MANAGER)가 보내면 성공한다 — 요청이 올바른데 행위자 때문에만
 *       막혔음을 보인다.</li>
 *   <li>부작용 없음: 거부(2xx 아님) 뒤 대상의 DB 상태(프로젝트 행·구성원·감사 로그·Task 수)가 그대로.</li>
 *   <li>존재 은닉: 404 셀의 본문 = 무작위 UUID 요청의 404 본문({@code traceId}·{@code instance} 제외, NFR-002).</li>
 * </ol>
 * 응답은 모두 {@code Client} 의 계약 검증(스키마·오퍼레이션별 오류 코드)을 거친다. 셀마다 대상(프로젝트·구성원)을 새로 만들어
 * 셀끼리 상태를 주고받지 않는다.
 *
 * <h2>시나리오</h2>
 * 권한 회수의 즉시 반영(§6.1 규칙 5), 보관된 프로젝트의 판정 순서(404 → 403 → 409), 남의 엔터티 참조의 존재 비노출, 서버 소유 필드
 * 대량 할당, 목록·집계 누출, 목록 입력, 워크스페이스 구성원 제거와의 경쟁.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ProjectAccessSecurityTest extends IntegrationTest {

    private static final String PROJECTS = "/api/v1/projects";
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Clock clock;

    private TestApi api;
    private SecurityWorld world;

    @BeforeAll
    void createWorld() {
        api = new TestApi(mockMvc);
        world = SecurityWorld.create(api, "psec");
    }

    // ── 매트릭스 정의 ─────────────────────────────────────────────────────────────

    /** 셀의 대상이 무엇의 범위에 있는가 — 거부 뒤 비교할 DB 상태와 무작위 UUID 를 넣을 자리를 정한다. */
    private enum Scope {
        /** 범위 = W1 (경로·쿼리·본문의 {@code workspaceId}). */
        WORKSPACE,
        /** 범위 = MANAGER 의 PERSONAL 워크스페이스(W-14). */
        PERSONAL_WORKSPACE,
        /** 범위 = 프로젝트(경로의 {@code projectId}). */
        PROJECT
    }

    /**
     * 셀 하나의 대상.
     *
     * @param scopeId 숨겨야 하는 범위 ID(워크스페이스 또는 프로젝트) — 404 셀에서 무작위 UUID 로 바꿔 본문을 비교한다
     * @param user    구성원 오퍼레이션의 대상 사용자 ID(없으면 null)
     * @param version 요청에 넣을 {@code version}
     * @param name    목록 {@code q} 로 집을 이름 또는 새 이름
     */
    private record Target(String scopeId, String user, long version, String name) {
    }

    /** 셀의 기대값. {@code listed} 는 목록 셀(200 이면서 대상이 있어야/없어야 함), {@code hidden} 은 존재 은닉 404. */
    private record Expect(int status, String code, Boolean listed, boolean hidden) {

        static final Expect UNAUTHENTICATED = new Expect(401, "AUTHENTICATION_REQUIRED", null, false);
        static final Expect HIDDEN = new Expect(404, "RESOURCE_NOT_FOUND", null, true);
        static final Expect FORBIDDEN = new Expect(403, "ACCESS_DENIED", null, false);

        static Expect ok(int status) {
            return new Expect(status, null, null, false);
        }

        /** 존재를 숨기는 404 가 아닌 problem(행위자가 읽을 수 있는 리소스의 404·422 등). */
        static Expect problem(int status, String code) {
            return new Expect(status, code, null, false);
        }

        static Expect listed(boolean included) {
            return new Expect(200, null, included, false);
        }

        @Override
        public String toString() {
            return listed != null ? (listed ? "포함" : "제외") : status + (code == null ? "" : " " + code);
        }
    }

    /**
     * 매트릭스 한 행.
     *
     * @param control       거부된 셀의 대조 행위자(같은 요청이 성공해야 한다) — 행위자에 따라 요청이 달라지는 "본인" 행은 null
     * @param mutating      허용된 셀에서 대상 상태가 실제로 바뀌어야 하는가
     * @param emailsAllowed 성공 응답에 이메일이 있어도 되는가(계약 {@code ProjectMember} 만 — {@code UserSummary} 는 이메일 없음)
     * @param onSuccess     허용된 셀의 추가 단언(없으면 null)
     */
    private record Row(String label, String operationId, HttpMethod method, Scope scope,
            Function<Actor, Target> prepare, BiFunction<Target, String, String> path,
            BiFunction<Target, String, Object> body, Actor control, boolean mutating, boolean emailsAllowed,
            BiConsumer<Actor, ApiResponse> onSuccess, Map<Actor, Expect> cells) {

        @Override
        public String toString() {
            return label;
        }
    }

    /** §6.2 의 열 순서(ANON · OTHER · NONMEM · VIEWER · MEMBER · MANAGER · WS-ADMIN · WS-OWNER)로 셀을 적는다. */
    private static Map<Actor, Expect> cells(Expect anon, Expect other, Expect nonMember, Expect viewer, Expect member,
            Expect manager, Expect wsAdmin, Expect wsOwner) {
        Map<Actor, Expect> cells = new EnumMap<>(Actor.class);
        cells.put(ANON, anon);
        cells.put(OTHER, other);
        cells.put(NONMEM, nonMember);
        cells.put(VIEWER, viewer);
        cells.put(MEMBER, member);
        cells.put(MANAGER, manager);
        cells.put(WS_ADMIN, wsAdmin);
        cells.put(WS_OWNER, wsOwner);
        return cells;
    }

    /** 행위자의 유효 역할 → 계약 {@code Project.myRole}(암묵적 MANAGER 포함 — D-013). */
    private static String effectiveRole(Actor actor) {
        return switch (actor) {
            case VIEWER, PARTICIPANT_VIEWER -> "VIEWER";
            case MEMBER -> "MEMBER";
            default -> "MANAGER";
        };
    }

    private List<Row> rows() {
        Expect a = Expect.UNAUTHENTICATED;
        Expect h = Expect.HIDDEN;
        Expect f = Expect.FORBIDDEN;
        Expect ok = Expect.ok(200);
        Expect created = Expect.ok(201);
        Expect noContent = Expect.ok(204);
        Expect in = Expect.listed(true);
        Expect out = Expect.listed(false);
        Expect visible404 = Expect.problem(404, "RESOURCE_NOT_FOUND");
        Function<Actor, Target> shared = actor -> new Target(world.project, null, 0, world.projectName);
        Function<Actor, Target> sharedListing = actor -> new Target(world.w1, null, 0, world.projectName);
        Function<Actor, Target> workspace = actor -> new Target(world.w1, null, 0, world.uniqueName("생성"));
        Function<Actor, Target> fresh = actor -> new Target(world.freshProject(world.uniqueName("셀"), false), null, 0,
                world.uniqueName("새 이름"));
        Function<Actor, Target> freshWithSpare = actor -> {
            String project = world.freshProject(world.uniqueName("셀"), true);
            return new Target(project, world.spare.id().toString(),
                    world.memberVersion(project, world.spare.id(), jdbc), null);
        };
        Function<Actor, Target> freshSelf = actor -> {
            String project = world.freshProject(world.uniqueName("본인"), false);
            UUID self = world.idOf(actor);
            return new Target(project, self.toString(), world.memberVersion(project, self, jdbc), null);
        };
        Function<Actor, Target> archived = actor -> {
            String project = world.freshProject(world.uniqueName("복원"), false);
            world.manager.browser().post(PROJECTS + "/" + project + "/archive", Map.of("version", 0)).expectStatus(200);
            return new Target(project, null, 1, null);
        };
        BiConsumer<Actor, ApiResponse> createdByActor = (actor, response) -> {
            // 생성자 = 소유자 + 명시적 MANAGER(D-019b) — 본문의 다른 값으로 소유자를 정할 수 없다(가설 7)
            assertThat(response.<String>json("$.ownerId")).isEqualTo(world.idOf(actor).toString());
            assertThat(response.<String>json("$.myRole")).isEqualTo("MANAGER");
        };

        return List.of(
                // M-02 — 범위 파라미터가 접근할 수 없는 워크스페이스면 404(README §3), 접근 가능하면 유효 권한 있는 것만
                new Row("listProjects(workspaceId)", "listProjects", HttpMethod.GET, Scope.WORKSPACE, sharedListing,
                        (t, scope) -> PROJECTS + "?workspaceId=" + scope + "&q=" + t.name() + "&size=100",
                        null, MANAGER, false, false, null,
                        cells(a, h, out, in, in, in, in, in)),
                new Row("listProjects(q)", "listProjects", HttpMethod.GET, Scope.WORKSPACE, sharedListing,
                        (t, scope) -> PROJECTS + "?q=" + t.name() + "&size=100", null, MANAGER, false, false, null,
                        cells(a, out, out, in, in, in, in, in)),
                // W-11 — 워크스페이스 구성원 누구나(D-013a), 생성자가 소유자·MANAGER
                new Row("createProject", "createProject", HttpMethod.POST, Scope.WORKSPACE, workspace,
                        (t, scope) -> PROJECTS, (t, scope) -> Map.of("workspaceId", scope, "name", t.name()), MANAGER,
                        true, false, createdByActor,
                        cells(a, h, created, created, created, created, created, created)),
                // W-14 — 남의 PERSONAL 워크스페이스에는 아무도(같은 TEAM 워크스페이스의 OWNER 도) 만들 수 없다
                new Row("createProject(PERSONAL)", "createProject", HttpMethod.POST, Scope.PERSONAL_WORKSPACE,
                        actor -> new Target(world.manager.personalWorkspaceId().toString(), null, 0,
                                world.uniqueName("개인")),
                        (t, scope) -> PROJECTS, (t, scope) -> Map.of("workspaceId", scope, "name", t.name()), MANAGER,
                        true, false, createdByActor,
                        cells(a, h, h, h, h, created, h, h)),
                // M-01
                new Row("getProject", "getProject", HttpMethod.GET, Scope.PROJECT, shared,
                        (t, scope) -> PROJECTS + "/" + scope, null, MANAGER, false, false,
                        (actor, response) -> assertThat(response.<String>json("$.myRole"))
                                .as("유효 역할(암묵적 MANAGER 포함 — D-013)").isEqualTo(effectiveRole(actor)),
                        cells(a, h, h, ok, ok, ok, ok, ok)),
                // M-03
                new Row("updateProject", "updateProject", HttpMethod.PATCH, Scope.PROJECT, fresh,
                        (t, scope) -> PROJECTS + "/" + scope, (t, scope) -> Map.of("version", t.version(), "name", t.name()),
                        MANAGER, true, false, null,
                        cells(a, h, h, f, f, ok, ok, ok)),
                // M-04
                new Row("archiveProject", "archiveProject", HttpMethod.POST, Scope.PROJECT, fresh,
                        (t, scope) -> PROJECTS + "/" + scope + "/archive", (t, scope) -> Map.of("version", t.version()),
                        MANAGER, true, false, null,
                        cells(a, h, h, f, f, ok, ok, ok)),
                new Row("restoreProject", "restoreProject", HttpMethod.POST, Scope.PROJECT, archived,
                        (t, scope) -> PROJECTS + "/" + scope + "/restore", (t, scope) -> Map.of("version", t.version()),
                        MANAGER, true, false, null,
                        cells(a, h, h, f, f, ok, ok, ok)),
                // M-05 — 명시적 구성원만 나온다(암묵적 MANAGER 는 목록에 없다 — 계약 listProjectMembers)
                new Row("listProjectMembers", "listProjectMembers", HttpMethod.GET, Scope.PROJECT, shared,
                        (t, scope) -> PROJECTS + "/" + scope + "/members", null, MANAGER, false, true,
                        (actor, response) -> assertThat(response.<List<String>>json("$.items[*].userId"))
                                .containsExactlyInAnyOrder(world.manager.id().toString(), world.member.id().toString(),
                                        world.viewer.id().toString()),
                        cells(a, h, h, ok, ok, ok, ok, ok)),
                // M-06 — 구성원 관리(타인)는 유효 MANAGER 만
                new Row("addProjectMember", "addProjectMember", HttpMethod.POST, Scope.PROJECT, fresh,
                        (t, scope) -> PROJECTS + "/" + scope + "/members",
                        (t, scope) -> Map.of("userId", world.spare.id().toString(), "role", "MEMBER"), MANAGER, true, true,
                        null, cells(a, h, h, f, f, created, created, created)),
                new Row("addProjectMembersFromTeam", "addProjectMembersFromTeam", HttpMethod.POST, Scope.PROJECT, fresh,
                        (t, scope) -> PROJECTS + "/" + scope + "/members/from-team",
                        (t, scope) -> Map.of("teamId", world.team, "role", "MEMBER"), MANAGER, true, false,
                        (actor, response) -> assertThat(response.<Integer>json("$.added")).isEqualTo(1),
                        cells(a, h, h, f, f, ok, ok, ok)),
                new Row("updateProjectMember", "updateProjectMember", HttpMethod.PATCH, Scope.PROJECT, freshWithSpare,
                        (t, scope) -> PROJECTS + "/" + scope + "/members/" + t.user(),
                        (t, scope) -> Map.of("version", t.version(), "role", "VIEWER"), MANAGER, true, true, null,
                        cells(a, h, h, f, f, ok, ok, ok)),
                // 권한 상승 시도: 자기 역할을 MANAGER 로 — MANAGER 만(VIEWER·MEMBER 403), 암묵적 MANAGER 는 구성원 행이 없어 404
                new Row("updateProjectMember(self→MANAGER)", "updateProjectMember", HttpMethod.PATCH, Scope.PROJECT,
                        freshSelf, (t, scope) -> PROJECTS + "/" + scope + "/members/" + t.user(),
                        (t, scope) -> Map.of("version", t.version(), "role", "MANAGER"), null, false, true, null,
                        cells(a, h, h, f, f, ok, visible404, visible404)),
                new Row("removeProjectMember", "removeProjectMember", HttpMethod.DELETE, Scope.PROJECT, freshWithSpare,
                        (t, scope) -> PROJECTS + "/" + scope + "/members/" + t.user(), null, MANAGER, true, false, null,
                        cells(a, h, h, f, f, noContent, noContent, noContent)),
                // M-07 — 본인 탈퇴는 역할 무관, 소유자는 422(D-019b — 각주 ³), 암묵적 MANAGER 는 구성원 행이 없어 404
                new Row("removeProjectMember(self)", "removeProjectMember", HttpMethod.DELETE, Scope.PROJECT, freshSelf,
                        (t, scope) -> PROJECTS + "/" + scope + "/members/" + t.user(), null, null, true, false, null,
                        cells(a, h, h, noContent, noContent, Expect.problem(422, "PROJECT_OWNER_NOT_MANAGER"),
                                visible404, visible404)),
                // M-16(상태 목록)
                new Row("listWorkflowStatuses", "listWorkflowStatuses", HttpMethod.GET, Scope.PROJECT, shared,
                        (t, scope) -> PROJECTS + "/" + scope + "/workflow-statuses?includeArchived=true", null, MANAGER,
                        false, false, null,
                        cells(a, h, h, ok, ok, ok, ok, ok)));
    }

    Stream<Arguments> matrix() {
        return rows().stream().flatMap(row -> row.cells().entrySet().stream()
                .map(cell -> Arguments.of(row.label() + " × " + cell.getKey() + " → " + cell.getValue(), row,
                        cell.getKey())));
    }

    // ── 매트릭스 실행 ─────────────────────────────────────────────────────────────

    @ParameterizedTest(name = "{0}")
    @MethodSource("matrix")
    @Tag("TS-01")
    void everyProjectOperationAnswersEveryActorAsTheMatrixSays(String cell, Row row, Actor actor) {
        Expect expect = row.cells().get(actor);
        Target target = row.prepare().apply(actor);
        Object before = state(row.scope(), target.scopeId());

        ApiResponse response = send(row, target, actor, target.scopeId());
        assertThat(response.status()).as("%s — 본문: %s", cell, response.body()).isEqualTo(expect.status());
        if (expect.code() != null) {
            assertThat(response.code()).as("%s — 오류 코드(§6.1 규칙 1)", cell).isEqualTo(expect.code());
        }
        SecurityWorld.assertNoInternals(cell, response);
        if (!row.emailsAllowed()) {
            SecurityWorld.assertNoEmails(cell, response);
        }

        if (expect.listed() != null) {
            List<String> ids = response.json("$.items[*].id");
            assertThat(ids.contains(world.project)).as("%s — 목록에 대상 프로젝트", cell).isEqualTo(expect.listed());
            assertThat(response.<Integer>json("$.totalElements")).as("%s — 전체 수에도 접근 불가 프로젝트가 섞이지 않는다", cell)
                    .isEqualTo(ids.size());
            return;
        }
        if (expect.status() >= 300) {
            assertThat(state(row.scope(), target.scopeId())).as("%s — 거부 뒤 부작용 없음(§6.1 규칙 3)", cell)
                    .isEqualTo(before);
            if (expect.hidden()) {
                ApiResponse absent = send(row, target, actor, UUID.randomUUID().toString());
                assertThat(absent.status()).as("%s — 무작위 UUID", cell).isEqualTo(404);
                assertThat(response.problemWithoutTraceAndInstance()).as("%s — 존재 은닉: 없는 ID 와 같은 본문(§6.1 규칙 4)", cell)
                        .isEqualTo(absent.problemWithoutTraceAndInstance());
            }
            if (row.control() != null && row.control() != actor) {
                ApiResponse control = send(row, target, row.control(), target.scopeId());
                assertThat(control.status()).as("%s — 대조군 %s 의 같은 요청은 성공(§6.1 규칙 2): %s", cell, row.control(),
                        control.body()).isEqualTo(row.cells().get(row.control()).status());
            }
            return;
        }
        if (row.mutating()) {
            assertThat(state(row.scope(), target.scopeId())).as("%s — 허용된 쓰기는 실제로 반영된다", cell).isNotEqualTo(before);
        }
        if (row.onSuccess() != null) {
            row.onSuccess().accept(actor, response);
        }
    }

    /**
     * 가드: 계약에서 Phase 3 의 {@code project}·{@code workflow} 오퍼레이션(구현됨)은 모두 행이 있고, 각 행의 요청은 그 operationId 에
     * 닿는다(경로 오타로 다른 오퍼레이션을 시험하는 거짓 녹색 방지). 셀은 §6.1 의 8 열을 모두 채운다.
     */
    @Test
    void theMatrixCoversEveryPhase3ProjectOperation() {
        List<Row> rows = rows();
        assertThat(rows.stream().map(Row::operationId).collect(Collectors.toSet()))
                .containsAll(SecurityWorld.implementedOperations(3, Set.of("project", "workflow")))
                .hasSize(12);
        for (Row row : rows) {
            Target sample = new Target(UUID.randomUUID().toString(), UUID.randomUUID().toString(), 0, "x");
            assertThat(SecurityWorld.operationIdOf(row.method(), row.path().apply(sample, sample.scopeId())))
                    .as("%s 의 요청이 닿는 오퍼레이션", row.label()).isEqualTo(row.operationId());
            assertThat(row.cells().keySet()).as(row.label())
                    .containsExactlyInAnyOrder(ANON, OTHER, NONMEM, VIEWER, MEMBER, MANAGER, WS_ADMIN, WS_OWNER);
        }
    }

    // ── 시나리오: 권한 회수 (§6.1 규칙 5, 가설 4) ──────────────────────────────────

    /**
     * 권한을 세션에 캐시하지 않는다 — 구성원 제거·VIEWER 강등·워크스페이스 ADMIN 강등·워크스페이스 구성원 제거 직후 <b>같은 세션</b>의
     * 다음 요청부터 새 권한이 적용된다(ProjectAccessService 는 매 요청 DB 를 본다).
     */
    @Test
    @Tag("TS-01")
    void revocationAppliesFromTheVeryNextRequestOfTheSameSession() {
        // (a) 프로젝트 구성원 제거 → 그 프로젝트·Task 가 즉시 404(없는 것과 같은 본문), 목록에서 빠진다
        String removedFrom = world.freshProject(world.uniqueName("제거"), true);
        String task = TaskApi.createTask(world.spare, removedFrom, "제거될 사람이 만든 Task");
        Client spare = world.spare.browser();
        spare.get(PROJECTS + "/" + removedFrom).expectStatus(200);
        world.manager.browser().delete(PROJECTS + "/" + removedFrom + "/members/" + world.spare.id()).expectStatus(204);
        assertHiddenLikeMissing(spare, PROJECTS + "/" + removedFrom, PROJECTS + "/" + UUID.randomUUID());
        assertHiddenLikeMissing(spare, taskPath(task), taskPath(UUID.randomUUID().toString()));
        assertHiddenLikeMissing(spare, tasksPath(removedFrom), tasksPath(UUID.randomUUID().toString()));
        spare.patch(taskPath(task), Map.of("version", 0, "title", "제거 뒤 수정")).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(listedIds(spare, "")).doesNotContain(removedFrom);

        // (b) VIEWER 로 강등 → 다음 쓰기부터 403, 읽기는 유지(myRole = VIEWER)
        String demotedIn = world.freshProject(world.uniqueName("강등"), true);
        String demotedTask = TaskApi.createTask(world.spare, demotedIn, "강등 전 Task");
        TaskApi.patch(world.spare, demotedTask, Map.of("title", "강등 전 수정")).expectStatus(200);
        world.manager.browser().patch(PROJECTS + "/" + demotedIn + "/members/" + world.spare.id(),
                Map.of("role", "VIEWER", "version", world.memberVersion(demotedIn, world.spare.id(), jdbc)))
                .expectStatus(200);
        TaskApi.patch(world.spare, demotedTask, Map.of("title", "강등 후 수정")).expectProblem(403, "ACCESS_DENIED");
        spare.post(tasksPath(demotedIn), Map.of("title", "강등 후 생성")).expectProblem(403, "ACCESS_DENIED");
        assertThat(spare.get(PROJECTS + "/" + demotedIn).expectStatus(200).<String>json("$.myRole")).isEqualTo("VIEWER");

        // (c) 워크스페이스 ADMIN → MEMBER: 명시적 멤버십이 없으면 암묵적 MANAGER 와 함께 접근 자체를 잃는다(D-013)
        RegisteredUser exAdmin = api.register("psec-exadmin");
        addWorkspaceMember(world.owner, world.w1, exAdmin, "ADMIN");
        String implicitOnly = world.freshProject(world.uniqueName("암묵"), false);
        assertThat(exAdmin.browser().get(PROJECTS + "/" + implicitOnly).expectStatus(200).<String>json("$.myRole"))
                .isEqualTo("MANAGER");
        changeWorkspaceRole(exAdmin, "MEMBER");
        assertHiddenLikeMissing(exAdmin.browser(), PROJECTS + "/" + implicitOnly, PROJECTS + "/" + UUID.randomUUID());
        exAdmin.browser().patch(PROJECTS + "/" + implicitOnly, Map.of("version", 0, "name", "강등 뒤"))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(listedIds(exAdmin, "?workspaceId=" + world.w1)).doesNotContain(implicitOnly);

        // (d) 명시적 VIEWER 인 워크스페이스 ADMIN → MEMBER: 유효 역할이 MANAGER 에서 VIEWER 로 — 다음 쓰기 403
        RegisteredUser viewerAdmin = api.register("psec-vieweradmin");
        addWorkspaceMember(world.owner, world.w1, viewerAdmin, "ADMIN");
        String explicitViewer = world.freshProject(world.uniqueName("명시 뷰어"), false);
        addProjectMember(world.manager, explicitViewer, viewerAdmin, "VIEWER");
        viewerAdmin.browser().patch(PROJECTS + "/" + explicitViewer, Map.of("version", 0, "name", world.uniqueName("관리자")))
                .expectStatus(200);
        changeWorkspaceRole(viewerAdmin, "MEMBER");
        viewerAdmin.browser().patch(PROJECTS + "/" + explicitViewer, Map.of("version", 1, "name", "뷰어로 강등 뒤"))
                .expectProblem(403, "ACCESS_DENIED");
        assertThat(viewerAdmin.browser().get(PROJECTS + "/" + explicitViewer).expectStatus(200).<String>json("$.myRole"))
                .isEqualTo("VIEWER");

        // (e) 워크스페이스 구성원 제거 → 그 워크스페이스의 모든 프로젝트(보관 포함)·팀이 즉시 404, 자기 PERSONAL 은 그대로
        RegisteredUser leaver = api.register("psec-leaver");
        addWorkspaceMember(world.owner, world.w1, leaver, "MEMBER");
        String active = world.freshProject(world.uniqueName("떠남 활성"), false);
        String archivedProject = world.freshProject(world.uniqueName("떠남 보관"), false);
        addProjectMember(world.manager, active, leaver, "MEMBER");
        addProjectMember(world.manager, archivedProject, leaver, "VIEWER");
        world.manager.browser().post(PROJECTS + "/" + archivedProject + "/archive", Map.of("version", 0)).expectStatus(200);
        leaver.browser().get(PROJECTS + "/" + archivedProject).expectStatus(200);
        world.owner.browser().delete("/api/v1/workspaces/" + world.w1 + "/members/" + leaver.id()).expectStatus(204);
        for (String project : List.of(active, archivedProject)) {
            assertHiddenLikeMissing(leaver.browser(), PROJECTS + "/" + project, PROJECTS + "/" + UUID.randomUUID());
        }
        assertThat(listedIds(leaver, "")).doesNotContain(active);
        assertThat(listedIds(leaver, "?archived=true")).doesNotContain(archivedProject);
        leaver.browser().get("/api/v1/workspaces/" + world.w1 + "/teams").expectProblem(404, "RESOURCE_NOT_FOUND");
        leaver.browser().get(PROJECTS + "?workspaceId=" + world.w1).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(leaver.browser().get(PROJECTS + "?workspaceId=" + leaver.personalWorkspaceId()).expectStatus(200)
                .<List<String>>json("$.items[*].id")).as("자기 PERSONAL 워크스페이스의 기본 프로젝트는 그대로").hasSize(1);
    }

    // ── 시나리오: 보관된 프로젝트의 판정 순서 (가설 5) ───────────────────────────────

    /**
     * 보관된 프로젝트의 쓰기는 409 {@code PROJECT_ARCHIVED} 이지만 판정 순서는 404 → 403 → 409(README §2.2): 비구성원·다른 워크스페이스
     * 사용자에게는 없는 프로젝트와 같은 404(보관 여부도 새지 않는다), VIEWER·MEMBER 는 403, MANAGER·암묵적 MANAGER 만 409. 본인 탈퇴는
     * 역할 검사를 통과하므로 VIEWER 도 409. 아무것도 바뀌지 않고, 복원하면 다시 쓸 수 있다.
     */
    @Test
    @Tag("TS-12")
    void archivedProjectsAnswerHiddenThenForbiddenThenConflict() {
        String project = world.freshProject(world.uniqueName("보관 순서"), true);
        world.manager.browser().post(PROJECTS + "/" + project + "/archive", Map.of("version", 0)).expectStatus(200);
        Object before = state(Scope.PROJECT, project);
        String path = PROJECTS + "/" + project;
        String missing = PROJECTS + "/" + UUID.randomUUID();
        record Write(String name, HttpMethod method, String suffix, Function<Actor, Object> body) {
        }
        List<Write> writes = List.of(
                new Write("updateProject", HttpMethod.PATCH, "", actor -> Map.of("version", 1, "name", "보관 중 수정")),
                new Write("addProjectMember", HttpMethod.POST, "/members",
                        actor -> Map.of("userId", world.nonMember.id().toString(), "role", "MEMBER")),
                new Write("addProjectMembersFromTeam", HttpMethod.POST, "/members/from-team",
                        actor -> Map.of("teamId", world.team, "role", "MEMBER")),
                new Write("updateProjectMember", HttpMethod.PATCH, "/members/" + world.spare.id(),
                        actor -> Map.of("version", 0, "role", "VIEWER")),
                new Write("removeProjectMember", HttpMethod.DELETE, "/members/" + world.spare.id(), actor -> null));

        SoftAssertions softly = new SoftAssertions();
        for (Write write : writes) {
            for (Actor actor : List.of(OTHER, NONMEM)) {
                ApiResponse hidden = world.client(actor).perform(write.method(), path + write.suffix(), write.body().apply(actor));
                ApiResponse absent = world.client(actor).perform(write.method(), missing + write.suffix(),
                        write.body().apply(actor));
                softly.assertThat(hidden.status()).as("%s × %s", write.name(), actor).isEqualTo(404);
                softly.assertThat(hidden.problemWithoutTraceAndInstance()).as("%s × %s — 보관 여부도 숨긴다", write.name(), actor)
                        .isEqualTo(absent.problemWithoutTraceAndInstance());
            }
            for (Actor actor : List.of(VIEWER, MEMBER)) {
                ApiResponse response = world.client(actor).perform(write.method(), path + write.suffix(),
                        write.body().apply(actor));
                softly.assertThat(response.code()).as("%s × %s — 역할이 보관보다 먼저", write.name(), actor)
                        .isEqualTo("ACCESS_DENIED");
            }
            for (Actor actor : List.of(MANAGER, WS_ADMIN, WS_OWNER)) {
                ApiResponse response = world.client(actor).perform(write.method(), path + write.suffix(),
                        write.body().apply(actor));
                softly.assertThat(response.status()).as("%s × %s", write.name(), actor).isEqualTo(409);
                softly.assertThat(response.code()).as("%s × %s", write.name(), actor).isEqualTo("PROJECT_ARCHIVED");
            }
        }
        // 본인 탈퇴(M-07): 역할 검사는 통과하므로 보관 409 — 소유자 422 보다도 보관이 먼저다
        for (Actor actor : List.of(VIEWER, MEMBER, MANAGER)) {
            ApiResponse leave = world.client(actor).delete(path + "/members/" + world.idOf(actor));
            softly.assertThat(leave.code()).as("본인 탈퇴 × %s", actor).isEqualTo("PROJECT_ARCHIVED");
        }
        // 보관은 멱등(200, version 검사 없음), VIEWER 는 보관·복원 모두 403
        softly.assertThat(world.manager.browser().post(path + "/archive", Map.of("version", 0)).status()).isEqualTo(200);
        softly.assertThat(world.viewer.browser().post(path + "/restore", Map.of("version", 1)).code()).isEqualTo("ACCESS_DENIED");
        softly.assertAll();

        assertThat(state(Scope.PROJECT, project)).as("보관된 프로젝트에 아무것도 반영되지 않았다").isEqualTo(before);
        world.manager.browser().post(path + "/restore", Map.of("version", 1)).expectStatus(200);
        world.manager.browser().patch(path, Map.of("version", 2, "name", world.uniqueName("복원 뒤"))).expectStatus(200);
    }

    // ── 시나리오: 남의 엔터티 참조 (가설 6) ──────────────────────────────────────────

    /**
     * 다른 워크스페이스의 팀·사용자, 비구성원을 참조하는 쓰기는 계약의 4xx 이고(500 아님), 응답이 <b>존재하지 않는 ID</b> 를 넣은 것과
     * 같다 — 오류로 남의 엔터티가 있음을 알 수 없다(D-010). 아무것도 바뀌지 않는다.
     */
    @Test
    void foreignReferencesFailExactlyLikeMissingOnes() {
        Client manager = world.manager.browser();
        String random = UUID.randomUUID().toString();
        long projectsBefore = projectCount(world.w1);

        // 팀 — 다른 워크스페이스의 팀 = 없는 팀(422 TEAM_NOT_IN_WORKSPACE)
        assertSameProblem("createProject.teamId", 422, "TEAM_NOT_IN_WORKSPACE",
                manager.post(PROJECTS, Map.of("workspaceId", world.w1, "name", "외부 팀", "teamId", world.outsiderTeam)),
                manager.post(PROJECTS, Map.of("workspaceId", world.w1, "name", "외부 팀", "teamId", random)));
        assertThat(projectCount(world.w1)).isEqualTo(projectsBefore);

        String project = world.freshProject(world.uniqueName("참조"), false);
        Object before = state(Scope.PROJECT, project);
        String path = PROJECTS + "/" + project;
        assertSameProblem("updateProject.teamId", 422, "TEAM_NOT_IN_WORKSPACE",
                manager.patch(path, Map.of("version", 0, "teamId", world.outsiderTeam)),
                manager.patch(path, Map.of("version", 0, "teamId", random)));
        assertSameProblem("addProjectMembersFromTeam.teamId", 422, "TEAM_NOT_IN_WORKSPACE",
                manager.post(path + "/members/from-team", Map.of("teamId", world.outsiderTeam, "role", "MEMBER")),
                manager.post(path + "/members/from-team", Map.of("teamId", random, "role", "MEMBER")));

        // 소유권 이전 — 다른 워크스페이스 사용자 = 없는 사용자 = 비구성원 = 명시적 MEMBER = 암묵적 MANAGER(D-019b)
        ApiResponse missingOwner = manager.patch(path, Map.of("version", 0, "ownerId", random));
        for (RegisteredUser candidate : List.of(world.outsider, world.nonMember, world.member, world.admin)) {
            assertSameProblem("updateProject.ownerId=" + candidate.displayName(), 422, "PROJECT_OWNER_NOT_MANAGER",
                    manager.patch(path, Map.of("version", 0, "ownerId", candidate.id().toString())), missingOwner);
        }

        // 구성원 추가 — 다른 워크스페이스 사용자 = 없는 사용자(422 NOT_WORKSPACE_MEMBER)
        assertSameProblem("addProjectMember.userId", 422, "NOT_WORKSPACE_MEMBER",
                manager.post(path + "/members", Map.of("userId", world.outsider.id().toString(), "role", "MEMBER")),
                manager.post(path + "/members", Map.of("userId", random, "role", "MEMBER")));
        // 구성원 경로 — 다른 워크스페이스 사용자 = 없는 사용자(404)
        assertSameProblem("updateProjectMember.userId", 404, "RESOURCE_NOT_FOUND",
                manager.patch(path + "/members/" + world.outsider.id(), Map.of("version", 0, "role", "VIEWER")),
                manager.patch(path + "/members/" + random, Map.of("version", 0, "role", "VIEWER")));
        assertSameProblem("removeProjectMember.userId", 404, "RESOURCE_NOT_FOUND",
                manager.delete(path + "/members/" + world.outsider.id()), manager.delete(path + "/members/" + random));
        assertThat(state(Scope.PROJECT, project)).as("참조 오류 뒤 프로젝트 그대로").isEqualTo(before);

        // 목록 범위 — 다른 워크스페이스 = 없는 워크스페이스(404), 팀 필터는 빈 결과(README §3)
        assertSameProblem("listProjects.workspaceId", 404, "RESOURCE_NOT_FOUND",
                manager.get(PROJECTS + "?workspaceId=" + world.w2), manager.get(PROJECTS + "?workspaceId=" + random));
        ApiResponse byForeignTeam = manager.get(PROJECTS + "?teamId=" + world.outsiderTeam).expectStatus(200);
        assertThat(byForeignTeam.<List<Object>>json("$.items")).isEmpty();
        assertThat(byForeignTeam.<Integer>json("$.totalElements")).isZero();
    }

    // ── 시나리오: 대량 할당 (가설 7) ───────────────────────────────────────────────

    /**
     * 서버가 정하는 값(소유자·ID·version·보관 시각·집계·유효 역할)과 계약에 없는 필드는 본문으로 보낼 수 없다 — 400
     * {@code VALIDATION_FAILED}({@code UNKNOWN_FIELD}, 계약 {@code additionalProperties: false}). DTO 의 내부 "보냄" 표시 필드
     * ({@code nameSent} 등)와 대소문자만 다른 이름도 속성이 아니다. 아무것도 만들어지거나 바뀌지 않는다.
     */
    @Test
    void serverOwnedAndUnknownFieldsAreRejectedNotBound() {
        Client manager = world.manager.browser();
        long projectsBefore = projectCount(world.w1);
        Map<String, Object> forged = new LinkedHashMap<>();
        forged.put("ownerId", world.admin.id().toString());
        forged.put("id", UUID.randomUUID().toString());
        forged.put("version", 7);
        forged.put("archivedAt", "2026-01-01T00:00:00Z");
        forged.put("archived", true);
        forged.put("createdAt", "2026-01-01T00:00:00Z");
        forged.put("memberCount", 999);
        forged.put("myRole", "MANAGER");
        forged.put("taskCounts", Map.of("total", 1));
        forged.put("owner", Map.of("id", world.admin.id().toString(), "displayName", "x"));
        forged.put("Name", "대소문자");
        forged.forEach((field, value) -> assertUnknownField("createProject", field,
                manager.post(PROJECTS, withField(Map.of("workspaceId", world.w1, "name", "위조"), field, value))));
        assertThat(projectCount(world.w1)).as("위조 요청으로 만들어진 프로젝트 없음").isEqualTo(projectsBefore);

        String project = world.freshProject(world.uniqueName("위조"), true);
        Object before = state(Scope.PROJECT, project);
        String path = PROJECTS + "/" + project;
        Map<String, Object> forgedUpdate = new LinkedHashMap<>();
        forgedUpdate.put("workspaceId", world.w2);
        forgedUpdate.put("archivedAt", "2026-01-01T00:00:00Z");
        forgedUpdate.put("archived", true);
        forgedUpdate.put("id", UUID.randomUUID().toString());
        forgedUpdate.put("memberCount", 0);
        forgedUpdate.put("myRole", "VIEWER");
        forgedUpdate.put("nameSent", true);
        forgedUpdate.put("ownerIdSent", true);
        forgedUpdate.put("teamIdSent", true);
        forgedUpdate.put("VERSION", 0);
        forgedUpdate.forEach((field, value) -> assertUnknownField("updateProject", field,
                manager.patch(path, withField(Map.of("version", 0, "description", "위조"), field, value))));
        // 내부 "보냄" 표시만 보내 값을 지우려는 시도(nameSent 만 — name 없이)도 400
        assertUnknownField("updateProject", "descriptionSent",
                manager.patch(path, Map.of("version", 0, "descriptionSent", true)));

        Map<String, Object> forgedMember = new LinkedHashMap<>();
        forgedMember.put("workspaceId", world.w2);
        forgedMember.put("version", 3);
        forgedMember.put("joinedAt", "2026-01-01T00:00:00Z");
        forgedMember.put("email", world.nonMember.email());
        forgedMember.forEach((field, value) -> assertUnknownField("addProjectMember", field,
                manager.post(path + "/members", withField(Map.of("userId", world.nonMember.id().toString(), "role",
                        "MEMBER"), field, value))));
        manager.post(path + "/members", Map.of("userId", world.nonMember.id().toString(), "role", "OWNER"))
                .expectProblem(400, "VALIDATION_FAILED");
        assertUnknownField("updateProjectMember", "userId", manager.patch(path + "/members/" + world.spare.id(),
                Map.of("version", 0, "role", "MANAGER", "userId", world.nonMember.id().toString())));
        assertUnknownField("updateProjectMember", "projectId", manager.patch(path + "/members/" + world.spare.id(),
                Map.of("version", 0, "role", "MANAGER", "projectId", world.project)));
        assertUnknownField("addProjectMembersFromTeam", "userIds", manager.post(path + "/members/from-team",
                Map.of("teamId", world.team, "role", "MANAGER", "userIds", List.of(world.nonMember.id().toString()))));
        assertThat(state(Scope.PROJECT, project)).as("위조 요청 뒤 프로젝트·구성원 그대로").isEqualTo(before);
    }

    // ── 시나리오: 목록·집계 누출 (가설 8) ───────────────────────────────────────────

    /**
     * 목록·집계는 접근 가능한 프로젝트로 SQL 에서 먼저 제한한다(D-013): 같은 워크스페이스의 접근 불가 프로젝트·보관된 접근 불가
     * 프로젝트는 항목에도 전체 수에도 없고, {@code taskCounts}·상태별 {@code taskCount} 는 그 프로젝트의 보관되지 않은 Task 만 센다
     * (D-018). 다른 프로젝트의 상태·담당자로 필터해도 빈 결과다. 대조군: 암묵적 MANAGER(OWNER)에게는 숨겨진 프로젝트가 보인다.
     */
    @Test
    @Tag("TS-01")
    void listsAndAggregatesNeverIncludeInaccessibleOrArchivedData() {
        String prefix = world.uniqueName("집계");
        String visible = createProject(world.manager, world.w1, prefix + " 보임");
        addProjectMember(world.manager, visible, world.member, "MEMBER");
        addProjectMember(world.manager, visible, world.viewer, "VIEWER");
        String hidden = createProject(world.nonMember, world.w1, prefix + " 숨김");
        String hiddenArchived = createProject(world.nonMember, world.w1, prefix + " 숨김 보관");
        world.nonMember.browser().post(PROJECTS + "/" + hiddenArchived + "/archive", Map.of("version", 0)).expectStatus(200);

        LocalDate today = LocalDate.now(clock.withZone(SEOUL));
        TaskApi.createTask(world.member, visible, "지연", Map.of("dueDate", today.minusDays(5).toString()));
        TaskApi.createTask(world.member, visible, "진행", Map.of("statusId", statusId(visible, "IN_PROGRESS")));
        TaskApi.createTask(world.member, visible, "완료", Map.of("statusId", statusId(visible, "DONE")));
        String archivedTask = TaskApi.createTask(world.member, visible, "보관될 Task");
        TaskApi.archive(world.member, archivedTask).expectStatus(200);
        for (int i = 0; i < 4; i++) {
            TaskApi.createTask(world.nonMember, hidden, "숨김 Task " + i,
                    Map.of("dueDate", today.minusDays(2).toString(), "assigneeId", world.nonMember.id().toString()));
        }
        TaskApi.createTask(world.outsider, world.outsiderProject, "외부 지연", Map.of("dueDate", today.minusDays(3).toString()));

        Client viewer = world.viewer.browser();
        ApiResponse list = viewer.get(PROJECTS + "?q=" + prefix + "&size=100").expectStatus(200);
        assertThat(list.<List<String>>json("$.items[*].id")).containsExactly(visible);
        assertThat(list.<Integer>json("$.totalElements")).as("숨겨진 프로젝트는 전체 수에도 없다").isEqualTo(1);
        ApiResponse archivedList = viewer.get(PROJECTS + "?q=" + prefix + "&archived=true&size=100").expectStatus(200);
        assertThat(archivedList.<List<Object>>json("$.items")).isEmpty();
        assertThat(archivedList.<Integer>json("$.totalElements")).isZero();
        assertThat(viewer.get(PROJECTS + "?workspaceId=" + world.w1 + "&q=" + prefix + " 숨김").expectStatus(200)
                .<Integer>json("$.totalElements")).isZero();

        Map<String, Object> counts = list.json("$.items[0].taskCounts");
        assertThat(counts).containsEntry("total", 3).containsEntry("notStarted", 1).containsEntry("inProgress", 1)
                .containsEntry("done", 1).containsEntry("cancelled", 0).containsEntry("overdue", 1);
        assertThat(viewer.get(PROJECTS + "/" + visible).expectStatus(200).<Map<String, Object>>json("$.taskCounts"))
                .as("상세의 집계 = 목록의 집계").isEqualTo(counts);
        List<Integer> perStatus = viewer.get(PROJECTS + "/" + visible + "/workflow-statuses?includeArchived=true")
                .expectStatus(200).json("$.items[*].taskCount");
        assertThat(perStatus.stream().mapToInt(Integer::intValue).sum()).as("상태별 Task 수 — 보관 Task·다른 프로젝트 제외")
                .isEqualTo(3);
        assertThat(viewer.get(tasksPath(visible) + "?size=100").expectStatus(200).<Integer>json("$.totalElements"))
                .isEqualTo(3);
        assertThat(viewer.get(tasksPath(visible) + "?archived=true").expectStatus(200).<Integer>json("$.totalElements"))
                .isEqualTo(1);
        // 다른 프로젝트의 상태·담당자로 필터 — 일치하는 것이 없을 뿐(빈 결과, README §3)
        assertThat(viewer.get(tasksPath(visible) + "?statusId=" + statusId(hidden, "NOT_STARTED")).expectStatus(200)
                .<Integer>json("$.totalElements")).isZero();
        assertThat(viewer.get(tasksPath(visible) + "?assigneeId=" + world.nonMember.id()).expectStatus(200)
                .<Integer>json("$.totalElements")).isZero();
        assertThat(viewer.get("/api/v1/workspaces/" + world.w1 + "/teams").expectStatus(200)
                .<List<String>>json("$.items[*].id")).contains(world.team).doesNotContain(world.outsiderTeam);

        // 대조군: 워크스페이스 OWNER(암묵적 MANAGER)에게는 숨겨진 프로젝트가 보이고 그 집계도 있다
        ApiResponse ownerList = world.owner.browser().get(PROJECTS + "?q=" + prefix + "&size=100").expectStatus(200);
        assertThat(ownerList.<List<String>>json("$.items[*].id")).containsExactlyInAnyOrder(visible, hidden);
        assertThat(world.owner.browser().get(PROJECTS + "/" + hidden).expectStatus(200)
                .<Integer>json("$.taskCounts.total")).isEqualTo(4);
    }

    // ── 시나리오: 목록 입력 (가설 11) ──────────────────────────────────────────────

    /**
     * {@code listProjects} 의 정렬은 허용 목록의 필드만(문자열이 SQL 에 들어가지 않는다 — 400), {@code q} 의 LIKE 특수 문자는 글자
     * 그대로, 페이지는 int32 범위(아주 큰 페이지는 빈 결과 — 500 아님), 크기 1~100, enum·UUID·불리언은 엄격.
     */
    @Test
    void listProjectsQueryInputsAreWhitelistedBoundedAndEscaped() {
        Client manager = world.manager.browser();
        // 요청 빌더(MockMvc URI 템플릿)가 쿼리 값의 % · 공백 · \ 를 인코딩한다 — 원문 그대로 넘긴다
        for (String sort : List.of("name;DROP TABLE projects", "p.name", "name,asc,desc", "name,ASC", "(select 1)",
                "owner", "name desc")) {
            assertQueryError(manager.get(PROJECTS + "?sort=" + sort), "sort", "INVALID_VALUE");
        }
        String prefix = world.uniqueName("LIKE");
        String percent = createProject(world.manager, world.w1, prefix + " 50% 할인");
        createProject(world.manager, world.w1, prefix + " 50X 할인");
        String underscore = createProject(world.manager, world.w1, prefix + " a_b");
        createProject(world.manager, world.w1, prefix + " aXb");
        String backslash = createProject(world.manager, world.w1, prefix + " c\\d");
        createProject(world.manager, world.w1, prefix + " cd");
        assertThat(listedIds(world.manager, "?q=" + prefix + " 50%")).containsExactly(percent);
        assertThat(listedIds(world.manager, "?q=" + prefix + " a_b")).containsExactly(underscore);
        assertThat(listedIds(world.manager, "?q=" + prefix + " c\\d")).containsExactly(backslash);

        ApiResponse farPage = manager.get(PROJECTS + "?page=2147483647&size=100").expectStatus(200);
        assertThat(farPage.<List<Object>>json("$.items")).isEmpty();
        assertQueryError(manager.get(PROJECTS + "?page=2147483648"), "page", "INVALID_FORMAT");
        assertQueryError(manager.get(PROJECTS + "?page=-1"), "page", "OUT_OF_RANGE");
        assertQueryError(manager.get(PROJECTS + "?size=101"), "size", "OUT_OF_RANGE");
        assertQueryError(manager.get(PROJECTS + "?size=0"), "size", "OUT_OF_RANGE");
        assertQueryError(manager.get(PROJECTS + "?status=ACTIVE&status=ACTIVE"), "status", "DUPLICATE");
        assertQueryError(manager.get(PROJECTS + "?status=active"), "status", "INVALID_VALUE");
        assertQueryError(manager.get(PROJECTS + "?workspaceId=not-a-uuid"), "workspaceId", "INVALID_FORMAT");
        assertQueryError(manager.get(PROJECTS + "?workspaceId=AAAAAAAAAAAAAAAAAAAAAA=="), "workspaceId",
                "INVALID_FORMAT");
        assertQueryError(manager.get(PROJECTS + "?q=" + "가".repeat(101)), "q", "TOO_LONG");
    }

    // ── 시나리오: 워크스페이스 구성원 제거와의 경쟁 (가설 9) ─────────────────────────────

    /**
     * 워크스페이스에서 U 를 제거하는 동안 U 에게 프로젝트 멤버십·담당·참여·팀 소속을 만들거나 U 가 프로젝트를 만드는 요청이 동시에 와도
     * 500(FK 1451/1452) 이 없고, 끝 상태에서 U 를 가리키는 행이 남지 않는다(U 가 먼저 소유자가 됐으면 제거가 422 로 거부되고 U 는
     * 남는다). 워크스페이스 행 잠금(제거: 배타, 만드는 쪽: 공유 — D-055)과 프로젝트 행 잠금(지정: 공유)으로 직렬화된다. 라운드마다 새
     * 워크스페이스(레이트 리밋 {@code member-add:actor} 를 나누려고 소유자도 새로 — DI-7).
     */
    @Test
    void removingAWorkspaceMemberRacesWithGrantingThemAnythingWithoutDanglingRowsOr500() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<String> outcomes = new ArrayList<>();
            for (String partner : List.of("addProjectMember", "assign", "participate", "addTeamMember", "fromTeam",
                    "createProject")) {
                for (int round = 0; round < 3; round++) {
                    RaceWorld race = RaceWorld.create(api, partner + round);
                    Callable<ApiResponse> grant = switch (partner) {
                        case "addProjectMember" -> () -> race.ownerSecond().post(PROJECTS + "/" + race.otherProject()
                                + "/members", Map.of("userId", race.victim().id().toString(), "role", "MEMBER"));
                        case "assign" -> () -> race.ownerSecond().patch(taskPath(race.task()),
                                Map.of("version", 0, "assigneeId", race.victim().id().toString()));
                        case "participate" -> () -> race.ownerSecond().perform(HttpMethod.PUT, taskPath(race.task())
                                + "/participants", Map.of("version", 0, "participantIds",
                                List.of(race.victim().id().toString())));
                        case "addTeamMember" -> () -> race.ownerSecond().post("/api/v1/teams/" + race.otherTeam()
                                + "/members", Map.of("userId", race.victim().id().toString()));
                        case "fromTeam" -> () -> race.ownerSecond().post(PROJECTS + "/" + race.otherProject()
                                + "/members/from-team", Map.of("teamId", race.team(), "role", "MEMBER"));
                        default -> () -> race.victim().browser().post(PROJECTS,
                                Map.of("workspaceId", race.workspace(), "name", "제거 경쟁"));
                    };
                    List<ApiResponse> responses = race(pool, () -> race.owner().browser().delete("/api/v1/workspaces/"
                            + race.workspace() + "/members/" + race.victim().id()), grant);
                    outcomes.add(partner + ":" + responses.get(0).status() + "/" + responses.get(1).status());
                    assertNoDanglingReferences(race, partner, responses);
                }
            }
            // 결과 분포는 결정적이지 않다(실측: assign·participate 는 두 순서 모두, 나머지는 "만드는 쪽이 잠금 전 판정을 통과한 뒤
            // 워크스페이스 행에서 기다리다 잠금 뒤 재판정으로 422/404" — 사전 판정과 잠금 사이의 TOCTOU 를 막는 경로다)
            assertThat(outcomes).hasSize(18);
        } finally {
            pool.shutdownNow();
        }
    }

    /** 경쟁 한 라운드의 재료 — 소유자 O(두 브라우저), 워크스페이스, 제거될 U(프로젝트 MEMBER·팀 구성원), Task. */
    private record RaceWorld(RegisteredUser owner, Client ownerSecond, String workspace, RegisteredUser victim,
            String project, String otherProject, String task, String team, String otherTeam) {

        static RaceWorld create(TestApi api, String tag) {
            RegisteredUser owner = api.register("prace-owner-" + tag);
            RegisteredUser victim = api.register("prace-victim-" + tag);
            String workspace = createWorkspace(owner, "경쟁 " + tag);
            addWorkspaceMember(owner, workspace, victim, "MEMBER");
            String project = createProject(owner, workspace, "경쟁 프로젝트");
            String otherProject = createProject(owner, workspace, "경쟁 다른 프로젝트");
            addProjectMember(owner, project, victim, "MEMBER");
            String task = TaskApi.createTask(owner, project, "경쟁 Task");
            String team = createTeam(owner, workspace, "경쟁 팀");
            addTeamMember(owner, team, victim);
            String otherTeam = createTeam(owner, workspace, "경쟁 다른 팀");
            return new RaceWorld(owner, api.login(owner), workspace, victim, project, otherProject, task, team, otherTeam);
        }
    }

    private void assertNoDanglingReferences(RaceWorld race, String partner, List<ApiResponse> responses) {
        int removal = responses.get(0).status();
        int grant = responses.get(1).status();
        UUID workspace = UUID.fromString(race.workspace());
        UUID victim = race.victim().id();
        boolean stillMember = jdbc.sql("SELECT COUNT(*) FROM workspace_members WHERE workspace_id = :w AND user_id = :u")
                .param("w", workspace).param("u", victim).query(Long.class).single() > 0;
        if (partner.equals("createProject") && grant == 201) {
            // 프로젝트가 먼저 만들어졌으면 U 는 소유자 — 제거는 422(먼저 소유권 이전, D-019b)이고 U 는 남는다
            assertThat(removal).as("%s 제거 — 본문 %s", partner, responses.get(0).body()).isIn(204, 422);
        } else {
            assertThat(removal).as("%s 제거 — 본문 %s", partner, responses.get(0).body()).isEqualTo(204);
        }
        if (removal == 204) {
            assertThat(stillMember).isFalse();
            assertThat(jdbc.sql("""
                    SELECT (SELECT COUNT(*) FROM project_members WHERE workspace_id = :w AND user_id = :u)
                         + (SELECT COUNT(*) FROM team_members WHERE workspace_id = :w AND user_id = :u)
                         + (SELECT COUNT(*) FROM projects WHERE workspace_id = :w AND owner_id = :u)
                         + (SELECT COUNT(*) FROM tasks t JOIN projects p ON p.id = t.project_id
                             WHERE p.workspace_id = :w AND t.assignee_id = :u)
                         + (SELECT COUNT(*) FROM task_participants tp JOIN projects p ON p.id = tp.project_id
                             WHERE p.workspace_id = :w AND tp.user_id = :u)
                    """).param("w", workspace).param("u", victim).query(Long.class).single())
                    .as("%s — 제거된 사람을 가리키는 행이 없다(%d/%d)", partner, removal, grant).isZero();
        } else {
            assertThat(stillMember).isTrue();
        }
    }

    private static List<ApiResponse> race(ExecutorService pool, Callable<ApiResponse> one, Callable<ApiResponse> other)
            throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        List<Future<ApiResponse>> futures = new ArrayList<>();
        for (Callable<ApiResponse> request : List.of(one, other)) {
            futures.add(pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return request.call();
            }));
        }
        List<ApiResponse> responses = new ArrayList<>();
        for (Future<ApiResponse> future : futures) {
            ApiResponse response = future.get(60, TimeUnit.SECONDS);
            assertThat(response.status()).as("500 없음 — 본문: %s", response.body()).isLessThan(500);
            responses.add(response);
        }
        return responses;
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private ApiResponse send(Row row, Target target, Actor actor, String scopeId) {
        Object body = row.body() == null ? null : row.body().apply(target, scopeId);
        return world.client(actor).perform(row.method(), row.path().apply(target, scopeId), body);
    }

    /** 거부 뒤 비교할 DB 상태 — 범위의 프로젝트 수, 또는 프로젝트 행·구성원·감사 로그 수·Task 수. */
    private Object state(Scope scope, String scopeId) {
        UUID id = UUID.fromString(scopeId);
        if (scope != Scope.PROJECT) {
            return projectCount(scopeId);
        }
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("project", jdbc.sql("""
                SELECT name, description, status, team_id, owner_id, archived_at, version FROM projects WHERE id = :p
                """).param("p", id).query().singleRow());
        state.put("members", jdbc.sql("SELECT user_id, role, version FROM project_members WHERE project_id = :p ORDER BY user_id")
                .param("p", id).query().listOfRows());
        state.put("audits", jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE project_id = :p").param("p", id)
                .query(Long.class).single());
        state.put("tasks", jdbc.sql("SELECT COUNT(*) FROM tasks WHERE project_id = :p").param("p", id)
                .query(Long.class).single());
        return state;
    }

    private long projectCount(String workspaceId) {
        return jdbc.sql("SELECT COUNT(*) FROM projects WHERE workspace_id = :w").param("w", UUID.fromString(workspaceId))
                .query(Long.class).single();
    }

    private String statusId(String projectId, String category) {
        return jdbc.sql("SELECT id FROM workflow_statuses WHERE project_id = :p AND category = :c ORDER BY position LIMIT 1")
                .param("p", UUID.fromString(projectId)).param("c", category).query(UUID.class).single().toString();
    }

    private void changeWorkspaceRole(RegisteredUser target, String role) {
        long version = jdbc.sql("SELECT version FROM workspace_members WHERE workspace_id = :w AND user_id = :u")
                .param("w", UUID.fromString(world.w1)).param("u", target.id()).query(Long.class).single();
        world.owner.browser().patch("/api/v1/workspaces/" + world.w1 + "/members/" + target.id(),
                Map.of("role", role, "version", version)).expectStatus(200);
    }

    private static List<String> listedIds(RegisteredUser user, String query) {
        return listedIds(user.browser(), query);
    }

    private static List<String> listedIds(Client client, String query) {
        return client.get(PROJECTS + query + (query.isEmpty() ? "?" : "&") + "size=100").expectStatus(200)
                .json("$.items[*].id");
    }

    /** {@code hiddenPath} 는 404 이고 본문이 {@code missingPath}(없는 ID)의 404 와 같다. */
    private static void assertHiddenLikeMissing(Client client, String hiddenPath, String missingPath) {
        ApiResponse hidden = client.get(hiddenPath).expectProblem(404, "RESOURCE_NOT_FOUND");
        ApiResponse missing = client.get(missingPath).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(hidden.problemWithoutTraceAndInstance()).as("%s — 없는 ID 와 같은 본문", hiddenPath)
                .isEqualTo(missing.problemWithoutTraceAndInstance());
    }

    /** 두 응답이 같은 problem(상태·코드·본문 — traceId·instance 제외)이다. */
    static void assertSameProblem(String label, int status, String code, ApiResponse foreign, ApiResponse missing) {
        foreign.expectProblem(status, code);
        missing.expectProblem(status, code);
        assertThat(foreign.problemWithoutTraceAndInstance()).as("%s — 남의 엔터티 = 없는 엔터티", label)
                .isEqualTo(missing.problemWithoutTraceAndInstance());
        SecurityWorld.assertNoInternals(label, foreign);
    }

    static void assertUnknownField(String operation, String field, ApiResponse response) {
        response.expectProblem(400, "VALIDATION_FAILED");
        assertThat(response.<List<String>>json("$.fieldErrors[*].field")).as("%s.%s — 본문: %s", operation, field,
                response.body()).containsExactly(field);
        assertThat(response.<List<String>>json("$.fieldErrors[*].code")).as("%s.%s", operation, field)
                .containsExactly("UNKNOWN_FIELD");
    }

    static void assertQueryError(ApiResponse response, String field, String code) {
        response.expectProblem(400, "VALIDATION_FAILED");
        assertThat(response.<List<String>>json("$.fieldErrors[*].field")).as("본문: %s", response.body()).contains(field);
        assertThat(response.<List<String>>json("$.fieldErrors[*].code")).as("본문: %s", response.body()).contains(code);
    }

    static Map<String, Object> withField(Map<String, Object> base, String field, Object value) {
        Map<String, Object> body = new LinkedHashMap<>(base);
        body.put(field, value);
        return body;
    }
}
