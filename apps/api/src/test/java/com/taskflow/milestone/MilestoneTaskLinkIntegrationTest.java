package com.taskflow.milestone;

import static com.taskflow.support.api.MilestoneApi.createMilestone;
import static com.taskflow.support.api.MilestoneApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 마일스톤 ↔ Task 연결·해제 (계약 {@code linkMilestoneTasks}·{@code unlinkMilestoneTask}, D-023·D-047·D-064, FR-124, testing-strategy
 * §13.6). 연결은 전부 성공 또는 전부 실패, 다른 마일스톤에 연결된 Task 는 자동으로 옮기지 않는다(409 — 재조회로 그대로임을 본다), 이
 * 마일스톤이면 멱등. 연결·해제는 Task 행·마일스톤 행의 {@code version}·{@code updatedAt} 을 바꾸지 않고 활동 이력만 남긴다(D-064).
 * 동시성은 {@link MilestoneLinkConcurrencyIntegrationTest}, 권한은 {@link MilestoneAccessIntegrationTest}.
 */
class MilestoneTaskLinkIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    // ── 연결 ─────────────────────────────────────────────────────────────────────

    /**
     * 연결하면 집계가 갱신된 마일스톤(200)이 오고, 새로 연결된 Task 마다 활동 이력 {@code UPDATED}·{@code MILESTONE}
     * ({@code old = null}, {@code new = {"id","name"}}, 원인 USER)이 한 건씩 생긴다. Task·마일스톤의 version·updatedAt 은 그대로다.
     */
    @Test
    @Tag("AC-124")
    void linkingRecordsActivityButLeavesTaskAndMilestoneRowsUntouched() {
        ProjectWorld world = ProjectWorld.create(api, "mslink");
        ApiResponse created = createMilestone(world.manager1(), world.p1(), "출시", "2026-12-01", Map.of());
        String milestone = created.json("$.id");
        String first = TaskApi.createTask(world.pmember1(), world.p1(), "첫째");
        String second = TaskApi.createTask(world.pmember1(), world.p1(), "둘째");
        Map<String, Object> firstBefore = TaskApi.get(world.viewer1(), first).jsonMap();
        Map<String, Object> secondBefore = TaskApi.get(world.viewer1(), second).jsonMap();

        ApiResponse linked = MilestoneApi.link(world.pmember1(), milestone, first, second);
        linked.expectStatus(200);
        assertThat(linked.<String>json("$.id")).isEqualTo(milestone);
        assertThat(linked.<Integer>json("$.taskCounts.total")).isEqualTo(2);
        assertThat(linked.<Integer>json("$.taskCounts.notStarted")).isEqualTo(2);
        assertThat(linked.<Integer>json("$.version")).as("마일스톤 version 그대로").isZero();
        assertThat(linked.<String>json("$.updatedAt")).isEqualTo(created.json("$.updatedAt"));

        assertThat(TaskApi.get(world.viewer1(), first).jsonMap()).as("Task 행은 바뀌지 않는다(D-064)")
                .containsEntry("version", firstBefore.get("version"))
                .containsEntry("updatedAt", firstBefore.get("updatedAt"));
        assertThat(TaskApi.get(world.viewer1(), second).jsonMap())
                .containsEntry("version", secondBefore.get("version"))
                .containsEntry("updatedAt", secondBefore.get("updatedAt"));
        for (String task : List.of(first, second)) {
            assertThat(milestoneActivities(task)).singleElement().satisfies(activity -> assertThat(activity)
                    .containsEntry("actor_id", world.pmember1().id().toString()).containsEntry("cause", "USER")
                    .containsEntry("old_null", true).containsEntry("new_id", milestone)
                    .containsEntry("new_name", "출시"));
        }
        assertThat(linkedMilestone(first)).isEqualTo(milestone);
        assertThat(linkedMilestone(second)).isEqualTo(milestone);
    }

    /** 이미 이 마일스톤에 연결된 Task 는 그대로 둔다(멱등 — 200, 이력 추가 없음). 섞어 보내면 새것만 연결·기록된다. */
    @Test
    void linkingIsIdempotentForTasksAlreadyInThisMilestone() {
        ProjectWorld world = ProjectWorld.create(api, "msidem");
        String milestone = createMilestone(world.manager1(), world.p1(), "출시", "2026-12-01");
        String first = TaskApi.createTask(world.pmember1(), world.p1(), "첫째");
        String second = TaskApi.createTask(world.pmember1(), world.p1(), "둘째");
        MilestoneApi.link(world.pmember1(), milestone, first).expectStatus(200);
        MilestoneApi.link(world.manager1(), milestone, first).expectStatus(200);
        ApiResponse mixed = MilestoneApi.link(world.manager1(), milestone, second, first);
        mixed.expectStatus(200);
        assertThat(mixed.<Integer>json("$.taskCounts.total")).isEqualTo(2);
        assertThat(milestoneActivities(first)).hasSize(1);
        assertThat(milestoneActivities(second)).singleElement()
                .satisfies(activity -> assertThat(activity).containsEntry("actor_id", world.manager1().id().toString()));
    }

    /**
     * 다른 마일스톤에 연결된 Task 가 하나라도 있으면 409 TASK_ALREADY_IN_MILESTONE — 자동으로 옮기지 않고(D-047) 같은 요청의 다른 Task 도
     * 연결되지 않는다. 먼저 해제하면 연결된다.
     */
    @Test
    @Tag("AC-124")
    void aTaskInAnotherMilestoneIsNeverMovedAndNothingElseIsLinked() {
        ProjectWorld world = ProjectWorld.create(api, "msmove");
        String alpha = createMilestone(world.manager1(), world.p1(), "알파", "2026-12-01");
        String beta = createMilestone(world.manager1(), world.p1(), "베타", "2026-12-15");
        String moving = TaskApi.createTask(world.pmember1(), world.p1(), "옮기려는 Task");
        String fresh = TaskApi.createTask(world.pmember1(), world.p1(), "새 Task");
        MilestoneApi.link(world.pmember1(), alpha, moving).expectStatus(200);

        MilestoneApi.link(world.pmember1(), beta, fresh, moving).expectProblem(409, "TASK_ALREADY_IN_MILESTONE");
        assertThat(linkedMilestone(moving)).as("원래 마일스톤 그대로").isEqualTo(alpha);
        assertThat(linkedMilestone(fresh)).as("전부 실패 — 같은 요청의 다른 Task 도 연결되지 않음").isNull();
        assertThat(milestoneActivities(fresh)).isEmpty();
        assertThat(MilestoneApi.taskCounts(world.viewer1(), world.p1(), beta)).containsEntry("total", 0);
        assertThat(MilestoneApi.taskCounts(world.viewer1(), world.p1(), alpha)).containsEntry("total", 1);

        MilestoneApi.unlink(world.pmember1(), alpha, moving).expectStatus(204);
        MilestoneApi.link(world.pmember1(), beta, fresh, moving).expectStatus(200);
        assertThat(linkedMilestone(moving)).isEqualTo(beta);
        assertThat(milestoneActivities(moving)).extracting(activity -> activity.get("new_id"))
                .containsExactly(alpha, null, beta);
    }

    /**
     * 전부 성공 또는 전부 실패 — 다른 프로젝트·없는 Task(422 TASK_NOT_IN_PROJECT, 둘을 구분하지 않는다)·보관된 Task(409 TASK_ARCHIVED)가
     * 하나라도 섞이면 아무것도 연결되지 않고 이력도 없다(재조회로 확인).
     */
    @Test
    void anyRejectedTaskLeavesEverythingUnlinked() {
        ProjectWorld world = ProjectWorld.create(api, "msatomic");
        String milestone = createMilestone(world.manager1(), world.p1(), "출시", "2026-12-01");
        List<String> good = IntStream.range(0, 3)
                .mapToObj(i -> TaskApi.createTask(world.pmember1(), world.p1(), "정상 " + i)).toList();
        String otherProject = ProjectWorld.createProject(world.manager1(), world.w1(), "다른 프로젝트");
        String foreign = TaskApi.createTask(world.manager1(), otherProject, "다른 프로젝트 Task");
        String archived = TaskApi.createTask(world.pmember1(), world.p1(), "보관된 Task");
        TaskApi.archive(world.pmember1(), archived).expectStatus(200);
        String outsiderTask = TaskApi.createTask(world.outsider(), ProjectWorld.createProject(world.outsider(),
                world.w2(), "남의 워크스페이스"), "남의 워크스페이스 Task");

        record Case(String label, String intruder, int status, String code) {
        }
        List<Case> cases = List.of(
                new Case("다른 프로젝트", foreign, 422, "TASK_NOT_IN_PROJECT"),
                new Case("다른 워크스페이스", outsiderTask, 422, "TASK_NOT_IN_PROJECT"),
                new Case("없는 Task", UUID.randomUUID().toString(), 422, "TASK_NOT_IN_PROJECT"),
                new Case("보관된 Task", archived, 409, "TASK_ARCHIVED"));
        List<Map<String, Object>> notInProject = new ArrayList<>();
        for (Case c : cases) {
            List<String> taskIds = new ArrayList<>(good);
            taskIds.add(1, c.intruder());
            ApiResponse response = MilestoneApi.link(world.pmember1(), milestone, taskIds);
            response.expectProblem(c.status(), c.code());
            if (c.status() == 422) {
                notInProject.add(response.problemWithoutTraceAndInstance());
            }
            assertThat(good).as(c.label()).allSatisfy(task -> assertThat(linkedMilestone(task)).isNull());
            assertThat(good).allSatisfy(task -> assertThat(milestoneActivities(task)).isEmpty());
        }
        assertThat(notInProject).as("없음·다른 프로젝트·다른 워크스페이스가 같은 problem — 존재를 드러내지 않는다")
                .allSatisfy(problem -> assertThat(problem).isEqualTo(notInProject.getFirst()));
        assertThat(notInProject.getFirst().toString()).doesNotContain(foreign).doesNotContain(outsiderTask);
        assertThat(MilestoneApi.taskCounts(world.viewer1(), world.p1(), milestone)).containsEntry("total", 0);
        MilestoneApi.link(world.pmember1(), milestone, good).expectStatus(200);
        assertThat(good).allSatisfy(task -> assertThat(linkedMilestone(task)).isEqualTo(milestone));
    }

    /**
     * 판정 순서(계약이 정하지 않은 부분 — 바깥부터, 참조 해석이 상태보다 먼저): MILESTONE_ARCHIVED → TASK_NOT_IN_PROJECT → TASK_ARCHIVED →
     * TASK_ALREADY_IN_MILESTONE. 다른 프로젝트 Task 의 보관 여부가 409 로 새지 않는다(422 가 먼저).
     */
    @Test
    void linkCheckOrderIsOutsideInAndReferencesBeforeStates() {
        ProjectWorld world = ProjectWorld.create(api, "msorder");
        String milestone = createMilestone(world.manager1(), world.p1(), "대상", "2026-12-01");
        String other = createMilestone(world.manager1(), world.p1(), "다른 마일스톤", "2026-12-02");
        String archivedMilestone = createMilestone(world.manager1(), world.p1(), "보관 마일스톤", "2026-12-03");
        MilestoneApi.archive(world.manager1(), world.p1(), archivedMilestone).expectStatus(200);
        String inOther = TaskApi.createTask(world.pmember1(), world.p1(), "다른 마일스톤에 있음");
        MilestoneApi.link(world.pmember1(), other, inOther).expectStatus(200);
        String archived = TaskApi.createTask(world.pmember1(), world.p1(), "보관됨");
        TaskApi.archive(world.pmember1(), archived).expectStatus(200);
        String otherProject = ProjectWorld.createProject(world.manager1(), world.w1(), "다른 프로젝트");
        String foreignArchived = TaskApi.createTask(world.manager1(), otherProject, "다른 프로젝트의 보관 Task");
        TaskApi.archive(world.manager1(), foreignArchived).expectStatus(200);

        MilestoneApi.link(world.pmember1(), archivedMilestone, foreignArchived)
                .expectProblem(409, "MILESTONE_ARCHIVED");
        MilestoneApi.link(world.pmember1(), milestone, archived, foreignArchived)
                .expectProblem(422, "TASK_NOT_IN_PROJECT");
        MilestoneApi.link(world.pmember1(), milestone, foreignArchived).expectProblem(422, "TASK_NOT_IN_PROJECT");
        MilestoneApi.link(world.pmember1(), milestone, inOther, archived).expectProblem(409, "TASK_ARCHIVED");
        MilestoneApi.link(world.pmember1(), milestone, inOther).expectProblem(409, "TASK_ALREADY_IN_MILESTONE");
        // 보관된 Task 가 이미 다른 마일스톤에 연결돼 있어도 TASK_ARCHIVED 가 먼저다
        String linkedThenArchived = TaskApi.createTask(world.pmember1(), world.p1(), "연결 뒤 보관");
        MilestoneApi.link(world.pmember1(), other, linkedThenArchived).expectStatus(200);
        TaskApi.archive(world.pmember1(), linkedThenArchived).expectStatus(200);
        MilestoneApi.link(world.pmember1(), milestone, linkedThenArchived).expectProblem(409, "TASK_ARCHIVED");
        // 이미 이 마일스톤에 연결돼 있어도(멱등이 될 요청이어도) 보관된 Task 에 대한 쓰기는 409 다
        MilestoneApi.link(world.pmember1(), other, linkedThenArchived).expectProblem(409, "TASK_ARCHIVED");
    }

    /** 요청 본문 검증(400) — 1~100개, 목록 안 중복, UUID 형식, null 항목, 알 수 없는 필드({@code version} 포함 — 증분 연산). */
    @Test
    void linkValidatesTheBody() {
        ProjectWorld world = ProjectWorld.create(api, "mslinkvalid");
        String milestone = createMilestone(world.manager1(), world.p1(), "대상", "2026-12-01");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "Task");
        String path = tasksPath(milestone);
        record Case(Object body, String field, String code) {
        }
        List<Object> withNullItem = new ArrayList<>(Arrays.asList(task, null));
        Map<String, Object> nullList = new HashMap<>();
        nullList.put("taskIds", null);
        List<String> tooMany = IntStream.range(0, 101).mapToObj(i -> UUID.randomUUID().toString()).toList();
        List<Case> cases = List.of(
                new Case(Map.of("taskIds", List.of()), "taskIds", "TOO_SHORT"),
                new Case(Map.of("taskIds", tooMany), "taskIds", "TOO_LONG"),
                new Case(Map.of("taskIds", List.of(task, task)), "taskIds", "DUPLICATE"),
                new Case(Map.of("taskIds", List.of("abc")), "taskIds[0]", "INVALID_FORMAT"),
                new Case(Map.of("taskIds", withNullItem), "taskIds[1]", "REQUIRED"),
                new Case(nullList, "taskIds", "REQUIRED"),
                new Case(Map.of(), "taskIds", "REQUIRED"),
                new Case(Map.of("taskIds", task), "taskIds", "INVALID_FORMAT"),
                new Case(Map.of("taskIds", List.of(task), "version", 0), "version", "UNKNOWN_FIELD"));
        for (Case c : cases) {
            ApiResponse response = world.pmember1().browser().post(path, c.body());
            response.expectProblem(400, "VALIDATION_FAILED");
            assertThat(response.<List<Map<String, Object>>>json("$.fieldErrors")).as(String.valueOf(c.body()))
                    .anySatisfy(error -> assertThat(error).containsEntry("field", c.field())
                            .containsEntry("code", c.code()));
        }
        assertThat(linkedMilestone(task)).isNull();
        // 100개는 받는다(경계) — 없는 ID 가 섞여 422 지만 400 이 아니다
        List<String> hundred = new ArrayList<>(tooMany.subList(0, 99));
        hundred.add(task);
        MilestoneApi.link(world.pmember1(), milestone, hundred).expectProblem(422, "TASK_NOT_IN_PROJECT");
    }

    /** 보관된 마일스톤에는 새로 연결할 수 없지만(409 MILESTONE_ARCHIVED) 연결은 남고 해제는 된다(FR-123). */
    @Test
    @Tag("AC-123")
    void anArchivedMilestoneKeepsItsLinksAllowsUnlinkAndRejectsNewLinks() {
        ProjectWorld world = ProjectWorld.create(api, "msarchlink");
        String milestone = createMilestone(world.manager1(), world.p1(), "보관될 마일스톤", "2026-12-01");
        String kept = TaskApi.createTask(world.pmember1(), world.p1(), "남는 연결");
        String removed = TaskApi.createTask(world.pmember1(), world.p1(), "해제할 연결");
        String fresh = TaskApi.createTask(world.pmember1(), world.p1(), "새 연결 시도");
        MilestoneApi.link(world.pmember1(), milestone, kept, removed).expectStatus(200);
        MilestoneApi.archive(world.manager1(), world.p1(), milestone).expectStatus(200);

        MilestoneApi.link(world.pmember1(), milestone, fresh).expectProblem(409, "MILESTONE_ARCHIVED");
        MilestoneApi.link(world.pmember1(), milestone, kept).expectProblem(409, "MILESTONE_ARCHIVED");
        assertThat(linkedMilestone(kept)).isEqualTo(milestone);
        MilestoneApi.unlink(world.pmember1(), milestone, removed).expectStatus(204);
        assertThat(linkedMilestone(removed)).isNull();
        assertThat(MilestoneApi.archived(world.viewer1(), world.p1())).singleElement()
                .satisfies(item -> assertThat(item.get("taskCounts")).asInstanceOf(InstanceOfAssertFactories.MAP)
                        .containsEntry("total", 1));
    }

    // ── 해제 ─────────────────────────────────────────────────────────────────────

    /**
     * 해제(204) — 활동 이력 {@code old = {"id","name"}}, {@code new = null}. Task 행은 그대로. 이 마일스톤에 연결돼 있지 않으면(연결 없음·다른
     * 마일스톤·다른 프로젝트·없는 Task — 구분하지 않는다) 404 이고 다른 마일스톤의 연결은 남는다. 보관된 Task 는 409 TASK_ARCHIVED.
     */
    @Test
    void unlinkRemovesOnlyThisMilestonesLinkAndRecordsIt() {
        ProjectWorld world = ProjectWorld.create(api, "msunlink");
        String milestone = createMilestone(world.manager1(), world.p1(), "해제 대상", "2026-12-01");
        String other = createMilestone(world.manager1(), world.p1(), "다른 마일스톤", "2026-12-02");
        String linked = TaskApi.createTask(world.pmember1(), world.p1(), "연결됨");
        String loose = TaskApi.createTask(world.pmember1(), world.p1(), "연결 안 됨");
        String elsewhere = TaskApi.createTask(world.pmember1(), world.p1(), "다른 마일스톤에");
        String foreign = TaskApi.createTask(world.manager1(),
                ProjectWorld.createProject(world.manager1(), world.w1(), "다른 프로젝트"), "다른 프로젝트 Task");
        MilestoneApi.link(world.pmember1(), milestone, linked).expectStatus(200);
        MilestoneApi.link(world.pmember1(), other, elsewhere).expectStatus(200);
        Map<String, Object> before = TaskApi.get(world.viewer1(), linked).jsonMap();

        List<Map<String, Object>> notLinked = new ArrayList<>();
        for (String task : List.of(loose, elsewhere, foreign, UUID.randomUUID().toString())) {
            ApiResponse response = MilestoneApi.unlink(world.pmember1(), milestone, task);
            response.expectProblem(404, "RESOURCE_NOT_FOUND");
            notLinked.add(response.problemWithoutTraceAndInstance());
        }
        assertThat(notLinked).as("연결 없음의 404 는 Task 의 존재와 무관하게 같다")
                .allSatisfy(problem -> assertThat(problem).isEqualTo(notLinked.getFirst()));
        assertThat(linkedMilestone(elsewhere)).isEqualTo(other);

        MilestoneApi.unlink(world.pmember1(), milestone, linked).expectStatus(204);
        assertThat(linkedMilestone(linked)).isNull();
        assertThat(TaskApi.get(world.viewer1(), linked).jsonMap()).containsEntry("version", before.get("version"))
                .containsEntry("updatedAt", before.get("updatedAt"));
        assertThat(milestoneActivities(linked)).hasSize(2).last().satisfies(activity -> assertThat(activity)
                .containsEntry("old_id", milestone).containsEntry("old_name", "해제 대상")
                .containsEntry("new_null", true).containsEntry("cause", "USER"));
        MilestoneApi.unlink(world.pmember1(), milestone, linked).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(MilestoneApi.taskCounts(world.viewer1(), world.p1(), milestone)).containsEntry("total", 0);
    }

    /** 보관된 Task 는 읽기 전용 — 연결이 남아 있어도 해제는 409 TASK_ARCHIVED(D-018), 연결은 그대로. 복원하면 해제된다. */
    @Test
    @Tag("TS-12")
    void anArchivedTaskCannotBeUnlinked() {
        ProjectWorld world = ProjectWorld.create(api, "msunarch");
        String milestone = createMilestone(world.manager1(), world.p1(), "마일스톤", "2026-12-01");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "보관될 Task");
        MilestoneApi.link(world.pmember1(), milestone, task).expectStatus(200);
        TaskApi.archive(world.pmember1(), task).expectStatus(200);

        MilestoneApi.unlink(world.pmember1(), milestone, task).expectProblem(409, "TASK_ARCHIVED");
        assertThat(linkedMilestone(task)).isEqualTo(milestone);
        assertThat(MilestoneApi.taskCounts(world.viewer1(), world.p1(), milestone)).as("보관 Task 는 세지 않는다")
                .containsEntry("total", 0);
        TaskApi.restore(world.pmember1(), task).expectStatus(200);
        assertThat(MilestoneApi.taskCounts(world.viewer1(), world.p1(), milestone)).containsEntry("total", 1);
        MilestoneApi.unlink(world.pmember1(), milestone, task).expectStatus(204);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    /** 그 Task 가 연결된 마일스톤(없으면 null) — DB 에서 직접(재조회). */
    private String linkedMilestone(String taskId) {
        return jdbc.sql("SELECT milestone_id FROM milestone_tasks WHERE task_id = :t")
                .param("t", UUID.fromString(taskId))
                .query((rs, rowNum) -> rs.getString("milestone_id")).optional().orElse(null);
    }

    /** 그 Task 의 {@code UPDATED}·{@code MILESTONE} 활동 이력(시간순) — 값은 JSON 에서 꺼낸다. */
    private List<Map<String, Object>> milestoneActivities(String taskId) {
        return jdbc.sql("""
                SELECT actor_id, cause, old_value IS NULL AS old_null, new_value IS NULL AS new_null,
                       JSON_VALUE(old_value, '$.id') AS old_id, JSON_VALUE(old_value, '$.name') AS old_name,
                       JSON_VALUE(new_value, '$.id') AS new_id, JSON_VALUE(new_value, '$.name') AS new_name
                  FROM task_activities
                 WHERE task_id = :t AND type = 'UPDATED' AND field = 'MILESTONE'
                 ORDER BY created_at, id
                """)
                .param("t", UUID.fromString(taskId))
                .query((rs, rowNum) -> {
                    Map<String, Object> row = new HashMap<>();
                    row.put("actor_id", rs.getString("actor_id"));
                    row.put("cause", rs.getString("cause"));
                    row.put("old_null", rs.getBoolean("old_null"));
                    row.put("new_null", rs.getBoolean("new_null"));
                    row.put("old_id", rs.getString("old_id"));
                    row.put("old_name", rs.getString("old_name"));
                    row.put("new_id", rs.getString("new_id"));
                    row.put("new_name", rs.getString("new_name"));
                    return row;
                })
                .list();
    }
}
