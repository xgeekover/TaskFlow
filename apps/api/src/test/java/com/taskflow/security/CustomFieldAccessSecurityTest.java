package com.taskflow.security;

import static com.taskflow.security.SecurityWorld.Actor.ANON;
import static com.taskflow.security.SecurityWorld.Actor.MANAGER;
import static com.taskflow.security.SecurityWorld.Actor.MEMBER;
import static com.taskflow.security.SecurityWorld.Actor.NONMEM;
import static com.taskflow.security.SecurityWorld.Actor.OTHER;
import static com.taskflow.security.SecurityWorld.Actor.VIEWER;
import static com.taskflow.security.SecurityWorld.Actor.WS_ADMIN;
import static com.taskflow.security.SecurityWorld.Actor.WS_OWNER;
import static com.taskflow.support.api.CustomFieldApi.fieldPath;
import static com.taskflow.support.api.CustomFieldApi.fieldsPath;
import static com.taskflow.support.api.CustomFieldApi.optionIds;
import static com.taskflow.support.api.CustomFieldApi.optionPath;
import static com.taskflow.support.api.CustomFieldApi.optionsPath;
import static com.taskflow.support.api.CustomFieldApi.value;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.security.SecurityWorld.Actor;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.CustomFieldApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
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
 * Phase 4 사용자 정의 필드 오퍼레이션 8개의 보안 부정 테스트 (P4-T02 — 테스트 전략 §6.2 M-18·M-19, 작업 카드 P4-T05 의 범위 일부를
 * 먼저 고정한다).
 *
 * <h2>매트릭스 ({@link #matrix()})</h2>
 * 행 = operationId, 열 = §6.1 행위자. 목록은 프로젝트를 읽을 수 있으면 누구나(VIEWER 포함), 쓰기는 유효 MANAGER(워크스페이스 OWNER·ADMIN
 * 의 암묵적 MANAGER 포함 — D-013). <b>경로에 프로젝트가 없는</b> {@code /custom-fields/{id}}·{@code /custom-field-options/{id}} 는
 * 엔터티의 프로젝트로 판정한다 — 읽을 수 없으면 무작위 UUID 와 같은 404 본문(§6.1 규칙 4). 셀마다 새 프로젝트·필드·옵션을 만들고(활성
 * 필드 50 상한에 걸리지 않게), 거부 뒤 부작용이 없는지(정의·옵션 행·개수), 대조군(MANAGER 의 같은 요청은 성공)을 본다.
 *
 * <h2>시나리오</h2>
 * 다른 프로젝트의 옵션·필드·사용자를 값으로 참조(존재 비노출), 불변·서버 소유 속성의 대량 할당(UNKNOWN_FIELD), 값 쓰기의 역할(VIEWER 403
 * — AC-173).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CustomFieldAccessSecurityTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private SecurityWorld world;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "cfsec");
    }

    // ── 매트릭스 정의 ─────────────────────────────────────────────────────────────

    /**
     * @param project 셀의 프로젝트
     * @param scopeId 경로에 들어가 숨겨야 하는 ID(프로젝트·필드·옵션) — 404 셀에서 무작위 UUID 로 바꾼다
     * @param field   대상 필드(부작용 확인·목록 포함 여부)
     * @param option  대상 옵션(옵션 행이면) 또는 null
     */
    private record Target(String project, String scopeId, String field, String option) {
    }

    private record Expect(int status, String code, Boolean listed, boolean hidden) {

        static final Expect UNAUTHENTICATED = new Expect(401, "AUTHENTICATION_REQUIRED", null, false);
        static final Expect HIDDEN = new Expect(404, "RESOURCE_NOT_FOUND", null, true);
        static final Expect FORBIDDEN = new Expect(403, "ACCESS_DENIED", null, false);

        static Expect ok(int status) {
            return new Expect(status, null, null, false);
        }

        static Expect included() {
            return new Expect(200, null, true, false);
        }

        @Override
        public String toString() {
            return listed != null ? "포함" : status + (code == null ? "" : " " + code);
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

    /** 새 프로젝트(manager 소유, member=MEMBER·viewer=VIEWER)의 선택형 필드 + 옵션 하나. */
    private Target fresh(boolean archivedField) {
        String project = world.freshProject(world.uniqueName("필드"), false);
        ApiResponse field = CustomFieldApi.createSelectField(world.manager, project, "sec_field", "SINGLE_SELECT",
                List.of("보안 옵션"));
        String fieldId = field.json("$.id");
        if (archivedField) {
            CustomFieldApi.archiveField(world.manager, project, fieldId).expectStatus(200);
        }
        return new Target(project, fieldId, fieldId, optionIds(field).getFirst());
    }

    private List<Row> rows() {
        Expect a = Expect.UNAUTHENTICATED;
        Expect h = Expect.HIDDEN;
        Expect f = Expect.FORBIDDEN;
        Expect ok = Expect.ok(200);
        Expect created = Expect.ok(201);
        Expect in = Expect.included();
        Function<Actor, Target> live = actor -> fresh(false);
        Function<Actor, Target> archived = actor -> fresh(true);
        Function<Actor, Target> inProject = actor -> {
            Target target = fresh(false);
            return new Target(target.project(), target.project(), target.field(), target.option());
        };
        Function<Actor, Target> onOption = actor -> {
            Target target = fresh(false);
            return new Target(target.project(), target.option(), target.field(), target.option());
        };
        Map<Actor, Expect> manage = cells(a, h, h, f, f, ok, ok, ok);
        return List.of(
                // M-18 — 프로젝트를 읽을 수 있으면 누구나
                new Row("listCustomFields", HttpMethod.GET, inProject, (t, scope) -> fieldsPath(scope), null, false,
                        cells(a, h, h, in, in, in, in, in)),
                // M-19 — 정의·옵션 관리는 MANAGER(암묵적 MANAGER 포함)
                new Row("createCustomField", HttpMethod.POST, inProject, (t, scope) -> fieldsPath(scope),
                        t -> Map.of("fieldKey", "made_by_cell", "name", "셀", "fieldType", "TEXT"), true,
                        cells(a, h, h, f, f, created, created, created)),
                new Row("updateCustomField", HttpMethod.PATCH, live, (t, scope) -> fieldPath(scope),
                        t -> Map.of("version", 0, "name", "바뀐 이름"), true, manage),
                new Row("archiveCustomField", HttpMethod.POST, live, (t, scope) -> fieldPath(scope) + "/archive",
                        t -> Map.of("version", 0), true, manage),
                new Row("restoreCustomField", HttpMethod.POST, archived, (t, scope) -> fieldPath(scope) + "/restore",
                        t -> Map.of("version", 1), true, manage),
                new Row("createCustomFieldOption", HttpMethod.POST, live, (t, scope) -> optionsPath(scope),
                        t -> Map.of("label", "셀 옵션"), true, cells(a, h, h, f, f, created, created, created)),
                new Row("updateCustomFieldOption", HttpMethod.PATCH, onOption, (t, scope) -> optionPath(scope),
                        t -> Map.of("version", 0, "label", "바뀐 라벨"), true, manage),
                new Row("archiveCustomFieldOption", HttpMethod.POST, onOption,
                        (t, scope) -> optionPath(scope) + "/archive", t -> Map.of("version", 0), true, manage));
    }

    Stream<Arguments> matrix() {
        return rows().stream().flatMap(row -> row.cells().entrySet().stream()
                .map(cell -> Arguments.of(row.operationId() + " × " + cell.getKey() + " → " + cell.getValue(), row,
                        cell.getKey())));
    }

    // ── 매트릭스 실행 ─────────────────────────────────────────────────────────────

    @ParameterizedTest(name = "{0}")
    @MethodSource("matrix")
    @Tag("TS-01")
    void everyCustomFieldOperationAnswersEveryActorAsTheMatrixSays(String cell, Row row, Actor actor) {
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
            assertThat(ids).as("%s — 목록에 대상 필드", cell).contains(target.field());
            return;
        }
        if (expect.status() >= 300) {
            assertThat(state(target)).as("%s — 거부 뒤 부작용 없음(§6.1 규칙 3)", cell).isEqualTo(before);
            if (expect.hidden()) {
                ApiResponse absent = send(row, target, actor, UUID.randomUUID().toString());
                assertThat(absent.status()).as("%s — 무작위 UUID", cell).isEqualTo(404);
                assertThat(response.problemWithoutTraceAndInstance()).as("%s — 존재 은닉(§6.1 규칙 4)", cell)
                        .isEqualTo(absent.problemWithoutTraceAndInstance());
                assertThat(response.body()).as("%s — 본문에 필드 정보 없음", cell).doesNotContain("sec_field", "보안 옵션");
            }
            if (actor != MANAGER) {
                ApiResponse control = send(row, target, MANAGER, target.scopeId());
                assertThat(control.status()).as("%s — 대조군 MANAGER 의 같은 요청은 성공(§6.1 규칙 2): %s", cell,
                        control.body()).isEqualTo(row.cells().get(MANAGER).status());
            }
            return;
        }
        if (row.mutating()) {
            assertThat(state(target)).as("%s — 허용된 쓰기는 실제로 반영된다", cell).isNotEqualTo(before);
        }
    }

    /** 가드: Phase 4 의 customfield 오퍼레이션이 모두 행이 있고, 각 행의 요청은 그 operationId 에 닿는다. */
    @Test
    void theMatrixCoversEveryPhase4CustomFieldOperation() {
        List<Row> rows = rows();
        assertThat(rows.stream().map(Row::operationId).collect(Collectors.toSet()))
                .containsExactlyInAnyOrderElementsOf(SecurityWorld.implementedOperations(4, Set.of("customfield")))
                .hasSize(8);
        for (Row row : rows) {
            Target sample = new Target(UUID.randomUUID().toString(), UUID.randomUUID().toString(),
                    UUID.randomUUID().toString(), UUID.randomUUID().toString());
            assertThat(SecurityWorld.operationIdOf(row.method(), row.path().apply(sample, sample.scopeId())))
                    .as(row.operationId()).isEqualTo(row.operationId());
        }
    }

    // ── 시나리오 ──────────────────────────────────────────────────────────────────

    /**
     * 남의 엔터티를 값으로 참조(가설 6 — D-050·D-060): 다른 프로젝트 필드의 옵션을 이 프로젝트 선택 필드의 값으로 → 422
     * {@code CUSTOM_FIELD_OPTION_INVALID}(위치는 이 프로젝트의 fieldKey), 다른 워크스페이스 필드 → 422 {@code CUSTOM_FIELD_NOT_IN_PROJECT}
     * (위치는 제출한 fieldId), 외부인·비구성원 USER → 422 {@code CUSTOM_FIELD_VALUE_INVALID}. 어느 응답에도 남의 키·이름·라벨이 없고 값
     * 행이 생기지 않는다.
     */
    @Test
    void valuesCannotReferenceForeignOptionsFieldsOrUsers() {
        String project = world.freshProject(world.uniqueName("값"), false);
        ApiResponse mine = CustomFieldApi.createSelectField(world.manager, project, "my_stage", "SINGLE_SELECT",
                List.of("내 옵션"));
        String reviewer = CustomFieldApi.createField(world.manager, project, "reviewer", "USER");
        String otherProject = world.freshProject(world.uniqueName("남의"), false);
        ApiResponse foreignSameWorkspace = CustomFieldApi.createSelectField(world.manager, otherProject, "their_stage",
                "SINGLE_SELECT", List.of("남의 옵션"));
        ApiResponse foreignWorkspace = CustomFieldApi.createSelectField(world.outsider, world.outsiderProject,
                "outside_stage", "SINGLE_SELECT", List.of("외부 옵션"));
        String task = TaskApi.createTask(world.member, project, world.uniqueName("값 Task"));

        ApiResponse foreignOption = CustomFieldApi.setValues(world.member, task, List.of(value(mine.json("$.id"),
                "SINGLE_SELECT", optionIds(foreignSameWorkspace).getFirst()))).expectProblem(422,
                "CUSTOM_FIELD_OPTION_INVALID");
        assertThat(foreignOption.<List<String>>json("$.fieldErrors[*].field")).containsExactly("customFieldValues.my_stage");
        String outsideField = foreignWorkspace.json("$.id");
        ApiResponse foreignField = CustomFieldApi.setValues(world.member, task, List.of(value(outsideField,
                "SINGLE_SELECT", optionIds(foreignWorkspace).getFirst()))).expectProblem(422,
                "CUSTOM_FIELD_NOT_IN_PROJECT");
        assertThat(foreignField.<List<String>>json("$.fieldErrors[*].field"))
                .containsExactly("customFieldValues." + outsideField);
        for (UUID user : List.of(world.outsider.id(), world.nonMember.id(), world.owner.id())) {
            CustomFieldApi.setValues(world.member, task, List.of(value(reviewer, "USER", user.toString())))
                    .expectProblem(422, "CUSTOM_FIELD_VALUE_INVALID");
        }
        for (ApiResponse response : List.of(foreignOption, foreignField)) {
            assertThat(response.body()).doesNotContain("their_stage", "남의 옵션", "outside_stage", "외부 옵션");
        }
        assertThat(jdbc.sql("SELECT (SELECT COUNT(*) FROM task_field_option_values WHERE task_id = :t)"
                + " + (SELECT COUNT(*) FROM task_field_user_values WHERE task_id = :t)").param("t", UUID.fromString(task))
                .query(Long.class).single()).isZero();
    }

    /**
     * 다른 프로젝트의 MANAGER(같은 워크스페이스의 spare 가 만든 프로젝트 — 소유자 + 명시적 MANAGER)와 다른 워크스페이스 OWNER 는 남의
     * 필드·옵션을 경로 ID 로 다룰 수 없다 — 그 필드의 프로젝트를 읽을 수 없으므로 404(존재 은닉), 아무것도 바뀌지 않는다.
     */
    @Test
    void managersOfAnotherProjectCannotReachFieldsByPathIds() {
        Target target = fresh(false);
        Object before = state(target);
        String spareProject = ProjectWorld.createProject(world.spare, world.w1, world.uniqueName("spare 의"));
        CustomFieldApi.createField(world.spare, spareProject, "own", "TEXT");
        for (RegisteredUser stranger : List.of(world.spare, world.outsider)) {
            stranger.browser().patch(fieldPath(target.field()), Map.of("version", 0, "name", "x"))
                    .expectProblem(404, "RESOURCE_NOT_FOUND");
            stranger.browser().post(fieldPath(target.field()) + "/archive", Map.of("version", 0))
                    .expectProblem(404, "RESOURCE_NOT_FOUND");
            stranger.browser().post(optionsPath(target.field()), Map.of("label", "x"))
                    .expectProblem(404, "RESOURCE_NOT_FOUND");
            stranger.browser().patch(optionPath(target.option()), Map.of("version", 0, "label", "x"))
                    .expectProblem(404, "RESOURCE_NOT_FOUND");
            stranger.browser().get(fieldsPath(target.project())).expectProblem(404, "RESOURCE_NOT_FOUND");
        }
        assertThat(state(target)).isEqualTo(before);
    }

    /**
     * 대량 할당(가설 9): 불변({@code fieldKey}·{@code fieldType}) 또는 서버 소유({@code projectId}·{@code id}·{@code archived}·
     * {@code archivedAt}·{@code fieldId}·{@code createdAt}) 속성을 보내면 400 {@code UNKNOWN_FIELD} — 아무것도 바뀌지 않는다.
     */
    @Test
    void immutableAndServerOwnedAttributesCannotBeAssigned() {
        Target target = fresh(false);
        Object before = state(target);
        Map<String, Object> fieldPatch = new LinkedHashMap<>(Map.of("version", 0, "name", "x"));
        for (Map.Entry<String, Object> extra : Map.<String, Object>of("fieldKey", "renamed", "fieldType", "TEXT",
                "projectId", world.project, "archived", true, "archivedAt", "2026-10-25T00:00:00Z",
                "createdAt", "2026-10-25T00:00:00Z").entrySet()) {
            Map<String, Object> body = new LinkedHashMap<>(fieldPatch);
            body.put(extra.getKey(), extra.getValue());
            ProjectAccessSecurityTest.assertUnknownField("updateCustomField", extra.getKey(),
                    world.manager.browser().patch(fieldPath(target.field()), body));
        }
        ProjectAccessSecurityTest.assertUnknownField("updateCustomFieldOption", "fieldId",
                world.manager.browser().patch(optionPath(target.option()), Map.of("version", 0, "label", "x",
                        "fieldId", UUID.randomUUID().toString())));
        ProjectAccessSecurityTest.assertUnknownField("createCustomField", "projectId",
                world.manager.browser().post(fieldsPath(target.project()), Map.of("fieldKey", "dup_target",
                        "name", "x", "fieldType", "TEXT", "projectId", world.project)));
        ProjectAccessSecurityTest.assertUnknownField("createCustomField", "id",
                world.manager.browser().post(fieldsPath(target.project()), Map.of("fieldKey", "dup_target",
                        "name", "x", "fieldType", "TEXT", "id", UUID.randomUUID().toString())));
        assertThat(state(target)).isEqualTo(before);
    }

    /** AC-173: 값 쓰기는 Task 수정 권한(MEMBER 이상) — VIEWER 403, MEMBER 200. 정의 쓰기는 MEMBER 도 403(매트릭스). */
    @Test
    @Tag("AC-173")
    void viewersCannotWriteValuesButMembersCan() {
        Target target = fresh(false);
        String task = TaskApi.createTask(world.member, target.project(), world.uniqueName("값 권한"));
        List<Map<String, Object>> values = List.of(value(target.field(), "SINGLE_SELECT", target.option()));
        CustomFieldApi.setValues(world.viewer, task, values).expectProblem(403, "ACCESS_DENIED");
        assertThat(TaskApi.version(world.member, task)).isZero();
        CustomFieldApi.setValues(world.member, task, values).expectStatus(200);
        world.member.browser().post(fieldsPath(target.project()), Map.of("fieldKey", "member_made", "name", "x",
                "fieldType", "TEXT")).expectProblem(403, "ACCESS_DENIED");
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private ApiResponse send(Row row, Target target, Actor actor, String scopeId) {
        String path = row.path().apply(target, scopeId);
        Object body = row.body() == null ? null : row.body().apply(target);
        return world.client(actor).perform(row.method(), path, body);
    }

    /** 부작용 비교용 상태 — 대상 필드·옵션 행과 그 프로젝트의 필드 수·그 필드의 옵션 수. */
    private Object state(Target target) {
        Map<String, Object> field = jdbc.sql("""
                SELECT name, required, position, archived_at, version FROM custom_field_definitions WHERE id = :id
                """).param("id", UUID.fromString(target.field())).query().singleRow();
        Map<String, Object> option = jdbc.sql("""
                SELECT label, color, position, archived_at, version FROM custom_field_options WHERE id = :id
                """).param("id", UUID.fromString(target.option())).query().singleRow();
        long fields = jdbc.sql("SELECT COUNT(*) FROM custom_field_definitions WHERE project_id = :p")
                .param("p", UUID.fromString(target.project())).query(Long.class).single();
        long options = jdbc.sql("SELECT COUNT(*) FROM custom_field_options WHERE field_id = :f")
                .param("f", UUID.fromString(target.field())).query(Long.class).single();
        return List.of(field, option, fields, options);
    }
}
