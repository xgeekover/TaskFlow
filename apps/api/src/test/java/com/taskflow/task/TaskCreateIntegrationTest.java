package com.taskflow.task;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.projectVersion;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.TaskTreeFixture;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.time.LocalDateTime;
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
 * Task 생성·상세 (계약 {@code createTask}·{@code getTask}, AC-041~044·AC-182·AC-184, FR-041~045, D-014~D-017·D-020·D-050).
 */
class TaskCreateIntegrationTest extends IntegrationTest {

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
     * AC-380(a) 생성 (WBS-04 — D-128): 사슬 1 → 1.1 → 1.1.1 → 1.1.1.1 → 1.1.1.1.1 을 {@code createTask} 로 — 5단계까지 201, 6단계는 422
     * {@code INVALID_PARENT_TASK} 이고 변화 없음. 각 응답의 {@code parentTaskId}·{@code ancestors} 크기는 그 깊이.
     */
    @Test
    @Tag("AC-380")
    void aTaskChainGrowsToFiveLevelsAndTheSixthLevelIsRejected() {
        ProjectWorld world = ProjectWorld.create(api, "tdepth");
        String parent = createTask(world.pmember1(), world.p1(), "1");
        for (int depth = 1; depth <= 4; depth++) {
            ApiResponse created = createTask(world.pmember1(), world.p1(), "깊이 " + depth, Map.of("parentTaskId", parent));
            assertThat(created.<String>json("$.parentTaskId")).isEqualTo(parent);
            assertThat(created.<List<Object>>json("$.ancestors")).as("깊이 %d", depth).hasSize(depth);
            parent = created.json("$.id");
        }
        long before = taskCount(world.p1Id());
        world.pmember1().browser().post(tasksPath(world.p1()), Map.of("title", "6단계", "parentTaskId", parent))
                .expectProblem(422, "INVALID_PARENT_TASK");
        assertThat(taskCount(world.p1Id())).as("변화 없음").isEqualTo(before);
        assertThat(TaskApi.get(world.pmember1(), parent).<Integer>json("$.subtaskCount")).isZero();
    }

    /**
     * AC-380(a) 생성 — 뿌리의 보관되지 않은 자손 1,999(D-128 — 뿌리를 포함한 하위 트리 ≤ 2,000): 자손 1,998 인 뿌리 R(SQL 픽스처 — 두 단계,
     * 부모마다 자식 &lt; 200) 아래 깊은 곳의 생성은 201(1,999번째), 다음은 422 {@code LIMIT_EXCEEDED}(2,000번째 — 대상 부모는 자식이 200
     * 보다 적고 깊이도 맞아 자손 한도만이 이유다, WBS-01 L1) 이고 변화 없음. 보관된 자손은 세지 않는다 — 하나를 보관하면 다시 201. 다른
     * 뿌리 아래 생성은 R 의 자손 수와 무관하다.
     */
    @Test
    @Tag("AC-380")
    void aRootHoldsAtMostOneThousandNineHundredNinetyNineActiveDescendants() {
        ProjectWorld world = ProjectWorld.create(api, "tdesc");
        String root = createTask(world.pmember1(), world.p1(), "R");
        List<String> levelOne = TaskTreeFixture.insertActiveDescendants(jdbc, root, 1_998);
        String target = levelOne.getLast(); // 깊이 1, 자식 < 200
        assertThat(childCount(target)).as("전제: 대상 부모의 자식 < 200").isLessThan(200);

        String nineteenNinetyNine = createTask(world.pmember1(), world.p1(), "1,999번째", Map.of("parentTaskId", target))
                .json("$.id");
        long before = taskCount(world.p1Id());
        ApiResponse rejected = world.pmember1().browser()
                .post(tasksPath(world.p1()), Map.of("title", "2,000번째", "parentTaskId", nineteenNinetyNine))
                .expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(rejected.body()).contains("active descendants");
        world.pmember1().browser().post(tasksPath(world.p1()), Map.of("title", "2,000번째", "parentTaskId", root))
                .expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(taskCount(world.p1Id())).as("변화 없음").isEqualTo(before);

        TaskApi.archive(world.pmember1(), nineteenNinetyNine).expectStatus(200);
        createTask(world.pmember1(), world.p1(), "보관 뒤 다시 1,999번째", Map.of("parentTaskId", target));
        String otherRoot = createTask(world.pmember1(), world.p1(), "다른 뿌리");
        createTask(world.pmember1(), world.p1(), "다른 뿌리 아래", Map.of("parentTaskId", otherRoot));
    }

    /** 가입 연쇄 끝까지(D-053): 가입 → PERSONAL 워크스페이스 → 기본 프로젝트 "내 할 일" → 기본 상태 4종 → 개인 Todo 생성(AC-041). */
    @Test
    @Tag("AC-041")
    void aNewUserCreatesATodoInTheDefaultPersonalProjectRightAfterSigningUp() {
        RegisteredUser user = api.register("todo");
        Map<String, Object> personalProject = user.browser()
                .get("/api/v1/projects?workspaceId=" + user.personalWorkspaceId()).expectStatus(200)
                .<List<Map<String, Object>>>json("$.items").getFirst();
        assertThat(personalProject).containsEntry("name", "내 할 일");
        String projectId = (String) personalProject.get("id");

        ApiResponse created = createTask(user, projectId, "우유 사기", Map.of("assigneeId", user.id().toString()));

        Map<String, Object> task = created.jsonMap();
        assertThat(task).containsEntry("title", "우유 사기").containsEntry("priority", "NONE")
                .containsEntry("assigneeId", user.id().toString()).containsEntry("version", 0)
                .containsEntry("projectId", projectId).containsEntry("parentTaskId", null)
                .containsEntry("archived", false).containsEntry("archivedAt", null).containsEntry("completedAt", null)
                .containsEntry("milestone", null).containsEntry("subtaskCount", 0)
                .containsEntry("customFieldValues", List.of()).containsEntry("participantIds", List.of())
                .containsEntry("ancestors", List.of()).containsEntry("subtasks", List.of())
                .containsEntry("archivedViaParent", false)
                .containsEntry("archivedBy", null);
        assertThat(created.<String>json("$.status.nameKo")).isEqualTo("할 일");
        assertThat(created.<String>json("$.status.category")).isEqualTo("NOT_STARTED");
        assertThat(created.<String>json("$.project.name")).isEqualTo("내 할 일");
        assertThat(created.<String>json("$.project.workspaceId")).isEqualTo(user.personalWorkspaceId().toString());
        assertThat(created.<String>json("$.createdBy.id")).isEqualTo(user.id().toString());
        assertThat(created.<String>json("$.assignee.displayName")).isEqualTo(user.displayName());
        assertThat(created.<String>json("$.createdAt")).endsWith("Z");

        // 목록 맨 위(기본 정렬 createdAt,desc), 프로젝트 집계에 반영
        createTask(user, projectId, "나중 할 일");
        assertThat(user.browser().get(tasksPath(projectId)).expectStatus(200).<List<String>>json("$.items[*].title"))
                .containsExactly("나중 할 일", "우유 사기");
        assertThat(user.browser().get("/api/v1/projects/" + projectId).expectStatus(200)
                .<Integer>json("$.taskCounts.notStarted")).isEqualTo(2);
    }

    /** AC-043(사용자 정의 필드 제외 — Phase 4): 제출한 값이 응답과 이어지는 조회에 그대로, 부모의 하위 목록에 포함. */
    @Test
    @Tag("AC-043")
    void allSubmittedFieldsAreStoredAndReturned() {
        ProjectWorld world = ProjectWorld.create(api, "tcreate");
        String parent = TaskApi.createTask(world.manager1(), world.p1(), "부모 T1");
        String inProgress = statusId(world.p1Id(), "IN_PROGRESS");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("description", "  설명입니다  ");
        body.put("statusId", inProgress);
        body.put("assigneeId", world.manager1().id().toString());
        body.put("participantIds", List.of(world.viewer1().id().toString()));
        body.put("priority", "HIGH");
        body.put("startDate", "2026-10-26");
        body.put("dueDate", "2026-10-30");
        body.put("parentTaskId", parent);
        body.put("customFieldValues", List.of());
        ApiResponse created = createTask(world.pmember1(), world.p1(), "  하위 작업  ", body);
        String id = created.json("$.id");

        Map<String, Object> fetched = TaskApi.get(world.pmember1(), id).jsonMap();
        assertThat(fetched).isEqualTo(created.jsonMap());
        assertThat(fetched).containsEntry("title", "하위 작업").containsEntry("description", "설명입니다")
                .containsEntry("statusId", inProgress).containsEntry("priority", "HIGH")
                .containsEntry("startDate", "2026-10-26").containsEntry("dueDate", "2026-10-30")
                .containsEntry("parentTaskId", parent).containsEntry("version", 0)
                .containsEntry("participantIds", List.of(world.viewer1().id().toString()));
        assertThat(created.<String>json("$.parentTask.title")).isEqualTo("부모 T1");
        assertThat(created.<Boolean>json("$.parentTask.archived")).isFalse();
        assertThat(created.<String>json("$.participants[0].displayName")).isEqualTo(world.viewer1().displayName());
        assertThat(created.<String>json("$.status.category")).isEqualTo("IN_PROGRESS");

        ApiResponse parentView = TaskApi.get(world.pmember1(), parent);
        assertThat(parentView.<List<String>>json("$.subtasks[*].id")).containsExactly(id);
        assertThat(parentView.<Integer>json("$.subtaskCount")).isEqualTo(1);
        assertThat(created.<Integer>json("$.subtaskCount")).as("하위 Task 자신은 0").isZero();
        assertThat(activities(id)).singleElement().satisfies(activity -> {
            assertThat(activity.get("type")).isEqualTo("CREATED");
            assertThat(activity.get("cause")).isEqualTo("USER");
            assertThat(activity.get("field")).isNull();
            assertThat(activity.get("actor_id").toString()).isEqualTo(world.pmember1().id().toString());
        });
    }

    /** DONE 카테고리로 만들면 completedAt 이 설정된다(D-015). 열 안 위치는 열 끝(65,536 간격 — 스키마 명세 §4). */
    @Test
    void creatingInADoneStatusSetsCompletedAtAndPositionsAreAppended() {
        ProjectWorld world = ProjectWorld.create(api, "tdone");
        String done = statusId(world.p1Id(), "DONE");

        ApiResponse created = createTask(world.pmember1(), world.p1(), "끝난 일", Map.of("statusId", done));
        assertThat(created.<String>json("$.completedAt")).isNotNull().endsWith("Z");
        String second = createTask(world.pmember1(), world.p1(), "또 끝난 일", Map.of("statusId", done)).json("$.id");
        List<Long> positions = jdbc.sql("SELECT position FROM tasks WHERE project_id = :p ORDER BY position")
                .param("p", world.p1Id()).query(Long.class).list();
        assertThat(positions).containsExactly(65_536L, 131_072L);
        assertThat(second).isNotNull();
    }

    @Test
    @Tag("AC-042")
    void titleAndBodyValidationFollowTheContract() {
        ProjectWorld world = ProjectWorld.create(api, "tvalid");
        RegisteredUser actor = world.pmember1();
        String path = tasksPath(world.p1());

        assertField(actor.browser().post(path, Map.of("title", "")), "title", "REQUIRED");
        assertField(actor.browser().post(path, Map.of("title", " 　 ")), "title", "REQUIRED");
        assertField(actor.browser().post(path, Map.of("title", "가".repeat(201))), "title", "TOO_LONG");
        createTask(actor, world.p1(), "가".repeat(200));
        assertField(actor.browser().post(path, Map.of("description", "설명만")), "title", "REQUIRED");
        assertField(actor.browser().post(path, Map.of("title", "t", "description", "가".repeat(20_001))), "description",
                "TOO_LONG");
        assertField(actor.browser().post(path, Map.of("title", "t", "priority", "CRITICAL")), "priority",
                "INVALID_VALUE");
        assertField(actor.browser().post(path, Map.of("title", "t", "projectId", world.p1())), "projectId",
                "UNKNOWN_FIELD");
        assertField(actor.browser().post(path, Map.of("title", "t", "statusId", "not-a-uuid")), "statusId",
                "INVALID_FORMAT");
        Map<String, Object> nullStatus = new HashMap<>();
        nullStatus.put("title", "t");
        nullStatus.put("statusId", null);
        assertField(actor.browser().post(path, nullStatus), "statusId", "REQUIRED");
        Map<String, Object> nullPriority = new HashMap<>();
        nullPriority.put("title", "t");
        nullPriority.put("priority", null);
        assertField(actor.browser().post(path, nullPriority), "priority", "REQUIRED");
        actor.browser().post(path).expectProblem(400, "MALFORMED_REQUEST");
        actor.browser().post(path, "{\"title\": ").expectProblem(400, "MALFORMED_REQUEST");
        assertThat(taskCount(world.p1Id())).as("검증 실패는 Task 를 만들지 않는다").isEqualTo(1);
    }

    @Test
    @Tag("AC-044")
    void viewersAreForbiddenAndNonMembersSeeNothing() {
        ProjectWorld world = ProjectWorld.create(api, "tperm");
        String path = tasksPath(world.p1());

        world.viewer1().browser().post(path, Map.of("title", "뷰어")).expectProblem(403, "ACCESS_DENIED");
        ApiResponse hidden = world.wsmember2().browser().post(path, Map.of("title", "비구성원"))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        ApiResponse absent = world.wsmember2().browser().post(tasksPath(UUID.randomUUID().toString()),
                Map.of("title", "없는 곳")).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(hidden.problemWithoutTraceAndInstance()).isEqualTo(absent.problemWithoutTraceAndInstance());
        world.outsider().browser().post(path, Map.of("title", "외부인")).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(taskCount(world.p1Id())).isZero();

        // 워크스페이스 OWNER·ADMIN(암묵적 MANAGER)은 만들 수 있다
        createTask(world.owner1(), world.p1(), "소유자가 만듦");
        createTask(world.admin1(), world.p1(), "관리자가 만듦");
        api.anonymous().post(path, Map.of("title", "익명")).expectProblem(401, "AUTHENTICATION_REQUIRED");
        world.pmember1().browser().withoutCsrfHeader().post(path, Map.of("title", "위조"))
                .expectProblem(403, "CSRF_INVALID");
        world.pmember1().browser().post("/api/v1/projects/not-a-uuid/tasks", Map.of("title", "x"))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(taskCount(world.p1Id())).isEqualTo(2);
    }

    @Test
    void theStatusMustBeAnActiveStatusOfThisProject() {
        ProjectWorld world = ProjectWorld.create(api, "tstatus");
        String otherProject = createProject(world.manager1(), world.w1(), "다른 프로젝트");
        RegisteredUser actor = world.pmember1();
        String path = tasksPath(world.p1());

        actor.browser().post(path, Map.of("title", "t", "statusId", statusId(UUID.fromString(otherProject), "DONE")))
                .expectProblem(422, "INVALID_STATUS");
        actor.browser().post(path, Map.of("title", "t", "statusId", UUID.randomUUID().toString()))
                .expectProblem(422, "INVALID_STATUS");
        String cancelled = statusId(world.p1Id(), "CANCELLED");
        jdbc.sql("UPDATE workflow_statuses SET archived_at = :at WHERE id = :id")
                .param("at", LocalDateTime.of(2026, 10, 25, 0, 0)).param("id", UUID.fromString(cancelled)).update();
        actor.browser().post(path, Map.of("title", "t", "statusId", cancelled)).expectProblem(422, "INVALID_STATUS");
        assertThat(taskCount(world.p1Id())).isZero();
    }

    /** AC-182: VIEWER·같은 워크스페이스 비구성원·암묵적 MANAGER·다른 워크스페이스 사용자 모두 422 — 구분하지 않는다. */
    @Test
    @Tag("TS-02")
    @Tag("AC-182")
    void onlyExplicitManagersAndMembersCanBeAssignees() {
        ProjectWorld world = ProjectWorld.create(api, "tassign");
        String path = tasksPath(world.p1());
        for (RegisteredUser candidate : List.of(world.viewer1(), world.wsmember2(), world.owner1(), world.outsider())) {
            world.pmember1().browser().post(path, Map.of("title", "t", "assigneeId", candidate.id().toString()))
                    .expectProblem(422, "ASSIGNEE_NOT_ALLOWED");
        }
        world.pmember1().browser().post(path, Map.of("title", "t", "assigneeId", UUID.randomUUID().toString()))
                .expectProblem(422, "ASSIGNEE_NOT_ALLOWED");
        assertThat(taskCount(world.p1Id())).isZero();
        createTask(world.pmember1(), world.p1(), "매니저 담당", Map.of("assigneeId", world.manager1().id().toString()));
        Map<String, Object> unassigned = new HashMap<>();
        unassigned.put("title", "미배정");
        unassigned.put("assigneeId", null);
        assertThat(world.pmember1().browser().post(path, unassigned).expectStatus(201).<String>json("$.assignee"))
                .isNull();
    }

    /** AC-184(생성 쪽): 참여자는 프로젝트 구성원(역할 무관) — 비구성원 422, VIEWER 가능, 51명 400, 목록 안 중복 400. */
    @Test
    @Tag("TS-03")
    @Tag("AC-184")
    void participantsMustBeProjectMembersAndTheListIsBounded() {
        ProjectWorld world = ProjectWorld.create(api, "tpart");
        String path = tasksPath(world.p1());
        RegisteredUser actor = world.pmember1();

        actor.browser().post(path, Map.of("title", "t", "participantIds", List.of(world.wsmember2().id().toString())))
                .expectProblem(422, "PARTICIPANT_NOT_ALLOWED");
        actor.browser().post(path, Map.of("title", "t", "participantIds",
                List.of(world.viewer1().id().toString(), world.owner1().id().toString())))
                .expectProblem(422, "PARTICIPANT_NOT_ALLOWED");
        assertField(actor.browser().post(path, Map.of("title", "t", "participantIds",
                List.of(world.viewer1().id().toString(), world.viewer1().id().toString()))), "participantIds",
                "DUPLICATE");
        List<String> fiftyOne = IntStream.range(0, 51).mapToObj(i -> UUID.randomUUID().toString()).toList();
        assertField(actor.browser().post(path, Map.of("title", "t", "participantIds", fiftyOne)), "participantIds",
                "TOO_LONG");
        Map<String, Object> nullList = new HashMap<>();
        nullList.put("title", "t");
        nullList.put("participantIds", null);
        assertField(actor.browser().post(path, nullList), "participantIds", "REQUIRED");
        assertThat(taskCount(world.p1Id())).isZero();

        ApiResponse created = createTask(actor, world.p1(), "참여", Map.of("assigneeId", actor.id().toString(),
                "participantIds", List.of(world.viewer1().id().toString(), actor.id().toString())));
        assertThat(created.<List<String>>json("$.participantIds"))
                .containsExactlyInAnyOrder(world.viewer1().id().toString(), actor.id().toString());
    }

    @Test
    void theScheduleMustNotEndBeforeItStarts() {
        ProjectWorld world = ProjectWorld.create(api, "tsched");
        world.pmember1().browser().post(tasksPath(world.p1()), Map.of("title", "역순", "startDate", "2026-11-02",
                "dueDate", "2026-11-01")).expectProblem(422, "INVALID_SCHEDULE");
        createTask(world.pmember1(), world.p1(), "같은 날", Map.of("startDate", "2026-11-01", "dueDate", "2026-11-01"));
        createTask(world.pmember1(), world.p1(), "시작만", Map.of("startDate", "2026-11-01"));
        assertField(world.pmember1().browser().post(tasksPath(world.p1()), Map.of("title", "t", "dueDate", "2026-13-01")),
                "dueDate", "INVALID_FORMAT");
        assertThat(taskCount(world.p1Id())).isEqualTo(2);
    }

    /**
     * 이 프로젝트에서 해석되지 않는 필드(무작위 ID — 필드가 없는 프로젝트)에 값을 제출하면 422 {@code CUSTOM_FIELD_NOT_IN_PROJECT},
     * 위치는 {@code customFieldValues.<제출한 fieldId>}(D-050·D-060 — fieldKey 를 드러내지 않는다). 형식 위반은 그보다 먼저 400 이고
     * 위치는 같다(접근 확인 전 판정). 빈 배열은 통과한다. 실제 필드가 있는 경우는 {@code customfield.CustomFieldValueIntegrationTest}.
     */
    @Test
    void customFieldValuesAreRejectedUntilFieldsExist() {
        ProjectWorld world = ProjectWorld.create(api, "tfield");
        String path = tasksPath(world.p1());
        RegisteredUser actor = world.pmember1();
        String fieldId = UUID.randomUUID().toString();
        String otherFieldId = UUID.randomUUID().toString();

        ApiResponse rejected = actor.browser().post(path, Map.of("title", "t", "customFieldValues", List.of(
                Map.of("fieldId", fieldId, "fieldType", "NUMBER", "value", 5),
                Map.of("fieldId", otherFieldId, "fieldType", "TEXT", "value", "메모"))))
                .expectProblem(422, "CUSTOM_FIELD_NOT_IN_PROJECT");
        assertThat(rejected.<List<String>>json("$.fieldErrors[*].field"))
                .containsExactlyInAnyOrder("customFieldValues." + fieldId, "customFieldValues." + otherFieldId);
        assertThat(taskCount(world.p1Id())).as("INSERT 뒤의 거부도 전체 롤백").isZero();

        Map<String, Object> clearing = new HashMap<>();
        clearing.put("fieldId", fieldId);
        clearing.put("fieldType", "USER");
        clearing.put("value", null);
        actor.browser().post(path, Map.of("title", "t", "customFieldValues", List.of(clearing)))
                .expectProblem(422, "CUSTOM_FIELD_NOT_IN_PROJECT");

        // 형식(400) — 위치는 배열 인덱스가 아니라 제출한 fieldId
        assertField(actor.browser().post(path, Map.of("title", "t", "customFieldValues",
                List.of(Map.of("fieldId", fieldId, "fieldType", "TEXT", "value", "가".repeat(5_001))))),
                "customFieldValues." + fieldId, "TOO_LONG");
        assertField(actor.browser().post(path, Map.of("title", "t", "customFieldValues",
                List.of(Map.of("fieldId", fieldId, "fieldType", "NUMBER", "value", 0.1234567891)))),
                "customFieldValues." + fieldId, "OUT_OF_RANGE");
        assertField(actor.browser().post(path, "{\"title\":\"t\",\"customFieldValues\":[{\"fieldId\":\"" + fieldId
                + "\",\"fieldType\":\"NUMBER\",\"value\":1234567890123.456}]}"), "customFieldValues." + fieldId,
                "OUT_OF_RANGE");
        assertField(actor.browser().post(path, Map.of("title", "t", "customFieldValues",
                List.of(Map.of("fieldId", fieldId, "fieldType", "NUMBER", "value", "5")))),
                "customFieldValues." + fieldId, "INVALID_FORMAT");
        assertField(actor.browser().post(path, Map.of("title", "t", "customFieldValues",
                List.of(Map.of("fieldId", fieldId, "fieldType", "DATETIME", "value", "2026-10-25T08:00:00.1234567Z")))),
                "customFieldValues." + fieldId, "INVALID_FORMAT");
        assertField(actor.browser().post(path, Map.of("title", "t", "customFieldValues",
                List.of(Map.of("fieldId", fieldId, "fieldType", "MULTI_SELECT", "value", List.of())))),
                "customFieldValues." + fieldId, "TOO_SHORT");
        assertField(actor.browser().post(path, Map.of("title", "t", "customFieldValues",
                List.of(Map.of("fieldId", fieldId, "fieldType", "COLOR", "value", "red")))),
                "customFieldValues." + fieldId, "INVALID_VALUE");
        assertField(actor.browser().post(path, Map.of("title", "t", "customFieldValues",
                List.of(Map.of("fieldId", fieldId, "fieldType", "TEXT")))), "customFieldValues." + fieldId, "REQUIRED");
        assertField(actor.browser().post(path, Map.of("title", "t", "customFieldValues", List.of(
                Map.of("fieldId", fieldId, "fieldType", "TEXT", "value", "a"),
                Map.of("fieldId", fieldId, "fieldType", "TEXT", "value", "b")))), "customFieldValues." + fieldId,
                "DUPLICATE");
        assertField(actor.browser().post(path, Map.of("title", "t", "customFieldValues",
                List.of(Map.of("fieldType", "TEXT", "value", "a")))), "customFieldValues[0].fieldId", "REQUIRED");
        assertField(actor.browser().post(path, Map.of("title", "t", "customFieldValues",
                List.of(Map.of("fieldId", fieldId, "fieldType", "TEXT", "value", "a", "fieldKey", "x")))),
                "customFieldValues[0].fieldKey", "UNKNOWN_FIELD");
        assertThat(taskCount(world.p1Id())).isZero();
    }

    /** 보관된 프로젝트는 읽기 전용(409 {@code PROJECT_ARCHIVED}) — 단, 역할 403 이 먼저다(README §2.2). */
    @Test
    @Tag("AC-029")
    void archivedProjectsAreReadOnly() {
        ProjectWorld world = ProjectWorld.create(api, "tparch");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "보관 전");
        world.manager1().browser().post("/api/v1/projects/" + world.p1() + "/archive",
                Map.of("version", projectVersion(world.manager1(), world.p1()))).expectStatus(200);

        world.pmember1().browser().post(tasksPath(world.p1()), Map.of("title", "보관 후"))
                .expectProblem(409, "PROJECT_ARCHIVED");
        world.viewer1().browser().post(tasksPath(world.p1()), Map.of("title", "보관 후"))
                .expectProblem(403, "ACCESS_DENIED");
        TaskApi.get(world.viewer1(), task);
        world.pmember1().browser().get(tasksPath(world.p1())).expectStatus(200);
        assertThat(taskCount(world.p1Id())).isEqualTo(1);
    }

    @Test
    void anAddedMemberCanBeAssignedImmediately() {
        ProjectWorld world = ProjectWorld.create(api, "tadded");
        addProjectMember(world.manager1(), world.p1(), world.wsmember2(), "MEMBER");
        createTask(world.pmember1(), world.p1(), "새 구성원 담당", Map.of("assigneeId", world.wsmember2().id().toString()));
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private String statusId(UUID projectId, String category) {
        return jdbc.sql("SELECT id FROM workflow_statuses WHERE project_id = :p AND category = :c")
                .param("p", projectId).param("c", category).query(UUID.class).single().toString();
    }

    private long taskCount(UUID projectId) {
        return jdbc.sql("SELECT COUNT(*) FROM tasks WHERE project_id = :p").param("p", projectId).query(Long.class)
                .single();
    }

    private List<Map<String, Object>> activities(String taskId) {
        return jdbc.sql("SELECT type, field, cause, actor_id FROM task_activities WHERE task_id = :t ORDER BY id")
                .param("t", UUID.fromString(taskId)).query().listOfRows();
    }

    static void assertField(ApiResponse response, String field, String code) {
        response.expectProblem(400, "VALIDATION_FAILED");
        List<Map<String, Object>> errors = response.json("$.fieldErrors");
        assertThat(errors).as("fieldErrors — 본문: %s", response.body())
                .anySatisfy(error -> {
                    assertThat(error.get("field")).isEqualTo(field);
                    assertThat(error.get("code")).isEqualTo(code);
                });
    }

    private long childCount(String parentId) {
        return jdbc.sql("SELECT COUNT(*) FROM tasks WHERE parent_task_id = :t").param("t", UUID.fromString(parentId))
                .query(Long.class).single();
    }
}
