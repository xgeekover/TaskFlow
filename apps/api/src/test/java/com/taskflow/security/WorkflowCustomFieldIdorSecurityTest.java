package com.taskflow.security;

import static com.taskflow.security.SecurityWorld.Actor.MANAGER;
import static com.taskflow.security.SecurityWorld.Actor.MEMBER;
import static com.taskflow.security.SecurityWorld.Actor.NONMEM;
import static com.taskflow.security.SecurityWorld.Actor.OTHER;
import static com.taskflow.security.SecurityWorld.Actor.VIEWER;
import static com.taskflow.security.SecurityWorld.Actor.WS_OWNER;
import static com.taskflow.support.api.CustomFieldApi.fieldPath;
import static com.taskflow.support.api.CustomFieldApi.fieldsPath;
import static com.taskflow.support.api.CustomFieldApi.optionIds;
import static com.taskflow.support.api.CustomFieldApi.optionPath;
import static com.taskflow.support.api.CustomFieldApi.optionsPath;
import static com.taskflow.support.api.WorkflowApi.statusPath;
import static com.taskflow.support.api.WorkflowApi.statusesPath;
import static com.taskflow.support.api.WorkflowApi.transitionsPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.security.SecurityWorld.Actor;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.CustomFieldApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P4-T05 반증 — <b>경로에 프로젝트가 없는</b> 설정 엔터티({@code /workflow-statuses/{id}}·{@code /custom-fields/{id}}·
 * {@code /custom-field-options/{id}})와 Phase 4 의 프로젝트 범위 오퍼레이션을 구현 작업자의 매트릭스가 덮지 않은 대상 상태로 친다.
 *
 * <ul>
 *   <li>대상 상태 전부(활성 엔터티 · 보관된 엔터티 · 보관된 필드 안의 옵션 · <b>보관된 프로젝트</b> 안의 엔터티 · 다른 종류 엔터티의
 *       ID)에서 OTHER·NONMEM 의 응답이 무작위 UUID 와 problem 필드 단위로 같은 404 이고, 이름·키·라벨이 본문에 없으며, 아무것도
 *       바뀌지 않는다(§6.1 규칙 3·4, D-010). 읽을 수 있는 VIEWER·MEMBER 는 보관 여부와 무관하게 403 이 먼저, MANAGER·암묵적 MANAGER
 *       는 보관된 프로젝트에서 409 {@code PROJECT_ARCHIVED} 가 엔터티 상태(보관 필드·보관 상태·멱등 보관)보다 먼저다(README §2.2).</li>
 *   <li>CSRF: 실재하는 대상에 토큰 없이·{@code _csrf} 쿼리 파라미터로 보낸 Phase 4 쓰기 13종 → 403 {@code CSRF_INVALID}, 부작용
 *       없음(D-012·D-012a — 기존 교차 검사는 없는 ID 로만 본다).</li>
 *   <li>암묵적 MANAGER(D-013)의 경계: 워크스페이스 ADMIN 은 명시적 VIEWER 여도 설정을 쓸 수 있고, MEMBER 로 강등되면 같은 세션의
 *       다음 요청부터 명시 역할(없으면 404, VIEWER 면 403)로 떨어진다(§6.1 규칙 5).</li>
 * </ul>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WorkflowCustomFieldIdorSecurityTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private SecurityWorld world;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "p4idor");
    }

    /** 시험 대상 엔터티 — 이름은 실패 메시지용, {@code secrets} 는 본문에 나오면 안 되는 문자열(이름·키·라벨). */
    private record Target(String label, String kind, String id, String project) {
    }

    /** 경로에 프로젝트가 없는 쓰기 8종 — kind 는 그 경로가 받는 엔터티 종류. */
    private record PathlessWrite(String operationId, String kind, HttpMethod method, String suffix, Object body) {

        String path(String id) {
            String base = switch (kind) {
                case "status" -> statusPath(id);
                case "field" -> fieldPath(id);
                case "option" -> optionPath(id);
                default -> throw new IllegalArgumentException(kind);
            };
            return base + suffix;
        }
    }

    private static List<PathlessWrite> pathlessWrites() {
        return List.of(
                new PathlessWrite("updateWorkflowStatus", "status", HttpMethod.PATCH, "", Map.of("version", 0, "nameKo", "x")),
                new PathlessWrite("archiveWorkflowStatus", "status", HttpMethod.POST, "/archive", Map.of("version", 0)),
                new PathlessWrite("updateCustomField", "field", HttpMethod.PATCH, "", Map.of("version", 0, "name", "x")),
                new PathlessWrite("archiveCustomField", "field", HttpMethod.POST, "/archive", Map.of("version", 0)),
                new PathlessWrite("restoreCustomField", "field", HttpMethod.POST, "/restore", Map.of("version", 0)),
                new PathlessWrite("createCustomFieldOption", "field", HttpMethod.POST, "/options", Map.of("label", "x")),
                new PathlessWrite("updateCustomFieldOption", "option", HttpMethod.PATCH, "",
                        Map.of("version", 0, "label", "x")),
                new PathlessWrite("archiveCustomFieldOption", "option", HttpMethod.POST, "/archive", Map.of("version", 0)));
    }

    /** 보관된 엔터티와 보관된 프로젝트를 포함한 대상 한 벌. 이름·키·라벨은 모두 {@code secret} 접두로 — 본문 누출 검사용. */
    private record Fixture(String project, String archivedProject, List<Target> targets, String task) {
    }

    private Fixture fixture() {
        RegisteredUser manager = world.manager;
        String project = world.freshProject(world.uniqueName("IDOR"), false);
        String activeStatus = WorkflowApi.createStatus(manager, project, "IN_PROGRESS", "secret-status-active");
        String archivedStatus = WorkflowApi.createStatus(manager, project, "IN_PROGRESS", "secret-status-archived");
        WorkflowApi.archiveStatus(manager, project, archivedStatus, null).expectStatus(200);
        ApiResponse activeField = CustomFieldApi.createSelectField(manager, project, "secret_active", "SINGLE_SELECT",
                List.of("secret-option-active", "secret-option-archived"));
        String activeFieldId = activeField.json("$.id");
        String activeOption = optionIds(activeField).get(0);
        String archivedOption = optionIds(activeField).get(1);
        CustomFieldApi.archiveOption(manager, project, activeFieldId, archivedOption).expectStatus(200);
        ApiResponse archivedField = CustomFieldApi.createSelectField(manager, project, "secret_archived",
                "MULTI_SELECT", List.of("secret-option-in-archived-field"));
        String archivedFieldId = archivedField.json("$.id");
        String optionInArchivedField = optionIds(archivedField).getFirst();
        CustomFieldApi.archiveField(manager, project, archivedFieldId).expectStatus(200);
        String task = TaskApi.createTask(world.member, project, "secret-task");

        String archivedProject = world.freshProject(world.uniqueName("IDOR 보관 프로젝트"), false);
        String statusInArchived = WorkflowApi.createStatus(manager, archivedProject, "IN_PROGRESS", "secret-status-ap");
        String archivedStatusInArchived = WorkflowApi.createStatus(manager, archivedProject, "IN_PROGRESS",
                "secret-status-ap-archived");
        WorkflowApi.archiveStatus(manager, archivedProject, archivedStatusInArchived, null).expectStatus(200);
        ApiResponse fieldInArchived = CustomFieldApi.createSelectField(manager, archivedProject, "secret_ap",
                "SINGLE_SELECT", List.of("secret-option-ap"));
        String fieldInArchivedId = fieldInArchived.json("$.id");
        String archivedFieldInArchived = CustomFieldApi.createField(manager, archivedProject, "secret_ap_archived",
                "TEXT");
        CustomFieldApi.archiveField(manager, archivedProject, archivedFieldInArchived).expectStatus(200);
        manager.browser().post("/api/v1/projects/" + archivedProject + "/archive", Map.of("version", 0))
                .expectStatus(200);

        List<Target> targets = List.of(
                new Target("활성 상태", "status", activeStatus, project),
                new Target("보관된 상태", "status", archivedStatus, project),
                new Target("보관 프로젝트의 상태", "status", statusInArchived, archivedProject),
                new Target("보관 프로젝트의 보관된 상태", "status", archivedStatusInArchived, archivedProject),
                new Target("활성 필드", "field", activeFieldId, project),
                new Target("보관된 필드", "field", archivedFieldId, project),
                new Target("보관 프로젝트의 필드", "field", fieldInArchivedId, archivedProject),
                new Target("보관 프로젝트의 보관된 필드", "field", archivedFieldInArchived, archivedProject),
                new Target("활성 옵션", "option", activeOption, project),
                new Target("보관된 옵션", "option", archivedOption, project),
                new Target("보관된 필드의 옵션", "option", optionInArchivedField, project),
                new Target("보관 프로젝트의 옵션", "option", optionIds(fieldInArchived).getFirst(), archivedProject));
        return new Fixture(project, archivedProject, targets, task);
    }

    // ── 경로에 프로젝트가 없는 엔터티의 존재 은닉 ───────────────────────────────────────

    /**
     * 경로에 프로젝트가 없는 쓰기 8종 × 대상 상태 12종(+ 다른 종류 엔터티의 ID·Task ID) × OTHER·NONMEM → 404 {@code RESOURCE_NOT_FOUND}
     * 이고 problem 이 무작위 UUID 의 것과 필드 단위로 같다(존재·보관 여부·엔터티 종류를 알 수 없다). 본문에 이름·키·라벨이 없고 DB 는
     * 그대로다. 같은 요청에서 읽을 수 있는 VIEWER·MEMBER 는 403(역할이 먼저 — 보관 여부를 보기 전), MANAGER·암묵적 MANAGER 는 보관
     * 프로젝트의 대상에 409 {@code PROJECT_ARCHIVED}(바깥이 먼저 — 보관된 필드·상태여도, 멱등 보관이어도).
     */
    @Test
    @Tag("TS-01")
    void pathlessSettingsEntitiesAreHiddenInEveryStateExactlyLikeRandomIds() {
        Fixture fixture = fixture();
        Map<String, Object> before = snapshot(fixture.project(), fixture.archivedProject());
        SoftAssertions softly = new SoftAssertions();
        for (PathlessWrite write : pathlessWrites()) {
            String random = UUID.randomUUID().toString();
            List<Target> probes = new ArrayList<>(fixture.targets().stream()
                    .filter(target -> target.kind().equals(write.kind())).toList());
            // 다른 종류 엔터티의 실재 ID(상태 ID 를 필드 경로에 넣는 식)와 Task ID 도 없는 ID 와 구별되지 않아야 한다
            fixture.targets().stream().filter(target -> !target.kind().equals(write.kind())).findFirst()
                    .ifPresent(target -> probes.add(new Target("다른 종류(" + target.label() + ")", write.kind(), target.id(),
                            target.project())));
            probes.add(new Target("Task ID", write.kind(), fixture.task(), fixture.project()));
            for (Actor actor : List.of(OTHER, NONMEM)) {
                Client browser = world.client(actor);
                ApiResponse absent = browser.perform(write.method(), write.path(random), write.body());
                softly.assertThat(absent.status()).as("%s × %s 무작위 UUID", write.operationId(), actor).isEqualTo(404);
                for (Target target : probes) {
                    String cell = write.operationId() + " × " + actor + " × " + target.label();
                    ApiResponse response = browser.perform(write.method(), write.path(target.id()), write.body());
                    softly.assertThat(response.status()).as("%s — %s", cell, response.body()).isEqualTo(404);
                    softly.assertThat(response.code()).as(cell).isEqualTo("RESOURCE_NOT_FOUND");
                    softly.assertThat(response.problemWithoutTraceAndInstance()).as("%s — 무작위 UUID 와 같은 problem", cell)
                            .isEqualTo(absent.problemWithoutTraceAndInstance());
                    softly.assertThat(response.body()).as("%s — 이름·키·라벨 없음", cell).doesNotContain("secret");
                    SecurityWorld.assertNoInternals(cell, response);
                }
            }
            for (Target target : fixture.targets().stream().filter(t -> t.kind().equals(write.kind())).toList()) {
                for (Actor actor : List.of(VIEWER, MEMBER)) {
                    ApiResponse response = world.client(actor).perform(write.method(), write.path(target.id()),
                            write.body());
                    softly.assertThat(response.code()).as("%s × %s × %s — 역할이 보관 판정보다 먼저: %s",
                            write.operationId(), actor, target.label(), response.body()).isEqualTo("ACCESS_DENIED");
                }
                if (target.project().equals(fixture.archivedProject())) {
                    for (Actor actor : List.of(MANAGER, WS_OWNER)) {
                        ApiResponse response = world.client(actor).perform(write.method(), write.path(target.id()),
                                write.body());
                        softly.assertThat(response.status()).as("%s × %s × %s — %s", write.operationId(), actor,
                                target.label(), response.body()).isEqualTo(409);
                        softly.assertThat(response.code()).as("%s × %s × %s", write.operationId(), actor, target.label())
                                .isEqualTo("PROJECT_ARCHIVED");
                    }
                }
            }
        }
        softly.assertAll();
        assertThat(snapshot(fixture.project(), fixture.archivedProject())).as("거부된 요청으로 바뀐 것 없음").isEqualTo(before);
    }

    /**
     * 프로젝트 범위 Phase 4 오퍼레이션(읽기 3·쓰기 3)도 보관된 프로젝트에서 OTHER·NONMEM 에게 무작위 UUID 와 같은 404 다(보관 여부가
     * 새지 않는다). 읽기 권한자는 보관된 프로젝트의 설정을 읽을 수 있고, 쓰기는 VIEWER·MEMBER 403 → MANAGER 409.
     */
    @Test
    @Tag("TS-12")
    void archivedProjectSettingsAreHiddenFromOutsidersAndFrozenForEveryone() {
        Fixture fixture = fixture();
        String archived = fixture.archivedProject();
        Map<String, Object> before = snapshot(archived);
        record Op(String name, HttpMethod method, String suffix, Object body, boolean read) {
        }
        List<Op> ops = List.of(
                new Op("listWorkflowStatuses", HttpMethod.GET, "/workflow-statuses?includeArchived=true", null, true),
                new Op("getWorkflowTransitions", HttpMethod.GET, "/workflow-transitions", null, true),
                new Op("listCustomFields", HttpMethod.GET, "/custom-fields?includeArchived=true", null, true),
                new Op("createWorkflowStatus", HttpMethod.POST, "/workflow-statuses",
                        Map.of("category", "IN_PROGRESS", "nameKo", "x", "nameEn", "x"), false),
                new Op("replaceWorkflowTransitions", HttpMethod.PUT, "/workflow-transitions",
                        Map.of("version", 0, "enforceTransitions", true, "transitions", List.of()), false),
                new Op("createCustomField", HttpMethod.POST, "/custom-fields",
                        Map.of("fieldKey", "made_in_archived", "name", "x", "fieldType", "TEXT"), false));
        SoftAssertions softly = new SoftAssertions();
        for (Op op : ops) {
            String path = "/api/v1/projects/" + archived + op.suffix();
            String randomPath = "/api/v1/projects/" + UUID.randomUUID() + op.suffix();
            for (Actor actor : List.of(OTHER, NONMEM)) {
                ApiResponse hidden = world.client(actor).perform(op.method(), path, op.body());
                ApiResponse absent = world.client(actor).perform(op.method(), randomPath, op.body());
                softly.assertThat(hidden.status()).as("%s × %s", op.name(), actor).isEqualTo(404);
                softly.assertThat(hidden.problemWithoutTraceAndInstance()).as("%s × %s — 보관 여부도 숨긴다", op.name(), actor)
                        .isEqualTo(absent.problemWithoutTraceAndInstance());
                softly.assertThat(hidden.body()).as("%s × %s", op.name(), actor).doesNotContain("secret");
            }
            if (op.read()) {
                for (Actor actor : List.of(VIEWER, MEMBER, MANAGER)) {
                    ApiResponse response = world.client(actor).perform(op.method(), path, null);
                    softly.assertThat(response.status()).as("%s × %s 읽기", op.name(), actor).isEqualTo(200);
                }
            } else {
                for (Actor actor : List.of(VIEWER, MEMBER)) {
                    softly.assertThat(world.client(actor).perform(op.method(), path, op.body()).code())
                            .as("%s × %s", op.name(), actor).isEqualTo("ACCESS_DENIED");
                }
                for (Actor actor : List.of(MANAGER, WS_OWNER)) {
                    softly.assertThat(world.client(actor).perform(op.method(), path, op.body()).code())
                            .as("%s × %s", op.name(), actor).isEqualTo("PROJECT_ARCHIVED");
                }
            }
        }
        softly.assertAll();
        assertThat(snapshot(archived)).as("보관된 프로젝트에 아무것도 반영되지 않았다").isEqualTo(before);
    }

    // ── CSRF — 실재 대상 ─────────────────────────────────────────────────────────────

    /**
     * 실재하는 대상에 대한 Phase 4 쓰기 11종 + 값을 쓰는 Task 쓰기 2종을 CSRF 헤더 없이, 또는 토큰을 {@code _csrf} 쿼리 파라미터로만
     * 실어 보내면 403 {@code CSRF_INVALID} 이고 아무것도 바뀌지 않는다(D-012a — 토큰은 헤더로만). 같은 요청에 헤더를 붙이면(대조군)
     * 성공한다 — 요청 자체는 올바르다.
     */
    @Test
    void tokenlessOrParameterTokenWritesOnRealTargetsAreRejectedAndChangeNothing() {
        Fixture fixture = fixture();
        String project = fixture.project();
        Map<String, String> ids = new LinkedHashMap<>();
        fixture.targets().forEach(target -> ids.put(target.label(), target.id()));
        String status = ids.get("활성 상태");
        String field = ids.get("활성 필드");
        String archivedField = ids.get("보관된 필드");
        String option = ids.get("활성 옵션");
        long settingsVersion = WorkflowApi.transitionsVersion(world.manager, project);
        record Write(String name, HttpMethod method, String path, Object body) {
        }
        List<Write> writes = List.of(
                new Write("createWorkflowStatus", HttpMethod.POST, statusesPath(project),
                        Map.of("category", "IN_PROGRESS", "nameKo", "csrf", "nameEn", "csrf")),
                new Write("updateWorkflowStatus", HttpMethod.PATCH, statusPath(status), Map.of("version", 0, "nameKo", "csrf")),
                new Write("archiveWorkflowStatus", HttpMethod.POST, statusPath(status) + "/archive", Map.of("version", 0)),
                new Write("replaceWorkflowTransitions", HttpMethod.PUT, transitionsPath(project),
                        Map.of("version", settingsVersion, "enforceTransitions", true, "transitions", List.of())),
                new Write("createCustomField", HttpMethod.POST, fieldsPath(project),
                        Map.of("fieldKey", "csrf_made", "name", "csrf", "fieldType", "TEXT")),
                new Write("updateCustomField", HttpMethod.PATCH, fieldPath(field), Map.of("version", 0, "name", "csrf")),
                new Write("archiveCustomField", HttpMethod.POST, fieldPath(field) + "/archive", Map.of("version", 0)),
                new Write("restoreCustomField", HttpMethod.POST, fieldPath(archivedField) + "/restore", Map.of("version", 1)),
                new Write("createCustomFieldOption", HttpMethod.POST, optionsPath(field), Map.of("label", "csrf")),
                new Write("updateCustomFieldOption", HttpMethod.PATCH, optionPath(option), Map.of("version", 0, "label", "csrf")),
                new Write("archiveCustomFieldOption", HttpMethod.POST, optionPath(option) + "/archive", Map.of("version", 0)),
                new Write("createTask(customFieldValues)", HttpMethod.POST, TaskApi.tasksPath(project),
                        Map.of("title", "csrf", "customFieldValues",
                                List.of(CustomFieldApi.value(field, "SINGLE_SELECT", option)))),
                new Write("updateTask(customFieldValues)", HttpMethod.PATCH, TaskApi.taskPath(fixture.task()),
                        Map.of("version", 0, "customFieldValues",
                                List.of(CustomFieldApi.value(field, "SINGLE_SELECT", option)))));
        Map<String, Object> before = snapshot(project);
        Client manager = world.manager.browser();
        String token = manager.csrfToken();
        SoftAssertions softly = new SoftAssertions();
        for (Write write : writes) {
            ApiResponse headerless = manager.withoutCsrfHeader().perform(write.method(), write.path(), write.body());
            softly.assertThat(headerless.status()).as("%s — 헤더 없음: %s", write.name(), headerless.body()).isEqualTo(403);
            softly.assertThat(headerless.code()).as(write.name()).isEqualTo("CSRF_INVALID");
            ApiResponse parameter = manager.withoutCsrfHeader().perform(write.method(),
                    write.path() + "?_csrf=" + token, write.body());
            softly.assertThat(parameter.status()).as("%s — _csrf 파라미터: %s", write.name(), parameter.body())
                    .isEqualTo(403);
            softly.assertThat(parameter.code()).as(write.name()).isEqualTo("CSRF_INVALID");
        }
        softly.assertAll();
        assertThat(snapshot(project)).as("CSRF 로 거부된 쓰기는 아무것도 바꾸지 않는다").isEqualTo(before);
        // 대조군 — 같은 요청에 헤더를 붙이면 된다(요청이 올바르다는 증거)
        manager.perform(HttpMethod.PATCH, fieldPath(field), Map.of("version", 0, "name", "csrf")).expectStatus(200);
        manager.perform(HttpMethod.PATCH, statusPath(status), Map.of("version", 0, "nameKo", "csrf")).expectStatus(200);
    }

    // ── 암묵적 MANAGER 의 경계 (D-013, §6.1 규칙 5) ──────────────────────────────────────

    /**
     * 워크스페이스 ADMIN(구성원 행 없음 → 암묵적 MANAGER)은 상태·필드·옵션을 쓸 수 있다 → MEMBER 로 강등되면 같은 세션의 다음 요청부터
     * 404(그 프로젝트를 읽을 수 없다) → 명시적 VIEWER 로 추가되면 403 → 다시 ADMIN 이 되면 명시적 VIEWER 여도 암묵적 MANAGER 로 쓸 수
     * 있다(유효 역할 = 명시 역할 또는 워크스페이스 OWNER·ADMIN 의 MANAGER). 판정은 캐시되지 않는다.
     */
    @Test
    void implicitManagerRightsFollowTheWorkspaceRoleOnTheVeryNextRequest() {
        String project = world.freshProject(world.uniqueName("암묵 MANAGER"), false);
        ApiResponse select = CustomFieldApi.createSelectField(world.manager, project, "implicit_sel", "SINGLE_SELECT",
                List.of("a"));
        String selectId = select.json("$.id");
        RegisteredUser deputy = world.api.register("p4idor-deputy", "ko", "p4idor 대리");
        ProjectWorld.addWorkspaceMember(world.owner, world.w1, deputy, "ADMIN");
        Client browser = deputy.browser();
        Map<String, Object> status = Map.of("category", "IN_PROGRESS", "nameKo", "대리", "nameEn", "deputy");

        browser.post(statusesPath(project), status).expectStatus(201);
        browser.post(fieldsPath(project), Map.of("fieldKey", "deputy_a", "name", "x", "fieldType", "TEXT"))
                .expectStatus(201);
        browser.post(optionsPath(selectId), Map.of("label", "deputy a")).expectStatus(201);

        changeWorkspaceRole(deputy, "MEMBER");
        browser.post(statusesPath(project), status).expectProblem(404, "RESOURCE_NOT_FOUND");
        browser.post(fieldsPath(project), Map.of("fieldKey", "deputy_b", "name", "x", "fieldType", "TEXT"))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        browser.post(optionsPath(selectId), Map.of("label", "deputy b")).expectProblem(404, "RESOURCE_NOT_FOUND");
        browser.get(fieldsPath(project)).expectProblem(404, "RESOURCE_NOT_FOUND");

        ProjectWorld.addProjectMember(world.manager, project, deputy, "VIEWER");
        browser.get(fieldsPath(project)).expectStatus(200);
        browser.post(statusesPath(project), status).expectProblem(403, "ACCESS_DENIED");
        browser.post(optionsPath(selectId), Map.of("label", "deputy c")).expectProblem(403, "ACCESS_DENIED");

        changeWorkspaceRole(deputy, "ADMIN");
        browser.post(optionsPath(selectId), Map.of("label", "deputy d")).expectStatus(201);
        browser.post(fieldsPath(project), Map.of("fieldKey", "deputy_e", "name", "x", "fieldType", "TEXT"))
                .expectStatus(201);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private void changeWorkspaceRole(RegisteredUser user, String role) {
        long version = jdbc.sql("SELECT version FROM workspace_members WHERE workspace_id = :w AND user_id = :u")
                .param("w", UUID.fromString(world.w1)).param("u", user.id()).query(Long.class).single();
        world.owner.browser().patch("/api/v1/workspaces/" + world.w1 + "/members/" + user.id(),
                Map.of("version", version, "role", role)).expectStatus(200);
    }

    /** 프로젝트들의 설정 엔터티·Task 상태 전부 — 거부 전후 비교용. */
    private Map<String, Object> snapshot(String... projects) {
        Map<String, Object> state = new LinkedHashMap<>();
        for (String project : projects) {
            UUID id = UUID.fromString(project);
            state.put(project + ".statuses", jdbc.sql("""
                    SELECT id, name_ko, name_en, position, color, is_default, archived_at, version
                      FROM workflow_statuses WHERE project_id = :p ORDER BY id
                    """).param("p", id).query().listOfRows());
            state.put(project + ".transitions", jdbc.sql("""
                    SELECT from_status_id, to_status_id FROM workflow_transitions WHERE project_id = :p
                     ORDER BY from_status_id, to_status_id
                    """).param("p", id).query().listOfRows());
            state.put(project + ".settings", jdbc.sql("""
                    SELECT enforce_transitions, version FROM project_settings WHERE project_id = :p
                    """).param("p", id).query().listOfRows());
            state.put(project + ".fields", jdbc.sql("""
                    SELECT id, field_key, name, required, position, settings, archived_at, version
                      FROM custom_field_definitions WHERE project_id = :p ORDER BY id
                    """).param("p", id).query().listOfRows());
            state.put(project + ".options", jdbc.sql("""
                    SELECT o.id, o.label, o.color, o.position, o.archived_at, o.version
                      FROM custom_field_options o JOIN custom_field_definitions d ON d.id = o.field_id
                     WHERE d.project_id = :p ORDER BY o.id
                    """).param("p", id).query().listOfRows());
            state.put(project + ".tasks", jdbc.sql("""
                    SELECT id, status_id, version FROM tasks WHERE project_id = :p ORDER BY id
                    """).param("p", id).query().listOfRows());
            state.put(project + ".optionValues", jdbc.sql("""
                    SELECT (SELECT COUNT(*) FROM task_field_option_values WHERE project_id = :p)
                         + (SELECT COUNT(*) FROM task_field_multi_option_values WHERE project_id = :p)
                    """).param("p", id).query(Long.class).single());
        }
        return state;
    }
}
