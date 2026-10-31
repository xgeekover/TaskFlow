package com.taskflow.security;

import static com.taskflow.security.ProjectAccessSecurityTest.assertSameProblem;
import static com.taskflow.security.ProjectAccessSecurityTest.assertUnknownField;
import static com.taskflow.security.ProjectAccessSecurityTest.withField;
import static com.taskflow.security.SecurityWorld.Actor.ANON;
import static com.taskflow.security.SecurityWorld.Actor.MANAGER;
import static com.taskflow.security.SecurityWorld.Actor.MEMBER;
import static com.taskflow.security.SecurityWorld.Actor.NONMEM;
import static com.taskflow.security.SecurityWorld.Actor.OTHER;
import static com.taskflow.security.SecurityWorld.Actor.VIEWER;
import static com.taskflow.security.SecurityWorld.Actor.WS_ADMIN;
import static com.taskflow.security.SecurityWorld.Actor.WS_OWNER;
import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.WorkflowApi.statusPath;
import static com.taskflow.support.api.WorkflowApi.statusesPath;
import static com.taskflow.support.api.WorkflowApi.transitionsPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.security.SecurityWorld.Actor;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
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
 * Phase 4 워크플로 오퍼레이션 5개의 보안 부정 테스트 (P4-T01 — 테스트 전략 §6.2 M-16(전환 규칙 조회)·M-17, §6.9: 상태·전환 규칙 쓰기는
 * MANAGER 만 — D-013·D-039).
 *
 * <h2>매트릭스 ({@link #matrix()})</h2>
 * 행 = operationId, 열 = §6.1 행위자. 규칙은 {@link TaskAccessSecurityTest} 와 같다 — 상태 + 코드, 대조군(MANAGER 의 같은 요청은 성공),
 * 거부 뒤 부작용 없음(프로젝트의 상태 행·전환 규칙·설정), 404 = 무작위 UUID 의 404 본문(존재 은닉 — 경로에 프로젝트가 없는
 * {@code /workflow-statuses/{statusId}} 는 상태의 프로젝트로 판정한다). 셀마다 새 상태를 만든다. 암묵적 MANAGER(구성원 행이 없는
 * 워크스페이스 OWNER·ADMIN)는 MANAGER 와 같다(D-013).
 *
 * <h2>시나리오</h2>
 * 보관 프로젝트의 판정 순서(404 → 403 → 409), 남의 상태 참조의 존재 비노출(대체 상태·전환 규칙), 불변·서버 소유 필드의 대량 할당, 역할
 * 변경의 즉시 반영.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WorkflowStatusAccessSecurityTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private SecurityWorld world;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "wfsec");
    }

    // ── 매트릭스 정의 ─────────────────────────────────────────────────────────────

    /**
     * @param scopeId 숨겨야 하는 경로 ID(프로젝트 또는 상태) — 404 셀에서 무작위 UUID 로 바꾼다
     * @param project 셀의 프로젝트(부작용 확인 범위)
     * @param version 요청에 넣을 {@code version}(상태 또는 프로젝트 설정)
     * @param enforce 전환 규칙 교체가 보낼 강제 여부(지금 값의 반대 — 허용된 쓰기가 실제로 바뀌게)
     */
    private record Target(String scopeId, String project, long version, boolean enforce) {
    }

    private record Expect(int status, String code, boolean hidden) {

        static final Expect UNAUTHENTICATED = new Expect(401, "AUTHENTICATION_REQUIRED", false);
        static final Expect HIDDEN = new Expect(404, "RESOURCE_NOT_FOUND", true);
        static final Expect FORBIDDEN = new Expect(403, "ACCESS_DENIED", false);

        static Expect ok(int status) {
            return new Expect(status, null, false);
        }

        @Override
        public String toString() {
            return status + (code == null ? "" : " " + code);
        }
    }

    private record Row(String operationId, HttpMethod method, Function<Actor, Target> prepare,
            BiFunction<Target, String, String> path, Function<Target, Object> body, boolean mutating,
            Map<Actor, Expect> cells) {

        @Override
        public String toString() {
            return operationId;
        }
    }

    /** 열 순서: ANON · OTHER · NONMEM · VIEWER · MEMBER · MANAGER · WS-ADMIN · WS-OWNER. */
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

    /** 공유 프로젝트의 새 상태(manager 가 만듦, Task 없음). */
    private Target freshStatus(Actor actor) {
        String status = WorkflowApi.createStatus(world.manager, world.project, "IN_PROGRESS", world.uniqueName("셀"));
        return new Target(status, world.project, 0, false);
    }

    private Target projectScope(Actor actor) {
        ApiResponse config = WorkflowApi.transitions(world.manager, world.project);
        return new Target(world.project, world.project, ((Number) config.json("$.version")).longValue(),
                !config.<Boolean>json("$.enforceTransitions"));
    }

    private List<Row> rows() {
        Expect a = Expect.UNAUTHENTICATED;
        Expect h = Expect.HIDDEN;
        Expect f = Expect.FORBIDDEN;
        Expect ok = Expect.ok(200);
        Expect created = Expect.ok(201);
        return List.of(
                // M-16 — 프로젝트를 읽을 수 있으면
                new Row("getWorkflowTransitions", HttpMethod.GET, this::projectScope,
                        (t, scope) -> transitionsPath(scope), null, false, cells(a, h, h, ok, ok, ok, ok, ok)),
                // M-17 — MANAGER 만(VIEWER·MEMBER 403)
                new Row("replaceWorkflowTransitions", HttpMethod.PUT, this::projectScope,
                        (t, scope) -> transitionsPath(scope),
                        t -> Map.of("version", t.version(), "enforceTransitions", t.enforce(), "transitions", List.of()),
                        true, cells(a, h, h, f, f, ok, ok, ok)),
                new Row("createWorkflowStatus", HttpMethod.POST, this::projectScope,
                        (t, scope) -> statusesPath(scope),
                        t -> Map.of("category", "IN_PROGRESS", "nameKo", world.uniqueName("생성"), "nameEn", "Created"),
                        true, cells(a, h, h, f, f, created, created, created)),
                new Row("updateWorkflowStatus", HttpMethod.PATCH, this::freshStatus, (t, scope) -> statusPath(scope),
                        t -> Map.of("version", t.version(), "nameKo", world.uniqueName("수정")), true,
                        cells(a, h, h, f, f, ok, ok, ok)),
                new Row("archiveWorkflowStatus", HttpMethod.POST, this::freshStatus,
                        (t, scope) -> statusPath(scope) + "/archive", t -> Map.of("version", t.version()), true,
                        cells(a, h, h, f, f, ok, ok, ok)));
    }

    Stream<Arguments> matrix() {
        return rows().stream().flatMap(row -> row.cells().entrySet().stream()
                .map(cell -> Arguments.of(row.operationId() + " × " + cell.getKey() + " → " + cell.getValue(), row,
                        cell.getKey())));
    }

    // ── 매트릭스 실행 ─────────────────────────────────────────────────────────────

    @ParameterizedTest(name = "{0}")
    @MethodSource("matrix")
    @Tag("AC-150")
    void everyWorkflowOperationAnswersEveryActorAsTheMatrixSays(String cell, Row row, Actor actor) {
        Expect expect = row.cells().get(actor);
        Target target = row.prepare().apply(actor);
        Object before = state(target.project());

        ApiResponse response = send(row, target, actor, target.scopeId());
        assertThat(response.status()).as("%s — 본문: %s", cell, response.body()).isEqualTo(expect.status());
        if (expect.code() != null) {
            assertThat(response.code()).as("%s — 오류 코드(§6.1 규칙 1)", cell).isEqualTo(expect.code());
        }
        SecurityWorld.assertNoInternals(cell, response);
        SecurityWorld.assertNoEmails(cell, response);

        if (expect.status() >= 300) {
            assertThat(state(target.project())).as("%s — 거부 뒤 부작용 없음(§6.1 규칙 3)", cell).isEqualTo(before);
            if (expect.hidden()) {
                ApiResponse absent = send(row, target, actor, UUID.randomUUID().toString());
                assertThat(absent.status()).as("%s — 무작위 UUID", cell).isEqualTo(404);
                assertThat(response.problemWithoutTraceAndInstance()).as("%s — 존재 은닉(§6.1 규칙 4)", cell)
                        .isEqualTo(absent.problemWithoutTraceAndInstance());
            }
            if (actor != MANAGER) {
                ApiResponse control = send(row, target, MANAGER, target.scopeId());
                assertThat(control.status()).as("%s — 대조군 MANAGER 의 같은 요청은 성공(§6.1 규칙 2): %s", cell,
                        control.body()).isEqualTo(row.cells().get(MANAGER).status());
            }
            return;
        }
        if (row.mutating()) {
            assertThat(state(target.project())).as("%s — 허용된 쓰기는 실제로 반영된다", cell).isNotEqualTo(before);
        }
    }

    /** 가드: Phase 4 의 {@code workflow} 오퍼레이션이 모두 행이 있고, 각 행의 요청은 그 operationId 에 닿는다. */
    @Test
    void theMatrixCoversEveryPhase4WorkflowOperation() {
        List<Row> rows = rows();
        assertThat(rows.stream().map(Row::operationId).collect(Collectors.toSet()))
                .containsExactlyInAnyOrderElementsOf(SecurityWorld.implementedOperations(4, Set.of("workflow")))
                .hasSize(5);
        for (Row row : rows) {
            Target sample = new Target(UUID.randomUUID().toString(), UUID.randomUUID().toString(), 0, false);
            assertThat(SecurityWorld.operationIdOf(row.method(), row.path().apply(sample, sample.scopeId())))
                    .as(row.operationId()).isEqualTo(row.operationId());
            assertThat(row.cells()).as(row.operationId()).hasSize(8);
        }
    }

    // ── 시나리오: 보관 프로젝트 판정 순서 (가설 5) ──────────────────────────────────────

    /**
     * 보관된 프로젝트의 상태·전환 규칙 쓰기 → OTHER·NONMEM 은 없는 대상과 같은 404(보관 여부가 새지 않는다), VIEWER·MEMBER 는 403, MANAGER·
     * 암묵적 MANAGER 는 409 {@code PROJECT_ARCHIVED} — 오래된 {@code version} 이어도, 이미 보관된 상태의 (멱등) 보관이어도 바깥이 먼저.
     * 읽기는 된다. 아무것도 바뀌지 않는다.
     */
    @Test
    @Tag("TS-12")
    void archivedProjectsAnswerHiddenThenForbiddenThenConflict() {
        String project = world.freshProject(world.uniqueName("보관 순서"), false);
        String done = WorkflowApi.statusId(world.manager, project, "Done");
        String gone = WorkflowApi.createStatus(world.manager, project, "IN_PROGRESS", "보관된 상태");
        WorkflowApi.archiveStatus(world.manager, project, gone, null).expectStatus(200);
        world.manager.browser().post("/api/v1/projects/" + project + "/archive", Map.of("version", 0)).expectStatus(200);
        Map<String, Object> before = state(project);

        record Write(String name, HttpMethod method, String path, Object body) {
        }
        List<Write> writes = List.of(
                new Write("createWorkflowStatus", HttpMethod.POST, statusesPath(project),
                        Map.of("category", "IN_PROGRESS", "nameKo", "x", "nameEn", "x")),
                new Write("updateWorkflowStatus", HttpMethod.PATCH, statusPath(done), Map.of("version", 0, "nameKo", "x")),
                new Write("updateWorkflowStatus(옛 version)", HttpMethod.PATCH, statusPath(done),
                        Map.of("version", 9, "nameKo", "x")),
                new Write("archiveWorkflowStatus", HttpMethod.POST, statusPath(done) + "/archive", Map.of("version", 0)),
                new Write("archiveWorkflowStatus(이미 보관 — 멱등이어도)", HttpMethod.POST, statusPath(gone) + "/archive",
                        Map.of("version", 1)),
                new Write("replaceWorkflowTransitions", HttpMethod.PUT, transitionsPath(project),
                        Map.of("version", 0, "enforceTransitions", true, "transitions", List.of())));
        SoftAssertions softly = new SoftAssertions();
        for (Write write : writes) {
            String missingPath = write.path().replaceFirst(
                    "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", UUID.randomUUID().toString());
            for (Actor actor : List.of(OTHER, NONMEM)) {
                ApiResponse hidden = world.client(actor).perform(write.method(), write.path(), write.body());
                ApiResponse absent = world.client(actor).perform(write.method(), missingPath, write.body());
                softly.assertThat(hidden.status()).as("%s × %s", write.name(), actor).isEqualTo(404);
                softly.assertThat(hidden.problemWithoutTraceAndInstance()).as("%s × %s — 보관 여부도 숨긴다", write.name(),
                        actor).isEqualTo(absent.problemWithoutTraceAndInstance());
            }
            for (Actor actor : List.of(VIEWER, MEMBER)) {
                softly.assertThat(world.client(actor).perform(write.method(), write.path(), write.body()).code())
                        .as("%s × %s — 역할이 먼저", write.name(), actor).isEqualTo("ACCESS_DENIED");
            }
            for (Actor actor : List.of(MANAGER, WS_OWNER)) {
                ApiResponse response = world.client(actor).perform(write.method(), write.path(), write.body());
                softly.assertThat(response.status()).as("%s × %s — %s", write.name(), actor, response.body())
                        .isEqualTo(409);
                softly.assertThat(response.code()).as("%s × %s", write.name(), actor).isEqualTo("PROJECT_ARCHIVED");
            }
        }
        softly.assertAll();
        assertThat(state(project)).as("보관된 프로젝트에 아무것도 반영되지 않았다").isEqualTo(before);
        world.viewer.browser().get(statusesPath(project) + "?includeArchived=true").expectStatus(200);
        world.viewer.browser().get(transitionsPath(project)).expectStatus(200);
    }

    // ── 시나리오: 남의 상태 참조 (가설 6) ────────────────────────────────────────────

    /**
     * 다른 프로젝트(같은 워크스페이스이고 요청자가 MANAGER 로 읽을 수 있어도)·다른 워크스페이스의 상태를 대체 상태·전환 규칙에 쓰면 422
     * {@code INVALID_STATUS} 이고 응답이 <b>없는 ID</b> 와 같다 — 남의 상태가 있다는 것을 알 수 없다. 아무것도 바뀌지 않는다.
     */
    @Test
    void foreignStatusReferencesFailExactlyLikeMissingOnes() {
        String project = world.freshProject(world.uniqueName("참조"), false);
        String review = WorkflowApi.createStatus(world.manager, project, "IN_PROGRESS", "검토");
        TaskApi.createTask(world.member, project, "남은 Task", Map.of("statusId", review));
        String toDo = WorkflowApi.statusId(world.manager, project, "To Do");
        String otherProject = world.freshProject(world.uniqueName("다른 프로젝트"), false);
        String sibling = WorkflowApi.statusId(world.manager, otherProject, "In Progress");
        String foreign = WorkflowApi.statusId(world.outsider, world.outsiderProject, "In Progress");
        String random = UUID.randomUUID().toString();
        Map<String, Object> before = state(project);
        Client manager = world.manager.browser();
        String archivePath = statusPath(review) + "/archive";

        ApiResponse missingReplacement = manager.post(archivePath, Map.of("version", 0, "replacementStatusId", random));
        for (String replacement : List.of(sibling, foreign)) {
            assertSameProblem("archiveWorkflowStatus.replacementStatusId", 422, "INVALID_STATUS",
                    manager.post(archivePath, Map.of("version", 0, "replacementStatusId", replacement)),
                    missingReplacement);
        }
        ApiResponse missingRule = WorkflowApi.replaceTransitions(world.manager, project, 0, true,
                List.of(WorkflowApi.transition(toDo, random)));
        for (String status : List.of(sibling, foreign)) {
            assertSameProblem("replaceWorkflowTransitions.toStatusId", 422, "INVALID_STATUS",
                    WorkflowApi.replaceTransitions(world.manager, project, 0, true,
                            List.of(WorkflowApi.transition(toDo, status))), missingRule);
            assertSameProblem("replaceWorkflowTransitions.fromStatusId", 422, "INVALID_STATUS",
                    WorkflowApi.replaceTransitions(world.manager, project, 0, true,
                            List.of(WorkflowApi.transition(status, toDo))), missingRule);
        }
        assertThat(state(project)).as("거부된 참조로 바뀐 것 없음").isEqualTo(before);
        assertThat(missingReplacement.body()).doesNotContain(sibling).doesNotContain(foreign);
    }

    // ── 시나리오: 대량 할당 (가설 9) ─────────────────────────────────────────────────

    /**
     * 불변·서버 소유 필드는 요청 스키마에 없다 → 400 {@code UNKNOWN_FIELD}, 아무것도 바뀌지 않는다: 생성의 {@code id}·{@code projectId}·
     * {@code version}·{@code taskCount}·{@code archived}·{@code archivedAt}·{@code createdAt}, 수정의 {@code category}(D-015a)·
     * {@code projectId}·{@code taskCount}·{@code archived}·{@code archivedAt}·{@code id}, 보관의 {@code archived}, 전환 규칙 교체의
     * {@code projectId} 와 항목의 추가 속성.
     */
    @Test
    void immutableAndServerOwnedFieldsCannotBeMassAssigned() {
        String project = world.freshProject(world.uniqueName("대량 할당"), false);
        String review = WorkflowApi.createStatus(world.manager, project, "IN_PROGRESS", "검토");
        String toDo = WorkflowApi.statusId(world.manager, project, "To Do");
        Client manager = world.manager.browser();
        Map<String, Object> before = state(project);

        Map<String, Object> create = Map.of("category", "IN_PROGRESS", "nameKo", "x", "nameEn", "x");
        for (Map.Entry<String, Object> extra : Map.<String, Object>of("id", UUID.randomUUID().toString(), "projectId",
                project, "version", 3, "taskCount", 5, "archived", true, "archivedAt", "2026-10-31T00:00:00Z",
                "createdAt", "2026-10-31T00:00:00Z").entrySet()) {
            assertUnknownField("createWorkflowStatus", extra.getKey(),
                    manager.post(statusesPath(project), withField(create, extra.getKey(), extra.getValue())));
        }
        Map<String, Object> update = Map.of("version", 0, "nameKo", "y");
        for (Map.Entry<String, Object> extra : Map.<String, Object>of("category", "DONE", "projectId", project,
                "taskCount", 9, "archived", true, "archivedAt", "2026-10-31T00:00:00Z", "id", toDo).entrySet()) {
            assertUnknownField("updateWorkflowStatus", extra.getKey(),
                    manager.patch(statusPath(review), withField(update, extra.getKey(), extra.getValue())));
        }
        assertUnknownField("archiveWorkflowStatus", "archived",
                manager.post(statusPath(review) + "/archive", Map.of("version", 0, "archived", true)));
        assertUnknownField("replaceWorkflowTransitions", "projectId", manager.perform(HttpMethod.PUT,
                transitionsPath(project), Map.of("version", 0, "enforceTransitions", true, "transitions", List.of(),
                        "projectId", project)));
        Map<String, Object> item = new LinkedHashMap<>(Map.of("fromStatusId", toDo, "toStatusId", review));
        item.put("projectId", project);
        assertUnknownField("replaceWorkflowTransitions.transitions[0]", "transitions[0].projectId",
                manager.perform(HttpMethod.PUT, transitionsPath(project),
                        Map.of("version", 0, "enforceTransitions", true, "transitions", List.of(item))));
        assertThat(state(project)).as("거부된 요청으로 바뀐 것 없음").isEqualTo(before);
    }

    // ── 시나리오: 권한 변경 즉시 반영 (§6.1 규칙 5) ──────────────────────────────────────

    /** 같은 세션에서 MANAGER → MEMBER 로 강등되면 다음 요청부터 403, 구성원에서 빠지면 404(세션에 권한을 캐시하지 않는다). */
    @Test
    void roleChangesApplyToTheVeryNextRequest() {
        String project = world.freshProject(world.uniqueName("역할 변경"), false);
        addProjectMember(world.manager, project, world.spare, "MANAGER");
        Client spare = world.spare.browser();
        Map<String, Object> body = Map.of("category", "IN_PROGRESS", "nameKo", "spare", "nameEn", "spare");
        spare.post(statusesPath(project), body).expectStatus(201);

        world.manager.browser().patch("/api/v1/projects/" + project + "/members/" + world.spare.id(),
                Map.of("version", world.memberVersion(project, world.spare.id(), jdbc), "role", "MEMBER"))
                .expectStatus(200);
        spare.post(statusesPath(project), body).expectProblem(403, "ACCESS_DENIED");
        spare.get(transitionsPath(project)).expectStatus(200);

        world.manager.browser().delete("/api/v1/projects/" + project + "/members/" + world.spare.id()).expectStatus(204);
        spare.post(statusesPath(project), body).expectProblem(404, "RESOURCE_NOT_FOUND");
        spare.get(transitionsPath(project)).expectProblem(404, "RESOURCE_NOT_FOUND");
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private ApiResponse send(Row row, Target target, Actor actor, String scopeId) {
        Object body = row.body() == null ? null : row.body().apply(target);
        return world.client(actor).perform(row.method(), row.path().apply(target, scopeId), body);
    }

    /** 프로젝트의 상태 행·전환 규칙·설정 — 거부 전후 비교용. */
    private Map<String, Object> state(String project) {
        UUID id = UUID.fromString(project);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("statuses", jdbc.sql("""
                SELECT id, category, name_ko, name_en, position, color, is_default, archived_at, version, updated_at
                  FROM workflow_statuses WHERE project_id = :p ORDER BY id
                """).param("p", id).query().listOfRows());
        state.put("transitions", jdbc.sql("""
                SELECT from_status_id, to_status_id FROM workflow_transitions WHERE project_id = :p
                 ORDER BY from_status_id, to_status_id
                """).param("p", id).query().listOfRows());
        state.put("settings", jdbc.sql("SELECT enforce_transitions, version FROM project_settings WHERE project_id = :p")
                .param("p", id).query().listOfRows());
        state.put("tasks", jdbc.sql("SELECT id, status_id, version FROM tasks WHERE project_id = :p ORDER BY id")
                .param("p", id).query().listOfRows());
        return state;
    }
}
