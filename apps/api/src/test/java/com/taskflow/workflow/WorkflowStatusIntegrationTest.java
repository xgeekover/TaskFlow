package com.taskflow.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 워크플로 상태 목록 (계약 {@code listWorkflowStatuses} — Phase 3 은 읽기 전용, D-015): 프로젝트를 읽을 수 있으면 조회, 기본은 활성만,
 * {@code includeArchived=true} 면 보관된 것도(활성 먼저 → position → id). 상태 보관 API 는 Phase 4 라 보관 상태는 SQL 로 만든다.
 */
class WorkflowStatusIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    @Test
    void readersListActiveStatusesAndOptionallyArchivedOnes() {
        ProjectWorld world = ProjectWorld.create(api, "wf");
        String path = "/api/v1/projects/" + world.p1() + "/workflow-statuses";

        List<Map<String, Object>> active = world.viewer1().browser().get(path).expectStatus(200).json("$.items");
        assertThat(active).hasSize(4);
        assertThat(active).allSatisfy(status -> assertThat(status).containsEntry("projectId", world.p1())
                .containsEntry("archived", false).containsEntry("archivedAt", null).containsEntry("color", null)
                .containsEntry("taskCount", 0).containsEntry("version", 0));
        assertThat(active).filteredOn(status -> Boolean.TRUE.equals(status.get("isDefault"))).singleElement()
                .satisfies(status -> assertThat(status).containsEntry("category", "NOT_STARTED").containsEntry("nameEn", "To Do"));

        // 진행 중(position 1)을 SQL 로 보관 — 기본 목록에서 빠지고, includeArchived 면 활성 다음에 온다
        UUID inProgress = UUID.fromString((String) active.get(1).get("id"));
        jdbc.sql("UPDATE workflow_statuses SET archived_at = :at WHERE id = :id")
                .param("at", LocalDateTime.of(2026, 10, 25, 1, 0)).param("id", inProgress).update();
        assertThat(world.viewer1().browser().get(path).<List<String>>json("$.items[*].category"))
                .containsExactly("NOT_STARTED", "DONE", "CANCELLED");
        ApiResponse all = world.viewer1().browser().get(path + "?includeArchived=true").expectStatus(200);
        assertThat(all.<List<String>>json("$.items[*].category"))
                .containsExactly("NOT_STARTED", "DONE", "CANCELLED", "IN_PROGRESS");
        assertThat(all.<List<Boolean>>json("$.items[*].archived")).containsExactly(false, false, false, true);
        assertThat(all.<String>json("$.items[3].archivedAt")).isEqualTo("2026-10-25T01:00:00Z");
        assertThat(world.viewer1().browser().get(path + "?includeArchived=false").<List<Object>>json("$.items"))
                .hasSize(3);
    }

    @Test
    void outsidersAndNonMembersGet404AndBadParametersAre400() {
        ProjectWorld world = ProjectWorld.create(api, "wf404");
        String path = "/api/v1/projects/" + world.p1() + "/workflow-statuses";

        world.wsmember2().browser().get(path).expectProblem(404, "RESOURCE_NOT_FOUND");
        world.outsider().browser().get(path).expectProblem(404, "RESOURCE_NOT_FOUND");
        world.outsider().browser().get("/api/v1/projects/" + UUID.randomUUID() + "/workflow-statuses")
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        world.manager1().browser().get("/api/v1/projects/nope/workflow-statuses").expectProblem(404, "RESOURCE_NOT_FOUND");
        ApiResponse bad = world.manager1().browser().get(path + "?includeArchived=perhaps")
                .expectProblem(400, "VALIDATION_FAILED");
        assertThat(bad.<List<String>>json("$.fieldErrors[*].field")).containsExactly("includeArchived");
        // 암묵적 MANAGER(워크스페이스 ADMIN)도 읽는다
        assertThat(world.admin1().browser().get(path).expectStatus(200).<List<Object>>json("$.items")).hasSize(4);
    }
}
