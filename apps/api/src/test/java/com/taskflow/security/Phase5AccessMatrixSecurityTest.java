package com.taskflow.security;

import static com.taskflow.security.SecurityWorld.Actor.ANON;
import static com.taskflow.security.SecurityWorld.Actor.MANAGER;
import static com.taskflow.security.SecurityWorld.Actor.MEMBER;
import static com.taskflow.security.SecurityWorld.Actor.NONMEM;
import static com.taskflow.security.SecurityWorld.Actor.OTHER;
import static com.taskflow.security.SecurityWorld.Actor.PARTICIPANT_VIEWER;
import static com.taskflow.security.SecurityWorld.Actor.VIEWER;
import static com.taskflow.security.SecurityWorld.Actor.WS_ADMIN;
import static com.taskflow.security.SecurityWorld.Actor.WS_OWNER;
import static com.taskflow.support.api.MilestoneApi.milestonePath;
import static com.taskflow.support.api.MilestoneApi.milestonesPath;
import static com.taskflow.support.api.TaskApi.boardPath;
import static com.taskflow.support.api.TaskApi.dependenciesPath;
import static com.taskflow.support.api.TaskApi.dependencyPath;
import static com.taskflow.support.api.TaskApi.schedulePath;
import static com.taskflow.support.api.TaskApi.statusPath;
import static com.taskflow.support.api.TaskApi.timelinePath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.security.SecurityWorld.Actor;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.WorkflowApi;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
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
 * P5-T06 — Phase 5 의 14 오퍼레이션(계약 {@code x-taskflow-phase: 5}) 권한 매트릭스(테스트 전략 §6.2 M-11 의 상태·일정 변경, M-13·M-14·
 * M-34 ~ M-38). 테스트 전략 §6.9 가 {@code TaskAccessSecurityTest}(확장)·{@code MilestoneAccessSecurityTest}·
 * {@code ViewAccessSecurityTest} 로 나눠 둔 행을 한 매트릭스로 모았다(같은 실행기 — 셀이 늘면 행만 추가한다, NFR-001).
 *
 * <p>행 = operationId, 열 = §6.1 행위자 + {@code PARTICIPANT_VIEWER}(대상 Task 의 참여자인 VIEWER — 각주 ¹, D-020) + 암묵적 MANAGER
 * 두 종류(구성원 행이 없는 워크스페이스 ADMIN·OWNER — D-013). 셀 규칙(§6.1): 상태 + 계약 오류 코드, 대조군(MANAGER 의 같은 요청은 성공),
 * 거부 뒤 부작용 없음(Task·의존성·마일스톤·연결 행과 활동 이력 수), 404 = 무작위 UUID 요청의 problem 과 필드 단위로 같음, 본문에 내부
 * 정보·이메일 없음. 셀마다 새 대상을 만든다(셀 순서와 무관).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase5AccessMatrixSecurityTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private SecurityWorld world;
    private String inProgress;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "p5mx");
        inProgress = WorkflowApi.statusId(world.manager, world.project, "In Progress");
    }

    // ── 매트릭스 정의 ─────────────────────────────────────────────────────────────

    /**
     * 셀의 대상. {@code scopeId} 는 숨겨야 하는 경로 ID(프로젝트·Task·마일스톤 — 404 셀에서 무작위 UUID 로 바꾼다).
     *
     * @param task       대상 Task(있으면 — 참여자 VIEWER 를 여기에 등록한다)
     * @param other      두 번째 Task(의존성의 선행 등)
     * @param dependency 의존성 ID
     * @param milestone  마일스톤 ID
     * @param version    요청에 넣을 version
     * @param marker     목록에서 찾을 이름·제목
     */
    private record Target(String scopeId, String task, String other, String dependency, String milestone, long version,
            String marker) {
    }

    private record Expect(int status, String code, Boolean listed) {

        static final Expect UNAUTHENTICATED = new Expect(401, "AUTHENTICATION_REQUIRED", null);
        static final Expect HIDDEN = new Expect(404, "RESOURCE_NOT_FOUND", null);
        static final Expect FORBIDDEN = new Expect(403, "ACCESS_DENIED", null);

        static Expect ok(int status) {
            return new Expect(status, null, null);
        }

        static Expect included() {
            return new Expect(200, null, true);
        }

        @Override
        public String toString() {
            return listed != null ? "포함" : status + (code == null ? "" : " " + code);
        }
    }

    private record Row(String operationId, String cell, HttpMethod method, Supplier<Target> prepare,
            BiFunction<Target, String, String> path, BiFunction<Target, String, Object> body,
            Function<ApiResponse, List<String>> listedIds, Function<Target, String> listedId, boolean mutating,
            Map<Actor, Expect> cells) {

        @Override
        public String toString() {
            return operationId;
        }
    }

    /** 열: ANON · OTHER · NONMEM · VIEWER · PARTICIPANT_VIEWER · MEMBER · MANAGER · WS-ADMIN · WS-OWNER. */
    private static Map<Actor, Expect> cells(Expect anon, Expect other, Expect nonMember, Expect viewer, Expect member,
            Expect manager) {
        Map<Actor, Expect> cells = new EnumMap<>(Actor.class);
        cells.put(ANON, anon);
        cells.put(OTHER, other);
        cells.put(NONMEM, nonMember);
        cells.put(VIEWER, viewer);
        cells.put(PARTICIPANT_VIEWER, viewer); // 참여는 권한을 주지 않는다(D-020)
        cells.put(MEMBER, member);
        cells.put(MANAGER, manager);
        cells.put(WS_ADMIN, manager); // 암묵적 MANAGER(D-013)
        cells.put(WS_OWNER, manager);
        return cells;
    }

    private String freshTask() {
        return TaskApi.createTask(world.member, world.project, world.uniqueName("secret-Task"));
    }

    private String freshMilestone() {
        return MilestoneApi.createMilestone(world.manager, world.project, world.uniqueName("secret-마일스톤"),
                "2026-12-01");
    }

    private List<Row> rows() {
        Expect a = Expect.UNAUTHENTICATED;
        Expect h = Expect.HIDDEN;
        Expect f = Expect.FORBIDDEN;
        Expect ok = Expect.ok(200);
        Expect created = Expect.ok(201);
        Expect gone = Expect.ok(204);
        Expect in = Expect.included();

        Supplier<Target> titledTask = () -> {
            String title = world.uniqueName("secret-보드");
            String task = TaskApi.createTask(world.member, world.project, title);
            return new Target(world.project, task, null, null, null, 0, title);
        };
        Supplier<Target> task = () -> {
            String id = freshTask();
            return new Target(id, id, null, null, null, 0, null);
        };
        Supplier<Target> pair = () -> {
            String successor = freshTask();
            String predecessor = freshTask();
            return new Target(successor, successor, predecessor, null, null, 0, null);
        };
        Supplier<Target> dependency = () -> {
            String successor = freshTask();
            String predecessor = freshTask();
            String id = TaskApi.dependency(world.member, predecessor, successor);
            return new Target(successor, successor, predecessor, id, null, 0, null);
        };
        Supplier<Target> listedMilestone = () -> {
            String id = freshMilestone();
            return new Target(world.project, null, null, null, id, 0, null);
        };
        Supplier<Target> project = () -> new Target(world.project, null, null, null, null, 0,
                world.uniqueName("secret-새 마일스톤"));
        Supplier<Target> milestone = () -> {
            String id = freshMilestone();
            return new Target(id, null, null, null, id, 0, world.uniqueName("secret-새 이름"));
        };
        Supplier<Target> archivedMilestone = () -> {
            String id = freshMilestone();
            MilestoneApi.archive(world.manager, world.project, id).expectStatus(200);
            return new Target(id, null, null, null, id, 1, null);
        };
        Supplier<Target> linkable = () -> {
            String id = freshMilestone();
            String taskId = freshTask();
            return new Target(id, taskId, null, null, id, 0, null);
        };
        Supplier<Target> linked = () -> {
            String id = freshMilestone();
            String taskId = freshTask();
            MilestoneApi.link(world.member, id, taskId).expectStatus(200);
            return new Target(id, taskId, null, null, id, 0, null);
        };
        Function<ApiResponse, List<String>> boardIds = response -> response.json("$.columns[*].tasks[*].id");
        Function<ApiResponse, List<String>> timelineIds = response -> response.json("$.tasks[*].id");
        Function<ApiResponse, List<String>> predecessorIds = response -> response.json("$.predecessors[*].id");
        Function<ApiResponse, List<String>> milestoneIds = response -> response.json("$.items[*].id");

        return List.of(
                // M-38 — 보드·타임라인은 프로젝트를 읽을 수 있으면 누구나
                new Row("getBoard", "M-38", HttpMethod.GET, titledTask,
                        (t, scope) -> boardPath(scope) + "?q=" + t.marker(), null, boardIds, Target::task, false,
                        cells(a, h, h, in, in, in)),
                new Row("getTimeline", "M-38", HttpMethod.GET, titledTask,
                        (t, scope) -> timelinePath(scope) + "?q=" + t.marker(), null, timelineIds, Target::task, false,
                        cells(a, h, h, in, in, in)),
                // M-11 — 상태·일정 변경은 MEMBER 이상(참여자 VIEWER 도 403 — 각주 ¹)
                new Row("changeTaskStatus", "M-11", HttpMethod.PATCH, task, (t, scope) -> statusPath(scope),
                        (t, scope) -> Map.of("version", t.version(), "statusId", inProgress), null, null, true,
                        cells(a, h, h, f, ok, ok)),
                new Row("changeTaskSchedule", "M-11", HttpMethod.PATCH, task, (t, scope) -> schedulePath(scope),
                        (t, scope) -> Map.of("version", t.version(), "startDate", "2026-12-01", "dueDate", "2026-12-10"),
                        null, null, true, cells(a, h, h, f, ok, ok)),
                // M-13 · M-14
                new Row("listTaskDependencies", "M-13", HttpMethod.GET, dependency,
                        (t, scope) -> dependenciesPath(scope), null, predecessorIds, Target::dependency, false,
                        cells(a, h, h, in, in, in)),
                new Row("addTaskDependency", "M-14", HttpMethod.POST, pair, (t, scope) -> dependenciesPath(scope),
                        (t, scope) -> Map.of("predecessorTaskId", t.other()), null, null, true,
                        cells(a, h, h, f, created, created)),
                new Row("removeTaskDependency", "M-14", HttpMethod.DELETE, dependency,
                        (t, scope) -> dependencyPath(scope, t.dependency()), null, null, null, true,
                        cells(a, h, h, f, gone, gone)),
                // M-34 ~ M-37 — 생성·수정·보관·복원 MANAGER, 연결·해제 MEMBER 이상(D-047)
                new Row("listMilestones", "M-34", HttpMethod.GET, listedMilestone,
                        (t, scope) -> milestonesPath(scope), null, milestoneIds, Target::milestone, false,
                        cells(a, h, h, in, in, in)),
                new Row("createMilestone", "M-35", HttpMethod.POST, project, (t, scope) -> milestonesPath(scope),
                        (t, scope) -> Map.of("name", t.marker(), "dueDate", "2026-12-24"), null, null, true,
                        cells(a, h, h, f, f, created)),
                new Row("updateMilestone", "M-35", HttpMethod.PATCH, milestone, (t, scope) -> milestonePath(scope),
                        (t, scope) -> Map.of("version", t.version(), "name", t.marker()), null, null, true,
                        cells(a, h, h, f, f, ok)),
                new Row("archiveMilestone", "M-36", HttpMethod.POST, milestone,
                        (t, scope) -> milestonePath(scope) + "/archive", (t, scope) -> Map.of("version", t.version()),
                        null, null, true, cells(a, h, h, f, f, ok)),
                new Row("restoreMilestone", "M-36", HttpMethod.POST, archivedMilestone,
                        (t, scope) -> milestonePath(scope) + "/restore", (t, scope) -> Map.of("version", t.version()),
                        null, null, true, cells(a, h, h, f, f, ok)),
                new Row("linkMilestoneTasks", "M-37", HttpMethod.POST, linkable,
                        (t, scope) -> MilestoneApi.tasksPath(scope), (t, scope) -> Map.of("taskIds", List.of(t.task())),
                        null, null, true, cells(a, h, h, f, ok, ok)),
                new Row("unlinkMilestoneTask", "M-37", HttpMethod.DELETE, linked,
                        (t, scope) -> MilestoneApi.taskPath(scope, t.task()), null, null, null, true,
                        cells(a, h, h, f, gone, gone)));
    }

    Stream<Arguments> matrix() {
        return rows().stream().flatMap(row -> row.cells().entrySet().stream()
                .map(cell -> Arguments.of(row.operationId() + " (" + row.cell() + ") × " + cell.getKey() + " → "
                        + cell.getValue(), row, cell.getKey())));
    }

    // ── 매트릭스 실행 ─────────────────────────────────────────────────────────────

    @ParameterizedTest(name = "{0}")
    @MethodSource("matrix")
    @Tag("TS-01")
    void everyPhase5OperationAnswersEveryActorAsTheMatrixSays(String cell, Row row, Actor actor) {
        Expect expect = row.cells().get(actor);
        Target target = row.prepare().get();
        if (actor == PARTICIPANT_VIEWER && target.task() != null) {
            TaskApi.replaceParticipants(world.manager, target.task(), List.of(world.viewer.id())).expectStatus(200);
            target = new Target(target.scopeId(), target.task(), target.other(), target.dependency(), target.milestone(),
                    target.task().equals(target.scopeId()) ? TaskApi.version(world.manager, target.task())
                            : target.version(), target.marker());
        }
        Map<String, Object> before = state();

        ApiResponse response = send(row, target, actor, target.scopeId());
        assertThat(response.status()).as("%s — 본문: %s", cell, response.body()).isEqualTo(expect.status());
        if (expect.code() != null) {
            assertThat(response.code()).as("%s — 오류 코드(§6.1 규칙 1)", cell).isEqualTo(expect.code());
        }
        SecurityWorld.assertNoInternals(cell, response);
        SecurityWorld.assertNoEmails(cell, response);

        if (expect.listed() != null) {
            assertThat(row.listedIds().apply(response)).as("%s — 대상이 응답에 있다", cell)
                    .contains(row.listedId().apply(target));
            return;
        }
        if (expect.status() >= 300) {
            assertThat(state()).as("%s — 거부 뒤 부작용 없음(§6.1 규칙 3)", cell).isEqualTo(before);
            if (expect.status() == 404) {
                ApiResponse absent = send(row, target, actor, UUID.randomUUID().toString());
                assertThat(absent.status()).as("%s — 무작위 UUID", cell).isEqualTo(404);
                assertThat(response.problemWithoutTraceAndInstance()).as("%s — 존재 은닉(§6.1 규칙 4)", cell)
                        .isEqualTo(absent.problemWithoutTraceAndInstance());
                assertThat(response.body()).as("%s — 본문에 이름·제목 없음", cell).doesNotContain("secret");
            }
            if (actor != MANAGER) {
                ApiResponse control = send(row, target, MANAGER, target.scopeId());
                assertThat(control.status()).as("%s — 대조군 MANAGER 의 같은 요청은 성공(§6.1 규칙 2): %s", cell,
                        control.body()).isEqualTo(row.cells().get(MANAGER).status());
            }
            return;
        }
        if (row.mutating()) {
            assertThat(state()).as("%s — 허용된 쓰기는 실제로 반영된다", cell).isNotEqualTo(before);
        }
    }

    /** 가드: 계약에서 Phase 5 로 구현된 task·milestone 오퍼레이션이 모두 행이 있고(14), 각 행의 요청이 그 operationId 에 닿는다. */
    @Test
    void theMatrixCoversEveryPhase5Operation() {
        List<Row> rows = rows();
        assertThat(rows.stream().map(Row::operationId).collect(Collectors.toSet()))
                .containsExactlyInAnyOrderElementsOf(SecurityWorld.implementedOperations(5, Set.of("task", "milestone")))
                .hasSize(14);
        for (Row row : rows) {
            String id = UUID.randomUUID().toString();
            Target sample = new Target(id, id, id, id, id, 0, "x");
            assertThat(SecurityWorld.operationIdOf(row.method(), row.path().apply(sample, id).split("\\?")[0]))
                    .as(row.operationId()).isEqualTo(row.operationId());
            assertThat(row.cells()).as(row.operationId()).hasSize(9);
        }
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private ApiResponse send(Row row, Target target, Actor actor, String scopeId) {
        Object body = row.body() == null ? null : row.body().apply(target, scopeId);
        return world.client(actor).perform(row.method(), row.path().apply(target, scopeId), body);
    }

    /** 공유 프로젝트의 Phase 5 가 건드리는 상태 전부 — 거부 전후 비교용. */
    private Map<String, Object> state() {
        UUID project = UUID.fromString(world.project);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("tasks", jdbc.sql("""
                SELECT id, status_id, start_date, due_date, completed_at, archived_at, version, updated_at
                  FROM tasks WHERE project_id = :p ORDER BY id
                """).param("p", project).query().listOfRows());
        state.put("dependencies", jdbc.sql("""
                SELECT id, predecessor_task_id, successor_task_id FROM task_dependencies WHERE project_id = :p ORDER BY id
                """).param("p", project).query().listOfRows());
        state.put("milestones", jdbc.sql("""
                SELECT id, name, description, due_date, status, archived_at, version, updated_at
                  FROM milestones WHERE project_id = :p ORDER BY id
                """).param("p", project).query().listOfRows());
        state.put("links", jdbc.sql("""
                SELECT task_id, milestone_id FROM milestone_tasks WHERE project_id = :p ORDER BY task_id
                """).param("p", project).query().listOfRows());
        state.put("participants", jdbc.sql("""
                SELECT tp.task_id, tp.user_id FROM task_participants tp JOIN tasks t ON t.id = tp.task_id
                 WHERE t.project_id = :p ORDER BY tp.task_id, tp.user_id
                """).param("p", project).query().listOfRows());
        state.put("activities", jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE project_id = :p")
                .param("p", project).query(Long.class).single());
        return state;
    }
}
