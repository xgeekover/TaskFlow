package com.taskflow.task;

import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.dependency;
import static com.taskflow.support.api.TaskApi.schedulePath;
import static com.taskflow.task.TaskDependencyIntegrationTest.assertField;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/**
 * Task 일정 변경 (계약 {@code changeTaskSchedule} — 간트 이동·크기 조절, D-022·D-055·D-063·D-064, ADR-009 §3.3·§3.5, AC-102·AC-103·
 * AC-110·AC-112, 테스트 전략 §13.6 "일정"·TS-09·TS-12·M-11). {@code updateTask} 의 일정 변경과 같은 규칙·같은 코드 경로다. 두 날짜를 모두
 * 보낸다({@code null} = 비움).
 */
class TaskScheduleChangeIntegrationTest extends IntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    /**
     * AC-102: T1(10-26~10-30, version 0) → {@code {startDate:"2026-10-28", dueDate:"2026-11-01", version:0}} 200, version 1, 활동 이력
     * {@code START_DATE}·{@code DUE_DATE}(이전/이후 {@code YYYY-MM-DD}). 상세·리스트·타임라인 모두 같은 날짜(뷰 간 일관성).
     */
    @Test
    @Tag("AC-102")
    void changingTheScheduleMovesTheTaskEverywhere() {
        ProjectWorld world = ProjectWorld.create(api, "scmove");
        String t1 = createTask(world.pmember1(), world.p1(), "T1", Map.of("startDate", "2026-10-26",
                "dueDate", "2026-10-30")).json("$.id");

        ApiResponse moved = schedule(world.pmember1(), t1, "2026-10-28", "2026-11-01", 0).expectStatus(200);
        assertThat(moved.jsonMap()).containsEntry("startDate", "2026-10-28").containsEntry("dueDate", "2026-11-01")
                .containsEntry("version", 1);
        List<Map<String, Object>> updates = jdbc.sql("""
                SELECT field, cause, old_value, new_value FROM task_activities WHERE task_id = :t AND type = 'UPDATED'
                 ORDER BY id
                """).param("t", UUID.fromString(t1)).query().listOfRows();
        assertThat(updates).extracting(row -> row.get("field")).containsExactly("START_DATE", "DUE_DATE");
        assertThat(JSON.readTree(updates.get(0).get("old_value").toString()).asString()).isEqualTo("2026-10-26");
        assertThat(JSON.readTree(updates.get(0).get("new_value").toString()).asString()).isEqualTo("2026-10-28");
        assertThat(JSON.readTree(updates.get(1).get("new_value").toString()).asString()).isEqualTo("2026-11-01");

        assertThat(TaskApi.get(world.viewer1(), t1).jsonMap()).containsEntry("startDate", "2026-10-28")
                .containsEntry("dueDate", "2026-11-01");
        assertThat(world.viewer1().browser().get(TaskApi.tasksPath(world.p1())).expectStatus(200)
                .<List<String>>json("$.items[?(@.id == '" + t1 + "')].dueDate")).containsExactly("2026-11-01");
        assertThat(TaskApi.timeline(world.viewer1(), world.p1())
                .<List<String>>json("$.tasks[?(@.id == '" + t1 + "')].startDate")).containsExactly("2026-10-28");
    }

    /** {@code null} = 비움 — 한쪽만·둘 다. 같은 날 시작·마감은 된다. 같은 값이면 변경 없이 200({@code version} 유지 — D-055). */
    @Test
    void nullClearsADateAndTheSameScheduleIsANoOp() {
        ProjectWorld world = ProjectWorld.create(api, "scnull");
        RegisteredUser actor = world.pmember1();
        String t1 = createTask(actor, world.p1(), "T1", Map.of("startDate", "2026-10-26", "dueDate", "2026-10-30"))
                .json("$.id");

        assertThat(schedule(actor, t1, null, "2026-10-30", 0).expectStatus(200).jsonMap())
                .containsEntry("startDate", null).containsEntry("dueDate", "2026-10-30").containsEntry("version", 1);
        assertThat(schedule(actor, t1, null, null, 1).expectStatus(200).jsonMap()).containsEntry("startDate", null)
                .containsEntry("dueDate", null).containsEntry("version", 2);
        assertThat(schedule(actor, t1, "2026-11-11", "2026-11-11", 2).expectStatus(200).<Integer>json("$.version"))
                .isEqualTo(3);
        Map<String, Object> before = TaskApi.get(actor, t1).jsonMap();
        long updates = updateCount(t1);
        assertThat(schedule(actor, t1, "2026-11-11", "2026-11-11", 3).expectStatus(200).jsonMap()).isEqualTo(before);
        assertThat(updateCount(t1)).as("같은 값 — 이력 없음").isEqualTo(updates);
    }

    /** AC-103: 시작일 > 마감일 → 422 {@code INVALID_SCHEDULE}, 변화 없음(두 날짜를 모두 보낸 요청도 422 — 승인된 예외 E-3). */
    @Test
    @Tag("AC-103")
    void theStartMustNotBeAfterTheDue() {
        ProjectWorld world = ProjectWorld.create(api, "scinvalid");
        String t1 = createTask(world.pmember1(), world.p1(), "T1", Map.of("startDate", "2026-10-26",
                "dueDate", "2026-10-30")).json("$.id");
        Map<String, Object> before = TaskApi.get(world.pmember1(), t1).jsonMap();

        schedule(world.pmember1(), t1, "2026-11-05", "2026-11-01", 0).expectProblem(422, "INVALID_SCHEDULE");
        assertThat(TaskApi.get(world.pmember1(), t1).jsonMap()).isEqualTo(before);
    }

    /**
     * 세 속성 모두 필수 — 날짜를 <b>보내지 않으면</b> 400 {@code REQUIRED}(그 속성, 둘 다 빠지면 둘 다), {@code version} 도. 날짜는
     * D-063 범위(1000-01-01 ~ 9999-12-31)만: 범위 밖 {@code OUT_OF_RANGE}, 형식 위반(없는 날·시각이 붙은 날짜·5자리 연도)
     * {@code INVALID_FORMAT}. 알 수 없는 속성 {@code UNKNOWN_FIELD}. 경계값은 저장된다.
     */
    @Test
    void theRequestBodyIsStrictAndDatesStayInRange() {
        ProjectWorld world = ProjectWorld.create(api, "scbody");
        RegisteredUser actor = world.pmember1();
        String t1 = createTask(actor, world.p1(), "T1");
        String path = schedulePath(t1);

        assertField(actor.browser().patch(path, Map.of("version", 0, "dueDate", "2026-11-01")), "startDate",
                "REQUIRED");
        assertField(actor.browser().patch(path, Map.of("version", 0, "startDate", "2026-11-01")), "dueDate",
                "REQUIRED");
        ApiResponse neither = actor.browser().patch(path, Map.of("version", 0));
        assertField(neither, "startDate", "REQUIRED");
        assertField(neither, "dueDate", "REQUIRED");
        Map<String, Object> noVersion = new HashMap<>();
        noVersion.put("startDate", null);
        noVersion.put("dueDate", null);
        assertField(actor.browser().patch(path, noVersion), "version", "REQUIRED");
        assertField(schedule(actor, t1, "0999-12-31", null, 0), "startDate", "OUT_OF_RANGE");
        assertField(schedule(actor, t1, null, "10000-01-01", 0), "dueDate", "INVALID_FORMAT");
        assertField(schedule(actor, t1, "2026-02-30", null, 0), "startDate", "INVALID_FORMAT");
        assertField(schedule(actor, t1, "2026-10-31T10:00:00", null, 0), "startDate", "INVALID_FORMAT");
        Map<String, Object> extra = new HashMap<>(noVersion);
        extra.put("version", 0);
        extra.put("title", "x");
        assertField(actor.browser().patch(path, extra), "title", "UNKNOWN_FIELD");
        assertThat(TaskApi.version(actor, t1)).isZero();

        assertThat(schedule(actor, t1, "1000-01-01", "9999-12-31", 0).expectStatus(200).jsonMap())
                .containsEntry("startDate", "1000-01-01").containsEntry("dueDate", "9999-12-31");
    }

    /**
     * AC-110·D-022: 의존성과 어긋나는 일정(후행 시작 &lt; 선행 마감)도 막지 않는다 — 200, 날짜 그대로(자동 조정 없음), 타임라인 경고와
     * 의존성 목록의 {@code scheduleConflict} 로 보인다. 다시 풀면 경고가 사라진다.
     */
    @Test
    @Tag("AC-110")
    void schedulesThatContradictDependenciesAreSavedAndWarned() {
        ProjectWorld world = ProjectWorld.create(api, "scdep");
        RegisteredUser actor = world.pmember1();
        String a = createTask(actor, world.p1(), "선행 A", Map.of("startDate", "2026-10-26", "dueDate", "2026-11-10"))
                .json("$.id");
        String b = createTask(actor, world.p1(), "후행 B", Map.of("startDate", "2026-11-12", "dueDate", "2026-11-20"))
                .json("$.id");
        String ab = dependency(actor, a, b);
        assertThat(TaskApi.timeline(actor, world.p1()).<List<Object>>json("$.warnings")).isEmpty();

        schedule(actor, b, "2026-11-05", "2026-11-20", 0).expectStatus(200);
        assertThat(TaskApi.get(actor, a).<String>json("$.dueDate")).as("선행은 그대로").isEqualTo("2026-11-10");
        ApiResponse timeline = TaskApi.timeline(actor, world.p1());
        assertThat(timeline.<List<Map<String, Object>>>json("$.warnings")).singleElement().isEqualTo(Map.of(
                "type", "DEPENDENCY_SCHEDULE_CONFLICT", "dependencyId", ab, "predecessorTaskId", a,
                "successorTaskId", b));
        assertThat(TaskApi.dependencies(actor, b).<List<Boolean>>json("$.predecessors[*].scheduleConflict"))
                .containsExactly(true);

        schedule(actor, b, "2026-11-10", "2026-11-20", 1).expectStatus(200);
        assertThat(TaskApi.timeline(actor, world.p1()).<List<Object>>json("$.warnings")).as("같은 날은 경고 없음")
                .isEmpty();
    }

    /** TS-09: 오래된 {@code version} 409 + {@code currentVersion}. TS-12: 보관 Task 409, 보관 프로젝트 409 {@code PROJECT_ARCHIVED}. */
    @Test
    @Tag("TS-12")
    @Tag("AC-346")
    void staleVersionsAndArchivedTasksAreRejected() {
        ProjectWorld world = ProjectWorld.create(api, "scconflict");
        RegisteredUser actor = world.pmember1();
        String t1 = createTask(actor, world.p1(), "T1");
        String t2 = createTask(actor, world.p1(), "T2");
        TaskApi.patch(actor, t1, Map.of("priority", "HIGH")).expectStatus(200);

        assertThat(schedule(actor, t1, "2026-11-01", null, 0).expectProblem(409, "VERSION_CONFLICT")
                .<Integer>json("$.currentVersion")).isEqualTo(1);
        TaskApi.archive(actor, t1).expectStatus(200);
        schedule(actor, t1, "2026-11-01", null, 2).expectProblem(409, "TASK_ARCHIVED");
        long version = ProjectWorld.projectVersion(world.manager1(), world.p1());
        world.manager1().browser().post("/api/v1/projects/" + world.p1() + "/archive", Map.of("version", version))
                .expectStatus(200);
        schedule(actor, t2, "2026-11-01", null, 0).expectProblem(409, "PROJECT_ARCHIVED");
        assertThat(TaskApi.get(actor, t2).<String>json("$.startDate")).isNull();
    }

    /** AC-112·M-11: VIEWER 403(간트에서 핸들이 없고 API 를 직접 불러도), 비구성원·다른 워크스페이스 404, 세션 없음 401. */
    @Test
    @Tag("AC-112")
    @Tag("M-11")
    void onlyMembersAndAboveChangeTheSchedule() {
        ProjectWorld world = ProjectWorld.create(api, "scauth");
        String t1 = createTask(world.pmember1(), world.p1(), "T1");
        Map<String, Object> missing = schedule(world.wsmember2(), UUID.randomUUID().toString(), null, null, 0)
                .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();

        schedule(world.viewer1(), t1, "2026-11-01", null, 0).expectProblem(403, "ACCESS_DENIED");
        for (RegisteredUser stranger : List.of(world.wsmember2(), world.outsider())) {
            assertThat(schedule(stranger, t1, "2026-11-01", null, 0).expectProblem(404, "RESOURCE_NOT_FOUND")
                    .problemWithoutTraceAndInstance()).isEqualTo(missing);
        }
        Map<String, Object> body = new HashMap<>();
        body.put("version", 0);
        body.put("startDate", null);
        body.put("dueDate", null);
        api.anonymous().patch(schedulePath(t1), body).expectProblem(401, "AUTHENTICATION_REQUIRED");
        assertThat(TaskApi.version(world.pmember1(), t1)).isZero();
        schedule(world.manager1(), t1, "2026-11-01", null, 0).expectStatus(200);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /**
     * AC-383 (WBS-06 — D-129 Q1): 요약 Task(보관되지 않은 자식이 있음)의 {@code changeTaskSchedule} 은 422 {@code SCHEDULE_DERIVED} — 두
     * 날짜를 늘 보내므로 값이 지금과 같아도(집계된 값 그대로) 422, 비움(null)도 422. 거부는 변화 없음(version·날짜·활동). 판정 순서: 낡은
     * {@code version} 409 가 먼저이고, 일정 422 자리에서 {@code SCHEDULE_DERIVED} 가 {@code INVALID_SCHEDULE} 보다 먼저다. 자식이 모두
     * 보관되면 요약이 아니라 다시 바꿀 수 있다(마지막 값이 편집할 수 있는 날짜로 남는다).
     */
    @Test
    @Tag("AC-383")
    void aSummaryTasksScheduleIsDerivedSoChangingItIsRefusedEvenWithTheSameValues() {
        ProjectWorld world = ProjectWorld.create(api, "scderived");
        RegisteredUser actor = world.pmember1();
        String summary = createTask(actor, world.p1(), "요약");
        String child = createTask(actor, world.p1(), "자식", Map.of("parentTaskId", summary, "startDate", "2026-10-26",
                "dueDate", "2026-10-30")).json("$.id");
        Map<String, Object> before = TaskApi.get(actor, summary).jsonMap();
        assertThat(before).as("집계된 날짜").containsEntry("startDate", "2026-10-26").containsEntry("dueDate", "2026-10-30");
        long version = ((Number) before.get("version")).longValue();
        long activities = updateCount(summary);

        for (String[] dates : new String[][] {{"2026-10-26", "2026-10-30"}, {"2026-10-01", "2026-10-02"},
                {null, null}, {"2026-10-30", "2026-10-26"}}) {
            ApiResponse refused = schedule(actor, summary, dates[0], dates[1], version).expectStatus(422);
            assertThat(refused.code()).as("날짜 %s~%s", dates[0], dates[1]).isEqualTo("SCHEDULE_DERIVED");
        }
        assertThat(schedule(actor, summary, "2026-10-26", "2026-10-30", version - 1).expectStatus(409).code())
                .as("낡은 version 이 먼저").isEqualTo("VERSION_CONFLICT");
        assertThat(TaskApi.get(actor, summary).jsonMap()).as("거부는 변화 없음").containsEntry("version", (int) version)
                .containsEntry("startDate", "2026-10-26").containsEntry("dueDate", "2026-10-30");
        assertThat(updateCount(summary)).isEqualTo(activities);

        TaskApi.archive(actor, child).expectStatus(200);
        ApiResponse editable = schedule(actor, summary, "2026-11-02", "2026-11-03", TaskApi.version(actor, summary))
                .expectStatus(200);
        assertThat(editable.jsonMap()).as("자식이 모두 보관되면 잎 — 다시 바꿀 수 있다").containsEntry("startDate", "2026-11-02")
                .containsEntry("dueDate", "2026-11-03");
    }

    private static ApiResponse schedule(RegisteredUser actor, String taskId, String startDate, String dueDate,
            long version) {
        Map<String, Object> body = new HashMap<>();
        body.put("version", version);
        body.put("startDate", startDate);
        body.put("dueDate", dueDate);
        return actor.browser().patch(schedulePath(taskId), body);
    }

    private long updateCount(String taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE task_id = :t AND type = 'UPDATED'")
                .param("t", UUID.fromString(taskId)).query(Long.class).single();
    }
}
