package com.taskflow.security;

import static com.taskflow.security.ProjectAccessSecurityTest.assertQueryError;
import static com.taskflow.security.ProjectAccessSecurityTest.assertSameProblem;
import static com.taskflow.security.ProjectAccessSecurityTest.assertUnknownField;
import static com.taskflow.security.ProjectAccessSecurityTest.withField;
import static com.taskflow.security.SecurityWorld.Actor.ANON;
import static com.taskflow.security.SecurityWorld.Actor.MANAGER;
import static com.taskflow.security.SecurityWorld.Actor.MEMBER;
import static com.taskflow.security.SecurityWorld.Actor.NONMEM;
import static com.taskflow.security.SecurityWorld.Actor.OTHER;
import static com.taskflow.security.SecurityWorld.Actor.PARTICIPANT_VIEWER;
import static com.taskflow.security.SecurityWorld.Actor.VIEWER;
import static com.taskflow.security.SecurityWorld.Actor.WS_ADMIN;
import static com.taskflow.security.SecurityWorld.Actor.WS_OWNER;
import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.security.SecurityWorld.Actor;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.MariaDbTestContainer;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.sql.DataSource;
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
import org.testcontainers.mariadb.MariaDBContainer;

/**
 * Phase 3 Task 오퍼레이션 7개의 보안 부정 테스트 (P3-T05 — 테스트 전략 §6.2 M-08 ~ M-12, 반증 가설 1·2·3·5·6·7·9·11·12).
 *
 * <h2>매트릭스 ({@link #matrix()})</h2>
 * 행 = operationId, 열 = §6.1 행위자 + {@code PARTICIPANT_VIEWER}(대상 Task 의 참여자인 VIEWER — 각주 ¹, D-020: 참여는 권한을
 * 주지 않는다). 규칙은 {@link ProjectAccessSecurityTest} 와 같다 — 상태 + 코드, 대조군(MANAGER 의 같은 요청은 성공), 거부 뒤 부작용
 * 없음(Task 행·참여자·활동 이력·감사 로그·Task 수), 404 = 무작위 UUID 의 404 본문. 셀마다 새 Task 를 만든다. 암묵적 MANAGER
 * (구성원 행이 없는 워크스페이스 OWNER·ADMIN)는 MEMBER 이상 동작이 모두 허용된다(D-013).
 *
 * <h2>시나리오</h2>
 * 보관(Task·부모·프로젝트)의 판정 순서, 남의 상태·부모·담당자·참여자 참조의 존재 비노출, 서버 소유 필드 대량 할당, 목록 입력, 그리고
 * 두 Task 의 부모를 서로 맞바꾸는 동시 요청(행 잠금 순서 — ADR-011 §3.4).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TaskAccessSecurityTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    private TestApi api;
    private SecurityWorld world;

    @BeforeAll
    void createWorld() {
        api = new TestApi(mockMvc);
        world = SecurityWorld.create(api, "tsec");
    }

    // ── 매트릭스 정의 ─────────────────────────────────────────────────────────────

    /** 셀의 대상 범위 — 프로젝트 경로({@code listTasks}·{@code createTask}) 또는 Task 경로. */
    private enum Scope {
        PROJECT,
        TASK
    }

    /**
     * @param scopeId 숨겨야 하는 ID(프로젝트 또는 Task) — 404 셀에서 무작위 UUID 로 바꾼다
     * @param task    셀의 Task(목록에서 찾을 것 — 프로젝트 범위 행에서도)
     * @param version 요청에 넣을 Task {@code version}
     * @param title   목록 {@code q} 로 집을 제목 또는 새 제목
     */
    private record Target(String scopeId, String task, long version, String title) {
    }

    private record Expect(int status, String code, Boolean listed, boolean hidden) {

        static final Expect UNAUTHENTICATED = new Expect(401, "AUTHENTICATION_REQUIRED", null, false);
        static final Expect HIDDEN = new Expect(404, "RESOURCE_NOT_FOUND", null, true);
        static final Expect FORBIDDEN = new Expect(403, "ACCESS_DENIED", null, false);

        static Expect ok(int status) {
            return new Expect(status, null, null, false);
        }

        static Expect listed(boolean included) {
            return new Expect(200, null, included, false);
        }

        @Override
        public String toString() {
            return listed != null ? (listed ? "포함" : "제외") : status + (code == null ? "" : " " + code);
        }
    }

    private record Row(String label, String operationId, HttpMethod method, Scope scope,
            Function<Actor, Target> prepare, BiFunction<Target, String, String> path,
            BiFunction<Target, String, Object> body, Actor control, boolean mutating, Map<Actor, Expect> cells) {

        @Override
        public String toString() {
            return label;
        }
    }

    /** 열 순서: ANON · OTHER · NONMEM · VIEWER · PARTICIPANT_VIEWER · MEMBER · MANAGER · WS-ADMIN · WS-OWNER. */
    private static Map<Actor, Expect> cells(Expect anon, Expect other, Expect nonMember, Expect viewer,
            Expect participantViewer, Expect member, Expect manager, Expect wsAdmin, Expect wsOwner) {
        Map<Actor, Expect> cells = new EnumMap<>(Actor.class);
        cells.put(ANON, anon);
        cells.put(OTHER, other);
        cells.put(NONMEM, nonMember);
        cells.put(VIEWER, viewer);
        cells.put(PARTICIPANT_VIEWER, participantViewer);
        cells.put(MEMBER, member);
        cells.put(MANAGER, manager);
        cells.put(WS_ADMIN, wsAdmin);
        cells.put(WS_OWNER, wsOwner);
        return cells;
    }

    /** 새 Task(공유 프로젝트, member 가 만듦) — {@code PARTICIPANT_VIEWER} 셀이면 viewer 를 참여자로 등록한다. */
    private Target freshTask(Actor actor, boolean archived) {
        String title = world.uniqueName("Task");
        String task = TaskApi.createTask(world.member, world.project, title);
        if (actor == PARTICIPANT_VIEWER) {
            TaskApi.replaceParticipants(world.manager, task, List.of(world.viewer.id())).expectStatus(200);
            assertThat(TaskApi.get(world.viewer, task).<List<String>>json("$.participantIds"))
                    .as("전제: VIEWER 가 이 Task 의 참여자다").contains(world.viewer.id().toString());
        }
        if (archived) {
            TaskApi.archive(world.member, task).expectStatus(200);
        }
        return new Target(task, task, taskVersion(task), world.uniqueName("새 제목"));
    }

    private List<Row> rows() {
        Expect a = Expect.UNAUTHENTICATED;
        Expect h = Expect.HIDDEN;
        Expect f = Expect.FORBIDDEN;
        Expect ok = Expect.ok(200);
        Expect created = Expect.ok(201);
        Expect in = Expect.listed(true);
        Function<Actor, Target> live = actor -> freshTask(actor, false);
        Function<Actor, Target> archived = actor -> freshTask(actor, true);
        Function<Actor, Target> inProject = actor -> {
            Target task = freshTask(actor, false);
            return new Target(world.project, task.task(), task.version(), titleOf(task.task()));
        };
        return List.of(
                // M-08
                new Row("getTask", "getTask", HttpMethod.GET, Scope.TASK, live, (t, scope) -> taskPath(scope), null,
                        MANAGER, false, cells(a, h, h, ok, ok, ok, ok, ok, ok)),
                // M-09 — 프로젝트를 읽을 수 없으면 404(범위 — README §3)
                new Row("listTasks", "listTasks", HttpMethod.GET, Scope.PROJECT, inProject,
                        (t, scope) -> tasksPath(scope) + "?q=" + t.title() + "&size=100", null, MANAGER, false,
                        cells(a, h, h, in, in, in, in, in, in)),
                // M-10 — MEMBER 이상(VIEWER 403 — 다른 Task 의 참여자여도)
                new Row("createTask", "createTask", HttpMethod.POST, Scope.PROJECT, inProject,
                        (t, scope) -> tasksPath(scope), (t, scope) -> Map.of("title", world.uniqueName("생성")), MANAGER,
                        true, cells(a, h, h, f, f, created, created, created, created)),
                // M-11 — 필드 수정·참여자 교체: 참여자로 등록된 VIEWER 도 403(각주 ¹)
                new Row("updateTask", "updateTask", HttpMethod.PATCH, Scope.TASK, live, (t, scope) -> taskPath(scope),
                        (t, scope) -> Map.of("version", t.version(), "title", t.title()), MANAGER, true,
                        cells(a, h, h, f, f, ok, ok, ok, ok)),
                new Row("replaceTaskParticipants", "replaceTaskParticipants", HttpMethod.PUT, Scope.TASK, live,
                        (t, scope) -> taskPath(scope) + "/participants",
                        (t, scope) -> Map.of("version", t.version(), "participantIds", List.of(world.member.id().toString())),
                        MANAGER, true, cells(a, h, h, f, f, ok, ok, ok, ok)),
                // M-12 — 보관·복원은 MEMBER 이상(D-039)
                new Row("archiveTask", "archiveTask", HttpMethod.POST, Scope.TASK, live,
                        (t, scope) -> taskPath(scope) + "/archive", (t, scope) -> Map.of("version", t.version()), MANAGER,
                        true, cells(a, h, h, f, f, ok, ok, ok, ok)),
                new Row("restoreTask", "restoreTask", HttpMethod.POST, Scope.TASK, archived,
                        (t, scope) -> taskPath(scope) + "/restore", (t, scope) -> Map.of("version", t.version()), MANAGER,
                        true, cells(a, h, h, f, f, ok, ok, ok, ok)));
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
    void everyTaskOperationAnswersEveryActorAsTheMatrixSays(String cell, Row row, Actor actor) {
        Expect expect = row.cells().get(actor);
        Target target = row.prepare().apply(actor);
        Object before = state(target);

        ApiResponse response = send(row, target, actor, target.scopeId());
        assertThat(response.status()).as("%s — 본문: %s", cell, response.body()).isEqualTo(expect.status());
        if (expect.code() != null) {
            assertThat(response.code()).as("%s — 오류 코드(§6.1 규칙 1)", cell).isEqualTo(expect.code());
        }
        SecurityWorld.assertNoInternals(cell, response);
        SecurityWorld.assertNoEmails(cell, response);

        if (expect.listed() != null) {
            List<String> ids = response.json("$.items[*].id");
            assertThat(ids.contains(target.task())).as("%s — 목록에 대상 Task", cell).isEqualTo(expect.listed());
            assertThat(response.<Integer>json("$.totalElements")).isEqualTo(ids.size());
            return;
        }
        if (expect.status() >= 300) {
            assertThat(state(target)).as("%s — 거부 뒤 부작용 없음(§6.1 규칙 3)", cell).isEqualTo(before);
            if (expect.hidden()) {
                ApiResponse absent = send(row, target, actor, UUID.randomUUID().toString());
                assertThat(absent.status()).as("%s — 무작위 UUID", cell).isEqualTo(404);
                assertThat(response.problemWithoutTraceAndInstance()).as("%s — 존재 은닉(§6.1 규칙 4)", cell)
                        .isEqualTo(absent.problemWithoutTraceAndInstance());
                assertThat(response.body()).as("%s — 본문에 Task 정보 없음", cell).doesNotContain(titleOf(target.task()));
            }
            if (row.control() != null && row.control() != actor) {
                ApiResponse control = send(row, target, row.control(), target.scopeId());
                assertThat(control.status()).as("%s — 대조군 %s 의 같은 요청은 성공(§6.1 규칙 2): %s", cell, row.control(),
                        control.body()).isEqualTo(row.cells().get(row.control()).status());
            }
            return;
        }
        if (row.mutating()) {
            assertThat(state(target)).as("%s — 허용된 쓰기는 실제로 반영된다", cell).isNotEqualTo(before);
        }
    }

    /** 가드: Phase 3 의 {@code task} 오퍼레이션이 모두 행이 있고, 각 행의 요청은 그 operationId 에 닿는다. */
    @Test
    void theMatrixCoversEveryPhase3TaskOperation() {
        List<Row> rows = rows();
        assertThat(rows.stream().map(Row::operationId).collect(Collectors.toSet()))
                .containsExactlyInAnyOrderElementsOf(SecurityWorld.implementedOperations(3, Set.of("task")))
                .hasSize(7);
        for (Row row : rows) {
            Target sample = new Target(UUID.randomUUID().toString(), UUID.randomUUID().toString(), 0, "x");
            assertThat(SecurityWorld.operationIdOf(row.method(), row.path().apply(sample, sample.scopeId())))
                    .as(row.label()).isEqualTo(row.operationId());
            assertThat(row.cells()).as(row.label()).hasSize(9);
        }
    }

    // ── 시나리오: 보관 판정 순서 (가설 5) ────────────────────────────────────────────

    /**
     * 보관된 Task 의 쓰기는 409 {@code TASK_ARCHIVED}, 보관된 부모 아래 생성·부모가 보관된 하위 단독 복원은 409 {@code PARENT_ARCHIVED},
     * 보관된 프로젝트 안의 모든 Task 쓰기는 409 {@code PROJECT_ARCHIVED}(바깥이 먼저) — 판정 순서는 404 → 403 → 409(README §2.2,
     * D-057): 비구성원·다른 워크스페이스 사용자에게는 없는 Task·프로젝트와 같은 404(보관 여부가 새지 않는다), VIEWER 는 403. 오래된
     * {@code version} 이어도 보관이 먼저다. 읽기는 된다. 아무것도 바뀌지 않는다.
     */
    @Test
    @Tag("TS-12")
    void archivedTasksParentsAndProjectsAnswerHiddenThenForbiddenThenConflict() {
        String project = world.freshProject(world.uniqueName("보관 순서"), false);
        String archivedTask = TaskApi.createTask(world.member, project, "보관된 Task");
        TaskApi.archive(world.member, archivedTask).expectStatus(200);
        String parent = TaskApi.createTask(world.member, project, "보관될 부모");
        String child = TaskApi.createSubtask(world.member, project, parent, "부모와 함께 보관될 하위");
        TaskApi.archive(world.member, parent).expectStatus(200);
        Map<String, Object> before = projectTasksState(project);

        record Write(String name, HttpMethod method, String path, Object body, String conflict) {
        }
        List<Write> writes = List.of(
                new Write("updateTask(보관)", HttpMethod.PATCH, taskPath(archivedTask), Map.of("version", 1, "title", "x"),
                        "TASK_ARCHIVED"),
                new Write("updateTask(보관, 옛 version)", HttpMethod.PATCH, taskPath(archivedTask),
                        Map.of("version", 0, "title", "x"), "TASK_ARCHIVED"),
                new Write("replaceTaskParticipants(보관)", HttpMethod.PUT, taskPath(archivedTask) + "/participants",
                        Map.of("version", 1, "participantIds", List.of(world.member.id().toString())), "TASK_ARCHIVED"),
                new Write("createTask(보관된 부모 아래)", HttpMethod.POST, tasksPath(project),
                        Map.of("title", "x", "parentTaskId", parent), "PARENT_ARCHIVED"),
                new Write("restoreTask(부모가 보관된 하위)", HttpMethod.POST, taskPath(child) + "/restore",
                        Map.of("version", 1), "PARENT_ARCHIVED"));
        SoftAssertions softly = new SoftAssertions();
        for (Write write : writes) {
            assertOrder(softly, write.name(), write.method(), write.path(), write.body(), 409, write.conflict());
        }
        softly.assertAll();
        assertThat(projectTasksState(project)).as("보관된 Task·부모에 아무것도 반영되지 않았다").isEqualTo(before);

        // 보관된 프로젝트: 활성·보관 Task 모두, 생성 포함 — 바깥(PROJECT_ARCHIVED)이 먼저
        String live = TaskApi.createTask(world.member, project, "활성 Task");
        world.manager.browser().post("/api/v1/projects/" + project + "/archive", Map.of("version", 0)).expectStatus(200);
        Map<String, Object> archivedProjectBefore = projectTasksState(project);
        List<Write> projectWrites = List.of(
                new Write("createTask", HttpMethod.POST, tasksPath(project), Map.of("title", "x"), null),
                new Write("updateTask(활성)", HttpMethod.PATCH, taskPath(live), Map.of("version", 0, "title", "x"), null),
                new Write("updateTask(보관)", HttpMethod.PATCH, taskPath(archivedTask), Map.of("version", 1, "title", "x"),
                        null),
                new Write("replaceTaskParticipants(활성)", HttpMethod.PUT, taskPath(live) + "/participants",
                        Map.of("version", 0, "participantIds", List.of()), null),
                new Write("archiveTask(활성)", HttpMethod.POST, taskPath(live) + "/archive", Map.of("version", 0), null),
                new Write("archiveTask(보관 — 멱등이어도)", HttpMethod.POST, taskPath(archivedTask) + "/archive",
                        Map.of("version", 1), null),
                new Write("restoreTask(보관)", HttpMethod.POST, taskPath(archivedTask) + "/restore", Map.of("version", 1),
                        null));
        SoftAssertions projectSoftly = new SoftAssertions();
        for (Write write : projectWrites) {
            assertOrder(projectSoftly, write.name(), write.method(), write.path(), write.body(), 409, "PROJECT_ARCHIVED");
        }
        projectSoftly.assertAll();
        assertThat(projectTasksState(project)).as("보관된 프로젝트에 아무것도 반영되지 않았다").isEqualTo(archivedProjectBefore);
        world.viewer.browser().get(taskPath(live)).expectStatus(200);
        world.viewer.browser().get(tasksPath(project)).expectStatus(200);
    }

    /** OTHER·NONMEM → 없는 대상과 같은 404, VIEWER → 403, MEMBER·MANAGER·암묵적 MANAGER → {@code status}·{@code code}. */
    private void assertOrder(SoftAssertions softly, String name, HttpMethod method, String path, Object body, int status,
            String code) {
        String missingPath = path.replaceFirst("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}",
                UUID.randomUUID().toString());
        for (Actor actor : List.of(OTHER, NONMEM)) {
            ApiResponse hidden = world.client(actor).perform(method, path, body);
            ApiResponse absent = world.client(actor).perform(method, missingPath, body);
            softly.assertThat(hidden.status()).as("%s × %s", name, actor).isEqualTo(404);
            softly.assertThat(hidden.problemWithoutTraceAndInstance()).as("%s × %s — 보관 여부도 숨긴다", name, actor)
                    .isEqualTo(absent.problemWithoutTraceAndInstance());
        }
        softly.assertThat(world.client(VIEWER).perform(method, path, body).code()).as("%s × VIEWER — 역할이 먼저", name)
                .isEqualTo("ACCESS_DENIED");
        for (Actor actor : List.of(MEMBER, MANAGER, WS_OWNER)) {
            ApiResponse response = world.client(actor).perform(method, path, body);
            softly.assertThat(response.status()).as("%s × %s — 본문 %s", name, actor, response.body()).isEqualTo(status);
            softly.assertThat(response.code()).as("%s × %s", name, actor).isEqualTo(code);
        }
    }

    // ── 시나리오: 남의 엔터티 참조 (가설 6) ──────────────────────────────────────────

    /**
     * 다른 프로젝트(같은 워크스페이스이고 요청자가 읽을 수 있어도)·다른 워크스페이스의 상태·부모 Task, 이 프로젝트의 명시적 구성원이
     * 아닌 담당자·참여자(다른 워크스페이스 사용자·다른 프로젝트에만 있는 사람·암묵적 MANAGER — D-020·D-057)는 계약의 422 이고, 응답이
     * <b>없는 ID</b> 와 같다 — 남의 엔터티가 있다는 것을 알 수 없다. 목록 필터로 넘기면 빈 결과일 뿐이다. 아무것도 바뀌지 않는다.
     */
    @Test
    void foreignReferencesFailExactlyLikeMissingOnes() {
        String otherProject = createProject(world.manager, world.w1, world.uniqueName("다른 프로젝트"));
        addProjectMember(world.manager, otherProject, world.member, "MEMBER");
        addProjectMember(world.manager, otherProject, world.nonMember, "MEMBER");
        String otherStatus = statusId(otherProject, "NOT_STARTED");
        String otherTask = TaskApi.createTask(world.member, otherProject, "다른 프로젝트 Task",
                Map.of("assigneeId", world.nonMember.id().toString())).json("$.id");
        String foreignStatus = statusId(world.outsiderProject, "NOT_STARTED");
        String random = UUID.randomUUID().toString();
        Client member = world.member.browser();
        long tasksBefore = taskCount(world.project);

        ApiResponse missingStatus = member.post(tasksPath(world.project), Map.of("title", "x", "statusId", random));
        for (String status : List.of(otherStatus, foreignStatus)) {
            assertSameProblem("createTask.statusId", 422, "INVALID_STATUS",
                    member.post(tasksPath(world.project), Map.of("title", "x", "statusId", status)), missingStatus);
        }
        ApiResponse missingParent = member.post(tasksPath(world.project), Map.of("title", "x", "parentTaskId", random));
        for (String parent : List.of(otherTask, world.outsiderTask)) {
            assertSameProblem("createTask.parentTaskId", 422, "INVALID_PARENT_TASK",
                    member.post(tasksPath(world.project), Map.of("title", "x", "parentTaskId", parent)), missingParent);
        }
        ApiResponse missingAssignee = member.post(tasksPath(world.project), Map.of("title", "x", "assigneeId", random));
        List<RegisteredUser> notAssignable = List.of(world.outsider, world.nonMember, world.admin, world.owner,
                world.viewer);
        for (RegisteredUser user : notAssignable) {
            assertSameProblem("createTask.assigneeId=" + user.displayName(), 422, "ASSIGNEE_NOT_ALLOWED",
                    member.post(tasksPath(world.project), Map.of("title", "x", "assigneeId", user.id().toString())),
                    missingAssignee);
        }
        ApiResponse missingParticipant = member.post(tasksPath(world.project),
                Map.of("title", "x", "participantIds", List.of(random)));
        for (RegisteredUser user : List.of(world.outsider, world.nonMember, world.admin)) {
            assertSameProblem("createTask.participantIds=" + user.displayName(), 422, "PARTICIPANT_NOT_ALLOWED",
                    member.post(tasksPath(world.project), Map.of("title", "x", "participantIds",
                            List.of(user.id().toString()))), missingParticipant);
        }
        assertThat(taskCount(world.project)).as("거부된 생성으로 생긴 Task 없음").isEqualTo(tasksBefore);

        String task = TaskApi.createTask(world.member, world.project, "참조 수정 대상");
        Map<String, Object> before = taskState(task);
        String path = taskPath(task);
        ApiResponse missingNewStatus = member.patch(path, Map.of("version", 0, "statusId", random));
        for (String status : List.of(otherStatus, foreignStatus)) {
            assertSameProblem("updateTask.statusId", 422, "INVALID_STATUS",
                    member.patch(path, Map.of("version", 0, "statusId", status)), missingNewStatus);
        }
        ApiResponse missingNewParent = member.patch(path, Map.of("version", 0, "parentTaskId", random));
        for (String parent : List.of(otherTask, world.outsiderTask)) {
            assertSameProblem("updateTask.parentTaskId", 422, "INVALID_PARENT_TASK",
                    member.patch(path, Map.of("version", 0, "parentTaskId", parent)), missingNewParent);
        }
        ApiResponse missingNewAssignee = member.patch(path, Map.of("version", 0, "assigneeId", random));
        for (RegisteredUser user : notAssignable) {
            assertSameProblem("updateTask.assigneeId=" + user.displayName(), 422, "ASSIGNEE_NOT_ALLOWED",
                    member.patch(path, Map.of("version", 0, "assigneeId", user.id().toString())), missingNewAssignee);
        }
        ApiResponse missingNewParticipant = TaskApi.put(world.member, task,
                Map.of("version", 0, "participantIds", List.of(random)));
        for (RegisteredUser user : List.of(world.outsider, world.nonMember, world.admin)) {
            assertSameProblem("replaceTaskParticipants=" + user.displayName(), 422, "PARTICIPANT_NOT_ALLOWED",
                    TaskApi.put(world.member, task, Map.of("version", 0, "participantIds", List.of(user.id().toString()))),
                    missingNewParticipant);
        }
        assertThat(taskState(task)).as("참조 오류 뒤 Task 그대로").isEqualTo(before);

        // 목록 필터 — 다른 프로젝트의 상태·담당자는 일치하는 것이 없을 뿐(빈 결과, README §3)
        for (String query : List.of("?statusId=" + otherStatus, "?statusId=" + foreignStatus,
                "?assigneeId=" + world.nonMember.id(), "?assigneeId=" + world.outsider.id(), "?milestoneId=" + random)) {
            ApiResponse filtered = member.get(tasksPath(world.project) + query).expectStatus(200);
            assertThat(filtered.<Integer>json("$.totalElements")).as(query).isZero();
        }
    }

    // ── 시나리오: 대량 할당 (가설 7) ───────────────────────────────────────────────

    /**
     * Task 의 서버 소유 값(프로젝트·ID·작성자·완료/보관 시각·위치·집계·version — 생성 시)과 DTO 의 내부 "보냄" 표시 필드는 본문으로
     * 보낼 수 없다 — 400 {@code UNKNOWN_FIELD}({@code additionalProperties: false}). {@code projectId} 로 Task 를 옮길 수 없다(README
     * §7). enum·UUID 형식은 엄격하다. 아무것도 만들어지거나 바뀌지 않는다.
     */
    @Test
    void serverOwnedAndUnknownFieldsAreRejectedNotBound() {
        Client member = world.member.browser();
        long tasksBefore = taskCount(world.project);
        Map<String, Object> forged = new LinkedHashMap<>();
        forged.put("projectId", world.outsiderProject);
        forged.put("workspaceId", world.w2);
        forged.put("id", UUID.randomUUID().toString());
        forged.put("createdBy", world.admin.id().toString());
        forged.put("completedAt", "2026-01-01T00:00:00Z");
        forged.put("archivedAt", "2026-01-01T00:00:00Z");
        forged.put("archived", true);
        forged.put("archivedBy", world.admin.id().toString());
        forged.put("archivedViaParent", true);
        forged.put("version", 9);
        forged.put("position", 1);
        forged.put("subtaskCount", 3);
        forged.put("overdue", true);
        forged.put("createdAt", "2026-01-01T00:00:00Z");
        forged.put("participants", List.of(Map.of("id", world.admin.id().toString(), "displayName", "x")));
        forged.put("milestoneId", UUID.randomUUID().toString());
        forged.put("Title", "대소문자");
        forged.forEach((field, value) -> assertUnknownField("createTask", field,
                member.post(tasksPath(world.project), withField(Map.of("title", "위조"), field, value))));
        assertThat(taskCount(world.project)).as("위조 요청으로 만들어진 Task 없음").isEqualTo(tasksBefore);

        String task = TaskApi.createTask(world.member, world.project, "위조 대상");
        Map<String, Object> before = taskState(task);
        Map<String, Object> forgedUpdate = new LinkedHashMap<>();
        forgedUpdate.put("projectId", world.outsiderProject);
        forgedUpdate.put("workspaceId", world.w2);
        forgedUpdate.put("createdBy", world.admin.id().toString());
        forgedUpdate.put("completedAt", "2026-01-01T00:00:00Z");
        forgedUpdate.put("archivedAt", "2026-01-01T00:00:00Z");
        forgedUpdate.put("archived", true);
        forgedUpdate.put("position", 1);
        forgedUpdate.put("participantIds", List.of(world.member.id().toString()));
        forgedUpdate.put("subtasks", List.of());
        forgedUpdate.put("titleSent", true);
        forgedUpdate.put("descriptionSent", true);
        forgedUpdate.put("assigneeIdSent", true);
        forgedUpdate.put("parentTaskIdSent", true);
        forgedUpdate.put("statusIdSent", true);
        forgedUpdate.put("startDateSent", true);
        forgedUpdate.forEach((field, value) -> assertUnknownField("updateTask", field,
                member.patch(taskPath(task), withField(Map.of("version", 0, "priority", "HIGH"), field, value))));
        // "보냄" 표시만으로 담당·설명을 지우려는 시도
        assertUnknownField("updateTask", "assigneeIdSent",
                member.patch(taskPath(task), Map.of("version", 0, "assigneeIdSent", true)));
        assertUnknownField("replaceTaskParticipants", "projectId", TaskApi.put(world.member, task,
                Map.of("version", 0, "participantIds", List.of(), "projectId", world.outsiderProject)));
        assertUnknownField("replaceTaskParticipants", "assigneeId", TaskApi.put(world.member, task,
                Map.of("version", 0, "participantIds", List.of(), "assigneeId", world.member.id().toString())));
        assertUnknownField("archiveTask", "archivedViaParent", member.post(taskPath(task) + "/archive",
                Map.of("version", 0, "archivedViaParent", true)));
        assertUnknownField("archiveTask", "archivedBy", member.post(taskPath(task) + "/archive",
                Map.of("version", 0, "archivedBy", world.admin.id().toString())));
        assertUnknownField("restoreTask", "statusId", member.post(taskPath(task) + "/restore",
                Map.of("version", 0, "statusId", statusId(world.project, "DONE"))));

        // enum·UUID 형식(계약 Priority·format: uuid — D-049)
        assertField(member.patch(taskPath(task), Map.of("version", 0, "priority", "CRITICAL")), "priority",
                "INVALID_VALUE");
        assertField(member.patch(taskPath(task), Map.of("version", 0, "priority", "high")), "priority", "INVALID_VALUE");
        assertField(member.patch(taskPath(task), Map.of("version", 0, "parentTaskId", "AAAAAAAAAAAAAAAAAAAAAA==")),
                "parentTaskId", "INVALID_FORMAT");
        assertField(member.patch(taskPath(task), Map.of("version", 0, "statusId", "1-2-3-4-5")), "statusId",
                "INVALID_FORMAT");
        assertThat(taskState(task)).as("위조·형식 오류 요청 뒤 Task 그대로").isEqualTo(before);
    }

    // ── 시나리오: 목록 입력 (가설 11) ──────────────────────────────────────────────

    /**
     * {@code listTasks} 의 정렬은 허용 목록(enum switch)만 SQL 로 바뀐다 — 주입 시도는 400. 아주 큰 페이지는 빈 결과(OFFSET 계산은
     * long — 500 아님), 불리언·날짜 형식은 엄격.
     */
    @Test
    void listTasksQueryInputsAreWhitelistedAndBounded() {
        Client viewer = world.viewer.browser();
        String path = tasksPath(world.project);
        for (String sort : List.of("title;DROP TABLE tasks", "t.title", "title,asc,desc", "title,DESC", "(select 1)",
                "description", "assignee_id", "title desc")) {
            assertQueryError(viewer.get(path + "?sort=" + sort), "sort", "INVALID_VALUE");
        }
        ApiResponse farPage = viewer.get(path + "?page=2147483647&size=100").expectStatus(200);
        assertThat(farPage.<List<Object>>json("$.items")).isEmpty();
        assertQueryError(viewer.get(path + "?page=2147483648"), "page", "INVALID_FORMAT");
        assertQueryError(viewer.get(path + "?archived=maybe"), "archived", "INVALID_FORMAT");
        assertQueryError(viewer.get(path + "?unassigned=maybe"), "unassigned", "INVALID_FORMAT");
        assertQueryError(viewer.get(path + "?dueBefore=2026-13-01"), "dueBefore", "INVALID_FORMAT");
        assertQueryError(viewer.get(path + "?dueAfter=yesterday"), "dueAfter", "INVALID_FORMAT");
        assertQueryError(viewer.get(path + "?milestoneId=not-a-uuid"), "milestoneId", "INVALID_FORMAT");
        assertQueryError(viewer.get(path + "?priority=HIGH,LOW"), "priority", "INVALID_VALUE");
    }

    // ── 시나리오: 부모 맞바꾸기 경쟁 (가설 9) ─────────────────────────────────────────

    /**
     * 최상위 Task A·B 에 "A 의 부모 = B" 와 "B 의 부모 = A" 가 동시에 오면 하나는 성공하고 다른 하나는 계약의 4xx(422
     * {@code INVALID_PARENT_TASK} 또는 409)여야 한다 — 500 이 아니다(README §2.2 "동시 수정 경쟁은 DB 오류를 노출하지 않는다", ADR-011
     * §3.4 "같은 종류는 id 오름차순으로 잠근다"). {@code TaskService.update} 는 <b>새 부모 → 자기 자신</b> 순서로 Task 행을 잠그므로
     * 두 요청의 잠금 순서가 서로 반대가 된다.
     *
     * <p>결정적 재현: 별도 연결이 B 행을 잠근 채로 ① "A 아래로"(B 를 기다림) ② "B 아래로"(A 를 잠근 뒤 B 를 기다림)를 차례로 보내고,
     * 둘 다 잠금 대기(LOCK WAIT)에 들어간 것을 root 관찰 연결로 확인한 뒤 B 를 놓는다 — FIFO 로 ①이 B 를 얻고 A 를 기다리면 ②와
     * 서로를 기다린다(MariaDB 1213). 타이밍 운에 기대지 않는다(DepthGuardConcurrencyTest 와 같은 방식).
     */
    @Test
    void swappingTwoTasksParentsConcurrentlyNeverAnswers500() throws Exception {
        String a = TaskApi.createTask(world.member, world.project, "맞바꾸기 A");
        String b = TaskApi.createTask(world.member, world.project, "맞바꾸기 B");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<ApiResponse> responses = new ArrayList<>();
        try (Connection blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try {
                try (PreparedStatement lock = blocker.prepareStatement(
                        "SELECT id FROM tasks WHERE project_id = ? AND id = ? FOR UPDATE")) {
                    lock.setString(1, world.project);
                    lock.setString(2, b);
                    lock.executeQuery().close();
                }
                Future<ApiResponse> aUnderB = pool.submit(() -> world.member.browser().patch(taskPath(a),
                        Map.of("version", 0, "parentTaskId", b)));
                awaitLockWaits(1);
                Future<ApiResponse> bUnderA = pool.submit(() -> world.manager.browser().patch(taskPath(b),
                        Map.of("version", 0, "parentTaskId", a)));
                awaitLockWaits(2);
                blocker.commit();
                responses.add(aUnderB.get(90, TimeUnit.SECONDS));
                responses.add(bUnderA.get(90, TimeUnit.SECONDS));
            } finally {
                blocker.rollback();
            }
        } finally {
            pool.shutdownNow();
        }

        SoftAssertions softly = new SoftAssertions();
        for (ApiResponse response : responses) {
            softly.assertThat(response.status()).as("500 이 아니라 성공 또는 계약의 4xx — 본문: %s", response.body())
                    .isIn(200, 409, 422);
            SecurityWorld.assertNoInternals("부모 맞바꾸기", response);
        }
        softly.assertThat(responses.stream().filter(response -> response.status() == 200).count())
                .as("정확히 하나만 성공").isEqualTo(1);
        softly.assertAll();
        String parentOfA = TaskApi.get(world.member, a).json("$.parentTaskId");
        String parentOfB = TaskApi.get(world.member, b).json("$.parentTaskId");
        assertThat(parentOfA == null || parentOfB == null).as("깊이 1(D-017) — 서로의 부모가 되지 않는다").isTrue();
    }

    /**
     * 다른 세션이 잠금을 기다리는 상태(LOCK WAIT)에 {@code count} 개 이상 들어갈 때까지 root 로 관찰한다.
     *
     * <p>⚠ {@code information_schema.INNODB_TRX} 는 InnoDB 의 캐시에서 나오고, 그 캐시는 <b>마지막으로 읽힌 지 100ms 가 지나야</b> 다시
     * 채워진다 — 100ms 보다 자주 물으면 첫 조회 때의 상태가 영원히 돌아온다(실측: 25ms 간격 폴링이 60초 동안 대기를 못 봄). 그래서
     * 200ms 간격으로 묻는다.
     */
    private static void awaitLockWaits(int count) throws Exception {
        MariaDBContainer container = MariaDbTestContainer.started();
        String url = "jdbc:mariadb://" + container.getHost() + ":" + container.getMappedPort(MariaDbTestContainer.PORT) + "/";
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        try (Connection root = DriverManager.getConnection(url, "root", container.getPassword());
             PreparedStatement waiting = root.prepareStatement(
                     "SELECT COUNT(*) FROM information_schema.INNODB_TRX WHERE trx_state = 'LOCK WAIT'")) {
            while (Instant.now().isBefore(deadline)) {
                Thread.sleep(200);
                try (ResultSet rs = waiting.executeQuery()) {
                    rs.next();
                    if (rs.getLong(1) >= count) {
                        return;
                    }
                }
            }
        }
        throw new AssertionError("요청이 잠금 대기에 들어가지 않았다(기대 " + count + "개) — 잠금 순서 가정이 바뀌었다");
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private ApiResponse send(Row row, Target target, Actor actor, String scopeId) {
        Object body = row.body() == null ? null : row.body().apply(target, scopeId);
        return world.client(actor).perform(row.method(), row.path().apply(target, scopeId), body);
    }

    /** 거부 뒤 비교할 DB 상태 — 셀의 Task(행·참여자·활동 이력 수)와 그 프로젝트(Task 수·감사 로그 수). */
    private Object state(Target target) {
        Map<String, Object> state = new LinkedHashMap<>(taskState(target.task()));
        state.put("tasks", taskCount(world.project));
        return state;
    }

    private Map<String, Object> taskState(String taskId) {
        UUID id = UUID.fromString(taskId);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("task", jdbc.sql("""
                SELECT project_id, parent_task_id, status_id, title, description, assignee_id, priority, start_date,
                       due_date, completed_at, archived_at, archived_by, archived_via_parent, version
                  FROM tasks WHERE id = :t
                """).param("t", id).query().singleRow());
        state.put("participants", jdbc.sql("SELECT user_id FROM task_participants WHERE task_id = :t ORDER BY user_id")
                .param("t", id).query().listOfRows());
        state.put("activities", jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE task_id = :t").param("t", id)
                .query(Long.class).single());
        state.put("audits", jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE target_id = :t").param("t", id)
                .query(Long.class).single());
        return state;
    }

    /** 프로젝트의 모든 Task 행·참여자·활동 이력 수(보관 시나리오의 "아무것도 바뀌지 않음"). */
    private Map<String, Object> projectTasksState(String projectId) {
        UUID id = UUID.fromString(projectId);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("tasks", jdbc.sql("""
                SELECT id, parent_task_id, title, assignee_id, archived_at, archived_via_parent, version
                  FROM tasks WHERE project_id = :p ORDER BY id
                """).param("p", id).query().listOfRows());
        state.put("participants", jdbc.sql("SELECT task_id, user_id FROM task_participants WHERE project_id = :p ORDER BY task_id, user_id")
                .param("p", id).query().listOfRows());
        state.put("activities", jdbc.sql("""
                SELECT COUNT(*) FROM task_activities a JOIN tasks t ON t.id = a.task_id WHERE t.project_id = :p
                """).param("p", id).query(Long.class).single());
        state.put("project", jdbc.sql("SELECT archived_at, version FROM projects WHERE id = :p").param("p", id)
                .query().singleRow());
        return state;
    }

    private long taskCount(String projectId) {
        return jdbc.sql("SELECT COUNT(*) FROM tasks WHERE project_id = :p").param("p", UUID.fromString(projectId))
                .query(Long.class).single();
    }

    private long taskVersion(String taskId) {
        return jdbc.sql("SELECT version FROM tasks WHERE id = :t").param("t", UUID.fromString(taskId))
                .query(Long.class).single();
    }

    private String titleOf(String taskId) {
        return jdbc.sql("SELECT title FROM tasks WHERE id = :t").param("t", UUID.fromString(taskId))
                .query(String.class).single();
    }

    private String statusId(String projectId, String category) {
        return jdbc.sql("SELECT id FROM workflow_statuses WHERE project_id = :p AND category = :c ORDER BY position LIMIT 1")
                .param("p", UUID.fromString(projectId)).param("c", category).query(UUID.class).single().toString();
    }

    private static void assertField(ApiResponse response, String field, String code) {
        response.expectProblem(400, "VALIDATION_FAILED");
        assertThat(response.<List<String>>json("$.fieldErrors[*].field")).as("본문: %s", response.body()).contains(field);
        assertThat(response.<List<String>>json("$.fieldErrors[*].code")).as("본문: %s", response.body()).contains(code);
    }
}
