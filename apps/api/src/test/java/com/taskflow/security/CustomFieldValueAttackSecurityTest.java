package com.taskflow.security;

import static com.taskflow.support.api.CustomFieldApi.optionIds;
import static com.taskflow.support.api.CustomFieldApi.setValues;
import static com.taskflow.support.api.CustomFieldApi.value;
import static com.taskflow.support.api.CustomFieldApi.valueOf;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.CustomFieldApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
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
import tools.jackson.databind.json.JsonMapper;

/**
 * P4-T05 반증 — Task 의 {@code customFieldValues}(생성·수정)를 공격자가 만든 값으로 친다. 구현 작업자의
 * {@link CustomFieldAccessSecurityTest} 가 덮지 않은 우회 경로:
 *
 * <ul>
 *   <li><b>보관 옵션 유예(D-062) 우회</b> — "그 Task 가 이미 가진 보관 옵션은 다시 보내도 된다"의 근거가 <b>그 Task·그 필드의 지금 저장
 *       값</b>뿐인지: 다른 Task 가 가진 것, 같은 Task 의 다른 필드가 가진 것, 지웠던 값(이력), 새로 만드는 Task, 가진 것과 안 가진
 *       보관 옵션 섞기.</li>
 *   <li><b>남의 필드 ID(D-050)</b> — 요청자가 읽을 수 있는 같은 워크스페이스 프로젝트의 필드·다른 워크스페이스 필드·없는 ID 가 400·422
 *       모든 단계에서 제출 ID 경로만 다르고 같은 problem 이며(유형까지 맞춰 보내도 {@code TYPE_MISMATCH} 같은 오라클이 없다), 남의 키·
 *       이름·라벨이 나오지 않는다.</li>
 *   <li><b>USER 값</b> — 명시적 구성원이면 역할 무관(VIEWER 허용, 계약), 다른 프로젝트 구성원·외부인·암묵적 MANAGER·없는 ID·<b>제거된
 *       구성원</b>은 같은 422 이고 응답의 {@code user} 는 {@code id}·{@code displayName} 뿐(이메일 없음).</li>
 *   <li><b>유형 혼동</b> — 제출 {@code fieldType} 과 값 모양을 정의와 어긋나게 보내도 어느 값 테이블에도 행이 생기지 않고 500 이 없다
 *       (DB 복합 FK 가 마지막 방어선으로 500 을 내는 경로가 남아 있지 않다).</li>
 * </ul>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CustomFieldValueAttackSecurityTest extends IntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private SecurityWorld world;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "p4val");
    }

    // ── D-062 보관 옵션 유예의 우회 ────────────────────────────────────────────────────

    /**
     * 보관된 옵션 A(SINGLE_SELECT stage)·M1(MULTI_SELECT tags)을 가진 T1 은 그 값을 다시 보낼 수 있다(변경 없음). 그러나 근거는 <b>그
     * Task 의 그 필드에 지금 저장된 값</b>뿐이다 — 다음은 모두 422 {@code CUSTOM_FIELD_OPTION_INVALID}(위치는 이 프로젝트의 fieldKey)이고
     * 아무것도 저장되지 않는다: 다른 Task(T2)가 A·M1 을 고름, 새 Task 를 A 로 생성, T1 의 다른 필드(phase)에 A·M1 을 넣음, 가진 M1 에
     * 가지지 않은 보관 옵션 M3 를 섞음, T1 이 A 를 지운 뒤 다시 고름(지워진 값·활동 이력은 근거가 아니다).
     */
    @Test
    @Tag("AC-165")
    void archivedOptionGraceRestsOnlyOnWhatThisTaskAndFieldStoreNow() {
        String project = world.freshProject(world.uniqueName("보관 옵션"), false);
        ApiResponse stage = CustomFieldApi.createSelectField(world.manager, project, "stage", "SINGLE_SELECT",
                List.of("A", "B"));
        String stageId = stage.json("$.id");
        String a = optionIds(stage).get(0);
        ApiResponse phase = CustomFieldApi.createSelectField(world.manager, project, "phase", "SINGLE_SELECT",
                List.of("D"));
        String phaseId = phase.json("$.id");
        ApiResponse tags = CustomFieldApi.createSelectField(world.manager, project, "tags", "MULTI_SELECT",
                List.of("M1", "M2", "M3"));
        String tagsId = tags.json("$.id");
        String m1 = optionIds(tags).get(0);
        String m2 = optionIds(tags).get(1);
        String m3 = optionIds(tags).get(2);
        String t1 = TaskApi.createTask(world.member, project, "T1", Map.of("customFieldValues",
                List.of(value(stageId, "SINGLE_SELECT", a), value(tagsId, "MULTI_SELECT", List.of(m1))))).json("$.id");
        String t2 = TaskApi.createTask(world.member, project, "T2");
        for (String option : List.of(a)) {
            CustomFieldApi.archiveOption(world.manager, project, stageId, option).expectStatus(200);
        }
        for (String option : List.of(m1, m3)) {
            CustomFieldApi.archiveOption(world.manager, project, tagsId, option).expectStatus(200);
        }

        // 정당한 경우 — T1 이 가진 보관 옵션을 다시 보냄(변경 없음), 가진 M1 에 활성 M2 를 더함
        long t1Version = TaskApi.version(world.member, t1);
        setValues(world.member, t1, List.of(value(stageId, "SINGLE_SELECT", a),
                value(tagsId, "MULTI_SELECT", List.of(m1)))).expectStatus(200);
        assertThat(TaskApi.version(world.member, t1)).as("같은 값 — version 그대로").isEqualTo(t1Version);
        setValues(world.member, t1, List.of(value(tagsId, "MULTI_SELECT", List.of(m1, m2)))).expectStatus(200);
        Map<String, Object> t1Before = storedOptions(t1);
        long tasksBefore = taskCount(project);

        record Attempt(String label, String task, List<Map<String, Object>> values, String path) {
        }
        List<Attempt> attempts = List.of(
                new Attempt("다른 Task 가 가진 보관 옵션(SINGLE)", t2, List.of(value(stageId, "SINGLE_SELECT", a)),
                        "customFieldValues.stage"),
                new Attempt("다른 Task 가 가진 보관 옵션(MULTI)", t2, List.of(value(tagsId, "MULTI_SELECT", List.of(m1))),
                        "customFieldValues.tags"),
                new Attempt("같은 Task 의 다른 필드가 가진 보관 옵션(SINGLE → 다른 SINGLE)", t1,
                        List.of(value(phaseId, "SINGLE_SELECT", a)), "customFieldValues.phase"),
                new Attempt("같은 Task 의 다른 필드가 가진 보관 옵션(MULTI → SINGLE)", t1,
                        List.of(value(phaseId, "SINGLE_SELECT", m1)), "customFieldValues.phase"),
                new Attempt("가진 보관 옵션 + 가지지 않은 보관 옵션", t1,
                        List.of(value(tagsId, "MULTI_SELECT", List.of(m1, m3))), "customFieldValues.tags"));
        SoftAssertions softly = new SoftAssertions();
        for (Attempt attempt : attempts) {
            ApiResponse response = setValues(world.member, attempt.task(), attempt.values());
            softly.assertThat(response.status()).as("%s — %s", attempt.label(), response.body()).isEqualTo(422);
            softly.assertThat(response.code()).as(attempt.label()).isEqualTo("CUSTOM_FIELD_OPTION_INVALID");
            softly.assertThat(SecurityWorld.fieldErrorPaths(response)).as(attempt.label())
                    .containsExactly(attempt.path());
        }
        ApiResponse created = world.member.browser().post(TaskApi.tasksPath(project), Map.of("title", "T3",
                "customFieldValues", List.of(value(stageId, "SINGLE_SELECT", a))));
        softly.assertThat(created.code()).as("새 Task 는 가진 값이 없다").isEqualTo("CUSTOM_FIELD_OPTION_INVALID");
        softly.assertAll();
        assertThat(storedOptions(t2)).as("T2 에는 아무것도 저장되지 않았다").isEqualTo(Map.of("single", List.of(),
                "multi", List.of()));
        assertThat(storedOptions(t1)).as("T1 의 값은 그대로").isEqualTo(t1Before);
        assertThat(taskCount(project)).as("거부된 생성은 Task 를 남기지 않는다").isEqualTo(tasksBefore);

        // 지운 뒤 다시 — 지워진 값(활동 이력에는 남아 있다)은 근거가 아니다
        setValues(world.member, t1, List.of(value(stageId, "SINGLE_SELECT", null))).expectStatus(200);
        ApiResponse again = setValues(world.member, t1, List.of(value(stageId, "SINGLE_SELECT", a)));
        again.expectProblem(422, "CUSTOM_FIELD_OPTION_INVALID");
        assertThat(valueOf(TaskApi.get(world.member, t1), stageId)).as("지운 보관 옵션은 다시 고를 수 없다").isNull();
    }

    // ── 남의 필드 ID (D-050·D-060) ─────────────────────────────────────────────────────

    /**
     * 요청자(MANAGER)가 <b>읽을 수 있는</b> 같은 워크스페이스 다른 프로젝트의 필드, 다른 워크스페이스의 필드, 없는 ID — 세 가지를 정의의
     * 유형에 맞춘 값·틀린 유형·형식이 틀린 값으로 보내도 응답은 단계(400 → 422 {@code CUSTOM_FIELD_NOT_IN_PROJECT})와 problem 이 모두 같고
     * 다른 것은 위치에 들어간 <b>제출 ID</b> 뿐이다(유형 오라클 없음). 남의 키·이름·라벨이 본문에 없고 값 행이 생기지 않는다.
     */
    @Test
    @Tag("TS-05")
    void foreignFieldIdsAreIndistinguishableFromRandomIdsAtEveryStage() {
        String project = world.freshProject(world.uniqueName("남의 필드"), false);
        String own = CustomFieldApi.createField(world.manager, project, "own_text", "TEXT");
        String sibling = world.freshProject(world.uniqueName("읽을 수 있는 다른 프로젝트"), false);
        ApiResponse readable = CustomFieldApi.createSelectField(world.manager, sibling, "secret_stage", "SINGLE_SELECT",
                List.of("secret-option"));
        String readableId = readable.json("$.id");
        String readableOption = optionIds(readable).getFirst();
        String outside = CustomFieldApi.createField(world.outsider, world.outsiderProject, "secret_outside", "TEXT");
        String random = UUID.randomUUID().toString();
        String task = TaskApi.createTask(world.manager, project, "남의 필드 Task");
        world.manager.browser().get(CustomFieldApi.fieldsPath(sibling)).expectStatus(200); // 전제: 읽을 수 있다

        record Shape(String label, String fieldType, Object value, int status) {
        }
        List<Shape> shapes = List.of(
                new Shape("SINGLE_SELECT 값(읽을 수 있는 필드의 유형·옵션)", "SINGLE_SELECT", readableOption, 422),
                new Shape("TEXT 값(외부 필드의 유형)", "TEXT", "x", 422),
                new Shape("USER 값", "USER", world.member.id().toString(), 422),
                new Shape("형식 오류(TEXT 에 숫자)", "TEXT", 7, 400));
        SoftAssertions softly = new SoftAssertions();
        for (Shape shape : shapes) {
            List<Map<String, Object>> normalized = new ArrayList<>();
            for (String fieldId : List.of(readableId, outside, random)) {
                for (boolean creating : List.of(false, true)) {
                    List<Map<String, Object>> values = List.of(value(fieldId, shape.fieldType(), shape.value()));
                    ApiResponse response = creating
                            ? world.manager.browser().post(TaskApi.tasksPath(project), Map.of("title", "생성",
                                    "customFieldValues", values))
                            : setValues(world.manager, task, values);
                    String cell = shape.label() + " × " + (fieldId.equals(random) ? "없는 ID"
                            : fieldId.equals(outside) ? "외부 필드" : "읽을 수 있는 필드") + (creating ? " × 생성" : " × 수정");
                    softly.assertThat(response.status()).as("%s — %s", cell, response.body()).isEqualTo(shape.status());
                    softly.assertThat(SecurityWorld.fieldErrorPaths(response)).as(cell)
                            .containsExactly("customFieldValues." + fieldId);
                    softly.assertThat(response.body()).as("%s — 남의 키·이름·라벨 없음", cell).doesNotContain("secret");
                    normalized.add(normalizedProblem(response, fieldId));
                }
            }
            softly.assertThat(normalized).as("%s — 제출 ID 만 다르고 같은 problem", shape.label())
                    .allSatisfy(problem -> assertThat(problem).isEqualTo(normalized.getFirst()));
        }
        softly.assertAll();
        assertThat(valueRows(project)).as("이 프로젝트에 값 행이 생기지 않았다").isZero();
        assertThat(taskCount(project)).as("거부된 생성은 Task 를 남기지 않는다").isEqualTo(1);
        assertThat(valueRows(sibling)).as("남의 프로젝트에도").isZero();
        setValues(world.manager, task, List.of(value(own, "TEXT", "대조군"))).expectStatus(200);
    }

    // ── USER 값 ────────────────────────────────────────────────────────────────────

    /**
     * USER 값 = 지금의 명시적 구성원(역할 무관 — VIEWER 허용, 계약 {@code UserCustomFieldValueInput}). 응답의 {@code user} 는
     * {@code id}·{@code displayName} 뿐(이메일 없음 — 계약 {@code UserSummary}). 다른 프로젝트의 구성원·외부인·암묵적 MANAGER(구성원 행
     * 없는 워크스페이스 OWNER)·없는 ID 는 같은 problem 의 422 {@code CUSTOM_FIELD_VALUE_INVALID}(누가 어디에 있는지 알 수 없다). 제거된
     * 구성원: 값이 지워지고(보관 Task 포함은 기존 테스트) 다시 지정하면 없는 사용자와 같은 422.
     */
    @Test
    void userValuesAcceptOnlyCurrentExplicitMembersAndRevealNoMoreThanAName() {
        String project = world.freshProject(world.uniqueName("USER 값"), false);
        String reviewer = CustomFieldApi.createField(world.manager, project, "reviewer", "USER");
        String task = TaskApi.createTask(world.member, project, "USER 값 Task");
        String other = world.freshProject(world.uniqueName("다른 프로젝트 구성원"), false);
        ProjectWorld.addProjectMember(world.manager, other, world.nonMember, "MEMBER");

        ApiResponse viewer = setValues(world.member, task, List.of(value(reviewer, "USER", world.viewer.id().toString())))
                .expectStatus(200);
        assertThat(CustomFieldApi.values(viewer).getFirst().get("user")).as("UserSummary 뿐")
                .isEqualTo(Map.of("id", world.viewer.id().toString(), "displayName", world.viewer.displayName()));
        SecurityWorld.assertNoEmails("updateTask(USER)", viewer);
        SecurityWorld.assertNoEmails("getTask(USER)", TaskApi.get(world.viewer, task));
        SecurityWorld.assertNoEmails("listTasks(USER)", world.viewer.browser().get(TaskApi.tasksPath(project))
                .expectStatus(200));

        ApiResponse absent = setValues(world.member, task, List.of(value(reviewer, "USER", UUID.randomUUID().toString())));
        absent.expectProblem(422, "CUSTOM_FIELD_VALUE_INVALID");
        Map<String, RegisteredUser> strangers = new LinkedHashMap<>();
        strangers.put("다른 프로젝트의 구성원", world.nonMember);
        strangers.put("다른 워크스페이스 사용자", world.outsider);
        strangers.put("암묵적 MANAGER(워크스페이스 OWNER)", world.owner);
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, RegisteredUser> stranger : strangers.entrySet()) {
            ApiResponse response = setValues(world.member, task,
                    List.of(value(reviewer, "USER", stranger.getValue().id().toString())));
            softly.assertThat(response.problemWithoutTraceAndInstance()).as("%s = 없는 사용자", stranger.getKey())
                    .isEqualTo(absent.problemWithoutTraceAndInstance());
        }
        softly.assertAll();
        assertThat(valueOf(TaskApi.get(world.member, task), reviewer)).as("거부 뒤 값 그대로")
                .isEqualTo(world.viewer.id().toString());

        RegisteredUser leaver = world.api.register("p4val-leaver", "ko", "p4val 떠나는 사람");
        ProjectWorld.addWorkspaceMember(world.owner, world.w1, leaver, "MEMBER");
        ProjectWorld.addProjectMember(world.manager, project, leaver, "MEMBER");
        setValues(world.member, task, List.of(value(reviewer, "USER", leaver.id().toString()))).expectStatus(200);
        world.manager.browser().delete("/api/v1/projects/" + project + "/members/" + leaver.id()).expectStatus(204);
        ApiResponse after = TaskApi.get(world.member, task);
        assertThat(valueOf(after, reviewer)).as("제거된 구성원의 값은 지워졌다").isNull();
        assertThat(after.body()).as("제거된 사람의 이름이 남지 않는다").doesNotContain(leaver.displayName());
        ApiResponse readded = setValues(world.member, task, List.of(value(reviewer, "USER", leaver.id().toString())));
        assertThat(readded.problemWithoutTraceAndInstance()).as("제거된 구성원 = 없는 사용자")
                .isEqualTo(absent.problemWithoutTraceAndInstance());
        assertThat(jdbc.sql("SELECT COUNT(*) FROM task_field_user_values WHERE project_id = :p AND user_id = :u")
                .param("p", UUID.fromString(project)).param("u", leaver.id()).query(Long.class).single()).isZero();
    }

    // ── 유형 혼동 ───────────────────────────────────────────────────────────────────

    /**
     * 제출한 {@code fieldType}·값 모양을 정의와 어긋나게 — 422 {@code CUSTOM_FIELD_TYPE_MISMATCH}·{@code CUSTOM_FIELD_OPTION_INVALID}·
     * {@code CUSTOM_FIELD_VALUE_INVALID}·400 중 하나이고 <b>500 이 없으며</b> 어느 값 테이블에도 행이 생기지 않는다(앱 판정이 DB 복합 FK
     * {@code (project_id, field_id, field_type)}·{@code (field_id, option_id)}·{@code (project_id, user_id)} 보다 먼저). 알 수 없는 속성·
     * 내부 표시({@code valueSent})·아주 깊은 중첩 값도 400 이다.
     */
    @Test
    void typeConfusionNeverStoresAValueOrReachesTheDatabaseConstraints() {
        String project = world.freshProject(world.uniqueName("유형 혼동"), false);
        String text = CustomFieldApi.createField(world.manager, project, "note", "TEXT");
        String user = CustomFieldApi.createField(world.manager, project, "owner_user", "USER");
        ApiResponse single = CustomFieldApi.createSelectField(world.manager, project, "one", "SINGLE_SELECT", List.of("o"));
        String singleId = single.json("$.id");
        String singleOption = optionIds(single).getFirst();
        ApiResponse multi = CustomFieldApi.createSelectField(world.manager, project, "many", "MULTI_SELECT", List.of("m"));
        String multiId = multi.json("$.id");
        String multiOption = optionIds(multi).getFirst();
        String task = TaskApi.createTask(world.member, project, "유형 혼동 Task");
        String member = world.member.id().toString();

        record Case(String label, Map<String, Object> value, int status, String code) {
        }
        List<Case> cases = List.of(
                new Case("TEXT 필드에 USER 유형 + 구성원 ID", value(text, "USER", member), 422, "CUSTOM_FIELD_TYPE_MISMATCH"),
                new Case("USER 필드에 TEXT 유형", value(user, "TEXT", "x"), 422, "CUSTOM_FIELD_TYPE_MISMATCH"),
                new Case("SINGLE 필드에 MULTI 유형", value(singleId, "MULTI_SELECT", List.of(singleOption)), 422,
                        "CUSTOM_FIELD_TYPE_MISMATCH"),
                new Case("MULTI 필드에 SINGLE 유형", value(multiId, "SINGLE_SELECT", multiOption), 422,
                        "CUSTOM_FIELD_TYPE_MISMATCH"),
                new Case("SINGLE 필드에 다른 필드의 옵션", value(singleId, "SINGLE_SELECT", multiOption), 422,
                        "CUSTOM_FIELD_OPTION_INVALID"),
                new Case("SINGLE 필드에 사용자 ID", value(singleId, "SINGLE_SELECT", member), 422,
                        "CUSTOM_FIELD_OPTION_INVALID"),
                new Case("USER 필드에 옵션 ID", value(user, "USER", singleOption), 422, "CUSTOM_FIELD_VALUE_INVALID"),
                new Case("USER 필드에 Task ID", value(user, "USER", task), 422, "CUSTOM_FIELD_VALUE_INVALID"),
                new Case("USER 필드에 필드 ID", value(user, "USER", text), 422, "CUSTOM_FIELD_VALUE_INVALID"),
                new Case("MULTI 필드에 객체", value(multiId, "MULTI_SELECT", Map.of("id", multiOption)), 400,
                        "VALIDATION_FAILED"),
                new Case("TEXT 필드에 배열", value(text, "TEXT", List.of("x")), 400, "VALIDATION_FAILED"));
        SoftAssertions softly = new SoftAssertions();
        for (Case c : cases) {
            for (boolean creating : List.of(false, true)) {
                ApiResponse response = creating
                        ? world.member.browser().post(TaskApi.tasksPath(project), Map.of("title", "x",
                                "customFieldValues", List.of(c.value())))
                        : setValues(world.member, task, List.of(c.value()));
                String cell = c.label() + (creating ? " × 생성" : " × 수정");
                softly.assertThat(response.status()).as("%s — %s", cell, response.body()).isEqualTo(c.status());
                softly.assertThat(response.code()).as(cell).isEqualTo(c.code());
                SecurityWorld.assertNoInternals(cell, response);
            }
        }
        Map<String, Object> extra = new LinkedHashMap<>(value(text, "TEXT", "x"));
        for (String property : List.of("fieldKey", "projectId", "user", "valueSent", "taskId")) {
            Map<String, Object> forged = new LinkedHashMap<>(extra);
            forged.put(property, property.equals("valueSent") ? true : "x");
            ApiResponse response = setValues(world.member, task, List.of(forged));
            softly.assertThat(SecurityWorld.fieldErrorPaths(response)).as("위조 속성 %s", property)
                    .containsExactly("customFieldValues[0]." + property);
            softly.assertThat(SecurityWorld.fieldErrorCodes(response)).as("위조 속성 %s", property)
                    .containsExactly("UNKNOWN_FIELD");
        }
        String deep = "[".repeat(5000) + "]".repeat(5000);
        ApiResponse nested = world.member.browser().perform(HttpMethod.PATCH, TaskApi.taskPath(task),
                "{\"version\":" + TaskApi.version(world.member, task) + ",\"customFieldValues\":[{\"fieldId\":\"" + multiId
                        + "\",\"fieldType\":\"MULTI_SELECT\",\"value\":" + deep + "}]}");
        softly.assertThat(nested.status()).as("깊은 중첩 값 — %s", nested.body()).isEqualTo(400);
        SecurityWorld.assertNoInternals("깊은 중첩", nested);
        softly.assertAll();
        assertThat(valueRows(project)).as("어느 값 테이블에도 행이 없다").isZero();
        assertThat(taskCount(project)).as("거부된 생성은 Task 를 남기지 않는다").isEqualTo(1);
    }

    // ── P4-S-02 재현 ───────────────────────────────────────────────────────────────────

    /**
     * <b>P4-S-02 재현</b>(P4-T05 에서 의도된 빨강 → D-063 수정 뒤 녹색). 고치기 전에는 계약 {@code DateTimeCustomFieldValueInput}(RFC 3339
     * {@code date-time} + 패턴)이 받는 값이 <b>오류 없이 다른 값으로 저장</b>됐다: 연도 {@code 0000} → {@code 0001-01-01T00:00:00Z}
     * (드라이버의 {@code LocalDateTime} 변환), 윤초 {@code 23:59:60} → {@code 23:59:59}·{@code 24:00:00} → 다음 날 {@code 00:00:00}
     * ({@code Instant.parse} 가 접는다 — P4-FIX-B1 실측). 이제 범위 밖은 400 {@code OUT_OF_RANGE}, 실재하지 않는 시각은 400
     * {@code INVALID_FORMAT} 이고 위치는 {@code customFieldValues.<제출한 fieldId>}(D-060), Task 는 만들어지지 않는다. 받았다면 왕복 값이
     * 같아야 한다는 원래 단언도 남긴다(받는 경계값).
     */
    @Test
    @Tag("TS-13")
    void p4s02DateTimeValuesAreNeverSilentlyChanged() {
        String project = world.freshProject(world.uniqueName("DATETIME"), false);
        String when = CustomFieldApi.createField(world.manager, project, "when_at", "DATETIME");
        Map<String, String> rejected = new LinkedHashMap<>();
        rejected.put("0000-01-01T00:00:00Z", "OUT_OF_RANGE");
        rejected.put("2026-12-31T23:59:60Z", "INVALID_FORMAT");
        rejected.put("2026-06-30T23:59:60.5Z", "INVALID_FORMAT");
        rejected.put("2026-12-31T24:00:00Z", "INVALID_FORMAT");
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, String> entry : rejected.entrySet()) {
            String submitted = entry.getKey();
            ApiResponse response = world.member.browser().post(TaskApi.tasksPath(project), Map.of("title", submitted,
                    "customFieldValues", List.of(value(when, "DATETIME", submitted))));
            softly.assertThat(response.status()).as("%s — %s", submitted, response.body()).isEqualTo(400);
            softly.assertThat(response.code()).as(submitted).isEqualTo("VALIDATION_FAILED");
            softly.assertThat(SecurityWorld.fieldErrorPaths(response)).as(submitted)
                    .containsExactly("customFieldValues." + when);
            softly.assertThat(SecurityWorld.fieldErrorCodes(response)).as(submitted).containsExactly(entry.getValue());
        }
        softly.assertThat(taskCount(project)).as("거부된 값으로 Task 가 생기지 않는다").isZero();
        for (String submitted : List.of("1000-01-01T00:00:00Z", "2026-12-31T23:59:59.999999Z", "9999-12-31T23:59:59.999999Z")) {
            ApiResponse response = world.member.browser().post(TaskApi.tasksPath(project), Map.of("title", submitted,
                    "customFieldValues", List.of(value(when, "DATETIME", submitted))));
            softly.assertThat(response.status()).as("%s — %s", submitted, response.body()).isEqualTo(201);
            softly.assertThat(valueOf(response, when)).as("%s — 받았다면 그대로 저장·응답해야 한다(조용히 바꾸지 않는다)",
                    submitted).isEqualTo(submitted);
        }
        softly.assertAll();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /** problem 에서 제출 ID 를 자리 표시로 바꾼 것 — "제출 ID 말고는 같다" 비교용. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> normalizedProblem(ApiResponse response, String submittedId) {
        String text = JSON.writeValueAsString(response.problemWithoutTraceAndInstance()).replace(submittedId, "<id>");
        return JSON.readValue(text, LinkedHashMap.class);
    }

    private Map<String, Object> storedOptions(String task) {
        UUID id = UUID.fromString(task);
        return Map.of(
                "single", jdbc.sql("SELECT field_id, option_id FROM task_field_option_values WHERE task_id = :t"
                        + " ORDER BY field_id").param("t", id).query().listOfRows(),
                "multi", jdbc.sql("SELECT field_id, option_id FROM task_field_multi_option_values WHERE task_id = :t"
                        + " ORDER BY field_id, option_id").param("t", id).query().listOfRows());
    }

    private long taskCount(String project) {
        return jdbc.sql("SELECT COUNT(*) FROM tasks WHERE project_id = :p").param("p", UUID.fromString(project))
                .query(Long.class).single();
    }

    /** 그 프로젝트의 값 테이블 8종 행 수 합. */
    private long valueRows(String project) {
        StringBuilder sql = new StringBuilder("SELECT 0");
        for (String table : List.of("task_field_text_values", "task_field_number_values", "task_field_date_values",
                "task_field_datetime_values", "task_field_boolean_values", "task_field_option_values",
                "task_field_multi_option_values", "task_field_user_values")) {
            sql.append(" + (SELECT COUNT(*) FROM ").append(table).append(" WHERE project_id = :p)");
        }
        return jdbc.sql(sql.toString()).param("p", UUID.fromString(project)).query(Long.class).single();
    }
}
