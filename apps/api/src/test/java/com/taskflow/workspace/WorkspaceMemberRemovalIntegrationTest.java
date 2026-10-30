package com.taskflow.workspace;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addTeamMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createTeam;
import static com.taskflow.support.api.ProjectWorld.projectVersion;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.EventProbe;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 워크스페이스 구성원 제거·탈퇴 (계약 {@code removeWorkspaceMember}, AC-007·AC-008·AC-009, FR-008, D-019a·D-041 P-03·D-019b) — 한
 * 트랜잭션에서 그 워크스페이스의 모든 프로젝트(보관 포함)·팀에서 빠진 뒤 워크스페이스 멤버십이 지워진다. (Task 정리 — 담당·참여·USER 값 —
 * 는 {@code ProjectMemberRemoving} 구독자인 task 모듈이 P3-T02 에서 붙는다. 여기서는 그 이벤트가 프로젝트마다 삭제 전에 발행되는지를
 * 본다.)
 */
class WorkspaceMemberRemovalIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    EventProbe eventProbe;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    private static String member(ProjectWorld world, RegisteredUser user) {
        return "/api/v1/workspaces/" + world.w1() + "/members/" + user.id();
    }

    /**
     * AC-008: pmember1 제거 — P1(활성)과 보관된 P2 의 멤버십, 팀 멤버십, 워크스페이스 멤버십이 모두 사라지고, 프로젝트마다
     * {@code ProjectMemberRemoving} 이 삭제 전에 발행된다. 이후 pmember1 은 워크스페이스·프로젝트 모두 404. 감사 1행.
     */
    @Test
    @Tag("AC-008")
    void removingAMemberCascadesThroughProjectsIncludingArchivedOnesAndTeams() {
        ProjectWorld world = ProjectWorld.create(api, "wsremove");
        String archived = createProject(world.manager1(), world.w1(), "보관된 P2");
        addProjectMember(world.manager1(), archived, world.pmember1(), "MEMBER");
        world.manager1().browser().post("/api/v1/projects/" + archived + "/archive",
                Map.of("version", projectVersion(world.manager1(), archived))).expectStatus(200);
        String team = createTeam(world.owner1(), world.w1(), "백엔드");
        addTeamMember(world.owner1(), team, world.pmember1());
        addTeamMember(world.owner1(), team, world.wsmember2());

        world.owner1().browser().delete(member(world, world.pmember1())).expectStatus(204);

        assertThat(count("SELECT COUNT(*) FROM project_members WHERE workspace_id = :ws AND user_id = :u", world))
                .as("모든 프로젝트(보관 포함)에서 빠졌다").isZero();
        assertThat(count("SELECT COUNT(*) FROM team_members WHERE workspace_id = :ws AND user_id = :u", world)).isZero();
        assertThat(count("SELECT COUNT(*) FROM workspace_members WHERE workspace_id = :ws AND user_id = :u", world))
                .isZero();
        assertThat(eventProbe.memberRemovalsOf(world.pmember1().id()))
                .extracting(EventProbe.MemberRemoving::projectId)
                .containsExactlyInAnyOrder(world.p1Id(), UUID.fromString(archived));
        assertThat(eventProbe.memberRemovalsOf(world.pmember1().id())).allSatisfy(removal -> {
            assertThat(removal.membershipPresent()).as("프로젝트 멤버십 삭제 전에 발행").isTrue();
            assertThat(removal.actorId()).isEqualTo(world.owner1().id());
        });
        assertThat(eventProbe.workspaceRemovalsOf(world.pmember1().id())).singleElement()
                .satisfies(removal -> assertThat(removal.membershipPresent()).as("워크스페이스 멤버십 삭제 전").isTrue());

        world.pmember1().browser().get("/api/v1/workspaces/" + world.w1()).expectProblem(404, "RESOURCE_NOT_FOUND");
        world.pmember1().browser().get("/api/v1/projects/" + world.p1()).expectProblem(404, "RESOURCE_NOT_FOUND");
        world.pmember1().browser().get("/api/v1/teams/" + team + "/members").expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(world.owner1().browser().get("/api/v1/teams/" + team + "/members")
                .<List<String>>json("$.items[*].userId")).containsExactly(world.wsmember2().id().toString());
        assertThat(world.pmember1().browser().get("/api/v1/workspaces").<List<String>>json("$.items[*].id"))
                .doesNotContain(world.w1());

        Map<String, Object> audit = jdbc.sql("""
                SELECT actor_id, workspace_id, target_type, details FROM audit_logs
                 WHERE event_type = 'WORKSPACE_MEMBER_REMOVED' AND target_id = :u
                """).param("u", world.pmember1().id()).query().singleRow();
        assertThat(audit.get("actor_id").toString()).isEqualTo(world.owner1().id().toString());
        assertThat(audit.get("workspace_id").toString()).isEqualTo(world.w1());
        assertThat(audit.get("target_type")).isEqualTo("USER");
        assertThat((String) audit.get("details")).contains("MEMBER").contains("traceId");
    }

    /** AC-008: 프로젝트 소유자는 제거할 수 없다 — 422, 아무것도 바뀌지 않는다(다른 프로젝트·팀 멤버십도 그대로). */
    @Test
    @Tag("AC-008")
    void aProjectOwnerCannotBeRemovedAndNothingChanges() {
        ProjectWorld world = ProjectWorld.create(api, "wsowner");
        String otherProject = createProject(world.owner1(), world.w1(), "다른 프로젝트");
        addProjectMember(world.owner1(), otherProject, world.manager1(), "VIEWER");
        String team = createTeam(world.owner1(), world.w1(), "팀");
        addTeamMember(world.owner1(), team, world.manager1());

        world.owner1().browser().delete(member(world, world.manager1())).expectProblem(422, "PROJECT_OWNER_NOT_MANAGER");
        world.manager1().browser().delete(member(world, world.manager1())).expectProblem(422, "PROJECT_OWNER_NOT_MANAGER");

        assertThat(count("SELECT COUNT(*) FROM project_members WHERE workspace_id = :ws AND user_id = :u", world,
                world.manager1())).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM team_members WHERE workspace_id = :ws AND user_id = :u", world,
                world.manager1())).isEqualTo(1);
        world.manager1().browser().get("/api/v1/projects/" + world.p1()).expectStatus(200);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE event_type = 'WORKSPACE_MEMBER_REMOVED' AND target_id = :u")
                .param("u", world.manager1().id()).query(Long.class).single()).isZero();

        // 소유권을 넘기면 제거된다
        addProjectMember(world.manager1(), world.p1(), world.wsmember2(), "MANAGER");
        world.manager1().browser().patch("/api/v1/projects/" + world.p1(),
                Map.of("version", projectVersion(world.manager1(), world.p1()),
                        "ownerId", world.wsmember2().id().toString())).expectStatus(200);
        world.owner1().browser().delete(member(world, world.manager1())).expectStatus(204);
        assertThat(world.wsmember2().browser().get("/api/v1/projects/" + world.p1() + "/members")
                .<List<String>>json("$.items[*].userId")).doesNotContain(world.manager1().id().toString());
    }

    /**
     * AC-009: 제거 처리의 마지막 단계(워크스페이스 멤버십 삭제)에서 예외가 나면(이 사용자에게만 반응하는 DB 트리거) 500 이고, 프로젝트·팀·
     * 워크스페이스 멤버십 모두 요청 전과 같다(부분 반영 없음).
     */
    @Test
    @Tag("AC-009")
    void removalIsAtomicWhenTheLastStepFails() {
        ProjectWorld world = ProjectWorld.create(api, "wsatomic");
        String team = createTeam(world.owner1(), world.w1(), "원자성 팀");
        addTeamMember(world.owner1(), team, world.pmember1());
        String trigger = "trg_test_" + Long.toHexString(System.nanoTime());
        jdbc.sql("CREATE TRIGGER " + trigger + " BEFORE DELETE ON workspace_members FOR EACH ROW BEGIN "
                + "IF OLD.user_id = '" + world.pmember1().id() + "' THEN "
                + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'removal-canary'; END IF; END").update();
        try {
            ApiResponse failed = world.owner1().browser().delete(member(world, world.pmember1()))
                    .expectProblem(500, "INTERNAL_ERROR");
            assertThat(failed.body()).doesNotContain("removal-canary");
        } finally {
            jdbc.sql("DROP TRIGGER IF EXISTS " + trigger).update();
        }
        assertThat(count("SELECT COUNT(*) FROM project_members WHERE workspace_id = :ws AND user_id = :u", world))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM team_members WHERE workspace_id = :ws AND user_id = :u", world))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM workspace_members WHERE workspace_id = :ws AND user_id = :u", world))
                .isEqualTo(1);
        world.pmember1().browser().get("/api/v1/projects/" + world.p1()).expectStatus(200);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE event_type = 'WORKSPACE_MEMBER_REMOVED' AND target_id = :u")
                .param("u", world.pmember1().id()).query(Long.class).single()).as("감사도 함께 롤백").isZero();
    }

    /** AC-007: 마지막 OWNER 는 제거·탈퇴할 수 없다. OWNER 가 둘이면 OWNER 가 다른 OWNER 를 제거할 수 있다. */
    @Test
    @Tag("AC-007")
    void theLastOwnerCannotLeaveOrBeRemoved() {
        ProjectWorld world = ProjectWorld.create(api, "wslast");
        world.owner1().browser().delete(member(world, world.owner1())).expectProblem(422, "LAST_OWNER_REQUIRED");
        world.admin1().browser().delete(member(world, world.owner1())).expectProblem(403, "ACCESS_DENIED");

        world.owner1().browser().patch(member(world, world.admin1()), Map.of("role", "OWNER", "version", 0))
                .expectStatus(200);
        world.owner1().browser().delete(member(world, world.owner1())).expectStatus(204);
        world.admin1().browser().delete(member(world, world.admin1())).expectProblem(422, "LAST_OWNER_REQUIRED");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM workspace_members WHERE workspace_id = :ws AND role = 'OWNER'")
                .param("ws", world.w1Id()).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void permissionsSelfLeaveAndPersonalWorkspaces() {
        ProjectWorld world = ProjectWorld.create(api, "wsperm");
        // MEMBER 는 남을 제거할 수 없다(403), 비구성원은 404, ADMIN 은 MEMBER·ADMIN 을 제거할 수 있다
        world.wsmember2().browser().delete(member(world, world.viewer1())).expectProblem(403, "ACCESS_DENIED");
        world.outsider().browser().delete(member(world, world.viewer1())).expectProblem(404, "RESOURCE_NOT_FOUND");
        world.admin1().browser().delete(member(world, world.outsider())).expectProblem(404, "RESOURCE_NOT_FOUND");
        world.admin1().browser().delete(member(world, world.viewer1())).expectStatus(204);
        // 본인 탈퇴는 역할과 무관
        world.wsmember2().browser().delete(member(world, world.wsmember2())).expectStatus(204);
        Map<String, Object> audit = jdbc.sql("""
                SELECT actor_id, details FROM audit_logs WHERE event_type = 'WORKSPACE_MEMBER_REMOVED' AND target_id = :u
                """).param("u", world.wsmember2().id()).query().singleRow();
        assertThat(audit.get("actor_id").toString()).as("탈퇴는 본인이 행위자").isEqualTo(world.wsmember2().id().toString());
        assertThat((String) audit.get("details")).contains("selfRemoval").contains("true");
        world.admin1().browser().delete(member(world, world.admin1())).expectStatus(204);
        world.owner1().browser().delete("/api/v1/workspaces/" + world.w1() + "/members/not-a-uuid")
                .expectProblem(404, "RESOURCE_NOT_FOUND");

        // PERSONAL 워크스페이스는 422(소유자 본인 탈퇴 포함)
        RegisteredUser solo = world.outsider();
        RegisteredUser stranger = world.owner1();
        solo.browser().delete("/api/v1/workspaces/" + solo.personalWorkspaceId() + "/members/" + solo.id())
                .expectProblem(422, "PERSONAL_WORKSPACE_RESTRICTED");
        solo.browser().delete("/api/v1/workspaces/" + solo.personalWorkspaceId() + "/members/" + stranger.id())
                .expectProblem(422, "PERSONAL_WORKSPACE_RESTRICTED");
        stranger.browser().delete("/api/v1/workspaces/" + solo.personalWorkspaceId() + "/members/" + solo.id())
                .expectProblem(404, "RESOURCE_NOT_FOUND");
    }

    private long count(String sql, ProjectWorld world) {
        return count(sql, world, world.pmember1());
    }

    private long count(String sql, ProjectWorld world, RegisteredUser user) {
        return jdbc.sql(sql).param("ws", world.w1Id()).param("u", user.id()).query(Long.class).single();
    }
}
