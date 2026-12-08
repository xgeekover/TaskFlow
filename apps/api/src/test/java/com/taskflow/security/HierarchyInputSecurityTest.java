package com.taskflow.security;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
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
 * WBS-14 보안 검토 가설 2·6 (security-review WBS14-2 #2·#6): 계층 오퍼레이션의 입력 판정과 판정 순서가 존재 오라클을 만들지 않는다.
 *
 * <ul>
 *   <li>쿼리 {@code leafOnly}(엄격 불리언 — D-069 P5-S-03)·{@code rootTaskId}(엄격 UUID — D-086 P7-S-02, 반복은 쉼표로 이어져 형식 오류)는
 *       네 읽기 모두 400 {@code INVALID_FORMAT} 이고, 그 400 은 리소스 접근보다 먼저라 읽을 수 있는·비구성원·없는 프로젝트가 같은 본문이다.
 *       같은 불리언을 두 번 주면 첫 값(README §4 쿼리 스칼라 규칙 — {@code QueryScalarBindingAdvice}).</li>
 *   <li>{@code moveTask} 본문의 이상한 값(알 수 없는·서버 소유 필드, 형이 다른 값, 범위 밖·넘치는 version, 깨진 본문)은 400 이고 경로의
 *       Task 를 찾기 전이라 없는 Task 경로와 있는 Task 경로가 같은 본문이다 — 500·내부 정보 없음, 아무것도 바뀌지 않는다.</li>
 *   <li>역할·가시성이 참조 판정보다 먼저다: VIEWER 는 {@code parentTaskId}·{@code afterTaskId} 가 무엇이든 같은 403, 비구성원은 같은 404 —
 *       남의 ID 와 무작위 UUID 를 구별할 수 없다(D-131 판정 순서 "404 → 403 → 소속 사전 판정").</li>
 * </ul>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("AC-387")
class HierarchyInputSecurityTest extends IntegrationTest {

    private static final List<String> VIEWS = List.of("/task-tree", "/tasks", "/board", "/timeline");
    private static final String UUID_SAMPLE = "0193a6f0-1c2b-7d3e-8f40-123456789abc";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private SecurityWorld world;
    private String hiddenProject;
    private String otherProjectTask;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "hinput");
        hiddenProject = createProject(world.manager, world.w1, world.uniqueName("비구성원")); // member 는 구성원이 아니다
        otherProjectTask = TaskApi.createTask(world.manager, hiddenProject, "secret-hinput 남의 Task");
    }

    /**
     * {@code leafOnly}·{@code rootTaskId} 의 형식 오류는 네 읽기 모두 400 {@code VALIDATION_FAILED}({@code INVALID_FORMAT}, 위치는 그
     * 파라미터)이고, 읽을 수 있는 프로젝트·같은 워크스페이스 비구성원 프로젝트·없는 프로젝트가 같은 본문이다(쿼리 판정이 접근보다 먼저 —
     * 존재 오라클 없음). 500·내부 정보 없음.
     */
    @Test
    void hierarchyQueryValuesAreStrictAndJudgedBeforeProjectAccess() {
        List<String> badLeafOnly = List.of("TRUE", "True", "1", "0", "yes", "on", "", "%20true", "true%20", "tru",
                "false1", "null");
        List<String> badRootTaskId = List.of("x", "", "%7B" + UUID_SAMPLE + "%7D", UUID_SAMPLE.replace("-", ""),
                UUID_SAMPLE + "%20", "urn:uuid:" + UUID_SAMPLE, UUID_SAMPLE + "0", "AAAAAAAAAAAAAAAAAAAAAA%3D%3D",
                "1-2-3-4-5", "a".repeat(4_000), UUID_SAMPLE + "&rootTaskId=" + UUID.randomUUID());
        Map<String, String> projects = new LinkedHashMap<>();
        projects.put("읽을 수 있는 프로젝트", world.project);
        projects.put("비구성원 프로젝트", hiddenProject);
        projects.put("없는 프로젝트", UUID.randomUUID().toString());
        Client member = world.member.browser();
        SoftAssertions softly = new SoftAssertions();
        for (String view : VIEWS) {
            for (String value : badLeafOnly) {
                expectSameFieldErrorEverywhere(softly, member, projects, view, "leafOnly=" + value, "leafOnly");
            }
            for (String value : badRootTaskId) {
                expectSameFieldErrorEverywhere(softly, member, projects, view, "rootTaskId=" + value, "rootTaskId");
            }
        }
        softly.assertAll();
    }

    /** 같은 {@code leafOnly} 를 두 번 주면 첫 값이다(README §4) — {@code true&false} 는 잎만, {@code false&true} 는 필터 없음. */
    @Test
    void aRepeatedLeafOnlyUsesTheFirstValue() {
        String project = world.freshProject(world.uniqueName("반복"), false);
        String parent = TaskApi.createTask(world.member, project, "부모");
        String leaf = TaskApi.createSubtask(world.member, project, parent, "잎");
        String tasks = tasksPath(project);
        assertThat(world.member.browser().get(tasks + "?leafOnly=true&leafOnly=false").expectStatus(200)
                .<List<String>>json("$.items[*].id")).containsExactly(leaf);
        assertThat(world.member.browser().get(tasks + "?leafOnly=false&leafOnly=true").expectStatus(200)
                .<List<String>>json("$.items[*].id")).containsExactlyInAnyOrder(parent, leaf);
    }

    /**
     * {@code moveTask} 본문의 이상한 값 — 알 수 없는·서버 소유 필드는 {@code UNKNOWN_FIELD}, null version 은 {@code REQUIRED}, 음수는
     * {@code OUT_OF_RANGE}, 형이 다른 값·UUID 형식이 아닌 값은 {@code INVALID_FORMAT}(위치 = 그 속성), int64 를 넘는 수와 깨진 본문은 위치
     * 없는 400.
     * 본문 판정은 경로의 Task 를 찾기 전이라 없는 Task 경로와 있는 Task 경로가 같은 본문이다. 500·내부 정보 없음, Task 그대로.
     */
    @Test
    void oddMoveTaskBodiesAre400sBeforeTheTaskIsLookedUp() {
        String task = TaskApi.createTask(world.member, world.project, "본문 시험 대상");
        Map<String, Object> before = taskRow(task);
        String nulls = "\"parentTaskId\":null,\"afterTaskId\":null";
        Map<String, Expectation> cases = new LinkedHashMap<>();
        for (String field : List.of("position", "wbsPosition", "projectId", "depth", "wbsCode", "parentTaskIdSent",
                "ParentTaskId", "subtree")) {
            cases.put("알 수 없는 필드 " + field, new Expectation("{\"version\":0," + nulls + ",\"" + field + "\":1}",
                    field, "UNKNOWN_FIELD"));
        }
        cases.put("version null", new Expectation("{\"version\":null," + nulls + "}", "version", "REQUIRED"));
        cases.put("version -1", new Expectation("{\"version\":-1," + nulls + "}", "version", "OUT_OF_RANGE"));
        for (String version : List.of("\"0\"", "1.5", "1.0", "1e2", "true", "[0]", "{}")) {
            cases.put("version " + version, new Expectation("{\"version\":" + version + "," + nulls + "}", "version",
                    "INVALID_FORMAT"));
        }
        // int64 를 넘는 수는 파서가 본문을 읽는 단계에서 거부한다 — 위치 없는 400 MALFORMED_REQUEST(Phase5InputSecurityTest 의 version
        // 넘침과 같은 동작, 모든 본문의 공통 처리 — RequestErrors 기본 분기)
        for (String version : List.of("9223372036854775808", "99999999999999999999999999")) {
            cases.put("version 넘침 " + version, new Expectation("{\"version\":" + version + "," + nulls + "}", null,
                    "MALFORMED_REQUEST"));
        }
        for (String field : List.of("parentTaskId", "afterTaskId")) {
            String other = field.equals("parentTaskId") ? "afterTaskId" : "parentTaskId";
            for (String value : List.of("123", "\"x\"", "\"\"", "\"AAAAAAAAAAAAAAAAAAAAAA==\"", "\"1-2-3-4-5\"",
                    "\"" + UUID_SAMPLE + " \"", "{}", "[\"" + UUID_SAMPLE + "\"]", "true")) {
                cases.put(field + " " + value, new Expectation("{\"version\":0,\"" + other + "\":null,\"" + field + "\":"
                        + value + "}", field, "INVALID_FORMAT"));
            }
        }
        for (String broken : List.of("[]", "null", "\"move\"", "{", "{\"version\":0,}", "")) {
            cases.put("깨진 본문 " + broken, new Expectation(broken, null, null));
        }

        Client member = world.member.browser();
        String missing = UUID.randomUUID().toString();
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, Expectation> entry : cases.entrySet()) {
            String label = entry.getKey();
            Expectation expectation = entry.getValue();
            ApiResponse onMissing = member.perform(HttpMethod.POST, movePath(missing), expectation.body());
            ApiResponse onTask = member.perform(HttpMethod.POST, movePath(task), expectation.body());
            softly.assertThat(onTask.status()).as("%s — %s", label, onTask.body()).isEqualTo(400);
            softly.assertThat(onTask.code()).as(label).isIn("VALIDATION_FAILED", "MALFORMED_REQUEST");
            if (expectation.field() != null) {
                softly.assertThat(SecurityWorld.fieldErrorPaths(onTask)).as("%s — 위치", label)
                        .contains(expectation.field());
                softly.assertThat(SecurityWorld.fieldErrorCodes(onTask)).as("%s — 코드", label)
                        .contains(expectation.code());
            } else if (expectation.code() != null) {
                softly.assertThat(onTask.code()).as("%s — %s", label, onTask.body()).isEqualTo(expectation.code());
            }
            SecurityWorld.assertNoInternals(label, onTask);
            softly.assertThat(onMissing.problemWithoutTraceAndInstance()).as("%s — 없는 Task 경로와 같은 본문", label)
                    .isEqualTo(onTask.problemWithoutTraceAndInstance());
        }
        softly.assertAll();
        assertThat(taskRow(task)).as("이상한 본문 뒤 Task 그대로").isEqualTo(before);
    }

    /**
     * VIEWER 는 {@code moveTask}·{@code updateTask}·{@code createTask} 의 {@code parentTaskId}·{@code afterTaskId} 가 다른 워크스페이스·같은
     * 워크스페이스 다른 프로젝트·무작위 UUID·이 프로젝트의 Task 어느 것이든 같은 403 이고(역할이 소속 사전 판정보다 먼저 — 잠금도 잡지
     * 않는다), 비구성원은 같은 404 다(Task 경로·프로젝트 경로·{@code getTaskTree} 의 {@code rootTaskId}). 변화 없음.
     */
    @Test
    void viewersAndNonMembersCannotTellForeignReferenceIdsFromRandomOnes() {
        String task = TaskApi.createTask(world.member, world.project, "참조 시험 대상");
        String sibling = TaskApi.createTask(world.member, world.project, "이 프로젝트의 형제");
        Map<String, Object> before = taskRow(task);
        Map<String, String> references = new LinkedHashMap<>();
        references.put("다른 워크스페이스", world.outsiderTask);
        references.put("같은 워크스페이스 다른 프로젝트", otherProjectTask);
        references.put("무작위 UUID", UUID.randomUUID().toString());
        references.put("이 프로젝트의 Task", sibling);
        Map<String, Function<String, Map<String, Object>>> moveBodies = new LinkedHashMap<>();
        moveBodies.put("moveTask.parentTaskId", id -> moveBody(id, null));
        moveBodies.put("moveTask.afterTaskId", id -> moveBody(null, id));

        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, Function<String, Map<String, Object>>> move : moveBodies.entrySet()) {
            expectOneProblem(softly, move.getKey() + " × VIEWER", 403, "ACCESS_DENIED", references,
                    id -> world.viewer.browser().post(movePath(task), move.getValue().apply(id)));
            expectOneProblem(softly, move.getKey() + " × NONMEM", 404, "RESOURCE_NOT_FOUND", references,
                    id -> world.nonMember.browser().post(movePath(task), move.getValue().apply(id)));
        }
        expectOneProblem(softly, "updateTask.parentTaskId × VIEWER", 403, "ACCESS_DENIED", references,
                id -> world.viewer.browser().patch(taskPath(task), Map.of("version", 0, "parentTaskId", id)));
        expectOneProblem(softly, "updateTask.parentTaskId × NONMEM", 404, "RESOURCE_NOT_FOUND", references,
                id -> world.nonMember.browser().patch(taskPath(task), Map.of("version", 0, "parentTaskId", id)));
        expectOneProblem(softly, "createTask.parentTaskId × VIEWER", 403, "ACCESS_DENIED", references,
                id -> world.viewer.browser().post(tasksPath(world.project), Map.of("title", "x", "parentTaskId", id)));
        expectOneProblem(softly, "createTask.parentTaskId × NONMEM", 404, "RESOURCE_NOT_FOUND", references,
                id -> world.nonMember.browser().post(tasksPath(world.project), Map.of("title", "x", "parentTaskId", id)));
        expectOneProblem(softly, "getTaskTree.rootTaskId × NONMEM", 404, "RESOURCE_NOT_FOUND", references,
                id -> world.nonMember.browser().get(TaskApi.treePath(world.project) + "?rootTaskId=" + id));
        softly.assertAll();
        assertThat(taskRow(task)).as("거부된 요청 뒤 Task 그대로").isEqualTo(before);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM tasks WHERE title = 'x' AND project_id = :p")
                .param("p", UUID.fromString(world.project)).query(Long.class).single()).as("Task 미생성").isZero();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private record Expectation(String body, String field, String code) {
    }

    private static void expectSameFieldErrorEverywhere(SoftAssertions softly, Client client, Map<String, String> projects,
            String view, String query, String field) {
        Map<String, Object> first = null;
        for (Map.Entry<String, String> project : projects.entrySet()) {
            String label = view + "?" + abbreviate(query) + " × " + project.getKey();
            ApiResponse response = client.get("/api/v1/projects/" + project.getValue() + view + "?" + query);
            softly.assertThat(response.status()).as("%s — %s", label, abbreviate(response.body())).isEqualTo(400);
            softly.assertThat(response.code()).as(label).isEqualTo("VALIDATION_FAILED");
            softly.assertThat(SecurityWorld.fieldErrorPaths(response)).as("%s — 위치", label).containsExactly(field);
            softly.assertThat(SecurityWorld.fieldErrorCodes(response)).as("%s — 코드", label).containsExactly("INVALID_FORMAT");
            SecurityWorld.assertNoInternals(label, response);
            Map<String, Object> problem = response.problemWithoutTraceAndInstance();
            if (first == null) {
                first = problem;
            } else {
                softly.assertThat(problem).as("%s — 읽을 수 있는 프로젝트와 같은 본문(접근보다 먼저)", label).isEqualTo(first);
            }
        }
    }

    /** 참조 ID 가 무엇이든 같은 상태·코드·본문이다 — 첫 참조의 본문과 비교한다. 본문에 남의 제목·내부 정보 없음. */
    private static void expectOneProblem(SoftAssertions softly, String label, int status, String code,
            Map<String, String> references, Function<String, ApiResponse> request) {
        Map<String, Object> first = null;
        for (Map.Entry<String, String> reference : references.entrySet()) {
            ApiResponse response = request.apply(reference.getValue());
            String cell = label + " ← " + reference.getKey();
            softly.assertThat(response.status()).as("%s — %s", cell, response.body()).isEqualTo(status);
            softly.assertThat(response.code()).as(cell).isEqualTo(code);
            softly.assertThat(response.body()).as("%s — 남의 제목 없음", cell).doesNotContain("secret-hinput")
                    .doesNotContain("외부 Task");
            SecurityWorld.assertNoInternals(cell, response);
            Map<String, Object> problem = response.problemWithoutTraceAndInstance();
            if (first == null) {
                first = problem;
            } else {
                softly.assertThat(problem).as("%s — 참조와 무관하게 같은 본문", cell).isEqualTo(first);
            }
        }
    }

    private static String abbreviate(String text) {
        return text.length() > 120 ? text.substring(0, 120) + "…(" + text.length() + "자)" : text;
    }

    private static String movePath(String taskId) {
        return taskPath(taskId) + "/move";
    }

    private static Map<String, Object> moveBody(String parentTaskId, String afterTaskId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", 0);
        body.put("parentTaskId", parentTaskId);
        body.put("afterTaskId", afterTaskId);
        return body;
    }

    /** 부모·version·형제 순서·갱신 시각 — 거부된 요청이 아무것도 바꾸지 않았는지. */
    private Map<String, Object> taskRow(String taskId) {
        return jdbc.sql("SELECT parent_task_id, version, wbs_position, updated_at FROM tasks WHERE id = :t")
                .param("t", UUID.fromString(taskId)).query().singleRow();
    }
}
