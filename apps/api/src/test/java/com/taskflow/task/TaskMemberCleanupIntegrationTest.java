package com.taskflow.task;

import static com.taskflow.support.api.ProjectWorld.memberVersion;
import static com.taskflow.support.api.ProjectWorld.projectVersion;
import static com.taskflow.support.api.TaskApi.createTask;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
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
 * 구성원 변화에 따른 Task 정리 — task 의 {@code ProjectMemberRemoving}·{@code ProjectMemberRoleChanged} 구독(AC-026·AC-027·AC-186,
 * D-019a·D-041 P-03·D-044). <b>보관된 Task 포함</b>(복합 FK 는 보관 여부를 모른다) — 정리를 빠뜨리면 멤버십 삭제가 FK 1451 로 500 이
 * 된다(P3-T02 이전의 결함). 바뀐 Task 마다 version +1(시스템 변경도 — ADR-011 §3.1), 활동 이력의 원인·행위자.
 */
class TaskMemberCleanupIntegrationTest extends IntegrationTest {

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
     * AC-027: pmember1 이 T1 담당·T2 참여·보관된 T8 담당 — manager1 이 제거하면 204, 한 트랜잭션으로 T1·T8 담당 해제(보관 포함)·T2
     * 참여 삭제·멤버십 삭제, 바뀐 Task 마다 version +1·활동 이력 MEMBER_REMOVED(actor = manager1), 제거된 사람은 404.
     */
    @Test
    @Tag("AC-027")
    void removingAMemberUnassignsAndRemovesParticipationIncludingArchivedTasks() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "cremove");
        String member = world.pmember1().id().toString();
        String t1 = createTask(world.manager1(), world.p1(), "T1", Map.of("assigneeId", member)).json("$.id");
        String t2 = createTask(world.manager1(), world.p1(), "T2", Map.of("participantIds",
                List.of(member, world.viewer1().id().toString()))).json("$.id");
        String t8 = createTask(world.manager1(), world.p1(), "T8", Map.of("assigneeId", member)).json("$.id");
        String both = createTask(world.manager1(), world.p1(), "둘 다", Map.of("assigneeId", member,
                "participantIds", List.of(member))).json("$.id");
        TaskApi.archive(world.manager1(), t8).expectStatus(200);

        world.manager1().browser().delete("/api/v1/projects/" + world.p1() + "/members/" + member).expectStatus(204);

        assertThat(TaskApi.get(world.manager1(), t1).jsonMap()).containsEntry("assigneeId", null)
                .containsEntry("version", 1);
        assertThat(TaskApi.get(world.manager1(), t8).jsonMap()).containsEntry("assigneeId", null)
                .containsEntry("archived", true).containsEntry("version", 2);
        assertThat(TaskApi.get(world.manager1(), t2).jsonMap())
                .containsEntry("participantIds", List.of(world.viewer1().id().toString()))
                .containsEntry("version", 1);
        assertThat(TaskApi.get(world.manager1(), both).jsonMap()).containsEntry("assigneeId", null)
                .containsEntry("participantIds", List.of()).containsEntry("version", 1);

        List<Map<String, Object>> cleanup = jdbc.sql("""
                SELECT task_id, field, cause, actor_id, old_value, new_value FROM task_activities
                 WHERE task_id IN (:ids) AND cause = 'MEMBER_REMOVED' ORDER BY task_id, id
                """).param("ids", List.of(UUID.fromString(t1), UUID.fromString(t2), UUID.fromString(t8),
                UUID.fromString(both))).query().listOfRows();
        assertThat(cleanup).hasSize(5).allSatisfy(row ->
                assertThat(row.get("actor_id").toString()).isEqualTo(world.manager1().id().toString()));
        assertThat(cleanup.stream().filter(row -> row.get("task_id").toString().equals(both)))
                .extracting(row -> row.get("field")).containsExactly("ASSIGNEE", "PARTICIPANTS");
        Map<String, Object> t2Row = cleanup.stream().filter(row -> row.get("task_id").toString().equals(t2))
                .findFirst().orElseThrow();
        assertThat(JSON.readTree(t2Row.get("old_value").toString()).size()).isEqualTo(2);
        assertThat(JSON.readTree(t2Row.get("new_value").toString()).size()).isEqualTo(1);
        Map<String, Object> t1Row = cleanup.stream().filter(row -> row.get("task_id").toString().equals(t1))
                .findFirst().orElseThrow();
        assertThat(JSON.readTree(t1Row.get("old_value").toString()).get("id").stringValue()).isEqualTo(member);
        assertThat(t1Row.get("new_value")).isNull();

        world.pmember1().browser().get("/api/v1/projects/" + world.p1()).expectProblem(404, "RESOURCE_NOT_FOUND");
        world.pmember1().browser().get(TaskApi.taskPath(t1)).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(world.pmember1().browser().get("/api/v1/workspaces/" + world.w1()).expectStatus(200)
                .<String>json("$.id")).as("워크스페이스 멤버십은 유지").isEqualTo(world.w1());
    }

    /** 본인 탈퇴도 같은 정리를 거친다(행위자 = 본인). */
    @Test
    void leavingAProjectCleansUpTheLeaversTasks() {
        ProjectWorld world = ProjectWorld.create(api, "cleave");
        String member = world.pmember1().id().toString();
        String t1 = createTask(world.manager1(), world.p1(), "T1", Map.of("assigneeId", member,
                "participantIds", List.of(member))).json("$.id");
        world.pmember1().browser().delete("/api/v1/projects/" + world.p1() + "/members/" + member).expectStatus(204);
        assertThat(TaskApi.get(world.manager1(), t1).jsonMap()).containsEntry("assigneeId", null)
                .containsEntry("participantIds", List.of());
        assertThat(jdbc.sql("SELECT DISTINCT actor_id FROM task_activities WHERE task_id = :t AND cause = 'MEMBER_REMOVED'")
                .param("t", UUID.fromString(t1)).query(UUID.class).list()).containsExactly(world.pmember1().id());
    }

    /**
     * AC-026 (c): VIEWER 로 바꾸면 그 사람이 담당자인 Task(보관 포함)의 담당 해제 — version +1, 활동 이력 ASSIGNEE·ROLE_CHANGED
     * (actor = 역할을 바꾼 MANAGER). 참여는 유지된다(VIEWER 도 참여자 가능). MEMBER↔MANAGER 전환은 아무것도 하지 않는다.
     */
    @Test
    @Tag("AC-026")
    void demotingToViewerUnassignsIncludingArchivedTasks() {
        ProjectWorld world = ProjectWorld.create(api, "cdemote");
        String member = world.pmember1().id().toString();
        String t1 = createTask(world.manager1(), world.p1(), "T1", Map.of("assigneeId", member,
                "participantIds", List.of(member))).json("$.id");
        String t8 = createTask(world.manager1(), world.p1(), "T8", Map.of("assigneeId", member)).json("$.id");
        TaskApi.archive(world.manager1(), t8).expectStatus(200);
        String path = "/api/v1/projects/" + world.p1() + "/members/" + member;

        world.manager1().browser().patch(path, Map.of("role", "MANAGER", "version", 0)).expectStatus(200);
        assertThat(TaskApi.version(world.manager1(), t1)).as("VIEWER 가 아닌 전환은 그대로").isZero();
        world.manager1().browser().patch(path, Map.of("role", "VIEWER",
                "version", memberVersion(world.manager1(), world.p1(), world.pmember1().id()))).expectStatus(200);

        assertThat(TaskApi.get(world.manager1(), t1).jsonMap()).containsEntry("assigneeId", null)
                .containsEntry("participantIds", List.of(member)).containsEntry("version", 1);
        assertThat(TaskApi.get(world.manager1(), t8).jsonMap()).containsEntry("assigneeId", null)
                .containsEntry("version", 2);
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT field, cause, actor_id FROM task_activities WHERE task_id IN (:ids) AND cause = 'ROLE_CHANGED'
                """).param("ids", List.of(UUID.fromString(t1), UUID.fromString(t8))).query().listOfRows();
        assertThat(rows).hasSize(2).allSatisfy(row -> {
            assertThat(row.get("field")).isEqualTo("ASSIGNEE");
            assertThat(row.get("actor_id").toString()).isEqualTo(world.manager1().id().toString());
        });
        // VIEWER 가 된 사람은 다시 담당자가 될 수 없다
        world.manager1().browser().patch(TaskApi.taskPath(t1), Map.of("assigneeId", member, "version", 1))
                .expectProblem(422, "ASSIGNEE_NOT_ALLOWED");
    }

    /**
     * 워크스페이스 구성원 제거 연쇄(D-019a): 그 워크스페이스의 모든 프로젝트 — <b>보관된 프로젝트 포함</b> — 에서 담당·참여를 정리하고
     * 멤버십을 지운다. 정리가 없으면 FK 1451 로 500 이었다.
     */
    @Test
    void removingAWorkspaceMemberCleansUpTasksInEveryProjectIncludingArchivedOnes() {
        ProjectWorld world = ProjectWorld.create(api, "cws");
        String member = world.pmember1().id().toString();
        String t1 = createTask(world.manager1(), world.p1(), "T1", Map.of("assigneeId", member,
                "participantIds", List.of(member))).json("$.id");
        String p2 = com.taskflow.support.api.ProjectWorld.createProject(world.manager1(), world.w1(), "보관될 P2");
        com.taskflow.support.api.ProjectWorld.addProjectMember(world.manager1(), p2, world.pmember1(), "MEMBER");
        String x = createTask(world.manager1(), p2, "X", Map.of("assigneeId", member)).json("$.id");
        world.manager1().browser().post("/api/v1/projects/" + p2 + "/archive",
                Map.of("version", projectVersion(world.manager1(), p2))).expectStatus(200);

        world.owner1().browser().delete("/api/v1/workspaces/" + world.w1() + "/members/" + member).expectStatus(204);

        assertThat(TaskApi.get(world.manager1(), t1).jsonMap()).containsEntry("assigneeId", null)
                .containsEntry("participantIds", List.of());
        assertThat(TaskApi.get(world.manager1(), x).jsonMap()).containsEntry("assigneeId", null)
                .containsEntry("version", 1);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM project_members WHERE user_id = :u")
                .param("u", world.pmember1().id()).query(Long.class).single())
                .as("남은 프로젝트 멤버십은 PERSONAL 기본 프로젝트 하나").isEqualTo(1);
    }
}
