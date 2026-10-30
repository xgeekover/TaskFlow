package com.taskflow.project;

import static com.taskflow.support.api.ProjectWorld.addTeamMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createTeam;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 프로젝트 구성원 상한 1,000 (D-048 A-23, 계약 {@code addProjectMember}·{@code addProjectMembersFromTeam}, FR-025·FR-032). 워크스페이스
 * 구성원 상한도 1,000 이라 실제로는 닿지 않는 방어 상한이므로, 경계 픽스처는 SQL 로 만든다(테스트 전략 DI-4 예외 — D-053): 워크스페이스에
 * 사용자를 1,000명 넘게 직접 넣고 프로젝트 구성원을 999·998명으로 채운다.
 */
class ProjectMemberLimitIntegrationTest extends IntegrationTest {

    private static final LocalDateTime FIXTURE_TIME = LocalDateTime.of(2026, 10, 25, 0, 0);

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    @Test
    @Tag("AC-025")
    void addingTheThousandthMemberSucceedsAndTheNextIsRejected() {
        RegisteredUser owner = api.register("plimit");
        String workspace = createWorkspace(owner, "상한 1000");
        String project = createProject(owner, workspace, "꽉 찬 프로젝트");
        // 소유자 1 + SQL 998 = 999명, 그리고 프로젝트 밖 워크스페이스 구성원 2명(API 로 추가할 후보)
        List<UUID> fillers = insertWorkspaceUsers(UUID.fromString(workspace), 998);
        insertProjectMembers(UUID.fromString(project), UUID.fromString(workspace), fillers);
        RegisteredUser thousandth = api.register("plimit-1000");
        RegisteredUser extra = api.register("plimit-1001");
        addWorkspaceMemberBypassingLimit(UUID.fromString(workspace), thousandth.id());
        addWorkspaceMemberBypassingLimit(UUID.fromString(workspace), extra.id());

        owner.browser().post("/api/v1/projects/" + project + "/members",
                Map.of("userId", thousandth.id().toString(), "role", "MEMBER")).expectStatus(201);
        owner.browser().post("/api/v1/projects/" + project + "/members",
                Map.of("userId", extra.id().toString(), "role", "MEMBER")).expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(count(project)).isEqualTo(1000);
        assertThat(owner.browser().get("/api/v1/projects/" + project + "/members").<List<Object>>json("$.items"))
                .hasSize(1000);
    }

    /** 팀 일괄 추가는 전부 아니면 전무 — 추가 후 1,000명을 넘으면 아무도 추가하지 않는다(D-049). */
    @Test
    @Tag("AC-033")
    void addingATeamThatWouldExceedTheLimitAddsNobody() {
        RegisteredUser owner = api.register("pteamlimit");
        String workspace = createWorkspace(owner, "팀 상한");
        String project = createProject(owner, workspace, "998명");
        List<UUID> fillers = insertWorkspaceUsers(UUID.fromString(workspace), 997);
        insertProjectMembers(UUID.fromString(project), UUID.fromString(workspace), fillers); // 1 + 997 = 998
        List<RegisteredUser> newcomers = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            RegisteredUser user = api.register("pteamlimit-new");
            addWorkspaceMemberBypassingLimit(UUID.fromString(workspace), user.id());
            newcomers.add(user);
        }
        String bigTeam = createTeam(owner, workspace, "셋");
        String smallTeam = createTeam(owner, workspace, "둘");
        for (RegisteredUser user : newcomers) {
            addTeamMember(owner, bigTeam, user);
        }
        addTeamMember(owner, smallTeam, newcomers.get(0));
        addTeamMember(owner, smallTeam, newcomers.get(1));

        owner.browser().post("/api/v1/projects/" + project + "/members/from-team",
                Map.of("teamId", bigTeam, "role", "MEMBER")).expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(count(project)).as("일부만 추가하지 않는다").isEqualTo(998);

        assertThat(owner.browser().post("/api/v1/projects/" + project + "/members/from-team",
                Map.of("teamId", smallTeam, "role", "MEMBER")).expectStatus(200).jsonMap())
                .isEqualTo(Map.of("added", 2, "skipped", 0));
        assertThat(count(project)).isEqualTo(1000);
        // 이제 세 번째 사람만 새로 — 1,001 이 되므로 거부, 이미 구성원인 둘은 상한 계산에 더해지지 않는다
        owner.browser().post("/api/v1/projects/" + project + "/members/from-team",
                Map.of("teamId", bigTeam, "role", "MEMBER")).expectProblem(422, "LIMIT_EXCEEDED");
    }

    /** API 로 만든 사용자를 워크스페이스 구성원 상한을 거치지 않고 넣는다(경계 픽스처). */
    private void addWorkspaceMemberBypassingLimit(UUID workspace, UUID user) {
        jdbcTemplate.update("""
                INSERT INTO workspace_members (workspace_id, user_id, workspace_type, role, version, joined_at, updated_at)
                VALUES (?, ?, 'TEAM', 'MEMBER', 0, ?, ?)
                """, workspace.toString(), user.toString(), FIXTURE_TIME, FIXTURE_TIME);
    }

    private List<UUID> insertWorkspaceUsers(UUID workspace, int count) {
        List<UUID> ids = new ArrayList<>();
        List<Object[]> users = new ArrayList<>();
        List<Object[]> memberships = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            UUID id = UUID.randomUUID();
            ids.add(id);
            users.add(new Object[] {id.toString(), "fill-" + id + "@example.com", "{bcrypt}unused",
                    "채움 " + String.format("%04d", i), FIXTURE_TIME, FIXTURE_TIME});
            memberships.add(new Object[] {workspace.toString(), id.toString(), FIXTURE_TIME, FIXTURE_TIME});
        }
        jdbcTemplate.batchUpdate("""
                INSERT INTO users (id, email, password_hash, display_name, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, users);
        jdbcTemplate.batchUpdate("""
                INSERT INTO workspace_members (workspace_id, user_id, workspace_type, role, version, joined_at, updated_at)
                VALUES (?, ?, 'TEAM', 'MEMBER', 0, ?, ?)
                """, memberships);
        return ids;
    }

    private void insertProjectMembers(UUID project, UUID workspace, List<UUID> users) {
        List<Object[]> rows = new ArrayList<>();
        for (UUID user : users) {
            rows.add(new Object[] {project.toString(), user.toString(), workspace.toString(), FIXTURE_TIME, FIXTURE_TIME});
        }
        jdbcTemplate.batchUpdate("""
                INSERT INTO project_members (project_id, user_id, workspace_id, role, version, joined_at, updated_at)
                VALUES (?, ?, ?, 'VIEWER', 0, ?, ?)
                """, rows);
    }

    private long count(String project) {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM project_members WHERE project_id = ?", Long.class,
                project);
        return count == null ? 0 : count;
    }
}
