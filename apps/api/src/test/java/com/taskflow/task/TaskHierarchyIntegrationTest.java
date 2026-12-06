package com.taskflow.task;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.TaskApi.createSubtask;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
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
import tools.jackson.databind.json.JsonMapper;

/**
 * 하위 Task(깊이 1 — D-017, 하위 200 — D-049)와 보관·복원 연쇄(D-018·D-046) — 계약 {@code createTask}·{@code updateTask}(부모)·
 * {@code archiveTask}·{@code restoreTask}, AC-046·AC-048~AC-051·AC-054.
 */
class TaskHierarchyIntegrationTest extends IntegrationTest {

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
     * AC-046: (a) 다른 프로젝트 부모 (a′) 없는 부모 (b) 하위 Task 를 부모로 (c) 자기 자신 (d) 하위를 가진 Task 를 하위로 — 모두 422
     * {@code INVALID_PARENT_TASK}, 변화 없음. (a)·(a′) 는 같은 응답(다른 프로젝트 Task 의 존재를 드러내지 않음). (e) 201.
     */
    @Test
    @Tag("AC-046")
    void parentRulesKeepTheHierarchyOneLevelDeepWithinAProject() {
        ProjectWorld world = ProjectWorld.create(api, "hparent");
        String t1 = createTask(world.pmember1(), world.p1(), "T1");
        String s1 = createSubtask(world.pmember1(), world.p1(), t1, "S1");
        String t9 = createTask(world.pmember1(), world.p1(), "T9");
        String p2 = createProject(world.manager1(), world.w1(), "P2");
        String x = createTask(world.manager1(), p2, "X");
        long before = taskCount(world.p1Id());

        ApiResponse otherProject = world.pmember1().browser().post(tasksPath(world.p1()),
                Map.of("title", "a", "parentTaskId", x)).expectProblem(422, "INVALID_PARENT_TASK");
        ApiResponse missing = world.pmember1().browser().post(tasksPath(world.p1()),
                Map.of("title", "a", "parentTaskId", UUID.randomUUID().toString()))
                .expectProblem(422, "INVALID_PARENT_TASK");
        assertThat(otherProject.problemWithoutTraceAndInstance()).isEqualTo(missing.problemWithoutTraceAndInstance());
        world.pmember1().browser().post(tasksPath(world.p1()), Map.of("title", "b", "parentTaskId", s1))
                .expectProblem(422, "INVALID_PARENT_TASK");
        world.pmember1().browser().patch(taskPath(t1), Map.of("parentTaskId", t1, "version", 0))
                .expectProblem(422, "INVALID_PARENT_TASK");
        world.pmember1().browser().patch(taskPath(t1), Map.of("parentTaskId", t9, "version", 0))
                .expectProblem(422, "INVALID_PARENT_TASK");
        world.pmember1().browser().patch(taskPath(t9), Map.of("parentTaskId", s1, "version", 0))
                .expectProblem(422, "INVALID_PARENT_TASK");
        assertThat(taskCount(world.p1Id())).isEqualTo(before);
        assertThat(TaskApi.version(world.pmember1(), t1)).isZero();
        assertThat(TaskApi.version(world.pmember1(), t9)).isZero();

        createSubtask(world.pmember1(), world.p1(), t1, "e");
        assertThat(TaskApi.get(world.pmember1(), t1).<Integer>json("$.subtaskCount")).isEqualTo(2);
    }

    /** 부모 이동·해제 — 활동 이력 PARENT_TASK({"id","title"} 또는 null), 하위가 된 Task 의 깊이(DB 의 부모 사슬)는 1. */
    @Test
    void movingATaskUnderAnotherParentAndBack() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "hmove");
        String parent = createTask(world.pmember1(), world.p1(), "새 부모");
        String moving = createTask(world.pmember1(), world.p1(), "옮겨질 일");

        ApiResponse moved = TaskApi.patch(world.pmember1(), moving, Map.of("parentTaskId", parent)).expectStatus(200);
        assertThat(moved.<String>json("$.parentTask.title")).isEqualTo("새 부모");
        assertThat(depth(moving)).isEqualTo(1);
        Map<String, Object> clear = new HashMap<>();
        clear.put("parentTaskId", null);
        ApiResponse detached = TaskApi.patch(world.pmember1(), moving, clear).expectStatus(200);
        assertThat(detached.jsonMap()).containsEntry("parentTaskId", null).containsEntry("parentTask", null)
                .containsEntry("version", 2);
        assertThat(depth(moving)).isZero();

        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT old_value, new_value FROM task_activities
                 WHERE task_id = :t AND field = 'PARENT_TASK' ORDER BY id
                """).param("t", UUID.fromString(moving)).query().listOfRows();
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).get("old_value")).isNull();
        assertThat(JSON.readTree(rows.get(0).get("new_value").toString()).get("title").stringValue())
                .isEqualTo("새 부모");
        assertThat(JSON.readTree(rows.get(1).get("old_value").toString()).get("id").stringValue()).isEqualTo(parent);
        assertThat(rows.get(1).get("new_value")).isNull();
    }

    /**
     * 형제 순서 {@code wbs_position}(V11, D-130 — FR-368): 생성은 형제 묶음 맨 뒤(최댓값 + 65,536, <b>보관된 형제도</b> 센다, 형제가 없으면
     * 65,536 — 최상위는 프로젝트마다, 하위는 부모마다), {@code updateTask} 의 부모 변경도 새 묶음 맨 뒤. 부모를 바꾸지 않는 수정은 그대로.
     * 지금 {@code subtasks} 순서(createdAt, id)는 바뀌지 않는다(WBS-04 가 바꾼다).
     */
    @Test
    void wbsPositionGoesToTheEndOfTheSiblingGroupOnCreateAndParentChange() {
        ProjectWorld world = ProjectWorld.create(api, "hwbs");
        String t1 = createTask(world.pmember1(), world.p1(), "W1");
        String t2 = createTask(world.pmember1(), world.p1(), "W2");
        assertThat(wbsPosition(t1)).as("첫 최상위").isEqualTo(65_536L);
        assertThat(wbsPosition(t2)).isEqualTo(2 * 65_536L);
        String otherProjectTask = createTask(world.manager1(), createProject(world.manager1(), world.w1(), "W-P2"), "다른 프로젝트");
        assertThat(wbsPosition(otherProjectTask)).as("최상위 묶음은 프로젝트마다").isEqualTo(65_536L);

        String s1 = createSubtask(world.pmember1(), world.p1(), t1, "S1");
        String s2 = createSubtask(world.pmember1(), world.p1(), t1, "S2");
        assertThat(wbsPosition(s1)).as("부모의 첫 하위").isEqualTo(65_536L);
        assertThat(wbsPosition(s2)).isEqualTo(2 * 65_536L);
        TaskApi.archive(world.pmember1(), s2).expectStatus(200);
        String s3 = createSubtask(world.pmember1(), world.p1(), t1, "S3");
        assertThat(wbsPosition(s3)).as("보관된 형제(S2)도 센다").isEqualTo(3 * 65_536L);

        String moving = createTask(world.pmember1(), world.p1(), "옮겨질 일");
        assertThat(wbsPosition(moving)).isEqualTo(3 * 65_536L);
        TaskApi.patch(world.pmember1(), moving, Map.of("title", "옮겨질 일 — 제목만")).expectStatus(200);
        assertThat(wbsPosition(moving)).as("부모를 바꾸지 않는 수정은 그대로").isEqualTo(3 * 65_536L);
        TaskApi.patch(world.pmember1(), moving, Map.of("parentTaskId", t1)).expectStatus(200);
        assertThat(wbsPosition(moving)).as("새 부모 T1 의 형제 묶음 맨 뒤").isEqualTo(4 * 65_536L);
        Map<String, Object> detach = new HashMap<>();
        detach.put("parentTaskId", null);
        TaskApi.patch(world.pmember1(), moving, detach).expectStatus(200);
        assertThat(wbsPosition(moving)).as("최상위 묶음 맨 뒤 — 지금 최상위 최댓값 W2 다음").isEqualTo(3 * 65_536L);
        TaskApi.patch(world.pmember1(), moving, Map.of("parentTaskId", t2)).expectStatus(200);
        assertThat(wbsPosition(moving)).as("하위가 없던 T2 아래 — 65,536").isEqualTo(65_536L);

        assertThat(TaskApi.get(world.pmember1(), t1).<List<String>>json("$.subtasks[*].title"))
                .as("subtasks 순서는 그대로 createdAt 순").containsExactly("S1", "S2", "S3");
    }

    /**
     * AC-054 경계: 하위 200개(활성 199 + 보관 1)인 부모 Tp 아래 생성·부모 변경은 422 {@code LIMIT_EXCEEDED}(보관된 하위도 센다),
     * 하위 199개인 Tq 아래는 201(정확히 200). 경계 픽스처는 SQL 로 준비한다(DI-4 예외).
     */
    @Test
    @Tag("AC-054")
    void aParentHoldsAtMostTwoHundredSubtasksCountingArchivedOnes() {
        ProjectWorld world = ProjectWorld.create(api, "hlimit");
        String tp = createTask(world.pmember1(), world.p1(), "Tp");
        String tq = createTask(world.pmember1(), world.p1(), "Tq");
        String tr = createTask(world.pmember1(), world.p1(), "Tr");
        insertSubtasks(world.p1Id(), UUID.fromString(tp), world.pmember1().id(), 199, 1);
        insertSubtasks(world.p1Id(), UUID.fromString(tq), world.pmember1().id(), 199, 0);

        world.pmember1().browser().post(tasksPath(world.p1()), Map.of("title", "201번째", "parentTaskId", tp))
                .expectProblem(422, "LIMIT_EXCEEDED");
        world.pmember1().browser().patch(taskPath(tr), Map.of("parentTaskId", tp, "version", 0))
                .expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(TaskApi.version(world.pmember1(), tr)).isZero();
        assertThat(childCount(tp)).isEqualTo(200);

        createSubtask(world.pmember1(), world.p1(), tq, "200번째");
        assertThat(childCount(tq)).isEqualTo(200);
        world.pmember1().browser().post(tasksPath(world.p1()), Map.of("title", "201번째", "parentTaskId", tq))
                .expectProblem(422, "LIMIT_EXCEEDED");
        ApiResponse full = TaskApi.get(world.pmember1(), tp);
        assertThat(full.<List<Object>>json("$.subtasks")).as("상세의 하위 목록은 보관 포함 200").hasSize(200);
        assertThat(full.<Integer>json("$.subtaskCount")).as("subtaskCount 는 보관 제외").isEqualTo(199);
    }

    /**
     * AC-048: T1(하위 S1 활성, S2 개별 보관) 보관 — T1 보관·archivedBy, S1 함께 보관(archivedViaParent=true), S2 그대로, 활동 이력
     * ARCHIVED(T1 USER·S1 PARENT_ARCHIVED, actor 같음), 감사 1건(T1). VIEWER 403. 다시 보관은 200·변화 없음(멱등).
     */
    @Test
    @Tag("AC-048")
    @Tag("AC-049")
    void archivingAParentArchivesItsActiveSubtasks() {
        ProjectWorld world = ProjectWorld.create(api, "harch");
        String t1 = createTask(world.pmember1(), world.p1(), "T1");
        String s1 = createSubtask(world.pmember1(), world.p1(), t1, "S1");
        String s2 = createSubtask(world.pmember1(), world.p1(), t1, "S2");
        TaskApi.archive(world.pmember1(), s2).expectStatus(200);

        world.viewer1().browser().post(taskPath(t1) + "/archive", Map.of("version", 0))
                .expectProblem(403, "ACCESS_DENIED");
        ApiResponse archived = world.pmember1().browser().post(taskPath(t1) + "/archive", Map.of("version", 0))
                .expectStatus(200);
        assertThat(archived.jsonMap()).containsEntry("archived", true).containsEntry("archivedViaParent", false)
                .containsEntry("version", 1);
        assertThat(archived.<String>json("$.archivedBy.id")).isEqualTo(world.pmember1().id().toString());
        assertThat(archived.<List<Boolean>>json("$.subtasks[*].archived")).containsOnly(true);

        Map<String, Object> s1View = TaskApi.get(world.viewer1(), s1).jsonMap();
        assertThat(s1View).containsEntry("archived", true).containsEntry("archivedViaParent", true)
                .containsEntry("version", 1);
        assertThat(TaskApi.get(world.viewer1(), s2).jsonMap()).containsEntry("archivedViaParent", false)
                .containsEntry("version", 1);
        assertThat(activity(t1, "ARCHIVED")).containsEntry("cause", "USER");
        assertThat(activity(s1, "ARCHIVED")).containsEntry("cause", "PARENT_ARCHIVED");
        assertThat(activity(s1, "ARCHIVED").get("actor_id").toString()).isEqualTo(world.pmember1().id().toString());
        assertThat(auditCount("TASK_ARCHIVED", t1)).isEqualTo(1);
        assertThat(auditCount("TASK_ARCHIVED", s1)).as("하위는 감사 없이 활동 이력으로").isZero();

        // 멱등: version 이 맞지 않아도 200, 변화·감사 없음
        world.pmember1().browser().post(taskPath(t1) + "/archive", Map.of("version", 0)).expectStatus(200);
        assertThat(TaskApi.version(world.viewer1(), t1)).isEqualTo(1);
        assertThat(auditCount("TASK_ARCHIVED", t1)).isEqualTo(1);

        // AC-049(Phase 3 분): 기본 목록에서 빠지고 archived=true 에만
        assertThat(world.viewer1().browser().get(tasksPath(world.p1())).expectStatus(200)
                .<List<String>>json("$.items[*].id")).doesNotContain(t1, s1, s2);
        assertThat(world.viewer1().browser().get(tasksPath(world.p1()) + "?archived=true").expectStatus(200)
                .<List<String>>json("$.items[*].id")).containsExactlyInAnyOrder(t1, s1, s2);
    }

    /**
     * AC-050: VIEWER 403 · MEMBER 복원 — T1·S1(archivedViaParent=false 로) 복원, 개별 보관 S2 는 그대로, 활동 이력 RESTORED(T1 USER·S1
     * PARENT_RESTORED), 감사 1건. AC-051: 보관된 T1 의 S1 단독 복원·T1 아래 생성·T1 으로 부모 변경은 409 {@code PARENT_ARCHIVED}.
     */
    @Test
    @Tag("AC-050")
    @Tag("AC-051")
    @Tag("AC-346")
    void restoringAParentRestoresTheSubtasksArchivedWithIt() {
        ProjectWorld world = ProjectWorld.create(api, "hrestore");
        String t1 = createTask(world.pmember1(), world.p1(), "T1");
        String s1 = createSubtask(world.pmember1(), world.p1(), t1, "S1");
        String s2 = createSubtask(world.pmember1(), world.p1(), t1, "S2");
        String other = createTask(world.pmember1(), world.p1(), "다른 일");
        TaskApi.archive(world.pmember1(), s2).expectStatus(200);
        TaskApi.archive(world.pmember1(), t1).expectStatus(200);

        // AC-051
        world.pmember1().browser().post(taskPath(s1) + "/restore", Map.of("version", 1))
                .expectProblem(409, "PARENT_ARCHIVED");
        world.pmember1().browser().post(taskPath(s2) + "/restore", Map.of("version", 1))
                .expectProblem(409, "PARENT_ARCHIVED");
        world.pmember1().browser().post(tasksPath(world.p1()), Map.of("title", "보관된 부모 아래", "parentTaskId", t1))
                .expectProblem(409, "PARENT_ARCHIVED");
        world.pmember1().browser().patch(taskPath(other), Map.of("parentTaskId", t1, "version", 0))
                .expectProblem(409, "PARENT_ARCHIVED");
        world.pmember1().browser().patch(taskPath(s1), Map.of("title", "보관된 하위 수정", "version", 1))
                .expectProblem(409, "TASK_ARCHIVED");

        world.viewer1().browser().post(taskPath(t1) + "/restore", Map.of("version", 1))
                .expectProblem(403, "ACCESS_DENIED");
        ApiResponse staleRestore = world.pmember1().browser().post(taskPath(t1) + "/restore", Map.of("version", 0))
                .expectProblem(409, "VERSION_CONFLICT");
        assertThat(staleRestore.<Integer>json("$.currentVersion")).as("AC-346 — 보관으로 version 1").isEqualTo(1);
        ApiResponse restored = world.pmember1().browser().post(taskPath(t1) + "/restore", Map.of("version", 1))
                .expectStatus(200);
        assertThat(restored.jsonMap()).containsEntry("archived", false).containsEntry("archivedBy", null)
                .containsEntry("version", 2);
        assertThat(TaskApi.get(world.viewer1(), s1).jsonMap()).containsEntry("archived", false)
                .containsEntry("archivedViaParent", false).containsEntry("version", 2);
        assertThat(TaskApi.get(world.viewer1(), s2).jsonMap()).containsEntry("archived", true);
        assertThat(activity(t1, "RESTORED")).containsEntry("cause", "USER");
        assertThat(activity(s1, "RESTORED")).containsEntry("cause", "PARENT_RESTORED");
        assertThat(auditCount("TASK_RESTORED", t1)).isEqualTo(1);

        // 멱등: 보관되지 않은 Task 의 복원은 200·변화 없음
        world.pmember1().browser().post(taskPath(t1) + "/restore", Map.of("version", 0)).expectStatus(200);
        assertThat(TaskApi.version(world.viewer1(), t1)).isEqualTo(2);
        // 개별 보관된 S2 는 이제 단독 복원 가능
        TaskApi.restore(world.pmember1(), s2).expectStatus(200);
    }

    /**
     * AC-346(Task 보관): 활성 T1 을 한 번 고쳐 version 1 — 옛 version 0 으로 보관하면 409 {@code VERSION_CONFLICT} +
     * {@code currentVersion=1}, 변화 없음(T1·하위 S1 보관 안 됨·version 그대로, 활동 이력 ARCHIVED·감사 TASK_ARCHIVED 없음). 대조:
     * 최신 version 이면 200 으로 보관된다(P8-FIX-B4 R1).
     */
    @Test
    @Tag("TS-09")
    @Tag("AC-346")
    void archivingAnActiveTaskWithAStaleVersionConflictsAndChangesNothing() {
        ProjectWorld world = ProjectWorld.create(api, "harchstale");
        String t1 = createTask(world.pmember1(), world.p1(), "T1");
        String s1 = createSubtask(world.pmember1(), world.p1(), t1, "S1");
        TaskApi.patch(world.pmember1(), t1, Map.of("title", "T1 고침")).expectStatus(200);
        assertThat(TaskApi.version(world.pmember1(), t1)).as("전제 — 한 번 바뀜").isEqualTo(1);

        ApiResponse stale = world.pmember1().browser().post(taskPath(t1) + "/archive", Map.of("version", 0))
                .expectProblem(409, "VERSION_CONFLICT");
        assertThat(stale.<Integer>json("$.currentVersion")).isEqualTo(1);
        assertThat(TaskApi.get(world.viewer1(), t1).jsonMap()).containsEntry("archived", false)
                .containsEntry("archivedBy", null).containsEntry("title", "T1 고침").containsEntry("version", 1);
        assertThat(TaskApi.get(world.viewer1(), s1).jsonMap()).containsEntry("archived", false)
                .containsEntry("archivedViaParent", false).containsEntry("version", 0);
        assertThat(activityCount(t1, "ARCHIVED")).isZero();
        assertThat(activityCount(s1, "ARCHIVED")).isZero();
        assertThat(auditCount("TASK_ARCHIVED", t1)).isZero();
        assertThat(world.viewer1().browser().get(tasksPath(world.p1()) + "?archived=true").expectStatus(200)
                .<List<String>>json("$.items[*].id")).doesNotContain(t1, s1);

        // 대조: 최신 version 이면 보관된다
        world.pmember1().browser().post(taskPath(t1) + "/archive", Map.of("version", 1)).expectStatus(200);
        assertThat(TaskApi.get(world.viewer1(), t1).jsonMap()).containsEntry("archived", true).containsEntry("version", 2);
        assertThat(auditCount("TASK_ARCHIVED", t1)).isEqualTo(1);
        // P8-FIX-B6 ④(P8-FIX-B4 리뷰 C2-R1): 위 활동 수 0 단언의 성공 대조 — 같은 질의가 이번에는 1건씩 센다. TaskService.archive 의 규칙:
        // T1 은 ARCHIVED·cause USER, 함께 보관된 하위 S1 은 같은 유형 ARCHIVED·cause PARENT_ARCHIVED(TaskActivityRecorder.archived).
        assertThat(TaskApi.get(world.viewer1(), s1).jsonMap()).containsEntry("archived", true)
                .containsEntry("archivedViaParent", true).containsEntry("version", 1);
        assertThat(activityCount(t1, "ARCHIVED")).isEqualTo(1);
        assertThat(activityCount(s1, "ARCHIVED")).isEqualTo(1);
        assertThat(activity(t1, "ARCHIVED")).containsEntry("cause", "USER");
        assertThat(activity(s1, "ARCHIVED")).containsEntry("cause", "PARENT_ARCHIVED");
    }

    /**
     * D-046: 보관된 Task 의 상태가 그사이 보관됐으면 복원할 때 프로젝트 기본 상태(열 끝)로 옮긴다 — 활동 이력 UPDATED/STATUS
     * {@code cause = STATUS_ARCHIVED}, 함께 복원되는 하위도 같다. 완료 상태에서 옮기면 completedAt 이 해제된다.
     */
    @Test
    void restoringMovesTasksWhoseStatusWasArchivedToTheDefaultStatus() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "hstatus");
        String done = statusId(world.p1Id(), "DONE");
        String todo = statusId(world.p1Id(), "NOT_STARTED");
        String t1 = createTask(world.pmember1(), world.p1(), "완료된 부모", Map.of("statusId", done)).json("$.id");
        String s1 = createTask(world.pmember1(), world.p1(), "완료된 하위", Map.of("statusId", done,
                "parentTaskId", t1)).json("$.id");
        TaskApi.archive(world.pmember1(), t1).expectStatus(200);
        // 상태 보관 API 는 Phase 4 — 보관된 Task 는 원래 상태를 유지한 채 상태만 보관된다(D-046)
        jdbc.sql("UPDATE workflow_statuses SET archived_at = :at WHERE id = :id")
                .param("at", LocalDateTime.of(2026, 10, 25, 0, 0)).param("id", UUID.fromString(done)).update();

        ApiResponse restored = TaskApi.restore(world.pmember1(), t1).expectStatus(200);
        assertThat(restored.jsonMap()).containsEntry("statusId", todo).containsEntry("completedAt", null)
                .containsEntry("version", 2);
        assertThat(TaskApi.get(world.viewer1(), s1).jsonMap()).containsEntry("statusId", todo)
                .containsEntry("archived", false);
        for (String task : List.of(t1, s1)) {
            Map<String, Object> moved = jdbc.sql("""
                    SELECT cause, old_value, new_value FROM task_activities
                     WHERE task_id = :t AND type = 'UPDATED' AND field = 'STATUS'
                    """).param("t", UUID.fromString(task)).query().singleRow();
            assertThat(moved.get("cause")).isEqualTo("STATUS_ARCHIVED");
            assertThat(JSON.readTree(moved.get("old_value").toString()).get("id").stringValue()).isEqualTo(done);
            assertThat(JSON.readTree(moved.get("new_value").toString()).get("category").stringValue())
                    .isEqualTo("NOT_STARTED");
        }
        assertThat(jdbc.sql("SELECT COUNT(DISTINCT position) FROM tasks WHERE id IN (:ids)")
                .param("ids", List.of(UUID.fromString(t1), UUID.fromString(s1))).query(Long.class).single())
                .as("기본 상태 열의 끝에 차례로 놓인다").isEqualTo(2);
    }

    /** 하위 Task 를 개별로 보관해도 부모는 그대로, 하위의 하위는 없다(깊이 1 — 하위 Task 상세의 subtasks 는 빈 배열). */
    @Test
    void archivingASubtaskAloneLeavesTheParent() {
        ProjectWorld world = ProjectWorld.create(api, "hsub");
        String t1 = createTask(world.pmember1(), world.p1(), "T1");
        String s1 = createSubtask(world.pmember1(), world.p1(), t1, "S1");
        ApiResponse archived = TaskApi.archive(world.pmember1(), s1).expectStatus(200);
        assertThat(archived.jsonMap()).containsEntry("archivedViaParent", false).containsEntry("subtasks", List.of());
        ApiResponse parent = TaskApi.get(world.pmember1(), t1);
        assertThat(parent.jsonMap()).containsEntry("archived", false).containsEntry("subtaskCount", 0)
                .containsEntry("version", 0);
        assertThat(parent.<Boolean>json("$.subtasks[0].archived")).isTrue();

        // 보관된 하위만 있어도 "하위를 가진 Task" 다 — 하위가 될 수 없다(422 — V11 부터 깊이 1 은 앱만 지킨다, D-128)
        String t9 = createTask(world.pmember1(), world.p1(), "T9");
        world.pmember1().browser().patch(taskPath(t1), Map.of("parentTaskId", t9, "version", 0))
                .expectProblem(422, "INVALID_PARENT_TASK");
        assertThat(depth(t1)).isZero();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private void insertSubtasks(UUID projectId, UUID parentId, UUID creator, int active, int archived) {
        UUID status = UUID.fromString(statusId(projectId, "NOT_STARTED"));
        LocalDateTime now = LocalDateTime.of(2026, 10, 25, 3, 0);
        for (int i = 0; i < active + archived; i++) {
            boolean archive = i >= active;
            jdbc.sql("""
                    INSERT INTO tasks (id, project_id, parent_task_id, status_id, status_category, title, position,
                                       wbs_position, archived_at, archived_by, created_by, created_at, updated_at)
                    VALUES (:id, :p, :parent, :s, 'NOT_STARTED', :title, :pos, :pos, :archivedAt, :archivedBy, :u, :now, :now)
                    """)
                    .param("id", UUID.randomUUID()).param("p", projectId).param("parent", parentId).param("s", status)
                    .param("title", "하위 " + i).param("pos", 1_000_000L + i)
                    .param("archivedAt", archive ? now : null).param("archivedBy", archive ? creator : null)
                    .param("u", creator).param("now", now)
                    .update();
        }
    }

    private String statusId(UUID projectId, String category) {
        return jdbc.sql("SELECT id FROM workflow_statuses WHERE project_id = :p AND category = :c")
                .param("p", projectId).param("c", category).query(UUID.class).single().toString();
    }

    private long taskCount(UUID projectId) {
        return jdbc.sql("SELECT COUNT(*) FROM tasks WHERE project_id = :p").param("p", projectId).query(Long.class)
                .single();
    }

    private long childCount(String parentId) {
        return jdbc.sql("SELECT COUNT(*) FROM tasks WHERE parent_task_id = :t").param("t", UUID.fromString(parentId))
                .query(Long.class).single();
    }

    private long wbsPosition(String taskId) {
        return jdbc.sql("SELECT wbs_position FROM tasks WHERE id = :t").param("t", UUID.fromString(taskId))
                .query(Long.class).single();
    }

    /** 깊이(0 = 최상위) — 부모 사슬의 길이. V11 이 {@code depth} 컬럼을 지워 {@code parent_task_id} 를 따라 센다(순환이면 실패). */
    private int depth(String taskId) {
        int depth = -1;
        UUID current = UUID.fromString(taskId);
        while (current != null) {
            depth++;
            assertThat(depth).as("부모 사슬에 순환이 없다").isLessThan(10);
            current = jdbc.sql("SELECT parent_task_id FROM tasks WHERE id = :t").param("t", current)
                    .query((rs, rowNum) -> rs.getObject(1, UUID.class)).list().getFirst();
        }
        return depth;
    }

    private Map<String, Object> activity(String taskId, String type) {
        return jdbc.sql("SELECT cause, actor_id FROM task_activities WHERE task_id = :t AND type = :type")
                .param("t", UUID.fromString(taskId)).param("type", type).query().singleRow();
    }

    private long activityCount(String taskId, String type) {
        return jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE task_id = :t AND type = :type")
                .param("t", UUID.fromString(taskId)).param("type", type).query(Long.class).single();
    }

    private long auditCount(String eventType, String taskId) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM audit_logs WHERE event_type = :e AND target_type = 'TASK' AND target_id = :t
                """).param("e", eventType).param("t", UUID.fromString(taskId)).query(Long.class).single();
    }
}
