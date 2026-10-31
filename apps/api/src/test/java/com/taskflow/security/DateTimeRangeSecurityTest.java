package com.taskflow.security;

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
 * D-063 P4-S-02 경계 — 날짜({@code DATE})·시각({@code DATETIME}) 입력은 <b>그대로 저장할 수 있는 값만</b> 받는다: 1000-01-01 ~
 * 9999-12-31, 시각은 {@code 9999-12-31T23:59:59.999999Z} 까지. 범위 밖은 400 {@code VALIDATION_FAILED}({@code OUT_OF_RANGE}),
 * 형식이 아니거나 실재하지 않는 시각은 {@code INVALID_FORMAT}. 위치는 Task·프로젝트 날짜가 그 속성({@code startDate}·{@code dueDate}),
 * 사용자 정의 필드 값이 {@code customFieldValues.<제출한 fieldId>}(D-060). 거부된 요청은 아무것도 저장하지 않고, 받은 값은 응답·DB 가
 * 제출한 값과 같다.
 *
 * <p>고치기 전 실측(P4-FIX-B1, 같은 입력): Task {@code startDate} {@code 0000-01-01}·{@code 0999-12-31} → 201 그대로 저장,
 * {@code -0001-01-01}·{@code +10000-01-01}·{@code 20261031}(에포크 일) → <b>500</b>(MariaDB 1292 Incorrect date value),
 * {@code 2026-10-31T10:00:00} → 201 시각을 버린 {@code 2026-10-31}, {@code [2026,10,31]} → 201, {@code []}·{@code ""}·{@code " "} → 201
 * null. 프로젝트 날짜도 같다. 사용자 정의 필드 DATETIME {@code 0000-01-01T00:00:00Z} → {@code 0001-01-01}, {@code 23:59:60} →
 * {@code 23:59:59}, {@code 24:00:00} → 다음 날, {@code 9999-12-31T24:00:00Z} → 500.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DateTimeRangeSecurityTest extends IntegrationTest {

    /** 날짜 속성에 보낼 JSON 원문 → 기대 코드(OUT_OF_RANGE = 형식은 맞지만 1000 년 이전). */
    private static final Map<String, String> REJECTED_DATES = rejectedDates();

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private SecurityWorld world;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "p4date");
    }

    @Test
    @Tag("TS-13")
    void taskDatesAcceptOnlyTheStorableRangeOnCreateAndUpdate() {
        String project = world.freshProject(world.uniqueName("Task 날짜"), false);
        SoftAssertions softly = new SoftAssertions();
        for (String property : List.of("startDate", "dueDate")) {
            for (Map.Entry<String, String> entry : REJECTED_DATES.entrySet()) {
                ApiResponse response = world.member.browser().perform(HttpMethod.POST, TaskApi.tasksPath(project),
                        "{\"title\":\"날짜\",\"" + property + "\":" + entry.getKey() + "}");
                expectRejected(softly, "createTask " + property + " " + entry.getKey(), response, property,
                        entry.getValue());
            }
        }
        softly.assertThat(taskCount(project)).as("거부된 생성은 Task 를 남기지 않는다").isZero();

        ApiResponse created = TaskApi.createTask(world.member, project, "경계",
                Map.of("startDate", "1000-01-01", "dueDate", "9999-12-31"));
        String task = created.json("$.id");
        softly.assertThat(created.<String>json("$.startDate")).isEqualTo("1000-01-01");
        softly.assertThat(created.<String>json("$.dueDate")).isEqualTo("9999-12-31");
        softly.assertThat(storedTaskDates(task)).containsExactly("1000-01-01", "9999-12-31");

        for (String property : List.of("startDate", "dueDate")) {
            for (Map.Entry<String, String> entry : REJECTED_DATES.entrySet()) {
                ApiResponse response = world.member.browser().perform(HttpMethod.PATCH, TaskApi.taskPath(task),
                        "{\"version\":0,\"" + property + "\":" + entry.getKey() + "}");
                expectRejected(softly, "updateTask " + property + " " + entry.getKey(), response, property,
                        entry.getValue());
            }
        }
        softly.assertThat(TaskApi.version(world.member, task)).as("거부된 수정은 Task 를 바꾸지 않는다").isZero();
        softly.assertThat(storedTaskDates(task)).containsExactly("1000-01-01", "9999-12-31");

        ApiResponse moved = TaskApi.patch(world.member, task, Map.of("startDate", "9999-12-31"));
        softly.assertThat(moved.status()).as(moved.body()).isEqualTo(200);
        softly.assertThat(storedTaskDates(task)).containsExactly("9999-12-31", "9999-12-31");
        softly.assertAll();
    }

    @Test
    @Tag("TS-13")
    void projectDatesFollowTheSameRule() {
        SoftAssertions softly = new SoftAssertions();
        for (String property : List.of("startDate", "dueDate")) {
            for (Map.Entry<String, String> entry : REJECTED_DATES.entrySet()) {
                ApiResponse response = world.manager.browser().perform(HttpMethod.POST, "/api/v1/projects",
                        "{\"workspaceId\":\"" + world.w1 + "\",\"name\":\"" + world.uniqueName("날짜 거부") + "\",\""
                                + property + "\":" + entry.getKey() + "}");
                expectRejected(softly, "createProject " + property + " " + entry.getKey(), response, property,
                        entry.getValue());
            }
        }
        softly.assertThat(jdbc.sql("SELECT COUNT(*) FROM projects WHERE workspace_id = :w AND name LIKE :n")
                .param("w", UUID.fromString(world.w1)).param("n", world.tag + " 날짜 거부%").query(Long.class).single())
                .as("거부된 생성은 프로젝트를 남기지 않는다").isZero();

        String project = ProjectWorld.createProject(world.manager, world.w1, world.uniqueName("날짜 경계"),
                Map.of("startDate", "1000-01-01", "dueDate", "9999-12-31")).json("$.id");
        softly.assertThat(storedProjectDates(project)).containsExactly("1000-01-01", "9999-12-31");
        for (String property : List.of("startDate", "dueDate")) {
            for (Map.Entry<String, String> entry : REJECTED_DATES.entrySet()) {
                ApiResponse response = world.manager.browser().perform(HttpMethod.PATCH, "/api/v1/projects/" + project,
                        "{\"version\":0,\"" + property + "\":" + entry.getKey() + "}");
                expectRejected(softly, "updateProject " + property + " " + entry.getKey(), response, property,
                        entry.getValue());
            }
        }
        softly.assertThat(ProjectWorld.projectVersion(world.manager, project)).isZero();
        softly.assertThat(storedProjectDates(project)).containsExactly("1000-01-01", "9999-12-31");
        softly.assertAll();
    }

    /**
     * 사용자 정의 필드 DATE·DATETIME — 경계는 받고 그대로 저장, 밖은 거부. D-048 A-19(소수 초 최대 6자리)와의 상호작용: 6자리 최댓값
     * {@code 9999-12-31T23:59:59.999999Z} 는 받고, 7자리는 범위 안이든 밖이든 형식 위반이 먼저다. 한 요청에 둘 다 틀리면 둘 다 알린다
     * (사용자 정의 필드 값은 앱이 모아서 판정 — D-060).
     */
    @Test
    @Tag("TS-13")
    void customFieldDateAndDateTimeValuesAcceptOnlyTheStorableRange() {
        String project = world.freshProject(world.uniqueName("값 날짜"), false);
        String day = CustomFieldApi.createField(world.manager, project, "due_day", "DATE");
        String at = CustomFieldApi.createField(world.manager, project, "due_at", "DATETIME");
        String task = TaskApi.createTask(world.member, project, "값 날짜 Task");
        Map<String, String> rejectedDays = Map.of("0999-12-31", "OUT_OF_RANGE", "0000-01-01", "OUT_OF_RANGE",
                "10000-01-01", "INVALID_FORMAT", "+10000-01-01", "INVALID_FORMAT");
        Map<String, String> rejectedTimes = new LinkedHashMap<>();
        rejectedTimes.put("0999-12-31T23:59:59.999999Z", "OUT_OF_RANGE");
        rejectedTimes.put("0000-01-01T00:00:00Z", "OUT_OF_RANGE");
        rejectedTimes.put("9999-12-31T23:59:59.9999999Z", "INVALID_FORMAT");
        rejectedTimes.put("0999-12-31T23:59:59.9999999Z", "INVALID_FORMAT");
        rejectedTimes.put("2026-12-31T23:59:60Z", "INVALID_FORMAT");
        rejectedTimes.put("2026-12-31T24:00:00Z", "INVALID_FORMAT");
        rejectedTimes.put("9999-12-31T24:00:00Z", "INVALID_FORMAT");
        rejectedTimes.put("10000-01-01T00:00:00Z", "INVALID_FORMAT");
        SoftAssertions softly = new SoftAssertions();
        for (boolean creating : List.of(true, false)) {
            for (Map.Entry<String, String> entry : rejectedDays.entrySet()) {
                ApiResponse response = writeValue(creating, project, task, value(day, "DATE", entry.getKey()));
                expectRejected(softly, (creating ? "생성" : "수정") + " DATE " + entry.getKey(), response,
                        "customFieldValues." + day, entry.getValue());
            }
            for (Map.Entry<String, String> entry : rejectedTimes.entrySet()) {
                ApiResponse response = writeValue(creating, project, task, value(at, "DATETIME", entry.getKey()));
                expectRejected(softly, (creating ? "생성" : "수정") + " DATETIME " + entry.getKey(), response,
                        "customFieldValues." + at, entry.getValue());
            }
        }
        ApiResponse both = setValues(world.member, task, List.of(value(day, "DATE", "0999-12-31"),
                value(at, "DATETIME", "2026-12-31T23:59:60Z")));
        softly.assertThat(both.status()).as(both.body()).isEqualTo(400);
        softly.assertThat(SecurityWorld.fieldErrorPaths(both)).as("둘 다 알린다")
                .containsExactlyInAnyOrder("customFieldValues." + day, "customFieldValues." + at);
        softly.assertThat(taskCount(project)).as("거부된 생성은 Task 를 남기지 않는다").isOne();
        softly.assertThat(TaskApi.version(world.member, task)).as("거부된 수정은 Task 를 바꾸지 않는다").isZero();
        softly.assertThat(valueRows(task)).as("거부된 값은 저장되지 않는다").isZero();

        for (List<String> accepted : List.of(List.of("1000-01-01", "1000-01-01T00:00:00Z"),
                List.of("9999-12-31", "9999-12-31T23:59:59.999999Z"))) {
            ApiResponse response = setValues(world.member, task, List.of(value(day, "DATE", accepted.get(0)),
                    value(at, "DATETIME", accepted.get(1))));
            softly.assertThat(response.status()).as(response.body()).isEqualTo(200);
            softly.assertThat(valueOf(response, day)).isEqualTo(accepted.get(0));
            softly.assertThat(valueOf(response, at)).isEqualTo(accepted.get(1));
            softly.assertThat(storedValues(task)).containsExactly(accepted.get(0),
                    accepted.get(1).replace('T', ' ').replace("Z", "").replaceFirst("(:\\d{2})$", "$1.000000"));
        }
        softly.assertAll();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private static Map<String, String> rejectedDates() {
        Map<String, String> dates = new LinkedHashMap<>();
        dates.put("\"0999-12-31\"", "OUT_OF_RANGE");
        dates.put("\"0000-01-01\"", "OUT_OF_RANGE");
        dates.put("\"10000-01-01\"", "INVALID_FORMAT");
        dates.put("\"+10000-01-01\"", "INVALID_FORMAT");
        dates.put("\"-0001-01-01\"", "INVALID_FORMAT");
        dates.put("\"2026-10-31T10:00:00\"", "INVALID_FORMAT");
        dates.put("20261031", "INVALID_FORMAT");
        dates.put("[2026,10,31]", "INVALID_FORMAT");
        dates.put("[]", "INVALID_FORMAT");
        dates.put("\" \"", "INVALID_FORMAT");
        return dates;
    }

    private static void expectRejected(SoftAssertions softly, String label, ApiResponse response, String field,
            String code) {
        softly.assertThat(response.status()).as("%s — %s", label, response.body()).isEqualTo(400);
        softly.assertThat(response.code()).as(label).isEqualTo("VALIDATION_FAILED");
        softly.assertThat(SecurityWorld.fieldErrorPaths(response)).as(label).containsExactly(field);
        softly.assertThat(SecurityWorld.fieldErrorCodes(response)).as(label).containsExactly(code);
        SecurityWorld.assertNoInternals(label, response);
    }

    private ApiResponse writeValue(boolean creating, String project, String task, Map<String, Object> input) {
        return creating
                ? world.member.browser().post(TaskApi.tasksPath(project), Map.of("title", "값",
                        "customFieldValues", List.of(input)))
                : setValues(world.member, task, List.of(input));
    }

    private long taskCount(String project) {
        return jdbc.sql("SELECT COUNT(*) FROM tasks WHERE project_id = :p").param("p", UUID.fromString(project))
                .query(Long.class).single();
    }

    private List<String> storedTaskDates(String task) {
        return jdbc.sql("SELECT CAST(start_date AS CHAR), CAST(due_date AS CHAR) FROM tasks WHERE id = :t")
                .param("t", UUID.fromString(task)).query((rs, n) -> List.of(rs.getString(1), rs.getString(2))).single();
    }

    private List<String> storedProjectDates(String project) {
        return jdbc.sql("SELECT CAST(start_date AS CHAR), CAST(due_date AS CHAR) FROM projects WHERE id = :p")
                .param("p", UUID.fromString(project)).query((rs, n) -> List.of(rs.getString(1), rs.getString(2)))
                .single();
    }

    /** 그 Task 의 DATE·DATETIME 값(DB 원문). */
    private List<String> storedValues(String task) {
        UUID id = UUID.fromString(task);
        return List.of(
                jdbc.sql("SELECT CAST(date_value AS CHAR) FROM task_field_date_values WHERE task_id = :t")
                        .param("t", id).query(String.class).single(),
                jdbc.sql("SELECT CAST(datetime_value AS CHAR) FROM task_field_datetime_values WHERE task_id = :t")
                        .param("t", id).query(String.class).single());
    }

    private long valueRows(String task) {
        UUID id = UUID.fromString(task);
        return jdbc.sql("SELECT (SELECT COUNT(*) FROM task_field_date_values WHERE task_id = :t)"
                + " + (SELECT COUNT(*) FROM task_field_datetime_values WHERE task_id = :t)").param("t", id)
                .query(Long.class).single();
    }
}
