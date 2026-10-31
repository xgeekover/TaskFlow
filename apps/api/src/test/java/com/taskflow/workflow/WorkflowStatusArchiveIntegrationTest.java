package com.taskflow.workflow;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.support.api.WorkflowApi.activeStatuses;
import static com.taskflow.support.api.WorkflowApi.archiveStatus;
import static com.taskflow.support.api.WorkflowApi.createStatus;
import static com.taskflow.support.api.WorkflowApi.replaceTransitions;
import static com.taskflow.support.api.WorkflowApi.status;
import static com.taskflow.support.api.WorkflowApi.statusId;
import static com.taskflow.support.api.WorkflowApi.statusPath;
import static com.taskflow.support.api.WorkflowApi.transition;
import static com.taskflow.support.api.WorkflowApi.transitions;
import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.FailureTrigger;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 워크플로 상태 보관 (계약 {@code archiveWorkflowStatus}, D-015·D-046·D-048 A-07, FR-147·FR-150, AC-148·AC-152 — 테스트 전략 §13.5).
 * 보관되지 않은 Task 가 남은 상태는 대체 상태가 필수이고, 같은 트랜잭션에서 그 Task 들만 대체 상태로 옮긴다(전환 규칙 미적용, Task 마다
 * {@code version}·{@code completedAt}·활동 이력 {@code cause = STATUS_ARCHIVED}). 보관된 Task 는 원래 상태를 유지하고 복원 때 기본 상태로
 * 옮겨진다. 이동의 원자성은 E-17 실패 주입({@link FailureTrigger})으로 본다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WorkflowStatusArchiveIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "wfarchive");
    }

    /**
     * AC-148: "검토"에 보관되지 않은 Task 3개와 보관된 Task Tz — (a) 대체 없이 보관 → 422 {@code STATUS_REPLACEMENT_REQUIRED}, 변화 없음
     * (b) 대체 "진행 중" → 200, 셋만 이동(전환 규칙이 강제 중이고 검토 → 진행 중 규칙이 없어도 — 미적용), 각 Task {@code version} 증가·
     * 활동 이력 {@code field=STATUS}·{@code cause=STATUS_ARCHIVED}·{@code actor}=manager1, Tz 는 "검토" 그대로(D-046) (c) 기본 상태
     * "할 일" 보관 → 422 {@code INVALID_DEFAULT_STATUS} (d) pmember1 이 Tz 복원 → 200, 기본 상태 "할 일"로(활동 {@code RESTORED}/
     * {@code USER} + {@code STATUS}/{@code STATUS_ARCHIVED}). 옮겨진 Task 를 옛 {@code version} 으로 고치면 409(시스템 변경도 version 을
     * 올린다 — ADR-011 §3.1).
     */
    @Test
    @Tag("AC-148")
    void archivingAStatusWithTasksNeedsAReplacementAndMovesOnlyUnarchivedTasks() {
        String project = freshProject("AC-148");
        String review = createStatus(world.manager1(), project, "IN_PROGRESS", "검토");
        String inProgress = statusId(world.manager1(), project, "In Progress");
        String toDo = statusId(world.manager1(), project, "To Do");
        List<String> live = List.of(taskIn(project, review, "검토 1"), taskIn(project, review, "검토 2"),
                taskIn(project, review, "검토 3"));
        String archivedTask = taskIn(project, review, "보관된 Tz");
        TaskApi.archive(world.pmember1(), archivedTask).expectStatus(200);
        long archivedTaskVersion = TaskApi.version(world.pmember1(), archivedTask);
        replaceTransitions(world.manager1(), project, true, List.of(transition(toDo, inProgress))).expectStatus(200);
        Map<String, Object> before = state(project);

        // (a)
        archiveStatus(world.manager1(), project, review, null).expectProblem(422, "STATUS_REPLACEMENT_REQUIRED");
        assertThat(state(project)).as("(a) 변화 없음").isEqualTo(before);

        // (b)
        ApiResponse archived = archiveStatus(world.manager1(), project, review, inProgress).expectStatus(200);
        assertThat(archived.jsonMap()).containsEntry("id", review).containsEntry("archived", true)
                .containsEntry("isDefault", false).containsEntry("taskCount", 0).containsEntry("version", 1);
        assertThat(archived.<String>json("$.archivedAt")).isNotNull();
        for (String task : live) {
            Map<String, Object> moved = TaskApi.get(world.pmember1(), task).jsonMap();
            assertThat(moved).as("옮겨진 %s", task).containsEntry("statusId", inProgress).containsEntry("version", 1);
            List<Map<String, Object>> history = activities(task);
            assertThat(history).extracting(row -> row.get("type") + "/" + row.get("field") + "/" + row.get("cause"))
                    .containsExactly("CREATED/null/USER", "UPDATED/STATUS/STATUS_ARCHIVED");
            Map<String, Object> change = history.getLast();
            assertThat(String.valueOf(change.get("actor_id"))).isEqualTo(world.manager1().id().toString());
            assertThat(JsonPath.<Map<String, Object>>read((String) change.get("old_value"), "$"))
                    .containsEntry("id", review).containsEntry("category", "IN_PROGRESS").containsEntry("nameKo", "검토")
                    .containsEntry("nameEn", "검토");
            assertThat(JsonPath.<Map<String, Object>>read((String) change.get("new_value"), "$"))
                    .containsEntry("id", inProgress).containsEntry("nameEn", "In Progress");
        }
        assertThat(TaskApi.get(world.pmember1(), archivedTask).jsonMap()).as("보관된 Task 는 원래 상태(D-046)")
                .containsEntry("statusId", review).containsEntry("version", (int) archivedTaskVersion);
        assertThat(activities(archivedTask)).extracting(row -> row.get("cause")).doesNotContain("STATUS_ARCHIVED");
        assertThat(status(world.viewer1(), project, inProgress)).containsEntry("taskCount", 3);

        // (c)
        archiveStatus(world.manager1(), project, toDo, inProgress).expectProblem(422, "INVALID_DEFAULT_STATUS");
        assertThat(status(world.viewer1(), project, toDo)).containsEntry("archived", false).containsEntry("isDefault", true);

        // (d)
        ApiResponse restored = TaskApi.restore(world.pmember1(), archivedTask).expectStatus(200);
        assertThat(restored.<String>json("$.statusId")).isEqualTo(toDo);
        assertThat(activities(archivedTask).subList(2, 4))
                .extracting(row -> row.get("type") + "/" + row.get("field") + "/" + row.get("cause"))
                .containsExactly("RESTORED/null/USER", "UPDATED/STATUS/STATUS_ARCHIVED");

        // 옮겨진 Task 를 옛 version 으로
        ApiResponse stale = world.pmember1().browser().patch(taskPath(live.getFirst()),
                Map.of("version", 0, "title", "옛 화면에서")).expectProblem(409, "VERSION_CONFLICT");
        assertThat(stale.<Integer>json("$.currentVersion")).isEqualTo(1);
    }

    /**
     * 옮겨진 Task 의 카테고리 사본·{@code completedAt}(D-015): DONE → DONE 은 처음 완료 시각 그대로, 진행 → DONE 은 지금, DONE → 진행은 null.
     * 대체 상태 열의 끝에 원래 열 안 순서대로 붙는다.
     */
    @Test
    void movedTasksTakeTheReplacementCategoryCompletionAndGoToTheEndOfItsColumn() {
        String project = freshProject("완료 시각");
        String done = statusId(world.manager1(), project, "Done");
        String inProgress = statusId(world.manager1(), project, "In Progress");
        String alreadyDone = taskIn(project, done, "원래 완료");

        String shipped = createStatus(world.manager1(), project, "DONE", "출시");
        String first = taskIn(project, shipped, "출시 1");
        String second = taskIn(project, shipped, "출시 2");
        String firstCompletedAt = completedAt(first);
        archiveStatus(world.manager1(), project, shipped, done).expectStatus(200);
        assertThat(completedAt(first)).as("DONE → DONE: 처음 완료 시각").isEqualTo(firstCompletedAt);
        assertThat(category(first)).isEqualTo("DONE");

        String review = createStatus(world.manager1(), project, "IN_PROGRESS", "검토");
        String reviewed = taskIn(project, review, "검토 1");
        assertThat(completedAt(reviewed)).isNull();
        archiveStatus(world.manager1(), project, review, done).expectStatus(200);
        assertThat(completedAt(reviewed)).as("진행 → DONE: 지금").isNotNull();
        assertThat(category(reviewed)).isEqualTo("DONE");

        assertThat(jdbc.sql("SELECT id FROM tasks WHERE status_id = :s AND archived_at IS NULL ORDER BY position, id")
                .param("s", UUID.fromString(done)).query(UUID.class).list()).extracting(UUID::toString)
                .as("대체 열의 끝에 원래 순서대로").containsExactly(alreadyDone, first, second, reviewed);

        String finished = createStatus(world.manager1(), project, "DONE", "끝");
        String reopened = taskIn(project, finished, "다시 열림");
        assertThat(completedAt(reopened)).isNotNull();
        archiveStatus(world.manager1(), project, finished, inProgress).expectStatus(200);
        assertThat(completedAt(reopened)).as("DONE → 진행: null").isNull();
        assertThat(category(reopened)).isEqualTo("IN_PROGRESS");
    }

    /**
     * AC-152: Task 없는 프로젝트에서 "진행 중"·"완료"·"취소"를 차례로 보관(200) → 남은 "할 일"(기본 상태이기도 함) 보관 → 422
     * {@code LAST_ACTIVE_STATUS}(기본 상태 검사보다 먼저 — FR-150). "할 일"은 활성·기본 그대로.
     */
    @Test
    @Tag("AC-152")
    void theLastActiveStatusCannotBeArchivedAndThatIsCheckedBeforeTheDefaultRule() {
        String project = freshProject("AC-152");
        for (String name : List.of("In Progress", "Done", "Cancelled")) {
            archiveStatus(world.manager1(), project, statusId(world.manager1(), project, name), null).expectStatus(200);
        }
        String toDo = statusId(world.manager1(), project, "To Do");
        archiveStatus(world.manager1(), project, toDo, null).expectProblem(422, "LAST_ACTIVE_STATUS");
        assertThat(activeStatuses(world.viewer1(), project)).singleElement().satisfies(status -> assertThat(status)
                .containsEntry("id", toDo).containsEntry("isDefault", true).containsEntry("position", 0)
                .containsEntry("version", 0));
    }

    /**
     * 대체 상태는 같은 프로젝트의 다른 <b>활성</b> 상태 — 없음·다른 프로젝트(요청자가 읽을 수 있어도)·보관됨 → 422 {@code INVALID_STATUS}
     * (같은 본문 — 존재 은닉), 자기 자신 → 400 {@code VALIDATION_FAILED}(요청만으로 판정 — 상태가 없어도 400). 아무것도 바뀌지 않는다.
     */
    @Test
    void theReplacementMustBeAnotherActiveStatusOfTheSameProject() {
        String project = freshProject("대체 상태");
        String review = createStatus(world.manager1(), project, "IN_PROGRESS", "검토");
        String task = taskIn(project, review, "남은 Task");
        String gone = createStatus(world.manager1(), project, "IN_PROGRESS", "보관된 대체");
        archiveStatus(world.manager1(), project, gone, null).expectStatus(200);
        String otherProject = freshProject("다른 프로젝트");
        String foreign = statusId(world.manager1(), otherProject, "In Progress");
        Map<String, Object> before = state(project);

        ApiResponse missing = archiveStatus(world.manager1(), project, review, UUID.randomUUID().toString())
                .expectProblem(422, "INVALID_STATUS");
        for (String replacement : List.of(foreign, gone)) {
            assertThat(archiveStatus(world.manager1(), project, review, replacement).expectProblem(422, "INVALID_STATUS")
                    .problemWithoutTraceAndInstance()).isEqualTo(missing.problemWithoutTraceAndInstance());
        }
        ApiResponse self = archiveStatus(world.manager1(), project, review, review).expectProblem(400, "VALIDATION_FAILED");
        assertThat(self.<List<String>>json("$.fieldErrors[*].field")).containsExactly("replacementStatusId");
        assertThat(self.<List<String>>json("$.fieldErrors[*].code")).containsExactly("INVALID_VALUE");
        String random = UUID.randomUUID().toString();
        world.outsider().browser().post(statusPath(random) + "/archive",
                Map.of("version", 0, "replacementStatusId", random)).expectProblem(400, "VALIDATION_FAILED");
        assertThat(state(project)).as("변화 없음").isEqualTo(before);
        assertThat(TaskApi.get(world.pmember1(), task).<String>json("$.statusId")).isEqualTo(review);
    }

    /**
     * AC-143 (b)(c)·TS-04: 보관된 상태를 <b>지정</b>하면(Task 생성·수정의 {@code statusId}) 422 {@code INVALID_STATUS} — 없는 상태와 같은
     * 본문(원칙 ④). Task 상태 그대로, Task 미생성. (보관된 상태 <b>자체</b>의 수정은 409 {@code STATUS_ARCHIVED} — 쓰기 테스트.)
     */
    @Test
    @Tag("AC-143")
    @Tag("TS-04")
    void archivedStatusesCannotBeAssignedToTasks() {
        String project = freshProject("AC-143");
        String review = createStatus(world.manager1(), project, "IN_PROGRESS", "검토");
        archiveStatus(world.manager1(), project, review, null).expectStatus(200);
        String task = createTask(world.pmember1(), project, "T1");
        String random = UUID.randomUUID().toString();
        long tasksBefore = jdbc.sql("SELECT COUNT(*) FROM tasks WHERE project_id = :p")
                .param("p", UUID.fromString(project)).query(Long.class).single();

        ApiResponse missingOnCreate = world.pmember1().browser()
                .post(TaskApi.tasksPath(project), Map.of("title", "x", "statusId", random));
        ApiResponse archivedOnCreate = world.pmember1().browser()
                .post(TaskApi.tasksPath(project), Map.of("title", "x", "statusId", review));
        assertThat(archivedOnCreate.expectProblem(422, "INVALID_STATUS").problemWithoutTraceAndInstance())
                .isEqualTo(missingOnCreate.expectProblem(422, "INVALID_STATUS").problemWithoutTraceAndInstance());
        ApiResponse missingOnUpdate = world.pmember1().browser().patch(taskPath(task),
                Map.of("version", 0, "statusId", random));
        ApiResponse archivedOnUpdate = world.pmember1().browser().patch(taskPath(task),
                Map.of("version", 0, "statusId", review));
        assertThat(archivedOnUpdate.expectProblem(422, "INVALID_STATUS").problemWithoutTraceAndInstance())
                .isEqualTo(missingOnUpdate.expectProblem(422, "INVALID_STATUS").problemWithoutTraceAndInstance());

        assertThat(jdbc.sql("SELECT COUNT(*) FROM tasks WHERE project_id = :p").param("p", UUID.fromString(project))
                .query(Long.class).single()).as("Task 미생성").isEqualTo(tasksBefore);
        assertThat(TaskApi.get(world.pmember1(), task).jsonMap()).containsEntry("version", 0)
                .containsEntry("statusId", statusId(world.viewer1(), project, "To Do"));
    }

    /** TS-09·멱등: 오래된 {@code version} → 409 + {@code currentVersion}, 이미 보관이면 옛 {@code version} 이어도 변경 없이 200. */
    @Test
    @Tag("TS-09")
    void archivingChecksTheVersionAndIsIdempotent() {
        String project = freshProject("멱등");
        String review = createStatus(world.manager1(), project, "IN_PROGRESS", "검토");
        world.manager1().browser().patch(statusPath(review), Map.of("version", 0, "nameKo", "검토!")).expectStatus(200);

        ApiResponse conflict = world.manager1().browser().post(statusPath(review) + "/archive", Map.of("version", 0))
                .expectProblem(409, "VERSION_CONFLICT");
        assertThat(conflict.<Integer>json("$.currentVersion")).isEqualTo(1);
        assertThat(status(world.viewer1(), project, review)).containsEntry("archived", false);

        ApiResponse archived = world.manager1().browser().post(statusPath(review) + "/archive", Map.of("version", 1))
                .expectStatus(200);
        ApiResponse again = world.manager1().browser().post(statusPath(review) + "/archive", Map.of("version", 0))
                .expectStatus(200);
        assertThat(again.jsonMap()).as("멱등 — 같은 표현").isEqualTo(archived.jsonMap());
        assertThat(again.<Integer>json("$.version")).isEqualTo(2);
    }

    /** 보관한 상태가 들어간 전환 규칙 행은 지워지고 프로젝트 설정 {@code version} 이 오른다 — 다른 규칙·강제 여부는 그대로. */
    @Test
    void archivingDeletesThatStatusesTransitionsAndBumpsTheSettingsVersion() {
        String project = freshProject("규칙 정리");
        String toDo = statusId(world.manager1(), project, "To Do");
        String inProgress = statusId(world.manager1(), project, "In Progress");
        String done = statusId(world.manager1(), project, "Done");
        String review = createStatus(world.manager1(), project, "IN_PROGRESS", "검토");
        replaceTransitions(world.manager1(), project, true, List.of(transition(toDo, review), transition(review, done),
                transition(toDo, inProgress))).expectStatus(200);
        assertThat(transitions(world.viewer1(), project).<Integer>json("$.version")).isEqualTo(1);

        archiveStatus(world.manager1(), project, review, null).expectStatus(200);
        ApiResponse config = transitions(world.viewer1(), project);
        assertThat(config.<Integer>json("$.version")).isEqualTo(2);
        assertThat(config.<Boolean>json("$.enforceTransitions")).isTrue();
        assertThat(config.<List<Map<String, Object>>>json("$.transitions")).containsExactly(
                Map.of("fromStatusId", toDo, "toStatusId", inProgress));

        String quiet = createStatus(world.manager1(), project, "IN_PROGRESS", "규칙 없음");
        archiveStatus(world.manager1(), project, quiet, null).expectStatus(200);
        assertThat(transitions(world.viewer1(), project).<Integer>json("$.version")).as("지운 규칙이 없으면 그대로")
                .isEqualTo(2);
    }

    /** 보관하면 남은 활성 상태의 위치가 0.. 으로 다시 매겨진다 — 그 상태들의 {@code version} 은 그대로(계약 README §5). */
    @Test
    void archivingRenumbersTheRemainingActiveStatusesWithoutTouchingTheirVersions() {
        String project = freshProject("위치");
        archiveStatus(world.manager1(), project, statusId(world.manager1(), project, "In Progress"), null)
                .expectStatus(200);
        List<Map<String, Object>> active = activeStatuses(world.viewer1(), project);
        assertThat(active).extracting(status -> status.get("nameEn")).containsExactly("To Do", "Done", "Cancelled");
        assertThat(active).extracting(status -> status.get("position")).containsExactly(0, 1, 2);
        assertThat(active).extracting(status -> status.get("version")).containsOnly(0);
    }

    // ── E-17 원자성 ────────────────────────────────────────────────────────────────

    /**
     * NFR-024: Task 셋을 옮긴 <b>뒤</b> 상태 보관 UPDATE 가 실패하면 500 {@code INTERNAL_ERROR}(내부 정보 없음)이고 Task 이동·활동 이력·
     * 상태·전환 규칙·설정이 모두 요청 전과 같다. 트리거를 지운 같은 요청은 성공한다(대조군).
     */
    @Test
    @Tag("NFR-024")
    void archivingRollsBackTheTaskMovesWhenTheStatusUpdateFails() {
        Fixture fixture = fixture("E-17 상태");
        Map<String, Object> before = state(fixture.project());

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE UPDATE", "workflow_statuses",
                "NEW.id = '" + fixture.review() + "' AND OLD.archived_at IS NULL AND NEW.archived_at IS NOT NULL")) {
            trigger.assertConcealedFailure(fixture.archive());
        }
        assertThat(state(fixture.project())).as("부분 반영 없음").isEqualTo(before);

        fixture.archive().expectStatus(200);
        fixture.assertMoved();
    }

    /** NFR-024·NFR-162: 마지막으로 옮긴 Task 의 활동 이력을 남기지 못하면 앞의 이동·이력까지 전부 되돌려진다. */
    @Test
    @Tag("NFR-024")
    @Tag("NFR-162")
    void archivingRollsBackWhenTheLastMovedTasksActivityCannotBeRecorded() {
        Fixture fixture = fixture("E-17 이력");
        Map<String, Object> before = state(fixture.project());

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "task_activities",
                "NEW.task_id = '" + fixture.tasks().getLast() + "' AND NEW.cause = 'STATUS_ARCHIVED'")) {
            trigger.assertConcealedFailure(fixture.archive());
        }
        assertThat(state(fixture.project())).as("부분 반영 없음").isEqualTo(before);

        fixture.archive().expectStatus(200);
        fixture.assertMoved();
    }

    /** NFR-024: 요청의 마지막 쓰기(남은 상태의 위치 다시 매기기 — "취소"가 마지막)가 실패해도 전부 되돌려진다. */
    @Test
    @Tag("NFR-024")
    void archivingRollsBackWhenTheLastRenumberingFails() {
        Fixture fixture = fixture("E-17 위치");
        String cancelled = statusId(world.manager1(), fixture.project(), "Cancelled");
        Map<String, Object> before = state(fixture.project());

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE UPDATE", "workflow_statuses",
                "NEW.id = '" + cancelled + "' AND NEW.position <> OLD.position")) {
            trigger.assertConcealedFailure(fixture.archive());
        }
        assertThat(state(fixture.project())).as("부분 반영 없음").isEqualTo(before);

        fixture.archive().expectStatus(200);
        fixture.assertMoved();
        assertThat(status(world.viewer1(), fixture.project(), cancelled)).as("대조군: 위치가 당겨졌다")
                .containsEntry("position", 3).containsEntry("version", 0);
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    /**
     * 실패 주입용: "검토"(위치 1 — 뒤에 형제가 있어 보관하면 다시 매긴다)에 보관되지 않은 Task 셋 + 보관된 Task 하나, 검토가 들어간
     * 전환 규칙 하나. 대체 상태는 "완료".
     */
    private record Fixture(WorkflowStatusArchiveIntegrationTest test, String project, String review, String done,
            List<String> tasks, String archivedTask) {

        ApiResponse archive() {
            return archiveStatus(test.world.manager1(), project, review, done);
        }

        void assertMoved() {
            for (String task : tasks) {
                assertThat(TaskApi.get(test.world.pmember1(), task).<String>json("$.statusId")).isEqualTo(done);
            }
            assertThat(TaskApi.get(test.world.pmember1(), archivedTask).<String>json("$.statusId")).isEqualTo(review);
            assertThat(status(test.world.viewer1(), project, review)).containsEntry("archived", true);
        }
    }

    private Fixture fixture(String name) {
        String project = freshProject(name);
        String review = createStatus(world.manager1(), project, "IN_PROGRESS", "검토", Map.of("position", 1))
                .json("$.id");
        String done = statusId(world.manager1(), project, "Done");
        List<String> tasks = List.of(taskIn(project, review, "이동 1"), taskIn(project, review, "이동 2"),
                taskIn(project, review, "이동 3"));
        String archivedTask = taskIn(project, review, "보관된 Task");
        TaskApi.archive(world.pmember1(), archivedTask).expectStatus(200);
        replaceTransitions(world.manager1(), project, false,
                List.of(transition(statusId(world.manager1(), project, "To Do"), review))).expectStatus(200);
        return new Fixture(this, project, review, done, tasks, archivedTask);
    }

    private String freshProject(String name) {
        String project = createProject(world.manager1(), world.w1(), name + " " + UUID.randomUUID().toString().substring(0, 8));
        addProjectMember(world.manager1(), project, world.pmember1(), "MEMBER");
        addProjectMember(world.manager1(), project, world.viewer1(), "VIEWER");
        return project;
    }

    private String taskIn(String project, String status, String title) {
        return createTask(world.pmember1(), project, title, Map.of("statusId", status)).json("$.id");
    }

    private String completedAt(String task) {
        return TaskApi.get(world.pmember1(), task).json("$.completedAt");
    }

    private String category(String task) {
        return jdbc.sql("SELECT status_category FROM tasks WHERE id = :t").param("t", UUID.fromString(task))
                .query(String.class).single();
    }

    private List<Map<String, Object>> activities(String task) {
        return jdbc.sql("""
                SELECT type, field, cause, actor_id, old_value, new_value FROM task_activities WHERE task_id = :t ORDER BY id
                """).param("t", UUID.fromString(task)).query().listOfRows();
    }

    /** 프로젝트의 Task 행·활동 이력·상태 행·전환 규칙·설정 — 요청 전후 비교용. */
    private Map<String, Object> state(String project) {
        UUID id = UUID.fromString(project);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("tasks", jdbc.sql("""
                SELECT id, status_id, status_category, position, completed_at, archived_at, version, updated_at
                  FROM tasks WHERE project_id = :p ORDER BY id
                """).param("p", id).query().listOfRows());
        state.put("activities", jdbc.sql("""
                SELECT id, task_id, type, field, cause FROM task_activities WHERE project_id = :p ORDER BY id
                """).param("p", id).query().listOfRows());
        state.put("statuses", jdbc.sql("""
                SELECT id, name_ko, position, is_default, archived_at, version, updated_at
                  FROM workflow_statuses WHERE project_id = :p ORDER BY id
                """).param("p", id).query().listOfRows());
        state.put("transitions", jdbc.sql("""
                SELECT from_status_id, to_status_id FROM workflow_transitions WHERE project_id = :p
                 ORDER BY from_status_id, to_status_id
                """).param("p", id).query().listOfRows());
        state.put("settings", jdbc.sql("SELECT enforce_transitions, version FROM project_settings WHERE project_id = :p")
                .param("p", id).query().listOfRows());
        return state;
    }
}
