package com.taskflow.task;

import static com.taskflow.support.api.TaskApi.taskPath;
import static com.taskflow.support.api.TaskApi.tasksPath;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Task 오퍼레이션 7개의 접근 통제(D-010·D-013·D-020, AC-053·AC-341·AC-342·AC-343·AC-351) — 다른 워크스페이스·같은 워크스페이스의
 * 프로젝트 비구성원은 ID 를 알아도 모두 404(없는 Task 와 같은 본문 — 존재 오라클 없음)이고 아무것도 바뀌지 않는다, VIEWER 는 읽기만
 * (쓰기 403), 익명 401, CSRF 헤더 없음 403. Task 삭제 오퍼레이션은 없다(405).
 */
class TaskAccessIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    /** 오퍼레이션 하나 — (브라우저, Task ID) → 응답. */
    private record Operation(String name, BiFunction<Client, String, ApiResponse> call) {
    }

    private List<Operation> taskOperations(ProjectWorld world) {
        return List.of(
                new Operation("getTask", (browser, task) -> browser.get(taskPath(task))),
                new Operation("updateTask", (browser, task) -> browser.patch(taskPath(task),
                        Map.of("title", "침입", "version", 0))),
                new Operation("archiveTask", (browser, task) -> browser.post(taskPath(task) + "/archive",
                        Map.of("version", 0))),
                new Operation("restoreTask", (browser, task) -> browser.post(taskPath(task) + "/restore",
                        Map.of("version", 0))),
                new Operation("replaceTaskParticipants", (browser, task) -> browser.perform(HttpMethod.PUT,
                        taskPath(task) + "/participants", Map.of("version", 0, "participantIds", List.of()))));
    }

    /**
     * AC-341·AC-342: outsider(다른 워크스페이스)·wsmember2(같은 워크스페이스, 프로젝트 비구성원) — 모든 Task 오퍼레이션이 404 이고
     * 본문이 무작위 UUID 의 404 와 같다. 목록·생성(프로젝트 경로)도 404. 요청 뒤 Task 는 그대로.
     */
    @Test
    @Tag("AC-341")
    void strangersGetTheSame404ForEveryTaskOperation() {
        ProjectWorld world = ProjectWorld.create(api, "aidor");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "비밀 Task");
        String random = UUID.randomUUID().toString();
        Map<String, Object> before = TaskApi.get(world.pmember1(), task).jsonMap();

        for (RegisteredUser stranger : List.of(world.outsider(), world.wsmember2())) {
            for (Operation operation : taskOperations(world)) {
                ApiResponse hidden = operation.call().apply(stranger.browser(), task)
                        .expectProblem(404, "RESOURCE_NOT_FOUND");
                ApiResponse absent = operation.call().apply(stranger.browser(), random)
                        .expectProblem(404, "RESOURCE_NOT_FOUND");
                assertThat(hidden.problemWithoutTraceAndInstance()).as("%s · %s", stranger.displayName(),
                        operation.name()).isEqualTo(absent.problemWithoutTraceAndInstance());
                assertThat(hidden.body()).doesNotContain("비밀 Task");
            }
            stranger.browser().get(tasksPath(world.p1())).expectProblem(404, "RESOURCE_NOT_FOUND");
            stranger.browser().post(tasksPath(world.p1()), Map.of("title", "침입"))
                    .expectProblem(404, "RESOURCE_NOT_FOUND");
        }
        assertThat(TaskApi.get(world.pmember1(), task).jsonMap()).isEqualTo(before);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM tasks WHERE project_id = :p").param("p", world.p1Id())
                .query(Long.class).single()).isEqualTo(1);
    }

    /** AC-343·AC-351: VIEWER 는 읽을 수 있지만 쓰기는 모두 403 — 화면에서 숨긴 동작을 API 로 직접 불러도 서버가 막는다. */
    @Test
    @Tag("AC-351")
    void viewersReadButCannotWrite() {
        ProjectWorld world = ProjectWorld.create(api, "aviewer");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "읽기 전용");
        for (Operation operation : taskOperations(world)) {
            ApiResponse response = operation.call().apply(world.viewer1().browser(), task);
            if (operation.name().equals("getTask")) {
                response.expectStatus(200);
            } else {
                response.expectProblem(403, "ACCESS_DENIED");
            }
        }
        world.viewer1().browser().get(tasksPath(world.p1())).expectStatus(200);
        world.viewer1().browser().post(tasksPath(world.p1()), Map.of("title", "뷰어 생성"))
                .expectProblem(403, "ACCESS_DENIED");
        assertThat(TaskApi.version(world.viewer1(), task)).isZero();
    }

    /** 무인증 401, CSRF 헤더 없음 403(인증보다 먼저 — 쓰기 전부), 경로 ID 형식 오류 404. */
    @Test
    void sessionsAndCsrfTokensAreRequired() {
        ProjectWorld world = ProjectWorld.create(api, "acsrf");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "CSRF");
        Client anonymous = api.anonymous();
        for (Operation operation : taskOperations(world)) {
            operation.call().apply(anonymous, task).expectProblem(401, "AUTHENTICATION_REQUIRED");
            if (!operation.name().equals("getTask")) {
                operation.call().apply(world.pmember1().browser().withoutCsrfHeader(), task)
                        .expectProblem(403, "CSRF_INVALID");
            }
            operation.call().apply(world.pmember1().browser(), "not-a-uuid").expectProblem(404, "RESOURCE_NOT_FOUND");
        }
        assertThat(TaskApi.version(world.pmember1(), task)).isZero();
    }

    /** AC-053: Task 삭제 오퍼레이션은 없다 — DELETE 는 405(Allow 헤더), Task 그대로. */
    @Test
    @Tag("AC-053")
    void tasksCannotBeDeleted() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "adelete");
        String task = TaskApi.createTask(world.manager1(), world.p1(), "지울 수 없음");
        MvcResult result = world.manager1().browser().performOutsideContract(HttpMethod.DELETE,
                request(HttpMethod.DELETE, taskPath(task)));
        assertThat(result.getResponse().getStatus()).isEqualTo(405);
        assertThat(result.getResponse().getHeader("Allow")).contains("GET").contains("PATCH");
        assertThat(JsonPath.<String>read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.code"))
                .isEqualTo("METHOD_NOT_ALLOWED");
        TaskApi.get(world.manager1(), task);
    }

    /** 워크스페이스 구성원 제거 뒤에는 그 워크스페이스의 Task 를 읽을 수 없다(IDOR 회귀). */
    @Test
    void removedWorkspaceMembersLoseAccessToTasks() {
        ProjectWorld world = ProjectWorld.create(api, "aremoved");
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "남은 Task");
        world.owner1().browser().delete("/api/v1/workspaces/" + world.w1() + "/members/" + world.pmember1().id())
                .expectStatus(204);
        world.pmember1().browser().get(taskPath(task)).expectProblem(404, "RESOURCE_NOT_FOUND");
        world.pmember1().browser().patch(taskPath(task), Map.of("title", "x", "version", 0))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
    }
}
