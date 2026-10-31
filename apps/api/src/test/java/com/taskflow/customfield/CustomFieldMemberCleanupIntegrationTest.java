package com.taskflow.customfield;

import static com.taskflow.support.api.CustomFieldApi.createField;
import static com.taskflow.support.api.CustomFieldApi.value;
import static com.taskflow.support.api.CustomFieldApi.valueOf;
import static com.taskflow.support.api.TaskApi.createTask;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.CustomFieldApi;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 구성원 제거 시 USER 필드 값 정리 (테스트 전략 §13.5 B-10, D-019a·D-041 P-03, overview §4.3) — 그 사람을 가리키는 USER 값을
 * <b>보관된 Task·보관된 필드 포함</b> 지운다(복합 FK {@code fk_task_field_user_values__project_members} 는 보관 여부를 모르므로 남기면
 * 멤버십 삭제가 실패한다). 바뀐 Task 마다 {@code version} +1 과 활동 이력 {@code UPDATED}/{@code CUSTOM_FIELD} +
 * {@code cause = MEMBER_REMOVED}(이전 스냅샷에 그때의 표시 이름), 다른 사람을 가리키는 값은 그대로.
 */
class CustomFieldMemberCleanupIntegrationTest extends IntegrationTest {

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

    @Test
    @Tag("AC-027")
    void removingAMemberDeletesTheirUserValuesIncludingArchivedTasksAndFields() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "cfclean");
        String member = world.pmember1().id().toString();
        String viewer = world.viewer1().id().toString();
        String reviewer = createField(world.manager1(), world.p1(), "reviewer", "USER");
        String approver = createField(world.manager1(), world.p1(), "approver", "USER");
        String t1 = createTask(world.manager1(), world.p1(), "T1", Map.of("customFieldValues",
                List.of(value(reviewer, "USER", member), value(approver, "USER", viewer)))).json("$.id");
        String t2 = createTask(world.manager1(), world.p1(), "T2 보관", Map.of("customFieldValues",
                List.of(value(reviewer, "USER", member)))).json("$.id");
        String t3 = createTask(world.manager1(), world.p1(), "T3 보관 필드", Map.of("customFieldValues",
                List.of(value(approver, "USER", member)))).json("$.id");
        String untouched = createTask(world.manager1(), world.p1(), "무관", Map.of("customFieldValues",
                List.of(value(reviewer, "USER", viewer)))).json("$.id");
        TaskApi.archive(world.manager1(), t2).expectStatus(200);
        CustomFieldApi.archiveField(world.manager1(), world.p1(), approver).expectStatus(200);
        long t2Version = TaskApi.version(world.manager1(), t2);

        world.manager1().browser().delete("/api/v1/projects/" + world.p1() + "/members/" + member).expectStatus(204);

        assertThat(jdbc.sql("SELECT COUNT(*) FROM task_field_user_values WHERE project_id = :p AND user_id = :u")
                .param("p", world.p1Id()).param("u", world.pmember1().id()).query(Long.class).single())
                .as("보관된 Task·보관된 필드 포함 0행").isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM task_field_user_values WHERE project_id = :p AND user_id = :u")
                .param("p", world.p1Id()).param("u", world.viewer1().id()).query(Long.class).single())
                .as("다른 사람을 가리키는 값은 그대로(T1 approver·무관 Task reviewer)").isEqualTo(2);
        assertThat(valueOf(TaskApi.get(world.manager1(), t1), reviewer)).isNull();
        assertThat(TaskApi.version(world.manager1(), t1)).isEqualTo(1);
        assertThat(TaskApi.version(world.manager1(), t2)).as("보관된 Task 도 version +1").isEqualTo(t2Version + 1);
        assertThat(TaskApi.version(world.manager1(), t3)).isEqualTo(1);
        assertThat(TaskApi.version(world.manager1(), untouched)).isZero();
        CustomFieldApi.restoreField(world.manager1(), world.p1(), approver).expectStatus(200);
        assertThat(valueOf(TaskApi.get(world.manager1(), t1), approver)).as("보관 필드의 다른 사람 값은 보존").isEqualTo(viewer);
        assertThat(valueOf(TaskApi.get(world.manager1(), t3), approver)).isNull();

        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT task_id, custom_field_id, cause, actor_id, old_value, new_value FROM task_activities
                 WHERE project_id = :p AND field = 'CUSTOM_FIELD' AND cause = 'MEMBER_REMOVED' ORDER BY task_id
                """).param("p", world.p1Id()).query().listOfRows();
        assertThat(rows).extracting(row -> row.get("task_id").toString()).containsExactlyInAnyOrder(t1, t2, t3);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.get("actor_id").toString()).isEqualTo(world.manager1().id().toString());
            assertThat(row.get("new_value")).isNull();
        });
        Map<String, Object> t1Row = rows.stream().filter(row -> row.get("task_id").toString().equals(t1)).findFirst()
                .orElseThrow();
        assertThat(t1Row.get("custom_field_id").toString()).isEqualTo(reviewer);
        JsonNode old = JSON.readTree(t1Row.get("old_value").toString());
        assertThat(old.get("fieldKey").stringValue()).isEqualTo("reviewer");
        assertThat(old.get("fieldType").stringValue()).isEqualTo("USER");
        assertThat(old.get("value").stringValue()).isEqualTo(member);
        assertThat(old.get("display").stringValue()).as("그때의 표시 이름").isEqualTo(world.pmember1().displayName());
    }

    /** 워크스페이스 구성원 제거도 그 워크스페이스의 모든 프로젝트에서 같은 정리를 거친다(D-019a). */
    @Test
    void removingAWorkspaceMemberCleansUserValuesInEveryProject() {
        ProjectWorld world = ProjectWorld.create(api, "cfwsclean");
        String member = world.pmember1().id().toString();
        String p2 = ProjectWorld.createProject(world.manager1(), world.w1(), "P2");
        ProjectWorld.addProjectMember(world.manager1(), p2, world.pmember1(), "VIEWER");
        String f1 = createField(world.manager1(), world.p1(), "owner_user", "USER");
        String f2 = createField(world.manager1(), p2, "owner_user", "USER");
        String t1 = createTask(world.manager1(), world.p1(), "P1 Task", Map.of("customFieldValues",
                List.of(value(f1, "USER", member)))).json("$.id");
        String t2 = createTask(world.manager1(), p2, "P2 Task", Map.of("customFieldValues",
                List.of(value(f2, "USER", member)))).json("$.id");

        world.owner1().browser().delete("/api/v1/workspaces/" + world.w1() + "/members/" + member).expectStatus(204);

        assertThat(jdbc.sql("SELECT COUNT(*) FROM task_field_user_values WHERE user_id = :u")
                .param("u", UUID.fromString(member)).query(Long.class).single()).isZero();
        assertThat(valueOf(TaskApi.get(world.manager1(), t1), f1)).isNull();
        assertThat(valueOf(TaskApi.get(world.manager1(), t2), f2)).isNull();
    }
}
