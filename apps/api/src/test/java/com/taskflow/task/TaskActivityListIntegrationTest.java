package com.taskflow.task;

import static com.taskflow.support.api.NotificationApi.activities;
import static com.taskflow.support.api.NotificationApi.activitiesPath;
import static com.taskflow.support.api.TaskApi.taskPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.CustomFieldApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Task 활동 이력 조회 (계약 {@code listTaskActivities}, D-027·D-044·D-048 A-02, testing-strategy §13.7·M-15): 최신순 페이지(정렬
 * {@code createdAt} → {@code id}), Phase 3·4 가 쌓은 {@code cause} 6종이 그대로(null 없음), 설명 변경은 값 null, 스냅샷은 기록 그대로
 * (NUMBER 자릿수·지수 표기 없음), 보관된 Task·프로젝트도 읽기, 프로젝트를 읽을 수 없으면 404(본문 = 무작위 UUID), 무인증 401.
 */
class TaskActivityListIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    private TestApi api;
    private ProjectWorld world;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
        world = ProjectWorld.create(api, "tact");
    }

    @Test
    @Tag("FR-282")
    void historyIsNewestFirstWithTheRecordedSnapshots() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "이력",
                Map.of("description", "첫 설명", "assigneeId", world.pmember1().id().toString())).json("$.id");
        TaskApi.patch(world.manager1(), task, Map.of("title", "이력 2")).expectStatus(200);
        TaskApi.patch(world.manager1(), task, Map.of("description", "둘째 설명")).expectStatus(200);
        TaskApi.patch(world.manager1(), task, Map.of("priority", "HIGH")).expectStatus(200);
        TaskApi.patch(world.manager1(), task, Map.of("dueDate", "2026-12-01")).expectStatus(200);
        String inProgress = WorkflowApi.statusId(world.manager1(), world.p1(), "In Progress");
        TaskApi.changeStatus(world.manager1(), task, inProgress).expectStatus(200);

        ApiResponse page = world.viewer1().browser().get(activitiesPath(task)).expectStatus(200);
        List<Map<String, Object>> items = page.json("$.items");

        assertThat(page.<Integer>json("$.totalElements")).isEqualTo(6);
        assertThat(items).extracting(item -> item.get("type") + "/" + item.get("field")).containsExactly(
                "UPDATED/STATUS", "UPDATED/DUE_DATE", "UPDATED/PRIORITY", "UPDATED/DESCRIPTION", "UPDATED/TITLE",
                "CREATED/null");
        assertThat(items).allSatisfy(item -> {
            assertThat(item).containsEntry("taskId", task).containsEntry("cause", "USER")
                    .containsEntry("customFieldId", null);
            assertThat(item.get("actor")).isEqualTo(Map.of("id", world.manager1().id().toString(), "displayName",
                    world.manager1().displayName()));
        });
        assertThat(items.get(3)).as("설명 변경은 값 없이(D-044)").containsEntry("oldValue", null)
                .containsEntry("newValue", null);
        assertThat(page.body()).as("설명 본문이 이력에 없다").doesNotContain("첫 설명").doesNotContain("둘째 설명");
        assertThat(items.get(4)).containsEntry("oldValue", "이력").containsEntry("newValue", "이력 2");
        assertThat(items.get(2)).containsEntry("oldValue", "NONE").containsEntry("newValue", "HIGH");
        assertThat(items.get(1)).containsEntry("oldValue", null).containsEntry("newValue", "2026-12-01");
        @SuppressWarnings("unchecked")
        Map<String, Object> status = (Map<String, Object>) items.getFirst().get("newValue");
        assertThat(status).containsOnlyKeys("id", "category", "nameKo", "nameEn").containsEntry("id", inProgress)
                .containsEntry("category", "IN_PROGRESS");
        assertThat(items.getLast()).containsEntry("field", null).containsEntry("oldValue", null)
                .containsEntry("newValue", null);
    }

    /** {@code cause} 6종(D-048 A-02)이 API 응답에 그대로 — 시스템 연쇄의 {@code actor} 는 연쇄를 일으킨 사람. */
    @Test
    @Tag("D-044")
    void everyRecordedCauseIsReturnedAndNoneIsNull() {
        String removedTask = TaskApi.createTask(world.manager1(), world.p1(), "제거 연쇄",
                Map.of("assigneeId", world.pmember1().id().toString())).json("$.id");
        RegisteredUser demoted = world.admin1();
        ProjectWorld.addProjectMember(world.manager1(), world.p1(), demoted, "MEMBER");
        String demotedTask = TaskApi.createTask(world.manager1(), world.p1(), "강등 연쇄",
                Map.of("assigneeId", demoted.id().toString())).json("$.id");
        String inProgress = WorkflowApi.statusId(world.manager1(), world.p1(), "In Progress");
        String toDo = WorkflowApi.statusId(world.manager1(), world.p1(), "To Do");
        String movedTask = TaskApi.createTask(world.manager1(), world.p1(), "상태 보관 연쇄",
                Map.of("statusId", inProgress)).json("$.id");
        String parent = TaskApi.createTask(world.manager1(), world.p1(), "부모");
        String child = TaskApi.createSubtask(world.manager1(), world.p1(), parent, "하위");

        world.manager1().browser().delete("/api/v1/projects/" + world.p1() + "/members/" + world.pmember1().id())
                .expectStatus(204);
        world.manager1().browser().patch("/api/v1/projects/" + world.p1() + "/members/" + demoted.id(),
                Map.of("role", "VIEWER", "version", ProjectWorld.memberVersion(world.manager1(), world.p1(),
                        demoted.id()))).expectStatus(200);
        WorkflowApi.archiveStatus(world.manager1(), world.p1(), inProgress, toDo).expectStatus(200);
        TaskApi.archive(world.manager1(), parent).expectStatus(200);
        TaskApi.restore(world.manager1(), parent).expectStatus(200);

        Map<String, Object> memberRemoved = only(world.viewer1(), removedTask, "MEMBER_REMOVED");
        assertThat(memberRemoved).containsEntry("type", "UPDATED").containsEntry("field", "ASSIGNEE")
                .containsEntry("newValue", null);
        assertThat(memberRemoved.get("oldValue")).isEqualTo(Map.of("id", world.pmember1().id().toString(),
                "displayName", world.pmember1().displayName()));
        assertThat(memberRemoved.get("actor")).as("연쇄를 일으킨 사람").isEqualTo(Map.of("id",
                world.manager1().id().toString(), "displayName", world.manager1().displayName()));
        assertThat(only(world.viewer1(), demotedTask, "ROLE_CHANGED")).containsEntry("field", "ASSIGNEE");
        assertThat(only(world.viewer1(), movedTask, "STATUS_ARCHIVED")).containsEntry("field", "STATUS");
        assertThat(only(world.viewer1(), child, "PARENT_ARCHIVED")).containsEntry("type", "ARCHIVED");
        assertThat(only(world.viewer1(), child, "PARENT_RESTORED")).containsEntry("type", "RESTORED");

        Set<Object> causes = new HashSet<>();
        for (String task : List.of(removedTask, demotedTask, movedTask, parent, child)) {
            activities(world.viewer1(), task).forEach(item -> causes.add(item.get("cause")));
        }
        assertThat(causes).containsExactlyInAnyOrder("USER", "MEMBER_REMOVED", "ROLE_CHANGED", "STATUS_ARCHIVED",
                "PARENT_ARCHIVED", "PARENT_RESTORED");
    }

    /** 보관된 Task·보관된 프로젝트도 이력을 읽는다(VIEWER 포함 — 계약 "보관된 Task 포함"). */
    @Test
    void archivedTasksAndProjectsStayReadable() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "보관될 Task");
        TaskApi.archive(world.manager1(), task).expectStatus(200);
        world.manager1().browser().post("/api/v1/projects/" + world.p1() + "/archive",
                Map.of("version", ProjectWorld.projectVersion(world.manager1(), world.p1()))).expectStatus(200);

        assertThat(activities(world.viewer1(), task)).extracting(item -> item.get("type"))
                .containsExactly("ARCHIVED", "CREATED");
    }

    /** M-15: OTHER·NONMEM 404(본문 = 무작위 UUID), VIEWER·MEMBER·MANAGER·암묵 MANAGER 200, 무인증 401, 형식 밖 ID 404. */
    @Test
    @Tag("M-15")
    void accessFollowsTheProjectsReadPermission() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "권한");
        String path = activitiesPath(task);
        Map<String, Object> random = world.outsider().browser().get(activitiesPath(UUID.randomUUID().toString()))
                .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();

        for (RegisteredUser stranger : List.of(world.outsider(), world.wsmember2())) {
            assertThat(stranger.browser().get(path).expectProblem(404, "RESOURCE_NOT_FOUND")
                    .problemWithoutTraceAndInstance()).as("존재 비노출").isEqualTo(random);
        }
        for (RegisteredUser reader : List.of(world.viewer1(), world.pmember1(), world.manager1(), world.owner1(),
                world.admin1())) {
            assertThat(activities(reader, task)).as("읽기 — %s", reader.displayName()).hasSize(1);
        }
        api.anonymous().get(path).expectProblem(401, "AUTHENTICATION_REQUIRED");
        world.manager1().browser().get("/api/v1/tasks/not-a-uuid/activities").expectProblem(404, "RESOURCE_NOT_FOUND");
    }

    /** 정렬은 {@code createdAt} 하나만(방향 선택 — 기본 최신순), 페이지는 D-011. 허용 밖은 400. */
    @Test
    void sortingAndPagingFollowTheContract() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "정렬");
        for (int i = 1; i <= 4; i++) {
            TaskApi.patch(world.manager1(), task, Map.of("title", "정렬 " + i)).expectStatus(200);
        }
        String path = activitiesPath(task);
        List<Object> newest = ids(world.pmember1().browser().get(path));

        assertThat(ids(world.pmember1().browser().get(path + "?sort=createdAt,desc"))).isEqualTo(newest);
        assertThat(ids(world.pmember1().browser().get(path + "?sort=createdAt"))).as("방향 생략 = 오름차순")
                .isEqualTo(newest.reversed());
        assertThat(ids(world.pmember1().browser().get(path + "?sort=createdAt,asc"))).isEqualTo(newest.reversed());
        ApiResponse second = world.pmember1().browser().get(path + "?size=2&page=1").expectStatus(200);
        assertThat(second.<List<Object>>json("$.items[*].id")).isEqualTo(newest.subList(2, 4));
        assertThat(second.<Integer>json("$.totalPages")).isEqualTo(3);
        assertThat(world.pmember1().browser().get(path + "?page=9").expectStatus(200).<List<Object>>json("$.items"))
                .isEmpty();

        for (String bad : List.of("?sort=title", "?sort=createdAt,up", "?sort=createdAt&sort=createdAt", "?size=0",
                "?size=101", "?page=-1")) {
            world.pmember1().browser().get(path + bad).expectProblem(400, "VALIDATION_FAILED");
        }
    }

    /**
     * 스냅샷은 기록된 JSON 그대로 — NUMBER 사용자 정의 필드 값은 자릿수·지수 표기 없이(다시 해석하면 {@code -0.000000001} 이 {@code -1.0E-9}
     * 가 된다), 의존성 이력은 상대 Task 의 역할·제목을 담는다(계약 {@code TaskActivity} 표).
     */
    @Test
    void snapshotsAreReturnedExactlyAsRecorded() {
        String field = CustomFieldApi.createField(world.manager1(), world.p1(), "points", "NUMBER");
        String task = TaskApi.createTask(world.manager1(), world.p1(), "숫자 이력");
        for (String value : List.of("-0.000000001", "123456.123456789")) {
            world.manager1().browser().patch(taskPath(task), "{\"version\":" + TaskApi.version(world.manager1(), task)
                    + ",\"customFieldValues\":[{\"fieldId\":\"" + field + "\",\"fieldType\":\"NUMBER\",\"value\":"
                    + value + "}]}").expectStatus(200);
        }
        String predecessor = TaskApi.createTask(world.manager1(), world.p1(), "선행");
        TaskApi.dependency(world.manager1(), predecessor, task);

        ApiResponse page = world.viewer1().browser().get(activitiesPath(task)).expectStatus(200);

        assertThat(page.body()).contains("\"value\":-0.000000001").contains("\"value\":123456.123456789")
                .doesNotContain("E-9");
        List<Map<String, Object>> items = page.json("$.items");
        Map<String, Object> dependency = items.getFirst();
        assertThat(dependency).containsEntry("type", "DEPENDENCY_ADDED").containsEntry("oldValue", null);
        @SuppressWarnings("unchecked")
        Map<String, Object> added = (Map<String, Object>) dependency.get("newValue");
        assertThat(added).containsEntry("role", "PREDECESSOR")
                .containsEntry("task", Map.of("id", predecessor, "title", "선행"));
        Map<String, Object> custom = items.get(1);
        assertThat(custom).containsEntry("field", "CUSTOM_FIELD").containsEntry("customFieldId", field);
        @SuppressWarnings("unchecked")
        Map<String, Object> snapshot = (Map<String, Object>) custom.get("newValue");
        assertThat(snapshot).containsOnlyKeys("fieldKey", "name", "fieldType", "value", "display")
                .containsEntry("fieldKey", "points").containsEntry("fieldType", "NUMBER");
    }

    // ── 도움 ─────────────────────────────────────────────────────────────────────

    /** 그 Task 의 이력 중 그 원인의 한 건. */
    private static Map<String, Object> only(RegisteredUser viewer, String task, String cause) {
        List<Map<String, Object>> matching = activities(viewer, task).stream()
                .filter(item -> cause.equals(item.get("cause"))).toList();
        assertThat(matching).as("%s 의 %s 이력", task, cause).hasSize(1);
        return new LinkedHashMap<>(matching.getFirst());
    }

    private static List<Object> ids(ApiResponse response) {
        return response.expectStatus(200).json("$.items[*].id");
    }
}
