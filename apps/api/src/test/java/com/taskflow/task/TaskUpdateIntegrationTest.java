package com.taskflow.task;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.projectVersion;
import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.task.TaskCreateIntegrationTest.assertField;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.TaskTreeFixture;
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

    /**
     * AC-380(a) 부모 변경의 자손 한도 (WBS-04 — D-128 같은 뿌리 규칙): 보관되지 않은 자손이 1,999 인 뿌리 R 의 자손 S(자식 둘 — 하위 트리 3행)
     * 를 R 안의 다른 부모 아래로 옮기는 {@code updateTask} 는 200(같은 뿌리 — 뿌리의 자손 수가 그대로라 보지 않는다)이고 R 의 자손은 1,999
     * 그대로. 같은 S 를 자손 1,999 인 다른 뿌리 R2 아래로 옮기면 422 {@code LIMIT_EXCEEDED} — R2 의 대상 부모는 자식이 200 보다 적고 깊이도
     * 맞아(WBS-01 L1) 자손 한도만이 이유다. 거부는 변화 없음(S 의 부모·version, R2 의 자손 수). 최상위로 옮기는 것은 보지 않는다(200).
     */
    @Test
    @Tag("AC-380")
    void reparentingWithinAFullRootSucceedsButIntoAnotherFullRootIsRejected() {
        ProjectWorld world = ProjectWorld.create(api, "tupdroot");
        String r = createTask(world.pmember1(), world.p1(), "R");
        List<String> rLevelOne = TaskTreeFixture.insertActiveDescendants(jdbc, r, 1_996);
        String s = createSubtask(world.pmember1(), world.p1(), rLevelOne.getFirst(), "S");
        createSubtask(world.pmember1(), world.p1(), s, "S 의 자식 1");
        createSubtask(world.pmember1(), world.p1(), s, "S 의 자식 2");
        assertThat(activeDescendants(r)).as("전제: R 의 보관되지 않은 자손 1,999").isEqualTo(1_999);
        String r2 = createTask(world.pmember1(), world.p1(), "R2");
        List<String> r2LevelOne = TaskTreeFixture.insertActiveDescendants(jdbc, r2, 1_999);
        assertThat(activeDescendants(r2)).isEqualTo(1_999);
        String inR2 = r2LevelOne.getLast();
        assertThat(childCount(inR2)).as("전제: R2 의 대상 부모 자식 < 200").isLessThan(200);

        ApiResponse within = TaskApi.patch(world.pmember1(), s, Map.of("parentTaskId", rLevelOne.getLast()))
                .expectStatus(200);
        assertThat(within.<String>json("$.parentTaskId")).isEqualTo(rLevelOne.getLast());
        assertThat(within.<Integer>json("$.version")).isEqualTo(1);
        assertThat(activeDescendants(r)).as("같은 뿌리 안 — 그대로").isEqualTo(1_999);

        ApiResponse rejected = world.pmember1().browser()
                .patch(taskPath(s), Map.of("parentTaskId", inR2, "version", 1)).expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(rejected.body()).contains("active descendants");
        world.pmember1().browser().patch(taskPath(s), Map.of("parentTaskId", r2, "version", 1))
                .expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(TaskApi.get(world.pmember1(), s).jsonMap()).as("변화 없음")
                .containsEntry("parentTaskId", rLevelOne.getLast()).containsEntry("version", 1);
        assertThat(activeDescendants(r2)).isEqualTo(1_999);

        Map<String, Object> toTop = new HashMap<>();
        toTop.put("parentTaskId", null);
        TaskApi.patch(world.pmember1(), s, toTop).expectStatus(200);
        assertThat(activeDescendants(r)).as("최상위로 — 하위 트리 3행이 빠진다").isEqualTo(1_996);
    }

    /**
     * 부모 변경의 트리 규칙 (WBS-04 — D-128·D-131, AC-380(a)): 높이 2 인 하위 트리(A → B → C)를 깊이 2 Task 아래로 = 깊이 5 → 422
     * {@code INVALID_PARENT_TASK}, 깊이 1 Task 아래로는 200(최대 깊이 4). 자기 자손 아래(순환) 422. 보관된 자손도 높이에 센다. 새로 조상이
     * 될 Task 와 하위 트리 사이의 의존성은 422 {@code INVALID_PARENT_TASK}(D-131), 그대로 남는 조상과의 간선·하위 트리 안의 간선은 막지
     * 않는다. 거부는 모두 변화 없음.
     */
    @Test
    @Tag("AC-380")
    void reparentingChecksCycleDepthAndDependenciesWithNewAncestors() {
        ProjectWorld world = ProjectWorld.create(api, "tupdtree");
        String a = createTask(world.pmember1(), world.p1(), "A");
        String b = createSubtask(world.pmember1(), world.p1(), a, "B");
        String c = createSubtask(world.pmember1(), world.p1(), b, "C");
        String p0 = createTask(world.pmember1(), world.p1(), "P0");
        String p1 = createSubtask(world.pmember1(), world.p1(), p0, "P1");
        String p2 = createSubtask(world.pmember1(), world.p1(), p1, "P2");

        world.pmember1().browser().patch(taskPath(a), Map.of("parentTaskId", p2, "version", 0))
                .expectProblem(422, "INVALID_PARENT_TASK"); // 2 + 1 + 2 = 5 > 4
        world.pmember1().browser().patch(taskPath(a), Map.of("parentTaskId", c, "version", 0))
                .expectProblem(422, "INVALID_PARENT_TASK"); // 순환
        TaskApi.archive(world.pmember1(), c).expectStatus(200);
        world.pmember1().browser().patch(taskPath(a), Map.of("parentTaskId", p2, "version", 0))
                .expectProblem(422, "INVALID_PARENT_TASK"); // 보관된 C 도 높이에 센다
        assertThat(TaskApi.get(world.pmember1(), a).jsonMap()).containsEntry("parentTaskId", null).containsEntry("version", 0);

        // 새로 조상이 될 P1 과 하위 트리의 B 사이 간선 → 422, 하위 트리 안(A–B 는 조상–자손이라 만들 수 없다)·그대로 남는 조상(없음)
        String edge = TaskApi.dependency(world.pmember1(), p1, b);
        world.pmember1().browser().patch(taskPath(a), Map.of("parentTaskId", p1, "version", 0))
                .expectProblem(422, "INVALID_PARENT_TASK");
        assertThat(TaskApi.get(world.pmember1(), a).jsonMap()).containsEntry("parentTaskId", null).containsEntry("version", 0);
        world.pmember1().browser().delete(TaskApi.dependencyPath(b, edge)).expectStatus(204);
        ApiResponse moved = TaskApi.patch(world.pmember1(), a, Map.of("parentTaskId", p1)).expectStatus(200);
        assertThat(moved.<List<String>>json("$.ancestors[*].id")).containsExactly(p0, p1);

        // 이제 P0·P1 은 A 의 조상. V11 전에 만든 것 같은 조상–자손 간선 P0 → B 는 남아 있을 수 있다(SQL — API 는 422 DEPENDENCY_CYCLE).
        // A 를 P1 에서 P0 아래로(내어쓰기) 옮기면 새 조상이 없어(P0 는 그대로 남는 조상) 그 간선은 막지 않는다. 조상이 아닌 P2(형제 쪽)와
        // B 사이 간선도 막지 않는다.
        jdbc.sql("""
                INSERT INTO task_dependencies (id, project_id, predecessor_task_id, successor_task_id, created_by, created_at)
                SELECT :id, project_id, id, :b, created_by, :at FROM tasks WHERE id = :p0
                """).param("id", UUID.randomUUID()).param("b", UUID.fromString(b)).param("p0", UUID.fromString(p0))
                .param("at", java.time.LocalDateTime.of(2026, 12, 6, 3, 0)).update();
        TaskApi.dependency(world.pmember1(), p2, b);
        ApiResponse outdented = TaskApi.patch(world.pmember1(), a, Map.of("parentTaskId", p0)).expectStatus(200);
        assertThat(outdented.<List<String>>json("$.ancestors[*].id")).containsExactly(p0);
    }

    /**
     * 부모 변경의 판정 순서 (WBS-04 — D-131 판정 순서, D-133 "잠그기 전"): 새 부모 <b>소속 사전 판정</b>(없는·다른 프로젝트 ID → 무작위
     * UUID 와 같은 422)이 어느 잠금보다도 앞이라 409 들보다 먼저다 — 낡은 {@code version} + 다른 프로젝트 부모는 409 가 아니라 422, 보관된
     * Task + 다른 프로젝트 부모도 422. 같은 프로젝트의 부모면 409 가 이긴다(낡은 {@code version} → 409 {@code VERSION_CONFLICT}, 보관된
     * Task → 409 {@code TASK_ARCHIVED}). 자기 자신(트리 규칙)도 409 뒤. 모두 변화 없음.
     */
    @Test
    @Tag("AC-380")
    void aForeignParentWinsOverStaleVersionAndArchivedTaskButASameProjectParentDoesNot() {
        ProjectWorld world = ProjectWorld.create(api, "tupdorder");
        String foreign = createTask(world.manager1(), createProject(world.manager1(), world.w1(), "남의 부모"), "F");
        String task = createTask(world.pmember1(), world.p1(), "T");
        String sibling = createTask(world.pmember1(), world.p1(), "S");
        TaskApi.patch(world.pmember1(), task, Map.of("title", "T v1")).expectStatus(200); // version 1

        world.pmember1().browser().patch(taskPath(task), Map.of("version", 0, "parentTaskId", foreign))
                .expectProblem(422, "INVALID_PARENT_TASK");
        world.pmember1().browser().patch(taskPath(task), Map.of("version", 0, "parentTaskId", UUID.randomUUID().toString()))
                .expectProblem(422, "INVALID_PARENT_TASK");
        world.pmember1().browser().patch(taskPath(task), Map.of("version", 0, "parentTaskId", sibling))
                .expectProblem(409, "VERSION_CONFLICT");
        world.pmember1().browser().patch(taskPath(task), Map.of("version", 0, "parentTaskId", task))
                .expectProblem(409, "VERSION_CONFLICT");

        TaskApi.archive(world.pmember1(), task).expectStatus(200); // version 2
        world.pmember1().browser().patch(taskPath(task), Map.of("version", 2, "parentTaskId", foreign))
                .expectProblem(422, "INVALID_PARENT_TASK");
        world.pmember1().browser().patch(taskPath(task), Map.of("version", 2, "parentTaskId", sibling))
                .expectProblem(409, "TASK_ARCHIVED");
        assertThat(TaskApi.get(world.pmember1(), task).jsonMap()).as("변화 없음").containsEntry("parentTaskId", null)
                .containsEntry("version", 2).containsEntry("archived", true);
        assertThat(TaskApi.get(world.pmember1(), sibling).<Integer>json("$.subtaskCount")).isZero();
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
        // 자기 자신을 부모로 주는 경우는 트리 규칙(순환)이 잡으므로 판정 순서 "상태 422 → 부모 422" 가 그대로다(WBS-04 리뷰 R4 —
        // WBS-05 리뷰 R3). 대조: 상태가 맞으면 부모 422
        world.pmember1().browser().patch(taskPath(t1), Map.of("statusId", cancelled, "parentTaskId", t1, "version", 0))
                .expectProblem(422, "INVALID_STATUS");
        world.pmember1().browser().patch(taskPath(t1), Map.of("parentTaskId", t1, "version", 0))
                .expectProblem(422, "INVALID_PARENT_TASK");
        assertThat(TaskApi.get(world.pmember1(), t1).jsonMap()).containsEntry("version", 0)
                .containsEntry("parentTaskId", null);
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

    /** 보관되지 않은 자손 수 — 단계별로 센다(테스트 쪽 독립 계산 — 깊이 5 안). */
    private long activeDescendants(String rootId) {
        long count = 0;
        List<UUID> level = List.of(UUID.fromString(rootId));
        for (int depth = 0; depth < 6 && !level.isEmpty(); depth++) {
            level = jdbc.sql("SELECT id FROM tasks WHERE parent_task_id IN (:ids) AND archived_at IS NULL")
                    .param("ids", level).query(UUID.class).list();
            count += level.size();
        }
        return count;
    }

    private long childCount(String parentId) {
        return jdbc.sql("SELECT COUNT(*) FROM tasks WHERE parent_task_id = :t").param("t", UUID.fromString(parentId))
                .query(Long.class).single();
    }
}
