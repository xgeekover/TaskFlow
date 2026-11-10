package com.taskflow.customfield;

import static com.taskflow.support.api.CustomFieldApi.createField;
import static com.taskflow.support.api.CustomFieldApi.createSelectField;
import static com.taskflow.support.api.CustomFieldApi.optionIds;
import static com.taskflow.support.api.CustomFieldApi.setValues;
import static com.taskflow.support.api.CustomFieldApi.value;
import static com.taskflow.support.api.CustomFieldApi.valueOf;
import static com.taskflow.support.api.CustomFieldApi.values;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.FailureTrigger;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.CustomFieldApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 사용자 정의 필드 <b>값</b> — Task 생성·수정의 {@code customFieldValues}, 응답의 활성 필드 값, 활동 이력, 보관 ↔ 복원 값 보존
 * (TS-05·TS-06·TS-13, AC-166~AC-172·AC-174~AC-176, D-021·D-021b·D-049·D-050·D-060, Phase 4 게이트).
 *
 * <p>오류 위치(D-060): 400(형식 — 접근 확인 전)은 {@code customFieldValues.<제출한 fieldId>}, 해석 뒤 422 는 이 프로젝트의 필드(보관
 * 포함)면 {@code customFieldValues.<fieldKey>} 이고 해석되지 않으면 제출한 {@code fieldId}, 빠진 필수 필드는 항상 {@code fieldKey}.
 * 요청 본문은 숫자를 정확히 보내려고 필요한 곳에서 원문 JSON 으로 보낸다.
 */
class CustomFieldValueIntegrationTest extends IntegrationTest {

    /** 응답의 숫자를 double 을 거치지 않고 읽는다(정밀도 단언용). */
    private static final JsonMapper EXACT = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    /** 8개 유형 필드를 가진 P1 — 키는 {@code t_text} 등, 선택형은 옵션 [가, 나, 다]. */
    private record Fields(ProjectWorld world, String text, String number, String date, String dateTime,
            String bool, String single, List<String> singleOptions, String multi, List<String> multiOptions,
            String user) {
    }

    private Fields eightTypes(String tag) {
        ProjectWorld world = ProjectWorld.create(api, tag);
        RegisteredUser manager = world.manager1();
        String p1 = world.p1();
        String text = createField(manager, p1, "t_text", "TEXT");
        String number = createField(manager, p1, "t_number", "NUMBER");
        String date = createField(manager, p1, "t_date", "DATE");
        String dateTime = createField(manager, p1, "t_datetime", "DATETIME");
        String bool = createField(manager, p1, "t_bool", "BOOLEAN");
        ApiResponse single = createSelectField(manager, p1, "t_single", "SINGLE_SELECT", List.of("가", "나", "다"));
        ApiResponse multi = createSelectField(manager, p1, "t_multi", "MULTI_SELECT", List.of("가", "나", "다"));
        String user = createField(manager, p1, "t_user", "USER");
        return new Fields(world, text, number, date, dateTime, bool, single.json("$.id"), optionIds(single),
                multi.json("$.id"), optionIds(multi), user);
    }

    // ── 왕복 (AC-169, TS-13) ────────────────────────────────────────────────────────

    /**
     * AC-169: 8개 유형을 저장하고 다시 읽으면 제출한 그대로(TEXT 이모지 5,000자, NUMBER 소수 9자리, DATETIME {@code Z}, BOOLEAN false,
     * 선택형 활성 옵션, USER 구성원 + 표시 이름). 값은 해당 유형의 값 테이블에만 있다(NFR-027 — 나머지 테이블 0행).
     */
    @Test
    @Tag("AC-169")
    void eachTypeRoundTripsExactlyAndLivesInItsOwnTable() throws Exception {
        Fields f = eightTypes("cvround");
        String text = "👍" + "한".repeat(4_998) + "끝";
        String body = """
                {"title":"왕복","customFieldValues":[
                 {"fieldId":"%s","fieldType":"TEXT","value":"%s"},
                 {"fieldId":"%s","fieldType":"NUMBER","value":12345.123456789},
                 {"fieldId":"%s","fieldType":"DATE","value":"2026-10-25"},
                 {"fieldId":"%s","fieldType":"DATETIME","value":"2026-10-25T15:30:00Z"},
                 {"fieldId":"%s","fieldType":"BOOLEAN","value":false},
                 {"fieldId":"%s","fieldType":"SINGLE_SELECT","value":"%s"},
                 {"fieldId":"%s","fieldType":"MULTI_SELECT","value":["%s","%s","%s"]},
                 {"fieldId":"%s","fieldType":"USER","value":"%s"}]}""".formatted(f.text(), text, f.number(), f.date(),
                f.dateTime(), f.bool(), f.single(), f.singleOptions().get(1), f.multi(), f.multiOptions().get(2),
                f.multiOptions().get(0), f.multiOptions().get(1), f.user(), f.world().pmember1().id());
        ApiResponse created = f.world().pmember1().browser().post(tasksPath(f.world().p1()), body).expectStatus(201);
        String taskId = created.json("$.id");

        for (ApiResponse response : List.of(created, TaskApi.get(f.world().viewer1(), taskId))) {
            JsonNode values = EXACT.readTree(response.body()).get("customFieldValues");
            assertThat(values).hasSize(8);
            assertThat(values.get(0).get("fieldKey").stringValue()).isEqualTo("t_text");
            assertThat(values.get(0).get("value").stringValue()).isEqualTo(text);
            assertThat(values.get(1).get("value").decimalValue()).isEqualTo(new BigDecimal("12345.123456789"));
            assertThat(values.get(2).get("value").stringValue()).isEqualTo("2026-10-25");
            assertThat(values.get(3).get("value").stringValue()).isEqualTo("2026-10-25T15:30:00Z");
            assertThat(values.get(4).get("value").booleanValue()).isFalse();
            assertThat(values.get(5).get("value").stringValue()).isEqualTo(f.singleOptions().get(1));
            assertThat(values.get(6).get("value").valueStream().map(JsonNode::stringValue).toList())
                    .as("MULTI_SELECT 는 옵션 순서").containsExactlyElementsOf(f.multiOptions());
            assertThat(values.get(7).get("value").stringValue()).isEqualTo(f.world().pmember1().id().toString());
            assertThat(values.get(7).get("user").get("displayName").stringValue())
                    .isEqualTo(f.world().pmember1().displayName());
            assertThat(values.valueStream().map(value -> value.get("fieldType").stringValue()).toList())
                    .containsExactly("TEXT", "NUMBER", "DATE", "DATETIME", "BOOLEAN", "SINGLE_SELECT", "MULTI_SELECT",
                            "USER");
            assertThat(values.valueStream().filter(value -> value.has("user")).map(value -> value.get("fieldKey")
                    .stringValue()).toList()).as("user 는 USER 값에만 있다").containsExactly("t_user");
        }
        UUID task = UUID.fromString(taskId);
        Map<String, Integer> expectedRows = new LinkedHashMap<>();
        expectedRows.put("task_field_text_values", 1);
        expectedRows.put("task_field_number_values", 1);
        expectedRows.put("task_field_date_values", 1);
        expectedRows.put("task_field_datetime_values", 1);
        expectedRows.put("task_field_boolean_values", 1);
        expectedRows.put("task_field_option_values", 1);
        expectedRows.put("task_field_multi_option_values", 3);
        expectedRows.put("task_field_user_values", 1);
        expectedRows.forEach((table, rows) -> assertThat(rowCount(table, task)).as(table).isEqualTo(rows));
        assertThat(jdbc.sql("SELECT number_value FROM task_field_number_values WHERE task_id = :t").param("t", task)
                .query(BigDecimal.class).single()).isEqualByComparingTo("12345.123456789");
        assertThat(jdbc.sql("SELECT DATE_FORMAT(datetime_value, '%Y-%m-%d %H:%i:%s.%f') FROM task_field_datetime_values"
                + " WHERE task_id = :t").param("t", task).query(String.class).single())
                .as("UTC 그대로(JVM 시간대 Asia/Seoul 로 밀리지 않는다 — D-007a)").isEqualTo("2026-10-25 15:30:00.000000");
    }

    /**
     * AC-175 (D-021b): 유효 15자리·소수 9자리까지는 저장되고 다시 읽으면 제출한 그대로(반올림·지수 표기 없음), 16자리·소수 10자리는 400
     * {@code OUT_OF_RANGE} — 위치는 접근 확인 전 판정이라 제출한 fieldId(D-060). DB 에 반올림된 행이 남지 않는다.
     */
    @Test
    @Tag("AC-175")
    void numberPrecisionBoundariesAreExactAndNeverRounded() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "cvnum");
        String points = createField(world.manager1(), world.p1(), "points", "NUMBER");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "숫자");
        for (String accepted : List.of("123456789012345", "123456.123456789", "-0.000000001", "1234567.12345678",
                "-123456789012345", "0.1", "0")) {
            ApiResponse saved = patchRaw(world.pmember1(), task, "[{\"fieldId\":\"" + points
                    + "\",\"fieldType\":\"NUMBER\",\"value\":" + accepted + "}]").expectStatus(200);
            JsonNode value = EXACT.readTree(saved.body()).get("customFieldValues").get(0).get("value");
            assertThat(value.decimalValue()).as(accepted).isEqualTo(new BigDecimal(accepted));
            assertThat(saved.body()).as("지수 표기 없음 — %s", accepted).contains("\"value\":" + accepted + "}");
            assertThat(TaskApi.get(world.viewer1(), task).body()).contains("\"value\":" + accepted + "}");
        }
        long version = TaskApi.version(world.pmember1(), task);
        for (String rejected : List.of("1234567890123456", "1.1234567891", "123456789.1234567", "1234567.123456789",
                "1000000000000000", "1e40", "0.1234567891")) {
            ApiResponse response = patchRaw(world.pmember1(), task, "[{\"fieldId\":\"" + points
                    + "\",\"fieldType\":\"NUMBER\",\"value\":" + rejected + "}]")
                    .expectProblem(400, "VALIDATION_FAILED");
            assertThat(response.<List<String>>json("$.fieldErrors[*].field")).as(rejected)
                    .containsExactly("customFieldValues." + points);
            assertThat(response.<List<String>>json("$.fieldErrors[*].code")).containsExactly("OUT_OF_RANGE");
        }
        assertThat(TaskApi.version(world.pmember1(), task)).isEqualTo(version);
        assertThat(jdbc.sql("SELECT number_value FROM task_field_number_values WHERE task_id = :t")
                .param("t", UUID.fromString(task)).query(BigDecimal.class).single()).isEqualByComparingTo("0");
    }

    /** AC-176 (D-048 A-19): 소수 초 6자리는 보존, 7자리·오프셋 표기는 400 {@code INVALID_FORMAT}(위치는 제출한 fieldId). */
    @Test
    @Tag("AC-176")
    void dateTimeKeepsMicrosecondsAndRejectsSevenDigitsOrOffsets() {
        ProjectWorld world = ProjectWorld.create(api, "cvdt");
        String dueAt = createField(world.manager1(), world.p1(), "due_at", "DATETIME");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "시각");
        assertThat(valueOf(setValues(world.pmember1(), task, List.of(value(dueAt, "DATETIME",
                "2026-10-25T15:30:00.123456Z"))).expectStatus(200), dueAt)).isEqualTo("2026-10-25T15:30:00.123456Z");
        assertThat(valueOf(TaskApi.get(world.viewer1(), task), dueAt)).isEqualTo("2026-10-25T15:30:00.123456Z");
        for (String rejected : List.of("2026-10-25T15:30:00.1234567Z", "2026-10-25T15:30:00+09:00",
                "2026-10-25 15:30:00Z", "2026-10-25T15:30:00z")) {
            ApiResponse response = setValues(world.pmember1(), task, List.of(value(dueAt, "DATETIME", rejected)))
                    .expectProblem(400, "VALIDATION_FAILED");
            assertThat(response.<List<String>>json("$.fieldErrors[*].field")).containsExactly("customFieldValues." + dueAt);
            assertThat(response.<List<String>>json("$.fieldErrors[*].code")).containsExactly("INVALID_FORMAT");
        }
        assertThat(valueOf(TaskApi.get(world.viewer1(), task), dueAt)).isEqualTo("2026-10-25T15:30:00.123456Z");
    }

    // ── 오류 경계 (AC-167·AC-168·AC-172, TS-05·TS-13, D-060) ───────────────────────────────

    /**
     * AC-168: (a) 유형 불일치 422 {@code CUSTOM_FIELD_TYPE_MISMATCH}(fieldKey 경로) (b)·(d) 값 형식 400 — 접근 확인 전이라 제출한
     * fieldId 경로(D-060) (c) 다른 선택 필드의 옵션 422 {@code CUSTOM_FIELD_OPTION_INVALID} (e) 비구성원 USER 422
     * {@code CUSTOM_FIELD_VALUE_INVALID}. 모두 저장 값·version 변화 없음.
     */
    @Test
    @Tag("AC-168")
    void typeOptionAndMemberViolationsAreRejectedWithTheirCodesAndPaths() {
        ProjectWorld world = ProjectWorld.create(api, "cvbound");
        RegisteredUser manager = world.manager1();
        String n = createField(manager, world.p1(), "points", "NUMBER");
        ApiResponse s = createSelectField(manager, world.p1(), "stage", "SINGLE_SELECT", List.of("기획", "개발"));
        ApiResponse s2 = createSelectField(manager, world.p1(), "other_stage", "SINGLE_SELECT", List.of("o9"));
        ApiResponse m = createSelectField(manager, world.p1(), "labels", "MULTI_SELECT", List.of("o1", "o2"));
        String u = createField(manager, world.p1(), "reviewer", "USER");
        String task = createTask(world.pmember1(), world.p1(), "경계", Map.of("customFieldValues",
                List.of(value(n, "NUMBER", 1)))).json("$.id");
        String before = TaskApi.get(world.pmember1(), task).body();

        assertProblem(setValues(world.pmember1(), task, List.of(value(n, "TEXT", "abc"))), 422,
                "CUSTOM_FIELD_TYPE_MISMATCH", "customFieldValues.points");
        assertProblem(setValues(world.pmember1(), task, List.of(value(n, "NUMBER", "abc"))), 400,
                "VALIDATION_FAILED", "customFieldValues." + n);
        assertProblem(setValues(world.pmember1(), task, List.of(value(s.json("$.id"), "SINGLE_SELECT",
                optionIds(s2).getFirst()))), 422, "CUSTOM_FIELD_OPTION_INVALID", "customFieldValues.stage");
        assertProblem(setValues(world.pmember1(), task, List.of(value(m.json("$.id"), "MULTI_SELECT",
                optionIds(m).getFirst()))), 400, "VALIDATION_FAILED", "customFieldValues." + m.json("$.id"));
        assertProblem(setValues(world.pmember1(), task, List.of(value(u, "USER", world.wsmember2().id().toString()))),
                422, "CUSTOM_FIELD_VALUE_INVALID", "customFieldValues.reviewer");
        // 존재하지 않는 옵션도 같은 422
        assertProblem(setValues(world.pmember1(), task, List.of(value(s.json("$.id"), "SINGLE_SELECT",
                UUID.randomUUID().toString()))), 422, "CUSTOM_FIELD_OPTION_INVALID", "customFieldValues.stage");
        assertThat(TaskApi.get(world.pmember1(), task).body()).as("변화 없음").isEqualTo(before);
    }

    /** AC-172: 길이·범위·개수·중복은 400 — 위치는 제출한 fieldId(D-060), 변화 없음. */
    @Test
    @Tag("AC-172")
    void lengthRangeCountAndDuplicatesAreFormatErrors() {
        ProjectWorld world = ProjectWorld.create(api, "cvlen");
        String text = createField(world.manager1(), world.p1(), "memo", "TEXT");
        String number = createField(world.manager1(), world.p1(), "points", "NUMBER");
        ApiResponse multi = createSelectField(world.manager1(), world.p1(), "labels", "MULTI_SELECT",
                IntStream.range(0, 51).mapToObj(i -> "옵션" + i).toList());
        String multiId = multi.json("$.id");
        List<String> options = optionIds(multi);
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "길이");

        assertFormat(setValues(world.pmember1(), task, List.of(value(text, "TEXT", "가".repeat(5_001)))), text,
                "TOO_LONG");
        assertFormat(patchRaw(world.pmember1(), task, "[{\"fieldId\":\"" + number
                + "\",\"fieldType\":\"NUMBER\",\"value\":1e40}]"), number, "OUT_OF_RANGE");
        assertFormat(setValues(world.pmember1(), task, List.of(value(multiId, "MULTI_SELECT", options))), multiId,
                "TOO_LONG");
        assertFormat(setValues(world.pmember1(), task, List.of(value(multiId, "MULTI_SELECT",
                List.of(options.get(0), options.get(0))))), multiId, "DUPLICATE");
        assertFormat(setValues(world.pmember1(), task, List.of(value(text, "TEXT", "a"), value(text, "TEXT", "b"))),
                text, "DUPLICATE");
        // 경계 안쪽은 통과: 5,000자·50개
        setValues(world.pmember1(), task, List.of(value(text, "TEXT", "가".repeat(5_000)),
                value(multiId, "MULTI_SELECT", options.subList(0, 50)))).expectStatus(200);
        assertThat(rowCount("task_field_multi_option_values", UUID.fromString(task))).isEqualTo(50);
    }

    /**
     * AC-167 (TS-05): 다른 프로젝트(같은 워크스페이스·다른 워크스페이스)의 필드와 존재하지 않는 UUID → 모두 422
     * {@code CUSTOM_FIELD_NOT_IN_PROJECT}, 같은 본문 구조, 위치는 제출한 fieldId 그대로 — 응답 어디에도 그 필드의 키·이름이 없다.
     * 생성·수정 모두, 값 행 없음.
     */
    @Test
    @Tag("AC-167")
    void fieldsOfOtherProjectsAreIndistinguishableFromUnknownIds() {
        ProjectWorld world = ProjectWorld.create(api, "cvforeign");
        String p2 = ProjectWorld.createProject(world.manager1(), world.w1(), "다른 프로젝트");
        String f2 = createField(world.manager1(), p2, "secret_budget", "NUMBER",
                Map.of("name", "기밀 예산")).json("$.id");
        String outsiderProject = ProjectWorld.createProject(world.outsider(), world.w2(), "외부");
        String f3 = createField(world.outsider(), outsiderProject, "outside_key", "NUMBER",
                Map.of("name", "외부 필드")).json("$.id");
        String unknown = UUID.randomUUID().toString();
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "남의 필드");

        List<Map<String, Object>> shapes = new ArrayList<>();
        for (String fieldId : List.of(f2, f3, unknown)) {
            ApiResponse created = world.pmember1().browser().post(tasksPath(world.p1()), Map.of("title", "생성",
                    "customFieldValues", List.of(value(fieldId, "NUMBER", 5))));
            ApiResponse updated = setValues(world.pmember1(), task, List.of(value(fieldId, "NUMBER", 5)));
            for (ApiResponse response : List.of(created, updated)) {
                assertProblem(response, 422, "CUSTOM_FIELD_NOT_IN_PROJECT", "customFieldValues." + fieldId);
                assertThat(response.body()).doesNotContain("secret_budget", "기밀 예산", "outside_key", "외부 필드");
                Map<String, Object> shape = response.problemWithoutTraceAndInstance();
                shape.put("fieldErrors", ((List<?>) shape.get("fieldErrors")).size());
                shapes.add(shape);
            }
        }
        assertThat(shapes).as("세 경우의 본문 구조가 같다").allSatisfy(shape -> assertThat(shape).isEqualTo(shapes.getFirst()));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM task_field_number_values WHERE project_id = :p")
                .param("p", world.p1Id()).query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM tasks WHERE project_id = :p").param("p", world.p1Id())
                .query(Long.class).single()).as("생성 거부도 전체 롤백").isEqualTo(1);
    }

    /**
     * 보관된 이 프로젝트 필드에 값 쓰기 → 422 {@code CUSTOM_FIELD_NOT_IN_PROJECT}(원칙 ④ — D-049) — 이 프로젝트의 필드라 위치는
     * fieldKey(D-060). 보관된 옵션을 <b>새로</b> 고르면 422 {@code CUSTOM_FIELD_OPTION_INVALID}(AC-165), 보관 전에 저장된 그 옵션
     * 값은 그대로 보이고, 그 Task 가 이미 가진 보관된 옵션을 다시 보내는 것은 새 선택이 아니라 막지 않는다(폼이 바뀌지 않은 값을 다시
     * 보내도 저장이 막히지 않게 — 계약 "보관된 옵션은 새로 선택할 수 없고 이미 저장된 값은 유지").
     */
    @Test
    @Tag("AC-165")
    void archivedFieldsAndOptionsCannotReceiveNewValues() {
        ProjectWorld world = ProjectWorld.create(api, "cvarch");
        String budget = createField(world.manager1(), world.p1(), "budget", "NUMBER");
        ApiResponse stage = createSelectField(world.manager1(), world.p1(), "stage", "SINGLE_SELECT",
                List.of("기획", "개발", "출시"));
        String stageId = stage.json("$.id");
        String develop = optionIds(stage).get(1);
        ApiResponse tags = createSelectField(world.manager1(), world.p1(), "tags", "MULTI_SELECT",
                List.of("a", "b", "c"));
        String tagsId = tags.json("$.id");
        List<String> tagOptions = optionIds(tags);
        String t1 = createTask(world.pmember1(), world.p1(), "T1", Map.of("customFieldValues",
                List.of(value(stageId, "SINGLE_SELECT", develop),
                        value(tagsId, "MULTI_SELECT", List.of(tagOptions.get(0)))))).json("$.id");
        CustomFieldApi.archiveField(world.manager1(), world.p1(), budget).expectStatus(200);
        CustomFieldApi.archiveOption(world.manager1(), world.p1(), stageId, develop).expectStatus(200);
        CustomFieldApi.archiveOption(world.manager1(), world.p1(), tagsId, tagOptions.get(0)).expectStatus(200);
        CustomFieldApi.archiveOption(world.manager1(), world.p1(), tagsId, tagOptions.get(1)).expectStatus(200);

        assertProblem(setValues(world.pmember1(), t1, List.of(value(budget, "NUMBER", 100))), 422,
                "CUSTOM_FIELD_NOT_IN_PROJECT", "customFieldValues.budget");
        assertProblem(world.pmember1().browser().post(tasksPath(world.p1()), Map.of("title", "T2",
                "customFieldValues", List.of(value(stageId, "SINGLE_SELECT", develop)))), 422,
                "CUSTOM_FIELD_OPTION_INVALID", "customFieldValues.stage");
        assertThat(valueOf(TaskApi.get(world.viewer1(), t1), stageId)).as("보관된 옵션의 기존 값은 표시용으로 남는다")
                .isEqualTo(develop);
        // 이미 가진 보관된 옵션을 다시 보냄 — 변경 없음(200, version 그대로)
        assertThat(setValues(world.pmember1(), t1, List.of(value(stageId, "SINGLE_SELECT", develop),
                value(tagsId, "MULTI_SELECT", List.of(tagOptions.get(0))))).expectStatus(200)
                .<Integer>json("$.version")).isZero();
        // 가진 보관 옵션 a 는 두고 활성 c 를 더하는 것은 된다, 가지지 않은 보관 옵션 b 를 더하는 것은 새 선택이라 거부
        setValues(world.pmember1(), t1, List.of(value(tagsId, "MULTI_SELECT", List.of(tagOptions.get(0),
                tagOptions.get(2))))).expectStatus(200);
        assertProblem(setValues(world.pmember1(), t1, List.of(value(tagsId, "MULTI_SELECT",
                List.of(tagOptions.get(0), tagOptions.get(1))))), 422, "CUSTOM_FIELD_OPTION_INVALID",
                "customFieldValues.tags");
        assertThat(valueOf(TaskApi.get(world.viewer1(), t1), tagsId)).as("활성 옵션 먼저 → 보관된 옵션")
                .isEqualTo(List.of(tagOptions.get(2), tagOptions.get(0)));
    }

    /** USER 값 = 프로젝트의 명시적 구성원(역할 무관 — VIEWER 도), 암묵적 MANAGER·같은 워크스페이스 비구성원·외부인은 422. */
    @Test
    void userValuesMustBeExplicitProjectMembersOfAnyRole() {
        ProjectWorld world = ProjectWorld.create(api, "cvuser");
        String reviewer = createField(world.manager1(), world.p1(), "reviewer", "USER");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "검토");
        ApiResponse viewer = setValues(world.pmember1(), task,
                List.of(value(reviewer, "USER", world.viewer1().id().toString()))).expectStatus(200);
        assertThat(values(viewer).getFirst()).containsEntry("user",
                Map.of("id", world.viewer1().id().toString(), "displayName", world.viewer1().displayName()));
        for (RegisteredUser notMember : List.of(world.owner1(), world.admin1(), world.wsmember2(), world.outsider())) {
            assertProblem(setValues(world.pmember1(), task, List.of(value(reviewer, "USER", notMember.id().toString()))),
                    422, "CUSTOM_FIELD_VALUE_INVALID", "customFieldValues.reviewer");
        }
        assertThat(valueOf(TaskApi.get(world.pmember1(), task), reviewer)).isEqualTo(world.viewer1().id().toString());
    }

    /**
     * D-060 보완: {@code fieldId} 가 UUID 형식이 아니면 가리킬 필드가 없는 경우와 같이 배열 경로 {@code customFieldValues[<i>].fieldId}
     * + {@code INVALID_FORMAT} 한 건(제출 문자열 {@code "abc"} 는 유효한 fieldKey 모양이라 {@code customFieldValues.<값>} 경로로 쓰면
     * 키 경로와 구별되지 않는다). {@code fieldId} 없음은 {@code REQUIRED}, 알 수 없는 속성은 {@code UNKNOWN_FIELD}(D-057).
     */
    @Test
    void malformedOrMissingFieldIdsPointAtTheArrayElement() {
        ProjectWorld world = ProjectWorld.create(api, "cvfid");
        String text = createField(world.manager1(), world.p1(), "abc", "TEXT");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "형식");
        for (String raw : List.of("\"abc\"", "\"1-2-3-4-5\"", "123", "\"" + text.toUpperCase() + "x\"")) {
            ApiResponse response = patchRaw(world.pmember1(), task, "[{\"fieldId\":\"" + text
                    + "\",\"fieldType\":\"TEXT\",\"value\":\"ok\"},{\"fieldId\":" + raw
                    + ",\"fieldType\":\"TEXT\",\"value\":\"x\"}]").expectProblem(400, "VALIDATION_FAILED");
            assertThat(response.<List<String>>json("$.fieldErrors[*].field")).as(raw)
                    .containsExactly("customFieldValues[1].fieldId");
            assertThat(response.<List<String>>json("$.fieldErrors[*].code")).containsExactly("INVALID_FORMAT");
            assertThat(response.body()).doesNotContain("customFieldValues.abc");
        }
        ApiResponse missing = setValues(world.pmember1(), task, List.of(Map.of("fieldType", "TEXT", "value", "x")))
                .expectProblem(400, "VALIDATION_FAILED");
        assertThat(missing.<List<String>>json("$.fieldErrors[*].field")).containsExactly("customFieldValues[0].fieldId");
        assertThat(missing.<List<String>>json("$.fieldErrors[*].code")).containsExactly("REQUIRED");
        ApiResponse unknown = setValues(world.pmember1(), task, List.of(Map.of("fieldId", text, "fieldType", "TEXT",
                "value", "x", "fieldKey", "abc"))).expectProblem(400, "VALIDATION_FAILED");
        assertThat(unknown.<List<String>>json("$.fieldErrors[*].field"))
                .containsExactly("customFieldValues[0].fieldKey");
        assertThat(unknown.<List<String>>json("$.fieldErrors[*].code")).containsExactly("UNKNOWN_FIELD");
        assertThat(CustomFieldApi.values(TaskApi.get(world.pmember1(), task))).isEmpty();
    }

    // ── 필수 (AC-170·AC-171, TS-06) ────────────────────────────────────────────────

    /**
     * AC-170: 활성 필수 필드 없이 생성·null 로 생성 → 422 {@code CUSTOM_FIELD_REQUIRED}, 위치는 fieldKey, Task 미생성. 보관된 필수 필드는
     * 필수가 아니다.
     */
    @Test
    @Tag("TS-06")
    @Tag("AC-170")
    void creatingWithoutActiveRequiredFieldsIsRejected() {
        ProjectWorld world = ProjectWorld.create(api, "cvreq");
        ApiResponse severity = createField(world.manager1(), world.p1(), "severity", "SINGLE_SELECT",
                Map.of("required", true, "options", List.of(Map.of("label", "높음"))));
        String severityId = severity.json("$.id");
        String legacy = createField(world.manager1(), world.p1(), "legacy", "TEXT", Map.of("required", true))
                .json("$.id");
        CustomFieldApi.archiveField(world.manager1(), world.p1(), legacy).expectStatus(200);

        assertProblem(world.pmember1().browser().post(tasksPath(world.p1()), Map.of("title", "필수 없음")), 422,
                "CUSTOM_FIELD_REQUIRED", "customFieldValues.severity");
        ApiResponse nulled = world.pmember1().browser().post(tasksPath(world.p1()), Map.of("title", "null",
                "customFieldValues", List.of(value(severityId, "SINGLE_SELECT", null))));
        assertProblem(nulled, 422, "CUSTOM_FIELD_REQUIRED", "customFieldValues.severity");
        assertThat(nulled.<List<String>>json("$.fieldErrors[*].code")).containsExactly("REQUIRED");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM tasks WHERE project_id = :p").param("p", world.p1Id())
                .query(Long.class).single()).isZero();
        createTask(world.pmember1(), world.p1(), "필수 있음", Map.of("customFieldValues",
                List.of(value(severityId, "SINGLE_SELECT", optionIds(severity).getFirst()))));
    }

    /**
     * AC-171: 필드가 나중에 필수가 된 기존 Task — (a) 값을 건드리지 않는 수정은 200 (b) 다른 필드 값만 보낸 수정은 422(제출 후 상태에
     * 필수 값 없음) (c) 필수 값을 보낸 수정은 200 (d) 필수 값을 null 로 → 422. 빈 배열도 "보냄"이라 검사한다.
     */
    @Test
    @Tag("TS-06")
    @Tag("AC-171")
    void updatesAreCheckedForRequiredFieldsOnlyWhenTheySubmitValues() {
        ProjectWorld world = ProjectWorld.create(api, "cvreq2");
        String points = createField(world.manager1(), world.p1(), "story_points", "NUMBER");
        String t1 = TaskApi.createTask(world.pmember1(), world.p1(), "T1");
        String severity = createField(world.manager1(), world.p1(), "severity", "TEXT", Map.of("required", true))
                .json("$.id");

        TaskApi.patch(world.pmember1(), t1, Map.of("title", "제목만")).expectStatus(200);
        assertProblem(setValues(world.pmember1(), t1, List.of(value(points, "NUMBER", 3))), 422,
                "CUSTOM_FIELD_REQUIRED", "customFieldValues.severity");
        assertProblem(setValues(world.pmember1(), t1, List.of()), 422, "CUSTOM_FIELD_REQUIRED",
                "customFieldValues.severity");
        setValues(world.pmember1(), t1, List.of(value(severity, "TEXT", "높음"), value(points, "NUMBER", 3)))
                .expectStatus(200);
        assertProblem(setValues(world.pmember1(), t1, List.of(value(severity, "TEXT", null))), 422,
                "CUSTOM_FIELD_REQUIRED", "customFieldValues.severity");
        assertThat(valueOf(TaskApi.get(world.pmember1(), t1), severity)).isEqualTo("높음");
        // 필수가 아닌 필드의 null 은 값 삭제
        setValues(world.pmember1(), t1, List.of(value(points, "NUMBER", null))).expectStatus(200);
        assertThat(rowCount("task_field_number_values", UUID.fromString(t1))).isZero();
    }

    // ── 병합·같은 값·활동 이력 ───────────────────────────────────────────────────────

    /**
     * 요청은 보낸 필드만 바꾼다(README §9), 같은 값은 변경이 아니다(version·활동 이력 그대로 — D-055), 바뀐 값마다 활동 이력
     * {@code UPDATED}/{@code CUSTOM_FIELD} + 스냅샷 {@code {fieldKey,name,fieldType,value,display}}(ADR-004 §6). MULTI_SELECT 교체는
     * 빠진 옵션 행만 지우고 더해진 옵션 행만 넣는다.
     */
    @Test
    void updatesMergeSkipUnchangedValuesAndRecordSnapshots() throws Exception {
        Fields f = eightTypes("cvmerge");
        RegisteredUser member = f.world().pmember1();
        String task = createTask(member, f.world().p1(), "병합", Map.of("customFieldValues", List.of(
                value(f.text(), "TEXT", "처음"),
                value(f.single(), "SINGLE_SELECT", f.singleOptions().getFirst()),
                value(f.multi(), "MULTI_SELECT", List.of(f.multiOptions().get(0), f.multiOptions().get(1))))))
                .json("$.id");
        assertThat(activities(task)).as("생성은 CREATED 하나뿐").isEmpty();

        ApiResponse changed = setValues(member, task, List.of(
                value(f.single(), "SINGLE_SELECT", f.singleOptions().get(2)),
                value(f.multi(), "MULTI_SELECT", List.of(f.multiOptions().get(2), f.multiOptions().get(1))),
                value(f.user(), "USER", f.world().viewer1().id().toString()),
                value(f.number(), "NUMBER", new BigDecimal("-0.000000001")))).expectStatus(200);
        assertThat(changed.<Integer>json("$.version")).isEqualTo(1);
        assertThat(valueOf(changed, f.text())).as("보내지 않은 필드는 그대로").isEqualTo("처음");
        assertThat(valueOf(changed, f.multi())).isEqualTo(List.of(f.multiOptions().get(1), f.multiOptions().get(2)));

        List<Map<String, Object>> rows = activities(task);
        assertThat(rows).hasSize(4).allSatisfy(row -> {
            assertThat(row.get("type")).isEqualTo("UPDATED");
            assertThat(row.get("field")).isEqualTo("CUSTOM_FIELD");
            assertThat(row.get("cause")).isEqualTo("USER");
            assertThat(row.get("actor_id").toString()).isEqualTo(member.id().toString());
        });
        Map<String, JsonNode> byField = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            byField.put(row.get("custom_field_id").toString(), EXACT.readTree("{\"old\":" + row.get("old_value")
                    + ",\"new\":" + row.get("new_value") + "}"));
        }
        JsonNode single = byField.get(f.single());
        assertThat(single.get("old").get("display").stringValue()).isEqualTo("가");
        assertThat(single.get("new").get("display").stringValue()).isEqualTo("다");
        assertThat(single.get("new").get("fieldKey").stringValue()).isEqualTo("t_single");
        assertThat(single.get("new").get("name").stringValue()).isEqualTo("t_single 이름");
        assertThat(single.get("new").get("fieldType").stringValue()).isEqualTo("SINGLE_SELECT");
        assertThat(byField.get(f.multi()).get("new").get("display").stringValue()).isEqualTo("나, 다");
        assertThat(byField.get(f.user()).get("old").isNull()).isTrue();
        assertThat(byField.get(f.user()).get("new").get("display").stringValue())
                .isEqualTo(f.world().viewer1().displayName());
        String numberRow = rows.stream().filter(row -> row.get("custom_field_id").toString().equals(f.number()))
                .findFirst().orElseThrow().get("new_value").toString();
        assertThat(numberRow).as("NUMBER 스냅샷도 지수 표기 없이").contains("-0.000000001").doesNotContain("E-");

        // 같은 값 재제출 → 변경 없음(version 1 유지, 활동 이력 증가 없음)
        ApiResponse same = setValues(member, task, List.of(value(f.text(), "TEXT", "처음"),
                value(f.multi(), "MULTI_SELECT", List.of(f.multiOptions().get(1), f.multiOptions().get(2))),
                value(f.number(), "NUMBER", new BigDecimal("-0.0000000010")))).expectStatus(200);
        assertThat(same.<Integer>json("$.version")).isEqualTo(1);
        assertThat(activities(task)).hasSize(4);
        assertThat(jdbc.sql("SELECT option_id FROM task_field_multi_option_values WHERE task_id = :t ORDER BY option_id")
                .param("t", UUID.fromString(task)).query(UUID.class).list())
                .containsExactlyInAnyOrder(UUID.fromString(f.multiOptions().get(1)), UUID.fromString(f.multiOptions().get(2)));
    }

    // ── 보관 ↔ 복원 값 보존 (Phase 4 게이트, AC-166·AC-174) ──────────────────────────────

    /**
     * 필드 보관 → 값 행은 그대로(SQL), Task 상세·목록 응답에서 숨는다 → 복원 → 같은 값이 다시 보인다(AC-166·AC-174, Phase 4 게이트).
     * 보관 중에는 필수로 보지 않고(새 Task 생성 201), 보관된 필드에 값을 쓰면 422.
     */
    @Test
    @Tag("AC-166")
    @Tag("AC-174")
    void archivingHidesValuesWithoutLosingThemAndRestoringShowsThemAgain() {
        ProjectWorld world = ProjectWorld.create(api, "cvkeep");
        String budget = createField(world.manager1(), world.p1(), "budget", "NUMBER", Map.of("required", true))
                .json("$.id");
        String note = createField(world.manager1(), world.p1(), "note", "TEXT");
        String t1 = createTask(world.pmember1(), world.p1(), "T1", Map.of("customFieldValues",
                List.of(value(budget, "NUMBER", 100), value(note, "TEXT", "메모")))).json("$.id");
        TaskApi.archive(world.pmember1(), t1).expectStatus(200);

        CustomFieldApi.archiveField(world.manager1(), world.p1(), budget).expectStatus(200);
        assertThat(CustomFieldApi.values(TaskApi.get(world.viewer1(), t1))).extracting(item -> item.get("fieldKey"))
                .containsExactly("note");
        assertThat(listItem(world, t1, true)).extracting(item -> item.get("fieldKey")).containsExactly("note");
        assertThat(rowCount("task_field_number_values", UUID.fromString(t1))).as("값 행은 보존").isEqualTo(1);
        String t2 = TaskApi.createTask(world.pmember1(), world.p1(), "보관된 필수 필드는 필수가 아니다");
        assertProblem(setValues(world.pmember1(), t2, List.of(value(budget, "NUMBER", 1))), 422,
                "CUSTOM_FIELD_NOT_IN_PROJECT", "customFieldValues.budget");

        CustomFieldApi.restoreField(world.manager1(), world.p1(), budget).expectStatus(200);
        assertThat(valueOf(TaskApi.get(world.viewer1(), t1), budget)).isEqualTo(100);
        assertThat(listItem(world, t1, true)).extracting(item -> item.get("fieldKey")).containsExactly("note", "budget");
        assertThat(valueOf(TaskApi.get(world.viewer1(), t2), budget)).as("값이 없던 Task 는 여전히 값 없음").isNull();
        // 복원한 필수 필드는 값을 제출하는 수정부터 다시 검사한다
        assertProblem(setValues(world.pmember1(), t2, List.of(value(note, "TEXT", "x"))), 422, "CUSTOM_FIELD_REQUIRED",
                "customFieldValues.budget");
        TaskApi.patch(world.pmember1(), t2, Map.of("title", "제목만은 된다")).expectStatus(200);
    }

    /** 보관된 Task 의 값 쓰기는 409 {@code TASK_ARCHIVED}(D-018) — 값은 그대로. */
    @Test
    void archivedTasksAreReadOnlyForValues() {
        ProjectWorld world = ProjectWorld.create(api, "cvtarch");
        String note = createField(world.manager1(), world.p1(), "note", "TEXT");
        String t1 = createTask(world.pmember1(), world.p1(), "T1", Map.of("customFieldValues",
                List.of(value(note, "TEXT", "메모")))).json("$.id");
        TaskApi.archive(world.pmember1(), t1).expectStatus(200);
        setValues(world.pmember1(), t1, List.of(value(note, "TEXT", "바꿈"))).expectProblem(409, "TASK_ARCHIVED");
        assertThat(valueOf(TaskApi.get(world.pmember1(), t1), note)).isEqualTo("메모");
    }

    /**
     * 값 쓰기와 활동 이력은 한 트랜잭션(E-17·NFR-162): 활동 이력 INSERT 를 실패시키면 500(내부 정보 없음)이고 값 행·version 이 그대로다.
     */
    @Test
    void valueWritesRollBackWithTheirActivity() {
        ProjectWorld world = ProjectWorld.create(api, "cvatomic");
        String note = createField(world.manager1(), world.p1(), "note", "TEXT");
        String t1 = createTask(world.pmember1(), world.p1(), "T1", Map.of("customFieldValues",
                List.of(value(note, "TEXT", "원래")))).json("$.id");
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "task_activities",
                "NEW.task_id = '" + t1 + "' AND NEW.field = 'CUSTOM_FIELD'")) {
            trigger.assertConcealedFailure(setValues(world.pmember1(), t1, List.of(value(note, "TEXT", "바뀜"))));
        }
        assertThat(valueOf(TaskApi.get(world.pmember1(), t1), note)).isEqualTo("원래");
        assertThat(TaskApi.version(world.pmember1(), t1)).isZero();
        assertThat(jdbc.sql("SELECT text_value FROM task_field_text_values WHERE task_id = :t")
                .param("t", UUID.fromString(t1)).query(String.class).single()).isEqualTo("원래");
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private static ApiResponse patchRaw(RegisteredUser actor, String taskId, String valuesJson) {
        return actor.browser().patch(taskPath(taskId), "{\"version\":" + TaskApi.version(actor, taskId)
                + ",\"customFieldValues\":" + valuesJson + "}");
    }

    /**
     * 상태·코드·위치(D-060)를 단언한다. 사용자 정의 필드 422 의 {@code fieldErrors[].code}(D-060 보완 2): {@code CUSTOM_FIELD_REQUIRED}
     * 는 {@code REQUIRED}, {@code CUSTOM_FIELD_NOT_IN_PROJECT}·{@code TYPE_MISMATCH}·{@code OPTION_INVALID}·{@code VALUE_INVALID} 는
     * {@code INVALID_VALUE}. 400 의 코드는 {@link #assertFormat} 이 따로 본다.
     */
    private static void assertProblem(ApiResponse response, int status, String code, String field) {
        response.expectProblem(status, code);
        assertThat(response.<List<String>>json("$.fieldErrors[*].field")).as(response.body()).containsExactly(field);
        if (status == 422) {
            assertThat(response.<List<String>>json("$.fieldErrors[*].code")).as(response.body())
                    .containsExactly(code.equals("CUSTOM_FIELD_REQUIRED") ? "REQUIRED" : "INVALID_VALUE");
        }
    }

    private static void assertFormat(ApiResponse response, String fieldId, String fieldErrorCode) {
        assertProblem(response, 400, "VALIDATION_FAILED", "customFieldValues." + fieldId);
        assertThat(response.<List<String>>json("$.fieldErrors[*].code")).containsExactly(fieldErrorCode);
    }

    private int rowCount(String table, UUID taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM " + table + " WHERE task_id = :t").param("t", taskId).query(Long.class)
                .single().intValue();
    }

    private List<Map<String, Object>> activities(String taskId) {
        return jdbc.sql("""
                SELECT type, field, custom_field_id, cause, actor_id, old_value, new_value FROM task_activities
                 WHERE task_id = :t AND field = 'CUSTOM_FIELD' ORDER BY id
                """).param("t", UUID.fromString(taskId)).query().listOfRows();
    }

    /** 목록({@code archived} 필터)에서 그 Task 의 {@code customFieldValues}. */
    private static List<Map<String, Object>> listItem(ProjectWorld world, String taskId, boolean archived) {
        List<Map<String, Object>> items = world.viewer1().browser()
                .get(tasksPath(world.p1()) + "?archived=" + archived).expectStatus(200).json("$.items");
        Map<String, Object> item = items.stream().filter(candidate -> taskId.equals(candidate.get("id"))).findFirst()
                .orElseThrow(() -> new AssertionError("목록에 없다: " + taskId));
        return (List<Map<String, Object>>) item.get("customFieldValues");
    }
}
