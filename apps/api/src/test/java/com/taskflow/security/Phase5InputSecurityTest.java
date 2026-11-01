package com.taskflow.security;

import static com.taskflow.security.SecurityWorld.Actor.NONMEM;
import static com.taskflow.security.SecurityWorld.Actor.OTHER;
import static com.taskflow.support.api.MilestoneApi.createMilestone;
import static com.taskflow.support.api.MilestoneApi.milestonePath;
import static com.taskflow.support.api.MilestoneApi.milestonesPath;
import static com.taskflow.support.api.TaskApi.boardPath;
import static com.taskflow.support.api.TaskApi.createTask;
import static com.taskflow.support.api.TaskApi.dependenciesPath;
import static com.taskflow.support.api.TaskApi.dependency;
import static com.taskflow.support.api.TaskApi.dependencyPath;
import static com.taskflow.support.api.TaskApi.schedulePath;
import static com.taskflow.support.api.TaskApi.statusPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static com.taskflow.support.api.TaskApi.timelinePath;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.taskflow.security.SecurityWorld.Actor;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.CustomFieldApi;
import com.taskflow.support.api.MilestoneApi;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.api.WorkflowApi;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/**
 * P5-T06 반증 — Phase 5 입력 경계: CSRF(새 쓰기 10종 × 토큰 위조 방식 5가지, 실재 대상), 대량 할당(서버 소유·모르는 속성), JSON 스칼라
 * 엄격성·날짜 범위(D-063 이 새 요청 DTO 에도 걸리는가), 쿼리 남용(정렬 키·담당자·우선순위·검색어·형식), 쿼리 불리언의 엄격한 해석
 * (P5-S-03 수정 회귀 — D-069: {@code true}·{@code false} 만). 거부된 요청은 아무것도 바꾸지 않는다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase5InputSecurityTest extends IntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private SecurityWorld world;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "p5in");
    }

    private record Write(String operationId, HttpMethod method, String path, Object body) {
    }

    /** 실재 대상에 대한 Phase 5 쓰기 10종 — 대상이 서로 겹치지 않아 대조군이 차례로 보내도 모두 성공한다. */
    private List<Write> writes(String project) {
        RegisteredUser member = world.member;
        String inProgress = WorkflowApi.statusId(world.manager, project, "In Progress");
        String statusTask = createTask(member, project, "CSRF 상태 Task");
        String scheduleTask = createTask(member, project, "CSRF 일정 Task");
        String successor = createTask(member, project, "CSRF 후행");
        String predecessor = createTask(member, project, "CSRF 선행");
        String other = createTask(member, project, "CSRF 다른 Task");
        String dependencyId = dependency(member, predecessor, other);
        String updated = createMilestone(world.manager, project, "CSRF 수정 마일스톤", "2026-12-01");
        String toArchive = createMilestone(world.manager, project, "CSRF 보관할 마일스톤", "2026-12-01");
        String archivedMilestone = createMilestone(world.manager, project, "CSRF 보관 마일스톤", "2026-12-02");
        MilestoneApi.archive(world.manager, project, archivedMilestone).expectStatus(200);
        String linkTarget = createMilestone(world.manager, project, "CSRF 연결할 마일스톤", "2026-12-03");
        String linkTask = createTask(member, project, "CSRF 연결할 Task");
        String linkedMilestone = createMilestone(world.manager, project, "CSRF 연결 마일스톤", "2026-12-03");
        String linkedTask = createTask(member, project, "CSRF 연결된 Task");
        MilestoneApi.link(member, linkedMilestone, linkedTask).expectStatus(200);
        return List.of(
                new Write("changeTaskStatus", HttpMethod.PATCH, statusPath(statusTask),
                        Map.of("version", 0, "statusId", inProgress)),
                new Write("changeTaskSchedule", HttpMethod.PATCH, schedulePath(scheduleTask),
                        Map.of("version", 0, "startDate", "2026-12-01", "dueDate", "2026-12-05")),
                new Write("addTaskDependency", HttpMethod.POST, dependenciesPath(successor),
                        Map.of("predecessorTaskId", predecessor)),
                new Write("removeTaskDependency", HttpMethod.DELETE, dependencyPath(other, dependencyId), null),
                new Write("createMilestone", HttpMethod.POST, milestonesPath(project),
                        Map.of("name", "CSRF 새 마일스톤", "dueDate", "2026-12-24")),
                new Write("updateMilestone", HttpMethod.PATCH, milestonePath(updated),
                        Map.of("version", 0, "name", "CSRF 바뀐 이름")),
                new Write("archiveMilestone", HttpMethod.POST, milestonePath(toArchive) + "/archive",
                        Map.of("version", 0)),
                new Write("restoreMilestone", HttpMethod.POST, milestonePath(archivedMilestone) + "/restore",
                        Map.of("version", 1)),
                new Write("linkMilestoneTasks", HttpMethod.POST, MilestoneApi.tasksPath(linkTarget),
                        Map.of("taskIds", List.of(linkTask))),
                new Write("unlinkMilestoneTask", HttpMethod.DELETE, MilestoneApi.taskPath(linkedMilestone, linkedTask),
                        null));
    }

    // ── CSRF ─────────────────────────────────────────────────────────────────────

    /**
     * 실재 대상에 대한 Phase 5 쓰기 10종을 ① 헤더 없이 ② 틀린 토큰 헤더로 ③ 토큰을 {@code _csrf} 쿼리 파라미터로만 ④ 다른 사용자 세션의
     * 토큰을 헤더로 ⑤ 토큰을 폼 본문 {@code _csrf} 로만(application/x-www-form-urlencoded — 사전 요청 없이 보낼 수 있는 모양) 보내면 모두
     * 403 {@code CSRF_INVALID} 이고 아무것도 바뀌지 않는다(D-012·D-012a, C-01·C-02·C-03). 같은 요청에 올바른 헤더를 붙이면(대조군) 성공한다.
     */
    @Test
    void forgedWritesOnRealTargetsAreRejectedAndChangeNothing() {
        String project = world.freshProject(world.uniqueName("CSRF"), false);
        List<Write> writes = writes(project);
        Map<String, Object> before = snapshot(project);
        RegisteredUser manager = world.manager;
        Client forged = manager.browser().withoutCsrfHeader();
        String token = manager.browser().csrfToken();
        String strangerToken = world.outsider.browser().csrfToken();
        assertThat(strangerToken).as("전제: 다른 세션의 토큰은 다르다").isNotEqualTo(token);

        SoftAssertions softly = new SoftAssertions();
        for (Write write : writes) {
            Map<String, ApiResponse> attempts = new LinkedHashMap<>();
            attempts.put("헤더 없음", forged.perform(write.method(), json(write)));
            attempts.put("틀린 토큰", forged.perform(write.method(), json(write).header(Client.CSRF_HEADER, "not-the-token")));
            attempts.put("_csrf 쿼리", forged.perform(write.method(), json(write, "?_csrf=" + token)));
            attempts.put("다른 세션의 토큰", forged.perform(write.method(),
                    json(write).header(Client.CSRF_HEADER, strangerToken)));
            attempts.put("폼 본문 _csrf", forged.perform(write.method(), request(write.method(), write.path())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).content("_csrf=" + token)));
            attempts.forEach((how, response) -> {
                String cell = write.operationId() + " × " + how;
                softly.assertThat(response.status()).as("%s — %s", cell, response.body()).isEqualTo(403);
                softly.assertThat(response.code()).as(cell).isEqualTo("CSRF_INVALID");
            });
        }
        softly.assertAll();
        assertThat(snapshot(project)).as("CSRF 로 거부된 쓰기는 아무것도 바꾸지 않는다").isEqualTo(before);
        // 대조군 — 같은 요청에 헤더를 붙이면 성공한다(요청이 올바르다는 증거)
        for (Write write : writes) {
            ApiResponse ok = manager.browser().perform(write.method(), write.path(), write.body());
            assertThat(ok.status()).as("%s — 대조군: %s", write.operationId(), ok.body()).isBetween(200, 204);
        }
    }

    // ── 대량 할당 · JSON 엄격성 · 날짜 범위 ──────────────────────────────────────────────

    /**
     * 서버가 정하는 속성·계약에 없는 속성은 바인딩되지 않고 400 {@code UNKNOWN_FIELD}(그 경로) — 마일스톤 생성의 {@code status}·
     * {@code version}·{@code id}·{@code projectId}·{@code archived(At)}·{@code taskCounts}, 수정의 내부 표시 {@code descriptionSent}·
     * {@code projectId}, 보관의 {@code archived}, 연결의 {@code version}·{@code milestoneId}, 상태 변경의 {@code completedAt}·
     * {@code statusCategory}·{@code title}, 일정 변경의 {@code startDateSent}·{@code title}, 의존성 추가의 {@code version}·
     * {@code successorTaskId}·{@code projectId}·{@code id}·{@code createdBy}. 아무것도 바뀌지 않는다.
     */
    @Test
    void serverOwnedAndUnknownPropertiesNeverBind() {
        String project = world.freshProject(world.uniqueName("대량 할당"), false);
        String task = createTask(world.member, project, "대량 할당 Task");
        String predecessor = createTask(world.member, project, "대량 할당 선행");
        String milestone = createMilestone(world.manager, project, "대량 할당 마일스톤", "2026-12-01");
        String inProgress = WorkflowApi.statusId(world.manager, project, "In Progress");
        String random = UUID.randomUUID().toString();
        Map<String, Object> before = snapshot(project);

        record Case(String operationId, HttpMethod method, String path, Map<String, Object> base, String field,
                Object value) {
        }
        Map<String, Object> create = Map.of("name", "x", "dueDate", "2026-12-24");
        Map<String, Object> update = Map.of("version", 0, "name", "y");
        Map<String, Object> link = Map.of("taskIds", List.of(task));
        Map<String, Object> status = Map.of("version", 0, "statusId", inProgress);
        Map<String, Object> schedule = new LinkedHashMap<>();
        schedule.put("version", 0);
        schedule.put("startDate", "2026-12-01");
        schedule.put("dueDate", null);
        Map<String, Object> add = Map.of("predecessorTaskId", predecessor);
        List<Case> cases = List.of(
                new Case("createMilestone", HttpMethod.POST, milestonesPath(project), create, "status", "COMPLETED"),
                new Case("createMilestone", HttpMethod.POST, milestonesPath(project), create, "version", 7),
                new Case("createMilestone", HttpMethod.POST, milestonesPath(project), create, "id", random),
                new Case("createMilestone", HttpMethod.POST, milestonesPath(project), create, "projectId", random),
                new Case("createMilestone", HttpMethod.POST, milestonesPath(project), create, "archived", true),
                new Case("createMilestone", HttpMethod.POST, milestonesPath(project), create, "archivedAt",
                        "2026-01-01T00:00:00Z"),
                new Case("createMilestone", HttpMethod.POST, milestonesPath(project), create, "taskCounts", Map.of()),
                new Case("updateMilestone", HttpMethod.PATCH, milestonePath(milestone), update, "descriptionSent", true),
                new Case("updateMilestone", HttpMethod.PATCH, milestonePath(milestone), update, "projectId", random),
                new Case("updateMilestone", HttpMethod.PATCH, milestonePath(milestone), update, "archived", true),
                new Case("archiveMilestone", HttpMethod.POST, milestonePath(milestone) + "/archive",
                        Map.of("version", 0), "archived", false),
                new Case("linkMilestoneTasks", HttpMethod.POST, MilestoneApi.tasksPath(milestone), link, "version", 0),
                new Case("linkMilestoneTasks", HttpMethod.POST, MilestoneApi.tasksPath(milestone), link, "milestoneId",
                        random),
                new Case("changeTaskStatus", HttpMethod.PATCH, statusPath(task), status, "completedAt",
                        "2026-01-01T00:00:00Z"),
                new Case("changeTaskStatus", HttpMethod.PATCH, statusPath(task), status, "statusCategory", "DONE"),
                new Case("changeTaskStatus", HttpMethod.PATCH, statusPath(task), status, "title", "x"),
                new Case("changeTaskSchedule", HttpMethod.PATCH, schedulePath(task), schedule, "startDateSent", true),
                new Case("changeTaskSchedule", HttpMethod.PATCH, schedulePath(task), schedule, "title", "x"),
                new Case("addTaskDependency", HttpMethod.POST, dependenciesPath(task), add, "version", 0),
                new Case("addTaskDependency", HttpMethod.POST, dependenciesPath(task), add, "successorTaskId", random),
                new Case("addTaskDependency", HttpMethod.POST, dependenciesPath(task), add, "projectId", random),
                new Case("addTaskDependency", HttpMethod.POST, dependenciesPath(task), add, "id", random),
                new Case("addTaskDependency", HttpMethod.POST, dependenciesPath(task), add, "createdBy",
                        world.outsider.id().toString()));
        SoftAssertions softly = new SoftAssertions();
        for (Case c : cases) {
            Map<String, Object> body = new LinkedHashMap<>(c.base());
            body.put(c.field(), c.value());
            ApiResponse response = world.manager.browser().perform(c.method(), c.path(), body);
            fieldError(softly, c.operationId() + "." + c.field(), response, c.field(), "UNKNOWN_FIELD");
        }
        softly.assertAll();
        assertThat(snapshot(project)).as("바인딩되지 않았다").isEqualTo(before);
    }

    /**
     * D-063(JSON 엄격·날짜 범위)이 Phase 5 의 새 요청 DTO 에도 걸린다 — 문자열·불리언·소수 {@code version}, 숫자 ID, enum 서수·소문자·
     * {@code DEFAULT} 상수 이름, 숫자·배열·시각이 붙은·실재하지 않는 날짜, 범위 밖 연도(0999 → {@code OUT_OF_RANGE}, 10000 → 형식 위반),
     * 객체로 감싼 날짜, 문자열·객체 {@code taskIds}·숫자 항목, {@code long} 을 넘는 {@code version} → 400(500 없음). 아무것도 바뀌지 않는다.
     */
    @Test
    void phase5RequestBodiesAreStrictAboutTypesAndDates() {
        String project = world.freshProject(world.uniqueName("엄격"), false);
        String task = createTask(world.member, project, "엄격 Task");
        String predecessor = createTask(world.member, project, "엄격 선행");
        String milestone = createMilestone(world.manager, project, "엄격 마일스톤", "2026-12-01");
        String inProgress = WorkflowApi.statusId(world.manager, project, "In Progress");
        Map<String, Object> before = snapshot(project);

        record Case(String label, HttpMethod method, String path, String json, String field, String code) {
        }
        String ms = milestonesPath(project);
        String mp = milestonePath(milestone);
        String sp = statusPath(task);
        String sch = schedulePath(task);
        String dp = dependenciesPath(task);
        String lp = MilestoneApi.tasksPath(milestone);
        List<Case> cases = List.of(
                new Case("생성 name 숫자", HttpMethod.POST, ms, "{\"name\":123,\"dueDate\":\"2026-12-01\"}", "name",
                        "INVALID_FORMAT"),
                new Case("생성 description 불리언", HttpMethod.POST, ms,
                        "{\"name\":\"x\",\"dueDate\":\"2026-12-01\",\"description\":true}", "description", "INVALID_FORMAT"),
                new Case("생성 dueDate 숫자", HttpMethod.POST, ms, "{\"name\":\"x\",\"dueDate\":20261201}", "dueDate",
                        "INVALID_FORMAT"),
                new Case("생성 dueDate 배열", HttpMethod.POST, ms, "{\"name\":\"x\",\"dueDate\":[2026,12,1]}", "dueDate",
                        "INVALID_FORMAT"),
                new Case("생성 dueDate 0999", HttpMethod.POST, ms, "{\"name\":\"x\",\"dueDate\":\"0999-12-31\"}",
                        "dueDate", "OUT_OF_RANGE"),
                new Case("생성 dueDate 10000", HttpMethod.POST, ms, "{\"name\":\"x\",\"dueDate\":\"10000-01-01\"}",
                        "dueDate", "INVALID_FORMAT"),
                new Case("생성 dueDate 2026-02-29", HttpMethod.POST, ms, "{\"name\":\"x\",\"dueDate\":\"2026-02-29\"}",
                        "dueDate", "INVALID_FORMAT"),
                new Case("생성 dueDate 시각 붙음", HttpMethod.POST, ms,
                        "{\"name\":\"x\",\"dueDate\":\"2026-12-01T00:00:00Z\"}", "dueDate", "INVALID_FORMAT"),
                new Case("생성 dueDate 빈 문자열", HttpMethod.POST, ms, "{\"name\":\"x\",\"dueDate\":\"\"}", "dueDate",
                        "INVALID_FORMAT"),
                new Case("수정 version 문자열", HttpMethod.PATCH, mp, "{\"version\":\"0\",\"name\":\"y\"}", "version",
                        "INVALID_FORMAT"),
                new Case("수정 version 0.9", HttpMethod.PATCH, mp, "{\"version\":0.9,\"name\":\"y\"}", "version",
                        "INVALID_FORMAT"),
                new Case("수정 version 1.0", HttpMethod.PATCH, mp, "{\"version\":1.0,\"name\":\"y\"}", "version",
                        "INVALID_FORMAT"),
                new Case("수정 version 음수", HttpMethod.PATCH, mp, "{\"version\":-1,\"name\":\"y\"}", "version",
                        "OUT_OF_RANGE"),
                new Case("수정 status 서수", HttpMethod.PATCH, mp, "{\"version\":0,\"status\":1}", "status",
                        "INVALID_FORMAT"),
                new Case("수정 status 소문자", HttpMethod.PATCH, mp, "{\"version\":0,\"status\":\"completed\"}", "status",
                        "INVALID_VALUE"),
                new Case("수정 dueDate 0999", HttpMethod.PATCH, mp, "{\"version\":0,\"dueDate\":\"0999-12-31\"}",
                        "dueDate", "OUT_OF_RANGE"),
                new Case("수정 dueDate null", HttpMethod.PATCH, mp, "{\"version\":0,\"dueDate\":null}", "dueDate",
                        "REQUIRED"),
                new Case("보관 version 문자열", HttpMethod.POST, mp + "/archive", "{\"version\":\"0\"}", "version",
                        "INVALID_FORMAT"),
                new Case("연결 taskIds 문자열", HttpMethod.POST, lp, "{\"taskIds\":\"" + task + "\"}", "taskIds",
                        "INVALID_FORMAT"),
                new Case("연결 taskIds 객체", HttpMethod.POST, lp, "{\"taskIds\":{}}", "taskIds", "INVALID_FORMAT"),
                new Case("연결 taskIds 숫자 항목", HttpMethod.POST, lp, "{\"taskIds\":[123]}", "taskIds[0]",
                        "INVALID_FORMAT"),
                new Case("연결 대소문자만 다른 중복", HttpMethod.POST, lp,
                        "{\"taskIds\":[\"" + task + "\",\"" + task.toUpperCase() + "\"]}", "taskIds", "DUPLICATE"),
                new Case("상태 statusId 숫자", HttpMethod.PATCH, sp, "{\"version\":0,\"statusId\":123}", "statusId",
                        "INVALID_FORMAT"),
                new Case("상태 version 불리언", HttpMethod.PATCH, sp,
                        "{\"version\":true,\"statusId\":\"" + inProgress + "\"}", "version", "INVALID_FORMAT"),
                new Case("일정 dueDate 누락", HttpMethod.PATCH, sch, "{\"version\":0,\"startDate\":\"2026-12-01\"}",
                        "dueDate", "REQUIRED"),
                new Case("일정 startDate 숫자", HttpMethod.PATCH, sch,
                        "{\"version\":0,\"startDate\":20261201,\"dueDate\":null}", "startDate", "INVALID_FORMAT"),
                new Case("일정 startDate 0999", HttpMethod.PATCH, sch,
                        "{\"version\":0,\"startDate\":\"0999-12-31\",\"dueDate\":null}", "startDate", "OUT_OF_RANGE"),
                new Case("일정 dueDate 10000", HttpMethod.PATCH, sch,
                        "{\"version\":0,\"startDate\":null,\"dueDate\":\"10000-01-01\"}", "dueDate", "INVALID_FORMAT"),
                new Case("일정 startDate 객체", HttpMethod.PATCH, sch,
                        "{\"version\":0,\"startDate\":{\"value\":\"2026-12-01\"},\"dueDate\":null}", "startDate",
                        "INVALID_FORMAT"),
                new Case("의존성 type 서수", HttpMethod.POST, dp,
                        "{\"predecessorTaskId\":\"" + predecessor + "\",\"type\":0}", "type", "INVALID_FORMAT"),
                new Case("의존성 type 소문자", HttpMethod.POST, dp,
                        "{\"predecessorTaskId\":\"" + predecessor + "\",\"type\":\"finish_to_start\"}", "type",
                        "INVALID_VALUE"),
                new Case("의존성 type 상수 이름 DEFAULT", HttpMethod.POST, dp,
                        "{\"predecessorTaskId\":\"" + predecessor + "\",\"type\":\"DEFAULT\"}", "type", "INVALID_VALUE"),
                new Case("의존성 predecessorTaskId 숫자", HttpMethod.POST, dp, "{\"predecessorTaskId\":123}",
                        "predecessorTaskId", "INVALID_FORMAT"),
                new Case("의존성 predecessorTaskId 배열", HttpMethod.POST, dp,
                        "{\"predecessorTaskId\":[\"" + predecessor + "\"]}", "predecessorTaskId", "INVALID_FORMAT"));
        SoftAssertions softly = new SoftAssertions();
        for (Case c : cases) {
            ApiResponse response = world.manager.browser().perform(c.method(), c.path(), c.json());
            fieldError(softly, c.label(), response, c.field(), c.code());
        }
        ApiResponse overflow = world.manager.browser().patch(mp, "{\"version\":9223372036854775808,\"name\":\"y\"}");
        softly.assertThat(overflow.status()).as("long 을 넘는 version — 500 이 아니라 400: %s", overflow.body())
                .isEqualTo(400);
        softly.assertAll();
        assertThat(snapshot(project)).as("거부된 본문은 아무것도 바꾸지 않는다").isEqualTo(before);
    }

    // ── 쿼리 남용 ─────────────────────────────────────────────────────────────────

    /**
     * 보드·타임라인(·리스트의 {@code milestoneId})의 쿼리 입력 상한 — 정렬 키 4개 {@code TOO_LONG}, 보드에 없는 {@code status} 정렬·SQL
     * 조각·대문자 방향 {@code INVALID_VALUE}, 담당자 51개 {@code TOO_LONG}·중복 {@code DUPLICATE}, 우선순위 중복, {@code q} 0자
     * {@code TOO_SHORT}·101자 {@code TOO_LONG}(100자는 200), UUID 가 아닌·두 번 준 {@code milestoneId}, 불리언이 아닌
     * {@code unassigned}·{@code archived} → 400 {@code VALIDATION_FAILED}. 쿼리 검사는 리소스 접근보다 먼저라(README §2.2) 읽을 수 없는
     * 프로젝트·무작위 프로젝트에서도 같은 400 이다(존재 오라클 없음).
     */
    @Test
    void viewQueriesAreBoundedAndValidatedBeforeAccess() {
        String project = world.freshProject(world.uniqueName("쿼리"), false);
        StringBuilder assignees = new StringBuilder();
        for (int i = 0; i < 51; i++) {
            assignees.append(i == 0 ? "" : "&").append("assigneeId=").append(UUID.randomUUID());
        }
        String one = UUID.randomUUID().toString();
        record Case(String query, String field, String code) {
        }
        List<Case> board = List.of(
                new Case("sort=title&sort=priority&sort=dueDate&sort=createdAt", "sort", "TOO_LONG"),
                new Case("sort=status", "sort", "INVALID_VALUE"),
                new Case("sort=title;DROP%20TABLE%20tasks", "sort", "INVALID_VALUE"),
                new Case("sort=title,DESC", "sort", "INVALID_VALUE"),
                new Case(assignees.toString(), "assigneeId", "TOO_LONG"),
                new Case("assigneeId=" + one + "&assigneeId=" + one.toUpperCase(), "assigneeId", "DUPLICATE"),
                new Case("priority=LOW&priority=LOW", "priority", "DUPLICATE"),
                new Case("q=", "q", "TOO_SHORT"),
                new Case("q=" + "가".repeat(101), "q", "TOO_LONG"),
                new Case("milestoneId=not-a-uuid", "milestoneId", "INVALID_FORMAT"),
                new Case("milestoneId=" + one + "&milestoneId=" + UUID.randomUUID(), "milestoneId", "INVALID_FORMAT"),
                new Case("unassigned=maybe", "unassigned", "INVALID_FORMAT"));
        List<Case> timeline = board.stream().filter(c -> !c.query().startsWith("sort=")).toList();
        SoftAssertions softly = new SoftAssertions();
        for (String base : List.of("board", "timeline")) {
            for (Case c : base.equals("board") ? board : timeline) {
                for (String target : List.of(project, UUID.randomUUID().toString())) {
                    for (Actor actor : List.of(Actor.VIEWER, OTHER, NONMEM)) {
                        String path = (base.equals("board") ? boardPath(target) : timelinePath(target)) + "?" + c.query();
                        ApiResponse response = world.client(actor).get(path);
                        fieldError(softly, base + " × " + actor + " × " + c.query(), response, c.field(), c.code());
                    }
                }
            }
        }
        fieldError(softly, "listMilestones archived=maybe",
                world.viewer.browser().get(milestonesPath(project) + "?archived=maybe"), "archived", "INVALID_FORMAT");
        fieldError(softly, "listTasks milestoneId 형식",
                world.viewer.browser().get(tasksPath(project) + "?milestoneId=x"), "milestoneId", "INVALID_FORMAT");
        softly.assertThat(world.viewer.browser().get(boardPath(project) + "?q=" + "가".repeat(100)).status())
                .as("q 100자(코드 포인트)는 된다").isEqualTo(200);
        softly.assertThat(world.viewer.browser().get(boardPath(project) + "?q=" + "😀".repeat(100)).status())
                .as("q 는 코드 포인트로 센다 — 4바이트 문자 100개").isEqualTo(200);
        softly.assertAll();
    }

    /**
     * <b>P5-S-03 (LOW) 수정 회귀 — 쿼리 불리언은 {@code true}·{@code false}(소문자 그대로)만(D-069).</b> 모든 오퍼레이션의 불리언 쿼리
     * (계약 {@code ArchivedQuery}·{@code IncludeArchivedQuery}·{@code TaskUnassignedQuery} — {@code listProjects}·{@code listTasks}·
     * {@code getBoard}·{@code getTimeline}·{@code listMilestones}·{@code listWorkflowStatuses}·{@code listCustomFields})가 Spring 기본
     * 철자({@code yes}·{@code on}·{@code 1}·{@code TRUE} …)·앞뒤 공백·빈 값·값 없는 이름을 400 {@code VALIDATION_FAILED}
     * ({@code INVALID_FORMAT}, 위치 = 파라미터 이름)로 거부한다. 고치기 전에는 {@code yes}·{@code on}·{@code 1}·{@code TRUE} 가 true,
     * {@code no}·{@code off}·{@code 0}·{@code FALSE} 가 false, 빈 값이 기본값이었다. 쿼리 검사는 리소스 접근보다 먼저라 읽을 수 없는
     * 사용자·무작위 프로젝트에도 같은 400 이다(존재 오라클 없음). 같은 파라미터를 두 번 주면 첫 값(Spring 기본 — D-069 기록), 첫 값이 두
     * 철자가 아니면 400.
     */
    @Test
    void p5s03QueryBooleansAcceptOnlyLowercaseTrueAndFalse() {
        String project = world.freshProject(world.uniqueName("불리언"), false);
        String active = createMilestone(world.manager, project, "불리언 활성", "2026-12-01");
        String archived = createMilestone(world.manager, project, "불리언 보관", "2026-12-02");
        MilestoneApi.archive(world.manager, project, archived).expectStatus(200);
        String unassignedTask = createTask(world.member, project, "불리언 미배정");
        Client viewer = world.viewer.browser();
        String asTrue = viewer.get(milestonesPath(project) + "?archived=true").expectStatus(200).body();
        String asFalse = viewer.get(milestonesPath(project) + "?archived=false").expectStatus(200).body();
        assertThat(asTrue).contains(archived).doesNotContain(active);
        assertThat(asFalse).contains(active).doesNotContain(archived);
        assertThat(viewer.get(milestonesPath(project)).expectStatus(200).body()).as("생략하면 기본값(false)")
                .isEqualTo(asFalse);

        Map<String, String> booleans = new LinkedHashMap<>();
        booleans.put("/api/v1/projects?archived", "archived");
        booleans.put(tasksPath(project) + "?archived", "archived");
        booleans.put(tasksPath(project) + "?unassigned", "unassigned");
        booleans.put(boardPath(project) + "?unassigned", "unassigned");
        booleans.put(timelinePath(project) + "?unassigned", "unassigned");
        booleans.put(milestonesPath(project) + "?archived", "archived");
        booleans.put(WorkflowApi.statusesPath(project) + "?includeArchived", "includeArchived");
        booleans.put(CustomFieldApi.fieldsPath(project) + "?includeArchived", "includeArchived");
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, String> parameter : booleans.entrySet()) {
            String query = parameter.getKey();
            for (String spelling : List.of("yes", "on", "1", "TRUE", "True", "no", "off", "0", "FALSE", "", " true",
                    "false ", "t", "true,false")) {
                fieldError(softly, query + "=" + spelling, viewer.get(query + "=" + spelling), parameter.getValue(),
                        "INVALID_FORMAT");
            }
            fieldError(softly, query + "(값 없음)", viewer.get(query), parameter.getValue(), "INVALID_FORMAT");
            for (String spelling : List.of("true", "false")) {
                ApiResponse accepted = viewer.get(query + "=" + spelling);
                softly.assertThat(accepted.status()).as("%s=%s — %s", query, spelling, accepted.body()).isEqualTo(200);
            }
        }
        // 두 번 주면 첫 값(Spring 기본 — D-069 기록). 첫 값이 두 철자가 아니면 400.
        softly.assertThat(viewer.get(milestonesPath(project) + "?archived=true&archived=false").expectStatus(200).body())
                .as("두 번 주면 첫 값 — true").isEqualTo(asTrue);
        softly.assertThat(viewer.get(milestonesPath(project) + "?archived=false&archived=true").expectStatus(200).body())
                .as("두 번 주면 첫 값 — false").isEqualTo(asFalse);
        fieldError(softly, "첫 값이 철자 밖", viewer.get(milestonesPath(project) + "?archived=yes&archived=true"), "archived",
                "INVALID_FORMAT");
        fieldError(softly, "첫 값이 빈 값", viewer.get(milestonesPath(project) + "?archived=&archived=true"), "archived",
                "INVALID_FORMAT");
        softly.assertThat(viewer.get(boardPath(project) + "?unassigned=true").expectStatus(200).body())
                .contains(unassignedTask);
        // 쿼리 검사는 리소스 접근보다 먼저 — 읽을 수 없는 사용자·무작위 프로젝트에도 같은 400(존재 오라클 없음)
        for (String target : List.of(project, UUID.randomUUID().toString())) {
            fieldError(softly, "OTHER × archived=yes × " + target,
                    world.client(OTHER).get(milestonesPath(target) + "?archived=yes"), "archived", "INVALID_FORMAT");
            fieldError(softly, "NONMEM × unassigned= × " + target,
                    world.client(NONMEM).get(boardPath(target) + "?unassigned="), "unassigned", "INVALID_FORMAT");
        }
        softly.assertAll();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private static MockHttpServletRequestBuilder json(Write write) {
        return json(write, "");
    }

    private static MockHttpServletRequestBuilder json(Write write, String query) {
        MockHttpServletRequestBuilder builder = request(write.method(), write.path() + query);
        if (write.body() != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(write.body()));
        }
        return builder;
    }

    private static void fieldError(SoftAssertions softly, String label, ApiResponse response, String field,
            String code) {
        softly.assertThat(response.status()).as("%s — %s", label, response.body()).isEqualTo(400);
        softly.assertThat(response.code()).as(label).isEqualTo("VALIDATION_FAILED");
        softly.assertThat(SecurityWorld.fieldErrorPaths(response)).as("%s — 위치", label).contains(field);
        softly.assertThat(SecurityWorld.fieldErrorCodes(response)).as("%s — 코드", label).contains(code);
        SecurityWorld.assertNoInternals(label, response);
    }

    private Map<String, Object> snapshot(String project) {
        UUID id = UUID.fromString(project);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("tasks", jdbc.sql("""
                SELECT id, status_id, start_date, due_date, completed_at, archived_at, version, updated_at
                  FROM tasks WHERE project_id = :p ORDER BY id
                """).param("p", id).query().listOfRows());
        state.put("dependencies", jdbc.sql("""
                SELECT id, predecessor_task_id, successor_task_id FROM task_dependencies WHERE project_id = :p ORDER BY id
                """).param("p", id).query().listOfRows());
        state.put("milestones", jdbc.sql("""
                SELECT id, name, description, due_date, status, archived_at, version, updated_at
                  FROM milestones WHERE project_id = :p ORDER BY id
                """).param("p", id).query().listOfRows());
        state.put("links", jdbc.sql("""
                SELECT task_id, milestone_id FROM milestone_tasks WHERE project_id = :p ORDER BY task_id
                """).param("p", id).query().listOfRows());
        state.put("activities", jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE project_id = :p")
                .param("p", id).query(Long.class).single());
        return state;
    }
}
