package com.taskflow.security;

import static com.taskflow.support.api.CustomFieldApi.fieldsPath;
import static com.taskflow.support.api.CustomFieldApi.value;
import static com.taskflow.support.api.WorkflowApi.statusPath;
import static com.taskflow.support.api.WorkflowApi.statusesPath;
import static com.taskflow.support.api.WorkflowApi.transitionsPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.CustomFieldApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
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
 * P4-T05 — D-062 "남긴 것 (1)" 평가: 전역 Jackson 스칼라 강제 변환. 고치기 전 실측(MariaDB 12.3 · Jackson 3.1 · Boot 4.1): 문자열 →
 * 숫자·불리언({@code "0"} → 0, {@code "true"} → true), 소수 → 정수(<b>버림</b> — {@code 1.9} → 1, {@code 3.7} → 3), 정수 → 불리언
 * ({@code 1} → true), 숫자 → 문자열({@code 123} → {@code "123"}), <b>enum 서수</b>({@code category: 2} → DONE, {@code fieldType: 0} →
 * TEXT), 빈·공백 문자열 → null 을 받았다.
 *
 * <p><b>P4-FIX-B1 이후(D-063 P4-S-01)</b>: 강제 변환을 전역에서 껐다({@code application.yml} 의 {@code spring.jackson.*} +
 * {@code shared.presentation.web.JsonInputConfiguration}). 계약과 다른 JSON 유형은 모든 오퍼레이션에서 400 {@code VALIDATION_FAILED}
 * ({@code INVALID_FORMAT}, 위치 = 그 속성의 Jackson 경로 — 알 수 없는 속성·UUID 형식 오류와 같은 방식)이다. enum 은 JSON 문자열이 허용
 * 목록 밖일 때만 {@code INVALID_VALUE}(따옴표 친 서수 {@code "2"} 포함).
 *
 * <ul>
 *   <li>{@link #p4s01ScalarCoercionWidensTheContractTypes} — P4-S-01 재현(P4-T05 에서 의도된 빨강, 이제 녹색): Phase 4 요청 11 사례가
 *       400 + 위치 + {@code INVALID_FORMAT}.</li>
 *   <li>{@link #p4s01CoercionIsRejectedOnPhase2And3OperationsToo} — 같은 규칙을 Phase 2·3 대표 필드로(identity·workspace·team·
 *       project·task) — 고치기 전에는 {@code addWorkspaceMember} 의 {@code role: 0} 이 ADMIN 으로 201 이었다.</li>
 *   <li>{@link #coercionNeverWidensWhatTheServerAllows} — 녹색 가드: 강제 변환된 값에도 서버의 권한·도메인 판정이 그대로 걸리고, 사용자
 *       정의 필드 <b>값</b>은 강제 변환 없이 엄격하다(JsonNode 유형 검사) — 강제 변환으로 권한·검증을 우회하는 경로는 없다(고친 뒤에도 녹색:
 *       400 또는 그 판정의 4xx 를 모두 받는다).</li>
 * </ul>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ScalarCoercionSecurityTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private SecurityWorld world;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "p4coerce");
    }

    /**
     * <b>P4-S-01 재현</b>(P4-T05 에서 의도된 빨강 → D-063 수정 뒤 녹색). 계약 유형과 다른 JSON 유형을 보낸 Phase 4 요청은 400
     * {@code VALIDATION_FAILED} 이고 {@code fieldErrors} 는 그 속성 하나({@code INVALID_FORMAT})다 — 위치는 Jackson 경로(중첩은
     * {@code settings.decimalPlaces}). 각 경우는 서로 다른 새 엔터티를 쓴다(하나가 받아들여져도 다른 경우에 영향이 없게). 전환 규칙
     * 교체는 본문 순서대로 읽어 처음 어긋난 {@code version} 하나만 알린다(Jackson 은 첫 오류에서 멈춘다).
     */
    @Test
    @Tag("TS-09")
    void p4s01ScalarCoercionWidensTheContractTypes() {
        String project = world.freshProject(world.uniqueName("강제 변환"), false);
        // Task 경우는 따로 준비한다 — 아래 required 강제 변환이 받아들여지면 그 프로젝트에 필수 필드가 생겨 Task 생성이 막힌다
        String taskProject = world.freshProject(world.uniqueName("강제 변환 Task"), false);
        String taskField = CustomFieldApi.createField(world.manager, taskProject, "coerce_text", "TEXT");
        String task = TaskApi.createTask(world.member, taskProject, "강제 변환 Task");
        Client manager = world.manager.browser();
        SoftAssertions softly = new SoftAssertions();
        expect400(softly, "updateWorkflowStatus version 문자열 \"0\"", "version", () -> manager.perform(HttpMethod.PATCH,
                statusPath(newStatus(project)), "{\"version\":\"0\",\"nameKo\":\"x\"}"));
        expect400(softly, "updateWorkflowStatus version 소수 0.9", "version", () -> manager.perform(HttpMethod.PATCH,
                statusPath(newStatus(project)), "{\"version\":0.9,\"nameKo\":\"x\"}"));
        expect400(softly, "createWorkflowStatus category 서수 2", "category", () -> manager.perform(HttpMethod.POST,
                statusesPath(project), "{\"category\":2,\"nameKo\":\"ord\",\"nameEn\":\"ord\"}"));
        expect400(softly, "createWorkflowStatus position 소수 1.5", "position", () -> manager.perform(HttpMethod.POST,
                statusesPath(project), "{\"category\":\"IN_PROGRESS\",\"nameKo\":\"pos\",\"nameEn\":\"pos\",\"position\":1.5}"));
        expect400(softly, "createCustomField fieldType 서수 0", "fieldType", () -> manager.perform(HttpMethod.POST,
                fieldsPath(project), "{\"fieldKey\":\"ordinal_type\",\"name\":\"x\",\"fieldType\":0}"));
        expect400(softly, "createCustomField required 정수 1", "required", () -> manager.perform(HttpMethod.POST,
                fieldsPath(project), "{\"fieldKey\":\"int_required\",\"name\":\"x\",\"fieldType\":\"TEXT\",\"required\":1}"));
        expect400(softly, "createCustomField required 문자열 \"true\"", "required", () -> manager.perform(HttpMethod.POST,
                fieldsPath(project), "{\"fieldKey\":\"str_required\",\"name\":\"x\",\"fieldType\":\"TEXT\",\"required\":\"true\"}"));
        expect400(softly, "createCustomField name 숫자", "name", () -> manager.perform(HttpMethod.POST,
                fieldsPath(project), "{\"fieldKey\":\"num_name\",\"name\":123,\"fieldType\":\"TEXT\"}"));
        expect400(softly, "createCustomField decimalPlaces 소수 3.7", "settings.decimalPlaces", () -> manager.perform(
                HttpMethod.POST, fieldsPath(project),
                "{\"fieldKey\":\"frac_places\",\"name\":\"x\",\"fieldType\":\"NUMBER\",\"settings\":{\"decimalPlaces\":3.7}}"));
        expect400(softly, "replaceWorkflowTransitions enforceTransitions 문자열·version 문자열", "version", () -> manager.perform(
                HttpMethod.PUT, transitionsPath(project), "{\"version\":\"" + WorkflowApi.transitionsVersion(world.manager,
                        project) + "\",\"enforceTransitions\":\"true\",\"transitions\":[]}"));
        expect400(softly, "updateTask version 문자열(customFieldValues 와 함께)", "version", () -> world.member.browser()
                .perform(HttpMethod.PATCH, TaskApi.taskPath(task), "{\"version\":\"0\",\"customFieldValues\":[{\"fieldId\":\""
                        + taskField + "\",\"fieldType\":\"TEXT\",\"value\":\"x\"}]}"));
        softly.assertAll();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM custom_field_definitions WHERE project_id = :p")
                .param("p", UUID.fromString(project)).query(Long.class).single()).as("거부된 필드 생성은 남지 않는다").isZero();
        assertThat(TaskApi.version(world.member, task)).as("거부된 Task 수정").isZero();
    }

    /**
     * 같은 규칙이 Phase 2·3 오퍼레이션에도 걸린다(전역 설정 — D-063 "모든 오퍼레이션"). 대표 필드마다 400 + 위치 + 코드, 그리고 상태가
     * 바뀌지 않음. 고치기 전에는 모두 2xx 였다 — 특히 {@code addWorkspaceMember} 의 {@code role: 0} 은 요청 enum 의 첫 값 ADMIN 으로
     * 추가됐고(P4-T05 실측), {@code archiveTask} 의 공백 {@code version} 은 null 로 바뀌어 {@code REQUIRED} 였다. enum 은 JSON 문자열이
     * 허용 목록 밖이면 {@code INVALID_VALUE}({@code priority: "2"} — 따옴표 친 서수도 서수로 읽지 않는다), 다른 JSON 유형이면
     * {@code INVALID_FORMAT}. 정수 값인 소수 표기({@code 1.0})도 JSON 정수가 아니라 거부된다.
     */
    @Test
    @Tag("TS-09")
    void p4s01CoercionIsRejectedOnPhase2And3OperationsToo() {
        String project = world.freshProject(world.uniqueName("강제 변환 P2·P3"), false);
        String task = TaskApi.createTask(world.member, project, "강제 변환 P2·P3 Task");
        RegisteredUser candidate = world.api.register("p4coerce-candidate", "ko", "p4coerce 후보");
        String projectName = jdbc.sql("SELECT name FROM projects WHERE id = :p").param("p", UUID.fromString(project))
                .query(String.class).single();
        record Case(String label, Supplier<ApiResponse> request, String field, String code) {
        }
        String w1 = "/api/v1/workspaces/" + world.w1;
        String projectPath = "/api/v1/projects/" + project;
        String taskPath = TaskApi.taskPath(task);
        List<Case> cases = List.of(
                // identity (Phase 2)
                new Case("register password 숫자", () -> world.api.anonymous().perform(HttpMethod.POST,
                        "/api/v1/auth/register", "{\"email\":\"" + TestApi.uniqueEmail("p4coerce-reg")
                                + "\",\"password\":123456789012,\"displayName\":\"x\",\"locale\":\"ko\"}"),
                        "password", "INVALID_FORMAT"),
                new Case("register locale 서수 0", () -> world.api.anonymous().perform(HttpMethod.POST,
                        "/api/v1/auth/register", "{\"email\":\"" + TestApi.uniqueEmail("p4coerce-reg")
                                + "\",\"password\":\"Passw0rd!coerce\",\"displayName\":\"x\",\"locale\":0}"),
                        "locale", "INVALID_FORMAT"),
                new Case("login email 숫자", () -> world.api.anonymous().perform(HttpMethod.POST, "/api/v1/auth/login",
                        "{\"email\":123,\"password\":\"x\"}"), "email", "INVALID_FORMAT"),
                new Case("updateCurrentUser version 문자열", () -> world.spare.browser().perform(HttpMethod.PATCH,
                        "/api/v1/auth/me", "{\"version\":\"0\",\"displayName\":\"x\"}"), "version", "INVALID_FORMAT"),
                new Case("updateCurrentUser displayName 불리언", () -> world.spare.browser().perform(HttpMethod.PATCH,
                        "/api/v1/auth/me", "{\"version\":0,\"displayName\":true}"), "displayName", "INVALID_FORMAT"),
                // workspace (Phase 2)
                new Case("createWorkspace name 숫자", () -> world.owner.browser().perform(HttpMethod.POST,
                        "/api/v1/workspaces", "{\"name\":123}"), "name", "INVALID_FORMAT"),
                new Case("updateWorkspace name 숫자", () -> world.owner.browser().perform(HttpMethod.PATCH, w1,
                        "{\"version\":0,\"name\":123}"), "name", "INVALID_FORMAT"),
                new Case("updateWorkspace version 문자열", () -> world.owner.browser().perform(HttpMethod.PATCH, w1,
                        "{\"version\":\"0\",\"name\":\"x\"}"), "version", "INVALID_FORMAT"),
                new Case("addWorkspaceMember role 서수 0", () -> world.owner.browser().perform(HttpMethod.POST,
                        w1 + "/members", "{\"email\":\"" + candidate.email() + "\",\"role\":0}"), "role", "INVALID_FORMAT"),
                new Case("updateWorkspaceMember role 서수 1", () -> world.owner.browser().perform(HttpMethod.PATCH,
                        w1 + "/members/" + world.spare.id(), "{\"version\":0,\"role\":1}"), "role", "INVALID_FORMAT"),
                // team (Phase 3)
                new Case("createTeam name 불리언", () -> world.owner.browser().perform(HttpMethod.POST, w1 + "/teams",
                        "{\"name\":true}"), "name", "INVALID_FORMAT"),
                new Case("updateTeam name 숫자", () -> world.owner.browser().perform(HttpMethod.PATCH,
                        "/api/v1/teams/" + world.team, "{\"version\":0,\"name\":5}"), "name", "INVALID_FORMAT"),
                // project (Phase 3)
                new Case("createProject name 숫자", () -> world.manager.browser().perform(HttpMethod.POST,
                        "/api/v1/projects", "{\"workspaceId\":\"" + world.w1 + "\",\"name\":123}"), "name",
                        "INVALID_FORMAT"),
                new Case("createProject status 서수 1", () -> world.manager.browser().perform(HttpMethod.POST,
                        "/api/v1/projects", "{\"workspaceId\":\"" + world.w1 + "\",\"name\":\"x\",\"status\":1}"),
                        "status", "INVALID_FORMAT"),
                new Case("updateProject name 숫자", () -> world.manager.browser().perform(HttpMethod.PATCH, projectPath,
                        "{\"version\":0,\"name\":123}"), "name", "INVALID_FORMAT"),
                new Case("updateProject version 소수 0.5", () -> world.manager.browser().perform(HttpMethod.PATCH,
                        projectPath, "{\"version\":0.5,\"name\":\"x\"}"), "version", "INVALID_FORMAT"),
                new Case("addProjectMember role 서수 0", () -> world.manager.browser().perform(HttpMethod.POST,
                        projectPath + "/members", "{\"userId\":\"" + world.spare.id() + "\",\"role\":0}"), "role",
                        "INVALID_FORMAT"),
                // task (Phase 3)
                new Case("createTask title 숫자", () -> world.member.browser().perform(HttpMethod.POST,
                        TaskApi.tasksPath(project), "{\"title\":5}"), "title", "INVALID_FORMAT"),
                new Case("createTask priority 서수 4", () -> world.member.browser().perform(HttpMethod.POST,
                        TaskApi.tasksPath(project), "{\"title\":\"x\",\"priority\":4}"), "priority", "INVALID_FORMAT"),
                new Case("updateTask version 문자열", () -> world.member.browser().perform(HttpMethod.PATCH, taskPath,
                        "{\"version\":\"0\",\"title\":\"x\"}"), "version", "INVALID_FORMAT"),
                new Case("updateTask version 정수 값인 소수 0.0", () -> world.member.browser().perform(HttpMethod.PATCH,
                        taskPath, "{\"version\":0.0,\"title\":\"x\"}"), "version", "INVALID_FORMAT"),
                new Case("updateTask priority 서수 2", () -> world.member.browser().perform(HttpMethod.PATCH, taskPath,
                        "{\"version\":0,\"priority\":2}"), "priority", "INVALID_FORMAT"),
                new Case("updateTask priority 따옴표 친 서수 \"2\"", () -> world.member.browser().perform(
                        HttpMethod.PATCH, taskPath, "{\"version\":0,\"priority\":\"2\"}"), "priority", "INVALID_VALUE"),
                new Case("replaceTaskParticipants version 문자열", () -> world.member.browser().perform(HttpMethod.PUT,
                        taskPath + "/participants", "{\"version\":\"0\",\"participantIds\":[]}"), "version",
                        "INVALID_FORMAT"),
                new Case("archiveTask version 공백 문자열", () -> world.member.browser().perform(HttpMethod.POST,
                        taskPath + "/archive", "{\"version\":\" \"}"), "version", "INVALID_FORMAT"));
        SoftAssertions softly = new SoftAssertions();
        for (Case c : cases) {
            ApiResponse response = c.request().get();
            softly.assertThat(response.status()).as("%s — %s", c.label(), response.body()).isEqualTo(400);
            softly.assertThat(response.code()).as(c.label()).isEqualTo("VALIDATION_FAILED");
            softly.assertThat(SecurityWorld.fieldErrorPaths(response)).as(c.label()).containsExactly(c.field());
            softly.assertThat(SecurityWorld.fieldErrorCodes(response)).as(c.label()).containsExactly(c.code());
            SecurityWorld.assertNoInternals(c.label(), response);
        }
        softly.assertAll();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM workspace_members WHERE workspace_id = :w AND user_id = :u")
                .param("w", UUID.fromString(world.w1)).param("u", candidate.id()).query(Long.class).single())
                .as("role: 0 으로 구성원이 추가되지 않는다").isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM project_members WHERE project_id = :p AND user_id = :u")
                .param("p", UUID.fromString(project)).param("u", world.spare.id()).query(Long.class).single())
                .as("role: 0 으로 프로젝트 구성원이 추가되지 않는다").isZero();
        assertThat(jdbc.sql("SELECT role FROM workspace_members WHERE workspace_id = :w AND user_id = :u")
                .param("w", UUID.fromString(world.w1)).param("u", world.spare.id()).query(String.class).single())
                .isEqualTo("MEMBER");
        assertThat(jdbc.sql("SELECT name FROM projects WHERE id = :p").param("p", UUID.fromString(project))
                .query(String.class).single()).isEqualTo(projectName);
        assertThat(TaskApi.get(world.member, task).<Integer>json("$.version")).as("Task 는 그대로").isZero();
        assertThat(TaskApi.get(world.member, task).<Boolean>json("$.archived")).isFalse();
    }

    /**
     * 강제 변환이 열어 주는 것은 <b>같은 값의 다른 표기</b>뿐이다 — 변환된 값에도 판정이 그대로 걸린다: DONE 상태를 {@code isDefault: 1}
     * 로 기본 지정 → 4xx(지금 422 {@code INVALID_DEFAULT_STATUS}), {@code category: 2}(DONE) + {@code isDefault: true} 생성 → 400,
     * ADMIN 이 {@code role: 0}(OWNER 서수)으로 OWNER 부여 → 4xx(지금 403), MEMBER 가 서수 역할로 자기 승격 → 403. 사용자 정의 필드 값은
     * 강제 변환이 없다: NUMBER {@code "5"}·BOOLEAN {@code "true"}/{@code 1}·DATE 숫자·SINGLE_SELECT 숫자 → 400. 어느 경우도 2xx·500 이
     * 아니고 상태가 바뀌지 않는다.
     */
    @Test
    void coercionNeverWidensWhatTheServerAllows() {
        String project = world.freshProject(world.uniqueName("강제 변환 판정"), false);
        Client manager = world.manager.browser();
        String done = WorkflowApi.statusId(world.manager, project, "Done");
        SoftAssertions softly = new SoftAssertions();

        rejected(softly, "DONE 상태를 isDefault: 1 로 기본 지정", manager.perform(HttpMethod.PATCH, statusPath(done),
                "{\"version\":0,\"isDefault\":1}"), 400, 422);
        rejected(softly, "category: 2(DONE) + isDefault: true 생성", manager.perform(HttpMethod.POST,
                statusesPath(project), "{\"category\":2,\"nameKo\":\"x\",\"nameEn\":\"x\",\"isDefault\":true}"), 400);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM workflow_statuses WHERE project_id = :p AND is_default = 1"
                + " AND category = 'NOT_STARTED'").param("p", UUID.fromString(project)).query(Long.class).single())
                .as("기본 상태는 그대로 To Do").isEqualTo(1);

        RegisteredUser target = world.api.register("p4coerce-target", "ko", "p4coerce 대상");
        ProjectWorld.addWorkspaceMember(world.owner, world.w1, target, "MEMBER");
        rejected(softly, "ADMIN 이 role: 0(OWNER 서수)으로 OWNER 부여", world.admin.browser().perform(HttpMethod.PATCH,
                "/api/v1/workspaces/" + world.w1 + "/members/" + target.id(), "{\"version\":0,\"role\":0}"), 400, 403);
        rejected(softly, "MEMBER 가 role: 0(MANAGER 서수)으로 자기 승격", world.member.browser().perform(HttpMethod.PATCH,
                "/api/v1/projects/" + project + "/members/" + world.member.id(),
                "{\"version\":" + world.memberVersion(project, world.member.id(), jdbc) + ",\"role\":0}"), 400, 403);
        assertThat(jdbc.sql("SELECT role FROM workspace_members WHERE workspace_id = :w AND user_id = :u")
                .param("w", UUID.fromString(world.w1)).param("u", target.id()).query(String.class).single())
                .isEqualTo("MEMBER");
        assertThat(jdbc.sql("SELECT role FROM project_members WHERE project_id = :p AND user_id = :u")
                .param("p", UUID.fromString(project)).param("u", world.member.id()).query(String.class).single())
                .isEqualTo("MEMBER");

        String number = CustomFieldApi.createField(world.manager, project, "strict_number", "NUMBER");
        String bool = CustomFieldApi.createField(world.manager, project, "strict_bool", "BOOLEAN");
        String date = CustomFieldApi.createField(world.manager, project, "strict_date", "DATE");
        ApiResponse select = CustomFieldApi.createSelectField(world.manager, project, "strict_select", "SINGLE_SELECT",
                List.of("s"));
        String task = TaskApi.createTask(world.member, project, "엄격한 값");
        for (Map.Entry<String, Map<String, Object>> entry : Map.of(
                "NUMBER 문자열 \"5\"", value(number, "NUMBER", "5"),
                "BOOLEAN 문자열 \"true\"", value(bool, "BOOLEAN", "true"),
                "BOOLEAN 정수 1", value(bool, "BOOLEAN", 1),
                "DATE 숫자 20261031", value(date, "DATE", 20261031),
                "SINGLE_SELECT 숫자", value(select.json("$.id"), "SINGLE_SELECT", 1)).entrySet()) {
            ApiResponse response = CustomFieldApi.setValues(world.member, task, List.of(entry.getValue()));
            softly.assertThat(response.status()).as("%s — %s", entry.getKey(), response.body()).isEqualTo(400);
            softly.assertThat(SecurityWorld.fieldErrorCodes(response)).as(entry.getKey())
                    .containsExactly("INVALID_FORMAT");
        }
        softly.assertAll();
        assertThat(TaskApi.version(world.member, task)).as("거부된 값은 Task 를 바꾸지 않는다").isZero();
    }

    /**
     * 바인딩 경계(대량 할당의 Jackson 쪽): DTO 의 내부 "보냄" 표시({@code colorSent}·{@code multilineSent}·{@code decimalPlacesSent})와
     * 유형별 설정에 없는 키·수정 스키마에 없는 {@code options} 는 400 {@code UNKNOWN_FIELD} — 바인딩되지 않는다. 불리언 자리의 빈 문자열은
     * D-063 이후 null 로 강제 변환되지 않고 다른 JSON 유형이라 400 {@code INVALID_FORMAT} 이다(P4-T05 때는 null 로 바뀐 뒤
     * {@code Nulls.FAIL} 로 {@code REQUIRED}). 명시적 null 은 여전히 nullable 이 아닌 항목의 {@code Nulls.FAIL} 이 400 {@code REQUIRED}
     * 로 막는다 — 특히 {@code settings.multiline: null} 이 {@code CustomFieldSettings.Patch} 의 불변식({@code IllegalArgumentException}
     * → 500)까지 가지 않는다(인증한 아무 사용자가 없는 프로젝트 ID 로 보내도 — 가드 G19 는 이제 null 경로를 지킨다).
     * {@code isDefault: false} 는 400 {@code INVALID_VALUE}(계약 {@code const: true}). 아무것도 바뀌지 않는다.
     */
    @Test
    void internalFlagsUnknownSettingsAndEmptyStringsNeverBindOrAnswer500() {
        String project = world.freshProject(world.uniqueName("바인딩 경계"), false);
        String status = newStatus(project);
        String text = CustomFieldApi.createField(world.manager, project, "bind_text", "TEXT");
        String number = CustomFieldApi.createField(world.manager, project, "bind_number", "NUMBER");
        ApiResponse select = CustomFieldApi.createSelectField(world.manager, project, "bind_select", "SINGLE_SELECT",
                List.of("o"));
        String option = CustomFieldApi.optionIds(select).getFirst();
        Client manager = world.manager.browser();
        String random = UUID.randomUUID().toString();
        Object before = settingsState(project);
        record Case(String label, HttpMethod method, String path, String body, String field, String code) {
        }
        List<Case> cases = List.of(
                new Case("updateWorkflowStatus colorSent", HttpMethod.PATCH, statusPath(status),
                        "{\"version\":0,\"colorSent\":true}", "colorSent", "UNKNOWN_FIELD"),
                new Case("updateCustomFieldOption colorSent", HttpMethod.PATCH, CustomFieldApi.optionPath(option),
                        "{\"version\":0,\"colorSent\":true}", "colorSent", "UNKNOWN_FIELD"),
                new Case("createCustomField settings.multilineSent", HttpMethod.POST, fieldsPath(project),
                        "{\"fieldKey\":\"bind_a\",\"name\":\"x\",\"fieldType\":\"TEXT\",\"settings\":{\"multilineSent\":true}}",
                        "settings.multilineSent", "UNKNOWN_FIELD"),
                new Case("updateCustomField settings.decimalPlacesSent", HttpMethod.PATCH,
                        CustomFieldApi.fieldPath(number), "{\"version\":0,\"settings\":{\"decimalPlacesSent\":true}}",
                        "settings.decimalPlacesSent", "UNKNOWN_FIELD"),
                new Case("updateCustomField settings 의 모르는 키", HttpMethod.PATCH, CustomFieldApi.fieldPath(number),
                        "{\"version\":0,\"settings\":{\"foo\":1}}", "settings.foo", "UNKNOWN_FIELD"),
                new Case("updateCustomField options", HttpMethod.PATCH, CustomFieldApi.fieldPath(text),
                        "{\"version\":0,\"options\":[]}", "options", "UNKNOWN_FIELD"),
                new Case("updateWorkflowStatus isDefault false", HttpMethod.PATCH, statusPath(status),
                        "{\"version\":0,\"isDefault\":false}", "isDefault", "INVALID_VALUE"),
                new Case("updateWorkflowStatus isDefault 빈 문자열", HttpMethod.PATCH, statusPath(status),
                        "{\"version\":0,\"isDefault\":\"\"}", "isDefault", "INVALID_FORMAT"),
                new Case("updateWorkflowStatus isDefault null", HttpMethod.PATCH, statusPath(status),
                        "{\"version\":0,\"isDefault\":null}", "isDefault", "REQUIRED"),
                new Case("createCustomField settings.multiline 빈 문자열", HttpMethod.POST, fieldsPath(project),
                        "{\"fieldKey\":\"bind_b\",\"name\":\"x\",\"fieldType\":\"TEXT\",\"settings\":{\"multiline\":\"\"}}",
                        "settings.multiline", "INVALID_FORMAT"),
                new Case("createCustomField settings.multiline null", HttpMethod.POST, fieldsPath(project),
                        "{\"fieldKey\":\"bind_d\",\"name\":\"x\",\"fieldType\":\"TEXT\",\"settings\":{\"multiline\":null}}",
                        "settings.multiline", "REQUIRED"),
                new Case("updateCustomField settings.multiline 빈 문자열", HttpMethod.PATCH, CustomFieldApi.fieldPath(text),
                        "{\"version\":0,\"settings\":{\"multiline\":\"\"}}", "settings.multiline", "INVALID_FORMAT"),
                new Case("updateCustomField settings.multiline null", HttpMethod.PATCH, CustomFieldApi.fieldPath(text),
                        "{\"version\":0,\"settings\":{\"multiline\":null}}", "settings.multiline", "REQUIRED"));
        SoftAssertions softly = new SoftAssertions();
        for (Case c : cases) {
            ApiResponse response = manager.perform(c.method(), c.path(), c.body());
            softly.assertThat(response.status()).as("%s — %s", c.label(), response.body()).isEqualTo(400);
            softly.assertThat(SecurityWorld.fieldErrorPaths(response)).as(c.label()).containsExactly(c.field());
            softly.assertThat(SecurityWorld.fieldErrorCodes(response)).as(c.label()).containsExactly(c.code());
        }
        for (RegisteredUser stranger : List.of(world.outsider, world.nonMember)) {
            for (String multiline : List.of("\"\"", "null")) {
                ApiResponse response = stranger.browser().perform(HttpMethod.POST, fieldsPath(random),
                        "{\"fieldKey\":\"bind_c\",\"name\":\"x\",\"fieldType\":\"TEXT\",\"settings\":{\"multiline\":"
                                + multiline + "}}");
                softly.assertThat(response.status()).as("없는 프로젝트 × multiline %s — 500 이 아니다: %s", multiline,
                        response.body()).isEqualTo(400);
                SecurityWorld.assertNoInternals("multiline " + multiline, response);
            }
        }
        softly.assertAll();
        assertThat(settingsState(project)).as("거부된 본문으로 바뀐 것 없음").isEqualTo(before);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private Object settingsState(String project) {
        UUID id = UUID.fromString(project);
        return List.of(
                jdbc.sql("SELECT id, name_ko, color, position, is_default, version FROM workflow_statuses"
                        + " WHERE project_id = :p ORDER BY id").param("p", id).query().listOfRows(),
                jdbc.sql("SELECT id, field_key, settings, version FROM custom_field_definitions"
                        + " WHERE project_id = :p ORDER BY id").param("p", id).query().listOfRows(),
                jdbc.sql("SELECT o.id, o.label, o.color, o.version FROM custom_field_options o"
                        + " JOIN custom_field_definitions d ON d.id = o.field_id WHERE d.project_id = :p ORDER BY o.id")
                        .param("p", id).query().listOfRows());
    }

    private String newStatus(String project) {
        return WorkflowApi.createStatus(world.manager, project, "IN_PROGRESS", world.uniqueName("강제"));
    }

    /** 계약 유형 위반 → 400 {@code VALIDATION_FAILED}, {@code fieldErrors} = 그 속성 하나의 {@code INVALID_FORMAT}. */
    private static void expect400(SoftAssertions softly, String label, String field, Supplier<ApiResponse> request) {
        ApiResponse response = request.get();
        softly.assertThat(response.status()).as("%s — 계약 유형 위반은 400 이어야 한다: %s", label, response.body())
                .isEqualTo(400);
        softly.assertThat(response.code()).as(label).isEqualTo("VALIDATION_FAILED");
        softly.assertThat(SecurityWorld.fieldErrorPaths(response)).as(label).containsExactly(field);
        softly.assertThat(SecurityWorld.fieldErrorCodes(response)).as(label).containsExactly("INVALID_FORMAT");
        SecurityWorld.assertNoInternals(label, response);
    }

    private static void rejected(SoftAssertions softly, String label, ApiResponse response, Integer... allowed) {
        softly.assertThat(response.status()).as("%s — 판정이 강제 변환된 값에도 걸린다: %s", label, response.body())
                .isIn((Object[]) allowed);
        SecurityWorld.assertNoInternals(label, response);
    }
}
