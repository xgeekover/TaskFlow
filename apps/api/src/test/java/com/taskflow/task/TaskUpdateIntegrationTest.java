package com.taskflow.task;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.projectVersion;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.task.TaskCreateIntegrationTest.assertField;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.time.Instant;
import java.time.LocalDateTime;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Task 부분 수정 (계약 {@code updateTask}, AC-045·AC-181·AC-182·AC-345·AC-347, D-009·D-015·D-020·D-027·D-044·D-055).
 */
class TaskUpdateIntegrationTest extends IntegrationTest {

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

    /** AC-045: 보낸 필드만 바뀌고 version +1, updatedAt 증가, 활동 이력 UPDATED(TITLE — 이전/이후 값). */
    @Test
    @Tag("AC-045")
    void onlyTheSentFieldsChangeAndTheVersionIncrements() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "tupd");
        String t1 = createTask(world.pmember1(), world.p1(), "제목", Map.of("description", "A", "priority", "LOW"))
                .json("$.id");
        Instant before = Instant.parse(TaskApi.get(world.pmember1(), t1).json("$.updatedAt"));
        Thread.sleep(5);

        ApiResponse updated = world.pmember1().browser().patch(taskPath(t1), Map.of("title", "새 제목", "version", 0))
                .expectStatus(200);
        assertThat(updated.jsonMap()).containsEntry("title", "새 제목").containsEntry("description", "A")
                .containsEntry("priority", "LOW").containsEntry("version", 1);
        assertThat(Instant.parse(updated.json("$.updatedAt"))).isAfter(before);
        assertThat(updated.<String>json("$.createdAt")).isEqualTo(TaskApi.get(world.viewer1(), t1).json("$.createdAt"));

        Map<String, Object> activity = lastActivity(t1);
        assertThat(activity).containsEntry("type", "UPDATED").containsEntry("field", "TITLE")
                .containsEntry("cause", "USER");
        assertThat(json(activity.get("old_value")).stringValue()).isEqualTo("제목");
        assertThat(json(activity.get("new_value")).stringValue()).isEqualTo("새 제목");
        assertThat(activity.get("actor_id").toString()).isEqualTo(world.pmember1().id().toString());
    }

    /** D-055: 같은 값으로의 PATCH 는 200 — version·updatedAt 유지, 활동 이력 없음. */
    @Test
    void sameValuesDoNotBumpTheVersion() {
        ProjectWorld world = ProjectWorld.create(api, "tsame");
        String t1 = createTask(world.pmember1(), world.p1(), "그대로", Map.of("priority", "HIGH",
                "assigneeId", world.manager1().id().toString(), "dueDate", "2026-11-01", "description", "설명"))
                .json("$.id");
        Map<String, Object> before = TaskApi.get(world.pmember1(), t1).jsonMap();

        Map<String, Object> same = new HashMap<>();
        same.put("version", 0);
        same.put("title", " 그대로 ");
        same.put("priority", "HIGH");
        same.put("assigneeId", world.manager1().id().toString());
        same.put("dueDate", "2026-11-01");
        same.put("startDate", null);
        same.put("description", "설명");
        same.put("parentTaskId", null);
        same.put("statusId", before.get("statusId"));
        same.put("customFieldValues", List.of());
        ApiResponse response = world.pmember1().browser().patch(taskPath(t1), same).expectStatus(200);

        assertThat(response.jsonMap()).isEqualTo(before);
        assertThat(activityCount(t1)).as("CREATED 하나뿐").isEqualTo(1);
    }

    /** 설명 변경은 "변경됨"만 — 값은 SQL NULL(D-044). 상태·우선순위·일정·담당자는 표의 스냅샷 형식. */
    @Test
    void activitiesRecordDisplaySnapshotsAndDescriptionWithoutValues() {
        ProjectWorld world = ProjectWorld.create(api, "tsnap");
        String t1 = createTask(world.pmember1(), world.p1(), "스냅샷", Map.of("description", "비밀일 수 있는 본문"))
                .json("$.id");
        String inProgress = statusId(world.p1Id(), "IN_PROGRESS");
        TaskApi.patch(world.pmember1(), t1, Map.of("description", "다른 본문", "statusId", inProgress, "priority",
                "URGENT", "dueDate", "2026-12-24", "assigneeId", world.manager1().id().toString())).expectStatus(200);

        List<Map<String, Object>> updates = jdbc.sql("""
                SELECT field, old_value, new_value FROM task_activities
                 WHERE task_id = :t AND type = 'UPDATED' ORDER BY id
                """).param("t", UUID.fromString(t1)).query().listOfRows();
        assertThat(updates).extracting(row -> row.get("field"))
                .containsExactly("DESCRIPTION", "STATUS", "ASSIGNEE", "PRIORITY", "DUE_DATE");
        assertThat(updates.get(0).get("old_value")).isNull();
        assertThat(updates.get(0).get("new_value")).isNull();
        JsonNode oldStatus = json(updates.get(1).get("old_value"));
        JsonNode newStatus = json(updates.get(1).get("new_value"));
        assertThat(oldStatus.get("category").stringValue()).isEqualTo("NOT_STARTED");
        assertThat(oldStatus.get("nameKo").stringValue()).isEqualTo("할 일");
        assertThat(newStatus.get("id").stringValue()).isEqualTo(inProgress);
        assertThat(newStatus.get("nameEn").stringValue()).isEqualTo("In Progress");
        assertThat(updates.get(2).get("old_value")).isNull();
        assertThat(json(updates.get(2).get("new_value")).get("displayName").stringValue())
                .isEqualTo(world.manager1().displayName());
        assertThat(json(updates.get(3).get("old_value")).stringValue()).isEqualTo("NONE");
        assertThat(json(updates.get(3).get("new_value")).stringValue()).isEqualTo("URGENT");
        assertThat(updates.get(4).get("old_value")).isNull();
        assertThat(json(updates.get(4).get("new_value")).stringValue()).isEqualTo("2026-12-24");
        assertThat(TaskApi.version(world.pmember1(), t1)).as("한 요청에 여러 항목이 바뀌어도 version 은 +1").isEqualTo(1);
    }

    /** DONE 으로 들어가면 completedAt 설정, DONE 끼리는 유지, 나오면 해제(D-015). 상태가 바뀌면 새 열의 끝으로. */
    @Test
    void completedAtFollowsTheDoneCategory() {
        ProjectWorld world = ProjectWorld.create(api, "tcomplete");
        String t1 = TaskApi.createTask(world.pmember1(), world.p1(), "완료 왕복");
        String done = statusId(world.p1Id(), "DONE");
        String todo = statusId(world.p1Id(), "NOT_STARTED");

        ApiResponse finished = TaskApi.patch(world.pmember1(), t1, Map.of("statusId", done)).expectStatus(200);
        String completedAt = finished.json("$.completedAt");
        assertThat(completedAt).isNotNull();
        assertThat(finished.<String>json("$.status.category")).isEqualTo("DONE");
        assertThat(jdbc.sql("SELECT status_category FROM tasks WHERE id = :t").param("t", UUID.fromString(t1))
                .query(String.class).single()).isEqualTo("DONE");

        // 다른 DONE 상태로 옮겨도 처음 완료 시각 유지 — 두 번째 DONE 상태는 SQL 로 만든다(상태 편집은 Phase 4)
        UUID secondDone = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO workflow_statuses (id, project_id, category, name_ko, name_en, position, is_default, version,
                                               created_at, updated_at)
                VALUES (:id, :p, 'DONE', '배포됨', 'Shipped', 9, 0, 0, :now, :now)
                """).param("id", secondDone).param("p", world.p1Id()).param("now", LocalDateTime.of(2026, 10, 25, 0, 0))
                .update();
        assertThat(TaskApi.patch(world.pmember1(), t1, Map.of("statusId", secondDone.toString())).expectStatus(200)
                .<String>json("$.completedAt")).isEqualTo(completedAt);

        assertThat(TaskApi.patch(world.pmember1(), t1, Map.of("statusId", todo)).expectStatus(200)
                .<String>json("$.completedAt")).isNull();
    }

    /** AC-181: 담당자는 단일 값 — 바꾸면 이전 담당자는 담당이 아니다, 배열은 400, null 은 미배정. */
    @Test
    @Tag("TS-02")
    @Tag("AC-181")
    void theAssigneeIsASingleValue() {
        ProjectWorld world = ProjectWorld.create(api, "tsingle");
        String t1 = TaskApi.createTask(world.pmember1(), world.p1(), "담당 단일");

        TaskApi.patch(world.pmember1(), t1, Map.of("assigneeId", world.manager1().id().toString())).expectStatus(200);
        ApiResponse second = TaskApi.patch(world.pmember1(), t1, Map.of("assigneeId", world.pmember1().id().toString()))
                .expectStatus(200);
        assertThat(second.<String>json("$.assigneeId")).isEqualTo(world.pmember1().id().toString());
        assertField(TaskApi.patch(world.pmember1(), t1, Map.of("assigneeId",
                List.of(world.manager1().id().toString(), world.pmember1().id().toString()))), "assigneeId",
                "INVALID_FORMAT");
        Map<String, Object> clear = new HashMap<>();
        clear.put("assigneeId", null);
        ApiResponse cleared = TaskApi.patch(world.pmember1(), t1, clear).expectStatus(200);
        assertThat(cleared.jsonMap()).containsEntry("assigneeId", null).containsEntry("assignee", null)
                .containsEntry("version", 3);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() "
                + "AND table_name = 'tasks' AND column_name LIKE 'assignee%'").query(Long.class).single())
                .as("담당자 컬럼은 assignee_id 하나").isEqualTo(1);
    }

    /** AC-182(수정 쪽): 넷 모두 422, 변화 없음. */
    @Test
    @Tag("TS-02")
    @Tag("AC-182")
    void assigneesMustBeExplicitManagersOrMembers() {
        ProjectWorld world = ProjectWorld.create(api, "tassign2");
        String t1 = TaskApi.createTask(world.pmember1(), world.p1(), "담당 검증");
        for (RegisteredUser candidate : List.of(world.viewer1(), world.wsmember2(), world.owner1(), world.outsider())) {
            world.pmember1().browser().patch(taskPath(t1), Map.of("assigneeId", candidate.id().toString(),
                    "version", 0)).expectProblem(422, "ASSIGNEE_NOT_ALLOWED");
        }
        assertThat(TaskApi.version(world.pmember1(), t1)).isZero();
    }

    /** 일정은 변경 후 값 기준(D-022): 저장된 마감일보다 늦은 시작일만 보내도 422. */
    @Test
    void theScheduleIsCheckedAgainstTheStoredValues() {
        ProjectWorld world = ProjectWorld.create(api, "tsched2");
        String t1 = createTask(world.pmember1(), world.p1(), "일정", Map.of("dueDate", "2026-11-30")).json("$.id");
        world.pmember1().browser().patch(taskPath(t1), Map.of("startDate", "2026-12-01", "version", 0))
                .expectProblem(422, "INVALID_SCHEDULE");
        world.pmember1().browser().patch(taskPath(t1), Map.of("startDate", "2026-12-01", "dueDate", "2026-12-31",
                "version", 0)).expectStatus(200);
        Map<String, Object> clearDue = new HashMap<>();
        clearDue.put("dueDate", null);
        clearDue.put("version", 1);
        assertThat(world.pmember1().browser().patch(taskPath(t1), clearDue).expectStatus(200).<String>json("$.dueDate"))
                .isNull();
    }

    /** AC-345·AC-347: version 필수, 다르면 409 + currentVersion(조용한 덮어쓰기 없음). version 만 보내면 400. */
    @Test
    @Tag("AC-345")
    void staleVersionsAreRejectedWithTheCurrentVersion() {
        ProjectWorld world = ProjectWorld.create(api, "tstale");
        String t1 = TaskApi.createTask(world.pmember1(), world.p1(), "버전");
        world.pmember1().browser().patch(taskPath(t1), Map.of("title", "A", "version", 0)).expectStatus(200);

        ApiResponse conflict = world.manager1().browser().patch(taskPath(t1), Map.of("title", "B", "version", 0))
                .expectProblem(409, "VERSION_CONFLICT");
        assertThat(conflict.<Integer>json("$.currentVersion")).isEqualTo(1);
        assertThat(TaskApi.get(world.manager1(), t1).<String>json("$.title")).isEqualTo("A");

        assertField(world.pmember1().browser().patch(taskPath(t1), Map.of("title", "C")), "version", "REQUIRED");
        ApiResponse nothing = world.pmember1().browser().patch(taskPath(t1), Map.of("version", 1))
                .expectProblem(400, "VALIDATION_FAILED");
        assertThat(nothing.<List<Map<String, Object>>>json("$.fieldErrors")).singleElement()
                .satisfies(error -> assertThat(error.get("field")).isNull());
        assertField(world.pmember1().browser().patch(taskPath(t1), Map.of("projectId", world.p1(), "version", 1)),
                "projectId", "UNKNOWN_FIELD");
        Map<String, Object> nullTitle = new HashMap<>();
        nullTitle.put("title", null);
        nullTitle.put("version", 1);
        assertField(world.pmember1().browser().patch(taskPath(t1), nullTitle), "title", "REQUIRED");
        Map<String, Object> nullFields = new HashMap<>();
        nullFields.put("customFieldValues", null);
        nullFields.put("version", 1);
        assertField(world.pmember1().browser().patch(taskPath(t1), nullFields), "customFieldValues", "REQUIRED");
        assertThat(TaskApi.version(world.pmember1(), t1)).isEqualTo(1);
    }

    @Test
    void theStatusMustBeAnActiveStatusOfThisProject() {
        ProjectWorld world = ProjectWorld.create(api, "tstatus2");
        String t1 = TaskApi.createTask(world.pmember1(), world.p1(), "상태 검증");
        String otherProject = createProject(world.manager1(), world.w1(), "남의 상태");
        world.pmember1().browser().patch(taskPath(t1), Map.of("statusId",
                statusId(UUID.fromString(otherProject), "IN_PROGRESS"), "version", 0))
                .expectProblem(422, "INVALID_STATUS");
        String cancelled = statusId(world.p1Id(), "CANCELLED");
        jdbc.sql("UPDATE workflow_statuses SET archived_at = :at WHERE id = :id")
                .param("at", LocalDateTime.of(2026, 10, 25, 0, 0)).param("id", UUID.fromString(cancelled)).update();
        world.pmember1().browser().patch(taskPath(t1), Map.of("statusId", cancelled, "version", 0))
                .expectProblem(422, "INVALID_STATUS");
        assertThat(TaskApi.version(world.pmember1(), t1)).isZero();
    }

    /**
     * 해석되지 않는 필드(무작위 ID)에 보낸 값은 422, 빈 배열은 "보냄"이지만(필수 검사가 돈다 — 활성 필수 필드가 없으면 통과) 바뀌는 것이
     * 없다(version 유지). 실제 필드가 있는 경우는 {@code customfield.CustomFieldValueIntegrationTest}.
     */
    @Test
    void customFieldValuesOnUpdate() {
        ProjectWorld world = ProjectWorld.create(api, "tfield2");
        String t1 = TaskApi.createTask(world.pmember1(), world.p1(), "필드");
        String fieldId = UUID.randomUUID().toString();
        ApiResponse rejected = world.pmember1().browser().patch(taskPath(t1), Map.of("version", 0, "customFieldValues",
                List.of(Map.of("fieldId", fieldId, "fieldType", "BOOLEAN", "value", true))))
                .expectProblem(422, "CUSTOM_FIELD_NOT_IN_PROJECT");
        assertThat(rejected.<List<String>>json("$.fieldErrors[*].field")).containsExactly("customFieldValues." + fieldId);
        assertThat(world.pmember1().browser().patch(taskPath(t1), Map.of("version", 0, "customFieldValues", List.of()))
                .expectStatus(200).<Integer>json("$.version")).isZero();
    }

    /** 보관된 Task 는 읽기 전용(409 TASK_ARCHIVED — AC-052), 보관된 프로젝트는 409 PROJECT_ARCHIVED(바깥이 먼저). */
    @Test
    @Tag("AC-052")
    void archivedTasksAndProjectsAreReadOnly() {
        ProjectWorld world = ProjectWorld.create(api, "tro");
        String t1 = TaskApi.createTask(world.pmember1(), world.p1(), "보관될 일");
        TaskApi.archive(world.pmember1(), t1).expectStatus(200);
        world.pmember1().browser().patch(taskPath(t1), Map.of("title", "수정", "version", 1))
                .expectProblem(409, "TASK_ARCHIVED");
        // 오래된 version 이어도 보관이 먼저다(보관 상태는 version 보다 앞에서 판정)
        world.pmember1().browser().patch(taskPath(t1), Map.of("title", "수정", "version", 0))
                .expectProblem(409, "TASK_ARCHIVED");
        TaskApi.get(world.viewer1(), t1);

        String t2 = TaskApi.createTask(world.pmember1(), world.p1(), "프로젝트 보관");
        world.manager1().browser().post("/api/v1/projects/" + world.p1() + "/archive",
                Map.of("version", projectVersion(world.manager1(), world.p1()))).expectStatus(200);
        world.pmember1().browser().patch(taskPath(t2), Map.of("title", "수정", "version", 0))
                .expectProblem(409, "PROJECT_ARCHIVED");
        world.pmember1().browser().patch(taskPath(t1), Map.of("title", "수정", "version", 1))
                .expectProblem(409, "PROJECT_ARCHIVED");
        world.viewer1().browser().patch(taskPath(t2), Map.of("title", "수정", "version", 0))
                .expectProblem(403, "ACCESS_DENIED");
    }

    @Test
    @Tag("AC-343")
    void viewersCannotEditAndOutsidersCannotSee() {
        ProjectWorld world = ProjectWorld.create(api, "tperm2");
        String t1 = TaskApi.createTask(world.pmember1(), world.p1(), "권한");
        world.viewer1().browser().patch(taskPath(t1), Map.of("title", "뷰어", "version", 0))
                .expectProblem(403, "ACCESS_DENIED");
        ApiResponse hidden = world.outsider().browser().patch(taskPath(t1), Map.of("title", "외부", "version", 0))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        ApiResponse absent = world.outsider().browser().patch(taskPath(UUID.randomUUID().toString()),
                Map.of("title", "외부", "version", 0)).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(hidden.problemWithoutTraceAndInstance()).isEqualTo(absent.problemWithoutTraceAndInstance());
        world.wsmember2().browser().patch(taskPath(t1), Map.of("title", "비구성원", "version", 0))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        // 암묵적 MANAGER 는 수정할 수 있다
        world.admin1().browser().patch(taskPath(t1), Map.of("title", "관리자", "version", 0)).expectStatus(200);
        assertThat(TaskApi.get(world.viewer1(), t1).<String>json("$.title")).isEqualTo("관리자");
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private String statusId(UUID projectId, String category) {
        return jdbc.sql("SELECT id FROM workflow_statuses WHERE project_id = :p AND category = :c ORDER BY position LIMIT 1")
                .param("p", projectId).param("c", category).query(UUID.class).single().toString();
    }

    private Map<String, Object> lastActivity(String taskId) {
        return jdbc.sql("""
                SELECT type, field, cause, actor_id, old_value, new_value FROM task_activities
                 WHERE task_id = :t ORDER BY id DESC LIMIT 1
                """).param("t", UUID.fromString(taskId)).query().singleRow();
    }

    private long activityCount(String taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE task_id = :t").param("t", UUID.fromString(taskId))
                .query(Long.class).single();
    }

    private static JsonNode json(Object value) {
        return JSON.readTree(value.toString());
    }
}
