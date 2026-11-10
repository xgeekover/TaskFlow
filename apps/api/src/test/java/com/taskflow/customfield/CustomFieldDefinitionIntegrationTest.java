package com.taskflow.customfield;

import static com.taskflow.support.api.CustomFieldApi.createField;
import static com.taskflow.support.api.CustomFieldApi.createSelectField;
import static com.taskflow.support.api.CustomFieldApi.fieldPath;
import static com.taskflow.support.api.CustomFieldApi.fieldVersion;
import static com.taskflow.support.api.CustomFieldApi.fieldsPath;
import static com.taskflow.support.api.CustomFieldApi.optionIds;
import static com.taskflow.support.api.CustomFieldApi.optionPath;
import static com.taskflow.support.api.CustomFieldApi.optionsPath;
import static com.taskflow.support.api.ProjectWorld.projectVersion;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.CustomFieldApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.ArrayList;
import java.util.HashMap;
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

/**
 * 사용자 정의 필드 정의·옵션 관리 (계약 customfield 8개 오퍼레이션, AC-161~AC-166·AC-174, TS-09·TS-12·TS-13 의 정의 부분, D-021·
 * D-021a·D-048 A-16·A-23·D-049). 권한 매트릭스는 {@code security.CustomFieldAccessSecurityTest}, 값은
 * {@link CustomFieldValueIntegrationTest}.
 */
class CustomFieldDefinitionIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    // ── 생성 ─────────────────────────────────────────────────────────────────────

    /**
     * AC-161: 201, {@code version=0}, 목록에 포함. 기본값 — {@code required=false}, 끝 위치, 유형별 설정(TEXT {@code multiline=false},
     * NUMBER {@code decimalPlaces=null}, 그 밖에는 둘 다 null), 선택형이 아니면 {@code options=[]}. 이름은 앞뒤 공백을 지운다.
     */
    @Test
    @Tag("AC-161")
    void createsFieldsWithDefaults() {
        ProjectWorld world = ProjectWorld.create(api, "cfcreate");
        ApiResponse points = world.manager1().browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "story_points",
                "name", "  스토리 포인트  ", "fieldType", "NUMBER", "required", false)).expectStatus(201);
        assertThat(points.jsonMap()).containsEntry("fieldKey", "story_points").containsEntry("name", "스토리 포인트")
                .containsEntry("fieldType", "NUMBER").containsEntry("required", false).containsEntry("position", 0)
                .containsEntry("archived", false).containsEntry("archivedAt", null).containsEntry("version", 0)
                .containsEntry("options", List.of()).containsEntry("projectId", world.p1());
        assertThat(points.<Map<String, Object>>json("$.settings")).isEqualTo(nullSettings());
        ApiResponse memo = createField(world.manager1(), world.p1(), "memo", "TEXT", Map.of());
        assertThat(memo.<Map<String, Object>>json("$.settings")).isEqualTo(settings(false, null));
        assertThat(memo.<Integer>json("$.position")).isEqualTo(1);
        ApiResponse when = createField(world.manager1(), world.p1(), "when", "DATE", Map.of());
        assertThat(when.<Map<String, Object>>json("$.settings")).isEqualTo(nullSettings());

        List<Map<String, Object>> items = world.viewer1().browser().get(fieldsPath(world.p1())).expectStatus(200)
                .json("$.items");
        assertThat(items).extracting(item -> item.get("fieldKey")).containsExactly("story_points", "memo", "when");
        // 설정·옵션을 함께 만든다(처음 옵션은 나열 순서, 각자의 position 이 있으면 그 자리)
        ApiResponse stage = world.manager1().browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "stage",
                "name", "단계", "fieldType", "SINGLE_SELECT", "options", List.of(Map.of("label", "기획"),
                        Map.of("label", "개발", "color", "#00AA11"), Map.of("label", "검토", "position", 0))))
                .expectStatus(201);
        assertThat(stage.<List<String>>json("$.options[*].label")).containsExactly("검토", "기획", "개발");
        assertThat(stage.<List<Integer>>json("$.options[*].position")).containsExactly(0, 1, 2);
        assertThat(stage.<List<String>>json("$.options[*].color")).containsExactly(null, null, "#00AA11");
        ApiResponse text = world.manager1().browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "long_note",
                "name", "긴 메모", "fieldType", "TEXT", "settings", Map.of("multiline", true))).expectStatus(201);
        assertThat(text.<Map<String, Object>>json("$.settings")).isEqualTo(settings(true, null));
        ApiResponse money = world.manager1().browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "cost",
                "name", "비용", "fieldType", "NUMBER", "settings", Map.of("decimalPlaces", 2))).expectStatus(201);
        assertThat(money.<Map<String, Object>>json("$.settings")).isEqualTo(settings(null, 2));
    }

    /**
     * AC-162: {@code fieldKey} 형식 위반 400(field {@code fieldKey}) — 대문자·하이픈, 한 글자, 51자. 같은 프로젝트의 키(보관된 필드
     * 포함) 409 {@code CUSTOM_FIELD_KEY_DUPLICATE}({@code fieldErrors[].field = fieldKey}). 다른 프로젝트는 201(프로젝트별 유일).
     */
    @Test
    @Tag("AC-162")
    void fieldKeysAreValidatedAndUniqueIncludingArchived() {
        ProjectWorld world = ProjectWorld.create(api, "cfkey");
        createField(world.manager1(), world.p1(), "story_points", "NUMBER");
        String legacy = createField(world.manager1(), world.p1(), "legacy_code", "TEXT");
        CustomFieldApi.archiveField(world.manager1(), world.p1(), legacy).expectStatus(200);
        for (String key : List.of("Story-Points", "a", "a".repeat(51), "1abc", "ab cd")) {
            ApiResponse response = world.manager1().browser().post(fieldsPath(world.p1()), Map.of("fieldKey", key,
                    "name", "x", "fieldType", "TEXT")).expectProblem(400, "VALIDATION_FAILED");
            assertThat(response.<List<String>>json("$.fieldErrors[*].field")).as(key).containsExactly("fieldKey");
            assertThat(response.<List<String>>json("$.fieldErrors[*].code")).containsExactly("INVALID_FORMAT");
        }
        createField(world.manager1(), world.p1(), "a".repeat(50), "TEXT");
        for (String key : List.of("story_points", "legacy_code")) {
            ApiResponse response = world.manager1().browser().post(fieldsPath(world.p1()), Map.of("fieldKey", key,
                    "name", "x", "fieldType", "BOOLEAN")).expectProblem(409, "CUSTOM_FIELD_KEY_DUPLICATE");
            assertThat(response.<List<String>>json("$.fieldErrors[*].field")).containsExactly("fieldKey");
            assertThat(response.<List<String>>json("$.fieldErrors[*].code")).containsExactly("DUPLICATE");
        }
        String p2 = ProjectWorld.createProject(world.manager1(), world.w1(), "P2");
        createField(world.manager1(), p2, "story_points", "NUMBER");
    }

    /** AC-163·L-07: 활성 50개면 51번째 422 {@code LIMIT_EXCEEDED}(보관된 필드는 세지 않는다), 하나를 보관하면 다시 201. */
    @Test
    @Tag("AC-163")
    void activeFieldsAreLimitedToFifty() {
        ProjectWorld world = ProjectWorld.create(api, "cflimit");
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            String archived = createField(world.manager1(), world.p1(), "old_" + i, "TEXT");
            CustomFieldApi.archiveField(world.manager1(), world.p1(), archived).expectStatus(200);
        }
        for (int i = 0; i < 50; i++) {
            ids.add(createField(world.manager1(), world.p1(), "field_" + i, i % 2 == 0 ? "TEXT" : "NUMBER"));
        }
        world.manager1().browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "field_50", "name", "51번째",
                "fieldType", "TEXT")).expectProblem(422, "LIMIT_EXCEEDED");
        // 50개일 때 보관된 필드 복원도 422
        String archived = jdbc.sql("SELECT id FROM custom_field_definitions WHERE project_id = :p AND field_key = 'old_0'")
                .param("p", world.p1Id()).query(UUID.class).single().toString();
        CustomFieldApi.restoreField(world.manager1(), world.p1(), archived).expectProblem(422, "LIMIT_EXCEEDED");
        CustomFieldApi.archiveField(world.manager1(), world.p1(), ids.getFirst()).expectStatus(200);
        createField(world.manager1(), world.p1(), "field_50", "TEXT");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM custom_field_definitions WHERE project_id = :p AND archived_at IS NULL")
                .param("p", world.p1Id()).query(Long.class).single()).isEqualTo(50);
    }

    /**
     * 생성 요청 안의 유형 ↔ 설정·옵션 조합은 400(D-048 A-16 ① — 프로젝트 접근 확인 전): 선택형이 아닌 유형의 옵션(field
     * {@code options}), 유형에 없는 설정 키({@code settings.<키>}, {@code INVALID_VALUE}). 그 밖의 스키마 위반도 400.
     */
    @Test
    void creationRejectsSchemaAndCombinationViolations() {
        ProjectWorld world = ProjectWorld.create(api, "cfcombo");
        RegisteredUser manager = world.manager1();
        assertField(manager.browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "memo", "name", "메모",
                "fieldType", "TEXT", "options", List.of(Map.of("label", "x")))), "options", "INVALID_VALUE");
        assertField(manager.browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "num", "name", "숫자",
                "fieldType", "NUMBER", "settings", Map.of("multiline", true))), "settings.multiline", "INVALID_VALUE");
        assertField(manager.browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "memo", "name", "메모",
                "fieldType", "TEXT", "settings", Map.of("decimalPlaces", 1))), "settings.decimalPlaces",
                "INVALID_VALUE");
        assertField(manager.browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "flag", "name", "플래그",
                "fieldType", "BOOLEAN", "settings", Map.of("multiline", false))), "settings.multiline",
                "INVALID_VALUE");
        assertField(manager.browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "num", "name", "숫자",
                "fieldType", "NUMBER", "settings", Map.of("decimalPlaces", 10))), "settings.decimalPlaces",
                "OUT_OF_RANGE");
        assertField(manager.browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "num", "name", "숫자",
                "fieldType", "NUMBER", "settings", Map.of("precision", 1))), "settings.precision", "UNKNOWN_FIELD");
        Map<String, Object> nullMultiline = new HashMap<>();
        nullMultiline.put("multiline", null);
        assertField(manager.browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "memo", "name", "메모",
                "fieldType", "TEXT", "settings", nullMultiline)), "settings.multiline", "REQUIRED");
        assertField(manager.browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "memo", "name", "메모",
                "fieldType", "COLOR")), "fieldType", "INVALID_VALUE");
        assertField(manager.browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "memo", "name", "　",
                "fieldType", "TEXT")), "name", "REQUIRED");
        assertField(manager.browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "memo", "name", "가".repeat(101),
                "fieldType", "TEXT")), "name", "TOO_LONG");
        assertField(manager.browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "memo", "fieldType", "TEXT")),
                "name", "REQUIRED");
        assertField(manager.browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "memo", "name", "메모",
                "fieldType", "TEXT", "position", -1)), "position", "OUT_OF_RANGE");
        assertField(manager.browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "memo", "name", "메모",
                "fieldType", "TEXT", "archived", true)), "archived", "UNKNOWN_FIELD");
        assertField(manager.browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "sel", "name", "선택",
                "fieldType", "SINGLE_SELECT", "options", List.of(Map.of("label", " ")))), "options[0].label", "REQUIRED");
        assertField(manager.browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "sel", "name", "선택",
                "fieldType", "SINGLE_SELECT", "options", List.of(Map.of("label", "a", "color", "red")))),
                "options[0].color", "INVALID_FORMAT");
        assertField(manager.browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "sel", "name", "선택",
                "fieldType", "SINGLE_SELECT", "options", IntStream.range(0, 101).mapToObj(i -> Map.of("label", "o" + i))
                        .toList())), "options", "TOO_LONG");
        // 빈 옵션 목록은 어느 유형이든 "옵션 없음"
        createField(manager, world.p1(), "memo", "TEXT", Map.of("options", List.of()));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM custom_field_definitions WHERE project_id = :p")
                .param("p", world.p1Id()).query(Long.class).single()).isEqualTo(1);
    }

    // ── 수정 ─────────────────────────────────────────────────────────────────────

    /**
     * AC-164: {@code fieldType}·{@code fieldKey} 를 보내면 400 {@code UNKNOWN_FIELD}(유형·키 그대로), {@code name}·{@code required}
     * 는 200(version +1), 저장된 유형에 없는 설정 키는 422 {@code CUSTOM_FIELD_TYPE_MISMATCH}({@code settings.<키>}). 같은 값은 변경이
     * 아니다(version 그대로 — D-055). {@code version} 만 보내면 400(객체 전체 — field null).
     */
    @Test
    @Tag("AC-164")
    void updatesChangeOnlyMutableAttributes() {
        ProjectWorld world = ProjectWorld.create(api, "cfupdate");
        String points = createField(world.manager1(), world.p1(), "story_points", "NUMBER");
        String path = fieldPath(points);
        assertField(world.manager1().browser().patch(path, Map.of("version", 0, "fieldType", "TEXT")), "fieldType",
                "UNKNOWN_FIELD");
        assertField(world.manager1().browser().patch(path, Map.of("version", 0, "fieldKey", "points")), "fieldKey",
                "UNKNOWN_FIELD");
        assertField(world.manager1().browser().patch(path, Map.of("version", 0)), null, "REQUIRED");
        ApiResponse renamed = world.manager1().browser().patch(path, Map.of("version", 0, "name", "포인트",
                "required", true)).expectStatus(200);
        assertThat(renamed.jsonMap()).containsEntry("name", "포인트").containsEntry("required", true)
                .containsEntry("version", 1).containsEntry("fieldKey", "story_points").containsEntry("fieldType", "NUMBER");
        ApiResponse wrongKey = world.manager1().browser().patch(path, Map.of("version", 1, "settings",
                Map.of("multiline", true))).expectProblem(422, "CUSTOM_FIELD_TYPE_MISMATCH");
        assertThat(wrongKey.<List<String>>json("$.fieldErrors[*].field")).containsExactly("settings.multiline");
        assertThat(wrongKey.<List<String>>json("$.fieldErrors[*].code")).containsExactly("INVALID_VALUE");
        assertThat(world.manager1().browser().patch(path, Map.of("version", 1, "name", "포인트", "required", true))
                .expectStatus(200).<Integer>json("$.version")).as("같은 값").isEqualTo(1);
        // 설정은 보낸 키만 바뀐다(병합), decimalPlaces 의 null 은 "입력값 그대로"
        assertThat(world.manager1().browser().patch(path, Map.of("version", 1, "settings", Map.of("decimalPlaces", 3)))
                .expectStatus(200).<Map<String, Object>>json("$.settings")).isEqualTo(settings(null, 3));
        Map<String, Object> clear = new HashMap<>();
        clear.put("decimalPlaces", null);
        assertThat(world.manager1().browser().patch(path, Map.of("version", 2, "settings", clear)).expectStatus(200)
                .<Map<String, Object>>json("$.settings")).isEqualTo(nullSettings());
        // 오래된 version → 409 + currentVersion
        ApiResponse stale = world.manager1().browser().patch(path, Map.of("version", 1, "name", "다른 이름"))
                .expectProblem(409, "VERSION_CONFLICT");
        assertThat(stale.<Integer>json("$.currentVersion")).isEqualTo(3);
        assertThat(CustomFieldApi.field(world.manager1(), world.p1(), points)).containsEntry("name", "포인트");
        // TEXT 의 multiline 은 true/false 로만
        String memo = createField(world.manager1(), world.p1(), "memo", "TEXT");
        assertThat(world.manager1().browser().patch(fieldPath(memo), Map.of("version", 0, "settings",
                Map.of("multiline", true))).expectStatus(200).<Map<String, Object>>json("$.settings"))
                .isEqualTo(settings(true, null));
    }

    /**
     * 위치는 활성 형제 사이의 목표 위치 — 서버가 형제를 빈틈 없이 다시 매기고 형제의 {@code version} 은 그대로다(README §5). 넘치는
     * 목표는 끝. 보관하면 남은 활성 필드를 다시 매기고, 복원한 필드는 끝으로 간다.
     */
    @Test
    void positionsAreTargetIndexesAmongActiveSiblings() {
        ProjectWorld world = ProjectWorld.create(api, "cfpos");
        String a = createField(world.manager1(), world.p1(), "f_a", "TEXT");
        String b = createField(world.manager1(), world.p1(), "f_b", "TEXT");
        String c = createField(world.manager1(), world.p1(), "f_c", "TEXT");
        CustomFieldApi.patchField(world.manager1(), world.p1(), c, Map.of("position", 0)).expectStatus(200);
        assertOrder(world, Map.of("f_c", 0, "f_a", 1, "f_b", 2));
        assertThat(fieldVersion(world.manager1(), world.p1(), a)).as("형제 version 그대로").isZero();
        assertThat(fieldVersion(world.manager1(), world.p1(), c)).isEqualTo(1);
        createField(world.manager1(), world.p1(), "f_d", "TEXT", Map.of("position", 1));
        assertOrder(world, Map.of("f_c", 0, "f_d", 1, "f_a", 2, "f_b", 3));
        CustomFieldApi.patchField(world.manager1(), world.p1(), c, Map.of("position", 99)).expectStatus(200);
        assertOrder(world, Map.of("f_d", 0, "f_a", 1, "f_b", 2, "f_c", 3));
        CustomFieldApi.archiveField(world.manager1(), world.p1(), a).expectStatus(200);
        assertOrder(world, Map.of("f_d", 0, "f_b", 1, "f_c", 2));
        CustomFieldApi.restoreField(world.manager1(), world.p1(), a).expectStatus(200);
        assertOrder(world, Map.of("f_d", 0, "f_b", 1, "f_c", 2, "f_a", 3));
        assertThat(fieldVersion(world.manager1(), world.p1(), b)).isZero();
    }

    // ── 보관·복원 ─────────────────────────────────────────────────────────────────

    /**
     * AC-166: 보관 200 + 감사 로그 1행({@code CUSTOM_FIELD_ARCHIVED}), 이미 보관이면 version 을 보지 않고 200(멱등 — 감사 없음).
     * 보관된 필드의 수정 409 {@code CUSTOM_FIELD_ARCHIVED}, 옵션 추가·수정·보관 모두 409(옵션을 담은 필드가 보관됨), 변화 없음.
     * AC-174: 복원 200(같은 키·유형), 보관되지 않은 필드의 복원은 멱등 200. 목록 기본은 활성만, {@code includeArchived} 면 보관 포함.
     */
    @Test
    @Tag("AC-166")
    @Tag("AC-174")
    void archivingIsIdempotentAuditedAndFreezesTheFieldAndItsOptions() {
        ProjectWorld world = ProjectWorld.create(api, "cfarch");
        ApiResponse oldStage = createSelectField(world.manager1(), world.p1(), "old_stage", "SINGLE_SELECT",
                List.of("o1"));
        String field = oldStage.json("$.id");
        String o1 = optionIds(oldStage).getFirst();
        ApiResponse archived = world.manager1().browser().post(fieldPath(field) + "/archive", Map.of("version", 0))
                .expectStatus(200);
        assertThat(archived.jsonMap()).containsEntry("archived", true).containsEntry("version", 1);
        assertThat(archived.<String>json("$.archivedAt")).isNotNull();
        assertThat(world.manager1().browser().post(fieldPath(field) + "/archive", Map.of("version", 0))
                .expectStatus(200).<Integer>json("$.version")).as("멱등 — version 검사 없음").isEqualTo(1);
        assertThat(auditRows(field)).as("감사 1행").isEqualTo(1);

        world.manager1().browser().patch(fieldPath(field), Map.of("version", 1, "name", "새 이름"))
                .expectProblem(409, "CUSTOM_FIELD_ARCHIVED");
        world.manager1().browser().post(optionsPath(field), Map.of("label", "o2"))
                .expectProblem(409, "CUSTOM_FIELD_ARCHIVED");
        world.manager1().browser().patch(optionPath(o1), Map.of("version", 0, "label", "새 라벨"))
                .expectProblem(409, "CUSTOM_FIELD_ARCHIVED");
        world.manager1().browser().post(optionPath(o1) + "/archive", Map.of("version", 0))
                .expectProblem(409, "CUSTOM_FIELD_ARCHIVED");
        Map<String, Object> stored = CustomFieldApi.field(world.manager1(), world.p1(), field);
        assertThat(stored).containsEntry("name", "old_stage 이름").containsEntry("version", 1);
        assertThat((List<?>) stored.get("options")).hasSize(1);

        assertThat(world.viewer1().browser().get(fieldsPath(world.p1())).expectStatus(200)
                .<List<Object>>json("$.items")).as("기본 목록은 활성만").isEmpty();
        ApiResponse restored = world.manager1().browser().post(fieldPath(field) + "/restore", Map.of("version", 1))
                .expectStatus(200);
        assertThat(restored.jsonMap()).containsEntry("archived", false).containsEntry("archivedAt", null)
                .containsEntry("version", 2).containsEntry("fieldKey", "old_stage")
                .containsEntry("fieldType", "SINGLE_SELECT");
        assertThat(world.manager1().browser().post(fieldPath(field) + "/restore", Map.of("version", 0))
                .expectStatus(200).<Integer>json("$.version")).as("멱등").isEqualTo(2);
        assertThat(auditRows(field)).as("복원은 감사 대상이 아니다(명세 §2.5)").isEqualTo(1);
        world.manager1().browser().post(fieldPath(field) + "/archive", Map.of("version", 0))
                .expectProblem(409, "VERSION_CONFLICT");
    }

    /** 목록 순서: 활성 먼저 → position → id, 옵션도 같은 규칙이고 보관된 옵션도 들어 있다(기존 값 표시용 — D-021). */
    @Test
    void listsActiveFirstAndIncludesArchivedOptions() {
        ProjectWorld world = ProjectWorld.create(api, "cflist");
        ApiResponse stage = createSelectField(world.manager1(), world.p1(), "stage", "SINGLE_SELECT",
                List.of("가", "나", "다"));
        String gone = createField(world.manager1(), world.p1(), "gone", "TEXT");
        createField(world.manager1(), world.p1(), "kept", "TEXT");
        CustomFieldApi.archiveField(world.manager1(), world.p1(), gone).expectStatus(200);
        CustomFieldApi.archiveOption(world.manager1(), world.p1(), stage.json("$.id"), optionIds(stage).getFirst())
                .expectStatus(200);
        List<Map<String, Object>> all = CustomFieldApi.listAll(world.viewer1(), world.p1());
        assertThat(all).extracting(item -> item.get("fieldKey")).containsExactly("stage", "kept", "gone");
        List<Map<String, Object>> options = (List<Map<String, Object>>) all.getFirst().get("options");
        assertThat(options).extracting(option -> option.get("label")).containsExactly("나", "다", "가");
        assertThat(options).extracting(option -> option.get("archived")).containsExactly(false, false, true);
        assertThat(options).extracting(option -> option.get("position")).as("남은 활성 옵션은 다시 매긴다")
                .containsExactly(0, 1, 0);
        world.viewer1().browser().get(fieldsPath(world.p1()) + "?includeArchived=maybe")
                .expectProblem(400, "VALIDATION_FAILED");
    }

    // ── 옵션 ──────────────────────────────────────────────────────────────────────

    /**
     * 옵션 추가(목표 위치·끝)·수정(라벨·색·위치 — 보관된 옵션도 라벨·색은 고칠 수 있다)·보관(멱등). 선택형이 아닌 필드에 옵션 추가는 422
     * {@code CUSTOM_FIELD_TYPE_MISMATCH}. 필드의 {@code version} 은 옵션 변경으로 바뀌지 않는다. 오래된 version 은 409.
     */
    @Test
    @Tag("AC-165")
    void optionsAreAddedEditedOrderedAndArchived() {
        ProjectWorld world = ProjectWorld.create(api, "cfopt");
        ApiResponse stage = createSelectField(world.manager1(), world.p1(), "stage", "SINGLE_SELECT",
                List.of("기획", "개발", "출시"));
        String field = stage.json("$.id");
        List<String> ids = optionIds(stage);
        ApiResponse added = world.manager1().browser().post(CustomFieldApi.optionsPath(field), Map.of("label", "검토",
                "color", "#abcdef", "position", 1)).expectStatus(201);
        assertThat(added.jsonMap()).containsEntry("label", "검토").containsEntry("color", "#abcdef")
                .containsEntry("position", 1).containsEntry("archived", false).containsEntry("version", 0)
                .containsEntry("fieldId", field);
        assertThat(labels(world, field)).containsExactly("기획", "검토", "개발", "출시");
        // 순서 변경(AC-165): 출시를 맨 앞으로 — 형제 version 그대로
        world.manager1().browser().patch(optionPath(ids.get(2)), Map.of("version", 0, "position", 0)).expectStatus(200);
        assertThat(labels(world, field)).containsExactly("출시", "기획", "검토", "개발");
        assertThat(CustomFieldApi.optionVersion(world.manager1(), world.p1(), field, ids.get(0))).isZero();
        // 색 지우기(null)·같은 값
        Map<String, Object> noColor = new HashMap<>();
        noColor.put("version", 0);
        noColor.put("color", null);
        assertThat(world.manager1().browser().patch(optionPath(added.json("$.id")), noColor).expectStatus(200)
                .jsonMap()).containsEntry("color", null).containsEntry("version", 1);
        assertThat(world.manager1().browser().patch(optionPath(ids.get(0)), Map.of("version", 0, "label", "기획"))
                .expectStatus(200).<Integer>json("$.version")).isZero();
        // 보관 — 멱등, 남은 활성 옵션을 다시 매김, 보관된 옵션도 라벨·색 수정 가능
        CustomFieldApi.archiveOption(world.manager1(), world.p1(), field, ids.get(1)).expectStatus(200);
        assertThat(world.manager1().browser().post(optionPath(ids.get(1)) + "/archive", Map.of("version", 0))
                .expectStatus(200).<Boolean>json("$.archived")).isTrue();
        assertThat(world.manager1().browser().patch(optionPath(ids.get(1)), Map.of("version", 1, "label", "개발(구)",
                "color", "#123456")).expectStatus(200).jsonMap()).containsEntry("label", "개발(구)")
                .containsEntry("archived", true);
        assertThat(labels(world, field)).containsExactly("출시", "기획", "검토", "개발(구)");
        world.manager1().browser().patch(optionPath(ids.get(0)), Map.of("version", 5, "label", "x"))
                .expectProblem(409, "VERSION_CONFLICT");
        world.manager1().browser().patch(optionPath(ids.get(0)), Map.of("version", 0))
                .expectProblem(400, "VALIDATION_FAILED");
        assertThat(fieldVersion(world.manager1(), world.p1(), field)).as("필드 version 은 옵션 변경과 무관").isZero();

        String text = createField(world.manager1(), world.p1(), "memo", "TEXT");
        world.manager1().browser().post(CustomFieldApi.optionsPath(text), Map.of("label", "x"))
                .expectProblem(422, "CUSTOM_FIELD_TYPE_MISMATCH");
    }

    /** L-08: 필드당 활성 옵션 100 — 101번째 422 {@code LIMIT_EXCEEDED}, 하나를 보관하면 다시 201(보관된 옵션은 세지 않는다). */
    @Test
    void activeOptionsAreLimitedToOneHundred() {
        ProjectWorld world = ProjectWorld.create(api, "cfoptlimit");
        ApiResponse field = createSelectField(world.manager1(), world.p1(), "big", "MULTI_SELECT",
                IntStream.range(0, 100).mapToObj(i -> "옵션 " + i).toList());
        String fieldId = field.json("$.id");
        world.manager1().browser().post(CustomFieldApi.optionsPath(fieldId), Map.of("label", "101"))
                .expectProblem(422, "LIMIT_EXCEEDED");
        CustomFieldApi.archiveOption(world.manager1(), world.p1(), fieldId, optionIds(field).getFirst())
                .expectStatus(200);
        CustomFieldApi.addOption(world.manager1(), fieldId, "101");
    }

    /** 보관된 프로젝트는 읽기 전용 — 정의·옵션 쓰기 모두 409 {@code PROJECT_ARCHIVED}(보관·복원의 멱등 경로도), 목록 조회는 된다. */
    @Test
    @Tag("AC-029")
    void archivedProjectsFreezeFieldManagement() {
        ProjectWorld world = ProjectWorld.create(api, "cfparch");
        ApiResponse stage = createSelectField(world.manager1(), world.p1(), "stage", "SINGLE_SELECT", List.of("가"));
        String field = stage.json("$.id");
        String option = optionIds(stage).getFirst();
        String archivedField = createField(world.manager1(), world.p1(), "gone", "TEXT");
        CustomFieldApi.archiveField(world.manager1(), world.p1(), archivedField).expectStatus(200);
        world.manager1().browser().post("/api/v1/projects/" + world.p1() + "/archive",
                Map.of("version", projectVersion(world.manager1(), world.p1()))).expectStatus(200);

        String code = "PROJECT_ARCHIVED";
        world.manager1().browser().post(fieldsPath(world.p1()), Map.of("fieldKey", "new_one", "name", "새",
                "fieldType", "TEXT")).expectProblem(409, code);
        world.manager1().browser().patch(fieldPath(field), Map.of("version", 0, "name", "x")).expectProblem(409, code);
        world.manager1().browser().post(fieldPath(field) + "/archive", Map.of("version", 0)).expectProblem(409, code);
        world.manager1().browser().post(fieldPath(field) + "/restore", Map.of("version", 0)).expectProblem(409, code);
        world.manager1().browser().post(fieldPath(archivedField) + "/archive", Map.of("version", 1))
                .expectProblem(409, code);
        world.manager1().browser().post(fieldPath(archivedField) + "/restore", Map.of("version", 1))
                .expectProblem(409, code);
        world.manager1().browser().post(CustomFieldApi.optionsPath(field), Map.of("label", "나"))
                .expectProblem(409, code);
        world.manager1().browser().patch(optionPath(option), Map.of("version", 0, "label", "x"))
                .expectProblem(409, code);
        world.manager1().browser().post(optionPath(option) + "/archive", Map.of("version", 0)).expectProblem(409, code);
        assertThat(CustomFieldApi.listAll(world.viewer1(), world.p1())).hasSize(2);
        // 역할 403 이 보관 409 보다 먼저(README §2.2)
        world.pmember1().browser().patch(fieldPath(field), Map.of("version", 0, "name", "x"))
                .expectProblem(403, "ACCESS_DENIED");
    }

    /**
     * TS-09: {@code version} 을 받는 정의·옵션 쓰기 5개 모두 오래된 version 이면 409 {@code VERSION_CONFLICT} + 서버의
     * {@code currentVersion}, 아무것도 바뀌지 않는다(조용히 덮어쓰지 않는다 — D-009). {@code version} 누락은 400 {@code REQUIRED}.
     */
    @Test
    @Tag("TS-09")
    @Tag("AC-346")
    void staleVersionsAreRejectedByEveryVersionedWrite() {
        ProjectWorld world = ProjectWorld.create(api, "cfstale");
        ApiResponse stage = createSelectField(world.manager1(), world.p1(), "stage", "SINGLE_SELECT",
                List.of("가", "나"));
        String field = stage.json("$.id");
        String option = optionIds(stage).getFirst();
        world.manager1().browser().patch(fieldPath(field), Map.of("version", 0, "name", "단계")).expectStatus(200);
        world.manager1().browser().patch(optionPath(option), Map.of("version", 0, "label", "가가")).expectStatus(200);

        assertConflict(world.manager1().browser().patch(fieldPath(field), Map.of("version", 0, "required", true)), 1);
        assertConflict(world.manager1().browser().post(fieldPath(field) + "/archive", Map.of("version", 0)), 1);
        assertConflict(world.manager1().browser().patch(optionPath(option), Map.of("version", 0, "label", "x")), 1);
        assertConflict(world.manager1().browser().post(optionPath(option) + "/archive", Map.of("version", 0)), 1);
        world.manager1().browser().post(fieldPath(field) + "/archive", Map.of("version", 1)).expectStatus(200);
        assertConflict(world.manager1().browser().post(fieldPath(field) + "/restore", Map.of("version", 1)), 2);
        assertField(world.manager1().browser().post(fieldPath(field) + "/restore", Map.of()), "version", "REQUIRED");

        Map<String, Object> stored = CustomFieldApi.field(world.manager1(), world.p1(), field);
        assertThat(stored).containsEntry("name", "단계").containsEntry("required", false)
                .containsEntry("archived", true).containsEntry("version", 2);
        assertThat(CustomFieldApi.option(world.manager1(), world.p1(), field, option)).containsEntry("label", "가가")
                .containsEntry("archived", false).containsEntry("version", 1);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private static void assertConflict(ApiResponse response, int currentVersion) {
        response.expectProblem(409, "VERSION_CONFLICT");
        assertThat(response.<Integer>json("$.currentVersion")).as(response.body()).isEqualTo(currentVersion);
    }

    private static Map<String, Object> settings(Boolean multiline, Integer decimalPlaces) {
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("multiline", multiline);
        settings.put("decimalPlaces", decimalPlaces);
        return settings;
    }

    private static Map<String, Object> nullSettings() {
        return settings(null, null);
    }

    private static void assertField(ApiResponse response, String field, String code) {
        response.expectProblem(400, "VALIDATION_FAILED");
        assertThat(response.<List<String>>json("$.fieldErrors[*].field")).as(response.body()).containsExactly(field);
        assertThat(response.<List<String>>json("$.fieldErrors[*].code")).as(response.body()).containsExactly(code);
    }

    private void assertOrder(ProjectWorld world, Map<String, Integer> expected) {
        List<Map<String, Object>> items = world.viewer1().browser().get(fieldsPath(world.p1())).expectStatus(200)
                .json("$.items");
        Map<String, Integer> actual = new LinkedHashMap<>();
        items.forEach(item -> actual.put((String) item.get("fieldKey"), (Integer) item.get("position")));
        assertThat(actual).containsExactlyInAnyOrderEntriesOf(expected);
        assertThat(new ArrayList<>(actual.values())).as("목록은 position 순").isSorted();
    }

    private List<String> labels(ProjectWorld world, String fieldId) {
        List<Map<String, Object>> options = (List<Map<String, Object>>) CustomFieldApi.field(world.viewer1(),
                world.p1(), fieldId).get("options");
        return options.stream().map(option -> (String) option.get("label")).toList();
    }

    private long auditRows(String fieldId) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM audit_logs
                 WHERE event_type = 'CUSTOM_FIELD_ARCHIVED' AND target_type = 'CUSTOM_FIELD' AND target_id = :id
                """).param("id", UUID.fromString(fieldId)).query(Long.class).single();
    }
}
