package com.taskflow.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.security.SecurityWorld.Actor;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
 * 계층 접근 행렬 (WBS-05 — D-131, AC-387): Phase 9 의 Task 계층 오퍼레이션({@code moveTask} — WBS-08 이 {@code getTaskTree} 를 더한다)의
 * 권한 셀({@code getTaskTree} 는 읽기 — VIEWER 이상, {@code rootTaskId} 존재 오라클 없음). 셀 규칙(테스트 전략 §6.1): 상태 + 계약 오류 코드, 대조군(MEMBER·MANAGER·암묵적 MANAGER 는 성공), 거부 뒤 변화 없음(부모·
 * version·활동), 404 = 무작위 UUID 요청과 같은 본문, 본문에 내부 정보 없음. 보관된 프로젝트는 409 {@code PROJECT_ARCHIVED}. 존재 오라클
 * 없음: 다른 워크스페이스·다른 프로젝트의 Task 를 {@code parentTaskId}·{@code afterTaskId} 로 주면 무작위 UUID 와 같은 422 본문.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("AC-387")
class HierarchyAccessMatrixSecurityTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private SecurityWorld world;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "hmx");
    }

    @Test
    void theMatrixCoversEveryImplementedPhaseNineTaskOperation() {
        assertThat(SecurityWorld.implementedOperations(9, Set.of("task")))
                .as("Phase 9 task 태그 오퍼레이션 — 새 오퍼레이션이면 행도 더한다").containsExactlyInAnyOrder("moveTask", "getTaskTree");
        assertThat(SecurityWorld.operationIdOf(HttpMethod.POST, "/api/v1/tasks/" + UUID.randomUUID() + "/move"))
                .isEqualTo("moveTask");
        assertThat(SecurityWorld.operationIdOf(HttpMethod.GET, "/api/v1/projects/" + UUID.randomUUID() + "/task-tree"))
                .isEqualTo("getTaskTree");
    }

    /** moveTask 셀 — ANON 401 · 다른 워크스페이스 404 · 비구성원 404 · VIEWER 403 · MEMBER·MANAGER·WS-ADMIN·WS-OWNER 200. */
    @Test
    void moveTaskCells() {
        Map<Actor, Integer> cells = new EnumMap<>(Actor.class);
        cells.put(Actor.ANON, 401);
        cells.put(Actor.OTHER, 404);
        cells.put(Actor.NONMEM, 404);
        cells.put(Actor.VIEWER, 403);
        cells.put(Actor.PARTICIPANT_VIEWER, 403);
        cells.put(Actor.MEMBER, 200);
        cells.put(Actor.MANAGER, 200);
        cells.put(Actor.WS_ADMIN, 200);
        cells.put(Actor.WS_OWNER, 200);
        Map<Integer, String> codes = Map.of(401, "AUTHENTICATION_REQUIRED", 404, "RESOURCE_NOT_FOUND", 403, "ACCESS_DENIED");
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<Actor, Integer> cell : cells.entrySet()) {
            Actor actor = cell.getKey();
            String parent = TaskApi.createTask(world.manager, world.project, "부모 " + actor);
            String task = TaskApi.createTask(world.manager, world.project, "옮길 " + actor);
            if (actor == Actor.PARTICIPANT_VIEWER) { // 참여는 권한을 주지 않는다(D-020) — 대상 Task 의 참여자인 VIEWER
                TaskApi.replaceParticipants(world.manager, task, List.of(world.viewer.id())).expectStatus(200);
            }
            long version = TaskApi.version(world.manager, task);
            List<Object> before = state(task);
            ApiResponse response = world.client(actor).post(movePath(task), body(version, parent, null));
            String label = "moveTask × " + actor;
            softly.assertThat(response.status()).as("%s — %s", label, response.body()).isEqualTo(cell.getValue());
            if (cell.getValue() != 200) {
                softly.assertThat(response.code()).as(label).isEqualTo(codes.get(cell.getValue()));
                SecurityWorld.assertNoInternals(label, response);
                softly.assertThat(state(task)).as("%s — 변화 없음", label).isEqualTo(before);
            } else {
                softly.assertThat(state(task)).as("%s — 옮겼다", label)
                        .isEqualTo(List.of(parent, version + 1, (Long) before.get(2) + 1));
            }
            if (cell.getValue() == 404) {
                ApiResponse random = world.client(actor).post(movePath(UUID.randomUUID().toString()), body(version, parent, null));
                softly.assertThat(response.problemWithoutTraceAndInstance()).as("%s — 무작위 UUID 와 같은 404", label)
                        .isEqualTo(random.problemWithoutTraceAndInstance());
            }
        }
        softly.assertAll();
    }

    /** 보관된 프로젝트 — MEMBER 의 이동은 409 {@code PROJECT_ARCHIVED}, VIEWER 는 여전히 403(역할이 먼저), 변화 없음. */
    @Test
    void anArchivedProjectRejectsMovesWithProjectArchived() {
        String project = world.freshProject(world.uniqueName("보관"), false);
        String parent = TaskApi.createTask(world.manager, project, "부모");
        String task = TaskApi.createTask(world.manager, project, "옮길");
        world.manager.browser().post("/api/v1/projects/" + project + "/archive", Map.of("version", 0)).expectStatus(200);

        world.member.browser().post(movePath(task), body(0, parent, null)).expectProblem(409, "PROJECT_ARCHIVED");
        world.member.browser().post(movePath(task), body(0, null, null)).expectProblem(409, "PROJECT_ARCHIVED");
        world.viewer.browser().post(movePath(task), body(0, parent, null)).expectProblem(403, "ACCESS_DENIED");
        assertThat(state(task)).isEqualTo(List.of("null", 0L, 0L));
    }

    /**
     * 존재 오라클 없음(D-133·D-069 P5-S-02): 다른 워크스페이스({@code outsiderTask})·같은 워크스페이스의 다른 프로젝트 Task 를
     * {@code parentTaskId}·{@code afterTaskId} 로 주면 무작위 UUID 와 같은 422 {@code INVALID_PARENT_TASK} 본문이고 변화 없음.
     */
    @Test
    void foreignParentAndAfterTaskIdsLookLikeRandomIds() {
        String task = TaskApi.createTask(world.member, world.project, "옮길 Task");
        String otherProject = world.freshProject(world.uniqueName("다른"), false);
        String sameWorkspace = TaskApi.createTask(world.manager, otherProject, "같은 워크스페이스 다른 프로젝트");
        Map<String, Object> randomParent = body(0, UUID.randomUUID().toString(), null);
        Map<String, Object> randomAfter = body(0, null, UUID.randomUUID().toString());
        Map<String, Map<String, Object>> foreign = new LinkedHashMap<>();
        foreign.put("다른 워크스페이스 parentTaskId", body(0, world.outsiderTask, null));
        foreign.put("다른 프로젝트 parentTaskId", body(0, sameWorkspace, null));
        foreign.put("다른 워크스페이스 afterTaskId", body(0, null, world.outsiderTask));
        foreign.put("다른 프로젝트 afterTaskId", body(0, null, sameWorkspace));
        Map<String, Object> parentBaseline = world.member.browser().post(movePath(task), randomParent)
                .expectProblem(422, "INVALID_PARENT_TASK").problemWithoutTraceAndInstance();
        Map<String, Object> afterBaseline = world.member.browser().post(movePath(task), randomAfter)
                .expectProblem(422, "INVALID_PARENT_TASK").problemWithoutTraceAndInstance();
        assertThat(afterBaseline).as("afterTaskId 는 위치를 가리킨다").containsKey("fieldErrors");
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, Map<String, Object>> entry : foreign.entrySet()) {
            ApiResponse response = world.member.browser().post(movePath(task), entry.getValue());
            softly.assertThat(response.status()).as(entry.getKey()).isEqualTo(422);
            softly.assertThat(response.problemWithoutTraceAndInstance()).as(entry.getKey())
                    .isEqualTo(entry.getKey().endsWith("parentTaskId") ? parentBaseline : afterBaseline);
        }
        softly.assertAll();
        assertThat(state(task)).isEqualTo(List.of("null", 0L, 0L));
    }

    /**
     * getTaskTree 셀(WBS-08) — ANON 401 · 다른 워크스페이스 404 · 비구성원 404(무작위 프로젝트 UUID 와 같은 본문) · VIEWER·참여 VIEWER·
     * MEMBER·MANAGER·WS-ADMIN·WS-OWNER 200(읽기 — VIEWER 이상). 보관된 프로젝트도 VIEWER 가 읽는다(200).
     */
    @Test
    void getTaskTreeCells() {
        String task = TaskApi.createTask(world.manager, world.project, "트리 셀");
        TaskApi.replaceParticipants(world.manager, task, List.of(world.viewer.id())).expectStatus(200);
        Map<Actor, Integer> cells = new EnumMap<>(Actor.class);
        cells.put(Actor.ANON, 401);
        cells.put(Actor.OTHER, 404);
        cells.put(Actor.NONMEM, 404);
        cells.put(Actor.VIEWER, 200);
        cells.put(Actor.PARTICIPANT_VIEWER, 200);
        cells.put(Actor.MEMBER, 200);
        cells.put(Actor.MANAGER, 200);
        cells.put(Actor.WS_ADMIN, 200);
        cells.put(Actor.WS_OWNER, 200);
        Map<Integer, String> codes = Map.of(401, "AUTHENTICATION_REQUIRED", 404, "RESOURCE_NOT_FOUND");
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<Actor, Integer> cell : cells.entrySet()) {
            Actor actor = cell.getKey();
            ApiResponse response = world.client(actor).get(treePath(world.project));
            String label = "getTaskTree × " + actor;
            softly.assertThat(response.status()).as("%s — %s", label, response.body()).isEqualTo(cell.getValue());
            if (cell.getValue() != 200) {
                softly.assertThat(response.code()).as(label).isEqualTo(codes.get(cell.getValue()));
                SecurityWorld.assertNoInternals(label, response);
            } else {
                softly.assertThat(response.<List<String>>json("$.nodes[*].id")).as(label).contains(task);
            }
            if (cell.getValue() == 404) {
                ApiResponse random = world.client(actor).get(treePath(UUID.randomUUID().toString()));
                softly.assertThat(response.problemWithoutTraceAndInstance()).as("%s — 무작위 UUID 와 같은 404", label)
                        .isEqualTo(random.problemWithoutTraceAndInstance());
            }
        }
        softly.assertAll();
        String archived = world.freshProject(world.uniqueName("보관 트리"), false);
        String kept = TaskApi.createTask(world.manager, archived, "남은 Task");
        world.manager.browser().post("/api/v1/projects/" + archived + "/archive", Map.of("version", 0)).expectStatus(200);
        assertThat(world.viewer.browser().get(treePath(archived)).expectStatus(200).<List<String>>json("$.nodes[*].id"))
                .containsExactly(kept);
    }

    /**
     * {@code rootTaskId} 존재 오라클 없음(D-131·D-133 — AC-387): 다른 워크스페이스·같은 워크스페이스 다른 프로젝트의 Task ID 를
     * {@code rootTaskId} 로 주면 {@code getTaskTree}·{@code listTasks}·{@code getBoard}·{@code getTimeline} 모두 무작위 UUID 와 같은
     * 본문(200, 빈 결과 — 무작위 UUID 도 필터를 버리지 않고 빈 결과다) — 그 Task 의 행·제목이 새지 않는다.
     */
    @Test
    void foreignRootTaskIdsLookLikeRandomIdsInEveryView() {
        String project = world.freshProject(world.uniqueName("루트"), false);
        TaskApi.createTask(world.manager, project, "보이는 Task");
        String otherProject = world.freshProject(world.uniqueName("다른 루트"), false);
        String sameWorkspace = TaskApi.createTask(world.manager, otherProject, "같은 워크스페이스 다른 프로젝트");
        SoftAssertions softly = new SoftAssertions();
        for (String view : List.of("/task-tree", "/tasks", "/board", "/timeline")) {
            String base = "/api/v1/projects/" + project + view + "?rootTaskId=";
            ApiResponse randomResponse = world.member.browser().get(base + UUID.randomUUID()).expectStatus(200);
            softly.assertThat(randomResponse.body()).as("%s — 없는 rootTaskId 는 빈 결과(필터를 버리지 않는다)", view)
                    .doesNotContain("보이는 Task");
            Map<String, Object> random = randomResponse.json("$");
            for (String foreign : List.of(world.outsiderTask, sameWorkspace)) {
                ApiResponse response = world.member.browser().get(base + foreign);
                softly.assertThat(response.status()).as("%s × %s", view, foreign).isEqualTo(200);
                softly.assertThat(response.<Map<String, Object>>json("$")).as("%s × %s — 무작위 UUID 와 같은 본문", view, foreign)
                        .isEqualTo(random);
                softly.assertThat(response.body()).as("%s — 다른 프로젝트 Task 제목이 새지 않는다", view)
                        .doesNotContain("같은 워크스페이스 다른 프로젝트");
            }
        }
        softly.assertAll();
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private static String treePath(String projectId) {
        return "/api/v1/projects/" + projectId + "/task-tree";
    }

    private static String movePath(String taskId) {
        return "/api/v1/tasks/" + taskId + "/move";
    }

    private static Map<String, Object> body(long version, String parentTaskId, String afterTaskId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", version);
        body.put("parentTaskId", parentTaskId);
        body.put("afterTaskId", afterTaskId);
        return body;
    }

    /** [부모(없으면 "null"), version, UPDATED 활동 수]. */
    private List<Object> state(String taskId) {
        Map<String, Object> row = jdbc.sql("SELECT parent_task_id, version FROM tasks WHERE id = :t")
                .param("t", UUID.fromString(taskId)).query().singleRow();
        long activities = jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE task_id = :t AND type = 'UPDATED'")
                .param("t", UUID.fromString(taskId)).query(Long.class).single();
        Object parent = row.get("parent_task_id");
        return List.of(parent == null ? "null" : parent.toString(), ((Number) row.get("version")).longValue(), activities);
    }
}
