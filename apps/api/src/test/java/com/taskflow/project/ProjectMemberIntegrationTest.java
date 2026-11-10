package com.taskflow.project;

import static com.taskflow.project.ProjectIntegrationTest.assertField;
import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addTeamMember;
import static com.taskflow.support.api.ProjectWorld.createTeam;
import static com.taskflow.support.api.ProjectWorld.memberVersion;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.project.application.event.ProjectMemberRoleChanged;
import com.taskflow.project.domain.ProjectRole;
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
 * 프로젝트 구성원 목록·추가·팀 일괄 추가·역할 변경·제거 (계약 {@code listProjectMembers}·{@code addProjectMember}·
 * {@code addProjectMembersFromTeam}·{@code updateProjectMember}·{@code removeProjectMember}, AC-024~027·AC-032·AC-033,
 * FR-025~027·FR-031·FR-032, D-019a·D-019b·D-044).
 */
class ProjectMemberIntegrationTest extends IntegrationTest {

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

    private static String members(ProjectWorld world) {
        return "/api/v1/projects/" + world.p1() + "/members";
    }

    @Test
    void listShowsOnlyExplicitMembersSortedByDisplayNameThenId() {
        ProjectWorld world = ProjectWorld.create(api, "plistm");

        List<Map<String, Object>> items = world.viewer1().browser().get(members(world)).expectStatus(200).json("$.items");
        assertThat(items).extracting(item -> item.get("userId")).containsExactlyInAnyOrder(
                world.manager1().id().toString(), world.pmember1().id().toString(), world.viewer1().id().toString());
        assertThat(items).extracting(item -> (String) item.get("displayName")).isSorted();
        assertThat(items).filteredOn(item -> item.get("userId").equals(world.manager1().id().toString()))
                .singleElement().satisfies(item -> assertThat(item).containsEntry("role", "MANAGER")
                        .containsEntry("email", world.manager1().email()).containsEntry("version", 0));
        // 암묵적 MANAGER(워크스페이스 OWNER·ADMIN)는 목록에 없지만 조회는 된다
        assertThat(world.owner1().browser().get(members(world)).expectStatus(200).<List<String>>json("$.items[*].userId"))
                .doesNotContain(world.owner1().id().toString(), world.admin1().id().toString());
        world.wsmember2().browser().get(members(world)).expectProblem(404, "RESOURCE_NOT_FOUND");
        world.outsider().browser().get(members(world)).expectProblem(404, "RESOURCE_NOT_FOUND");
    }

    /** AC-024: 추가 → 역할 변경(구성원 version +1) → 같은 사람 다시 → 워크스페이스 비구성원. 각 변경은 감사 로그에. */
    @Test
    @Tag("AC-024")
    void managerAddsChangesAndCannotDuplicateMembers() {
        ProjectWorld world = ProjectWorld.create(api, "padd");
        RegisteredUser manager = world.manager1();

        ApiResponse added = manager.browser().post(members(world),
                Map.of("userId", world.wsmember2().id().toString(), "role", "MEMBER")).expectStatus(201);
        assertThat(added.jsonMap()).containsEntry("userId", world.wsmember2().id().toString())
                .containsEntry("email", world.wsmember2().email()).containsEntry("displayName", world.wsmember2().displayName())
                .containsEntry("role", "MEMBER").containsEntry("version", 0).containsKey("joinedAt");
        assertThat(world.wsmember2().browser().get("/api/v1/projects?size=100").<List<String>>json("$.items[*].id"))
                .contains(world.p1());

        ApiResponse changed = manager.browser().patch(members(world) + "/" + world.wsmember2().id(),
                Map.of("role", "VIEWER", "version", 0)).expectStatus(200);
        assertThat(changed.jsonMap()).containsEntry("role", "VIEWER").containsEntry("version", 1);

        manager.browser().post(members(world), Map.of("userId", world.wsmember2().id().toString(), "role", "MEMBER"))
                .expectProblem(409, "MEMBER_ALREADY_EXISTS");
        manager.browser().post(members(world), Map.of("userId", world.outsider().id().toString(), "role", "MEMBER"))
                .expectProblem(422, "NOT_WORKSPACE_MEMBER");
        manager.browser().post(members(world), Map.of("userId", UUID.randomUUID().toString(), "role", "MEMBER"))
                .expectProblem(422, "NOT_WORKSPACE_MEMBER");

        List<Map<String, Object>> audits = audits(world.p1Id(), world.wsmember2().id());
        assertThat(audits).extracting(row -> row.get("event_type"))
                .containsExactly("PROJECT_MEMBER_ADDED", "PROJECT_MEMBER_ROLE_CHANGED");
        assertThat(audits).allSatisfy(row -> {
            assertThat(row.get("actor_id").toString()).isEqualTo(manager.id().toString());
            assertThat(row.get("workspace_id").toString()).isEqualTo(world.w1());
            assertThat(row.get("target_type")).isEqualTo("USER");
        });
        assertThat((String) audits.get(1).get("details")).contains("\"previousRole\"").contains("MEMBER")
                .contains("\"newRole\"").contains("VIEWER").contains("traceId");
    }

    /** AC-025: MEMBER·VIEWER 는 구성원 관리 403(변화 없음) — 자기 자신의 탈퇴는 허용. */
    @Test
    @Tag("AC-025")
    void membersAndViewersCannotManageMembersButCanLeave() {
        ProjectWorld world = ProjectWorld.create(api, "p403");
        for (RegisteredUser actor : List.of(world.pmember1(), world.viewer1())) {
            actor.browser().post(members(world), Map.of("userId", world.wsmember2().id().toString(), "role", "MEMBER"))
                    .expectProblem(403, "ACCESS_DENIED");
            actor.browser().patch(members(world) + "/" + world.manager1().id(), Map.of("role", "MEMBER", "version", 0))
                    .expectProblem(403, "ACCESS_DENIED");
            actor.browser().delete(members(world) + "/" + world.manager1().id()).expectProblem(403, "ACCESS_DENIED");
            String team = createTeam(world.owner1(), world.w1(), "팀 " + actor.displayName());
            actor.browser().post(members(world) + "/from-team", Map.of("teamId", team, "role", "MEMBER"))
                    .expectProblem(403, "ACCESS_DENIED");
        }
        assertThat(world.manager1().browser().get(members(world)).<List<Object>>json("$.items")).hasSize(3);

        world.viewer1().browser().delete(members(world) + "/" + world.viewer1().id()).expectStatus(204);
        world.viewer1().browser().get("/api/v1/projects/" + world.p1()).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(world.viewer1().browser().get("/api/v1/workspaces/" + world.w1()).expectStatus(200)
                .<String>json("$.id")).as("워크스페이스 멤버십은 유지").isEqualTo(world.w1());
        Map<String, Object> audit = jdbc.sql("""
                SELECT actor_id, details FROM audit_logs WHERE event_type = 'PROJECT_MEMBER_REMOVED' AND target_id = :u
                """).param("u", world.viewer1().id()).query().singleRow();
        assertThat(audit.get("actor_id").toString()).as("탈퇴는 본인이 행위자").isEqualTo(world.viewer1().id().toString());
        assertThat((String) audit.get("details")).contains("selfRemoval").contains("true");
    }

    /**
     * AC-026: (a) 소유자 강등 422 (b) 소유자 아닌 MANAGER 강등 200 (c) VIEWER 로 바꾸면 {@code ProjectMemberRoleChanged} 가 발행된다
     * (task 가 담당 해제 — P3-T02) (d) 명시적 MANAGER 가 소유자 하나뿐이면 강등·제거 모두 422 — 0명이 되는 일이 없다.
     */
    @Test
    @Tag("AC-026")
    void theOwnerCannotBeDemotedAndRoleChangesArePublished() {
        ProjectWorld world = ProjectWorld.create(api, "pdemote");
        RegisteredUser manager = world.manager1();

        addProjectMember(world.owner1(), world.p1(), world.wsmember2(), "MANAGER");
        world.owner1().browser().patch(members(world) + "/" + manager.id(), Map.of("role", "MEMBER", "version", 0))
                .expectProblem(422, "PROJECT_OWNER_NOT_MANAGER");
        assertThat(memberVersion(manager, world.p1(), manager.id())).as("변화 없음").isZero();

        manager.browser().patch(members(world) + "/" + world.wsmember2().id(), Map.of("role", "MEMBER", "version", 0))
                .expectStatus(200);
        manager.browser().patch(members(world) + "/" + world.pmember1().id(), Map.of("role", "VIEWER", "version", 0))
                .expectStatus(200);
        List<ProjectMemberRoleChanged> changes = eventProbe.roleChangesIn(world.p1Id());
        assertThat(changes).extracting(ProjectMemberRoleChanged::userId, ProjectMemberRoleChanged::oldRole,
                ProjectMemberRoleChanged::newRole, ProjectMemberRoleChanged::actorId).containsExactly(
                org.assertj.core.groups.Tuple.tuple(world.wsmember2().id(), ProjectRole.MANAGER, ProjectRole.MEMBER,
                        manager.id()),
                org.assertj.core.groups.Tuple.tuple(world.pmember1().id(), ProjectRole.MEMBER, ProjectRole.VIEWER,
                        manager.id()));

        // 같은 역할로의 변경은 변화 없음(200, version 유지, 이벤트·감사 없음 — D-053)
        assertThat(manager.browser().patch(members(world) + "/" + world.pmember1().id(),
                Map.of("role", "VIEWER", "version", 1)).expectStatus(200).<Integer>json("$.version")).isEqualTo(1);
        assertThat(eventProbe.roleChangesIn(world.p1Id())).hasSize(2);

        // (d) 소유자 = 유일한 명시적 MANAGER — 강등·제거 모두 422
        world.owner1().browser().patch(members(world) + "/" + manager.id(), Map.of("role", "VIEWER", "version", 0))
                .expectProblem(422, "PROJECT_OWNER_NOT_MANAGER");
        world.owner1().browser().delete(members(world) + "/" + manager.id()).expectProblem(422, "PROJECT_OWNER_NOT_MANAGER");
        manager.browser().delete(members(world) + "/" + manager.id()).expectProblem(422, "PROJECT_OWNER_NOT_MANAGER");
        assertThat(jdbc.sql("SELECT role FROM project_members WHERE project_id = :p AND user_id = :u")
                .param("p", world.p1Id()).param("u", manager.id()).query(String.class).single()).isEqualTo("MANAGER");
    }

    @Test
    @Tag("AC-346")
    void roleChangeRequiresTheMemberRowVersion() {
        ProjectWorld world = ProjectWorld.create(api, "pversion");
        String path = members(world) + "/" + world.pmember1().id();

        world.manager1().browser().patch(path, Map.of("role", "VIEWER", "version", 0)).expectStatus(200);
        ApiResponse conflict = world.manager1().browser().patch(path, Map.of("role", "MANAGER", "version", 0))
                .expectProblem(409, "VERSION_CONFLICT");
        assertThat(conflict.<Integer>json("$.currentVersion")).isEqualTo(1);
        assertField(world.manager1().browser().patch(path, Map.of("role", "MEMBER")), "version", "REQUIRED");
        assertField(world.manager1().browser().patch(path, Map.of("role", "OWNER", "version", 1)), "role",
                "INVALID_VALUE");
        world.manager1().browser().patch(members(world) + "/" + world.wsmember2().id(),
                Map.of("role", "MEMBER", "version", 0)).expectProblem(404, "RESOURCE_NOT_FOUND");
        world.manager1().browser().patch(members(world) + "/nope", Map.of("role", "MEMBER", "version", 0))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
    }

    /**
     * AC-027(Task 가 없는 부분): MANAGER 가 구성원을 제거하면 {@code ProjectMemberRemoving} 이 멤버십 삭제 <b>전에</b> 같은 트랜잭션에서
     * 발행되고(구독자가 FK 로 묶인 담당·참여를 먼저 정리할 수 있게), 멤버십이 지워지며 감사가 남는다. 소유자 제거·탈퇴는 422.
     */
    @Test
    @Tag("AC-027")
    void removingAMemberPublishesRemovingBeforeDeleting() {
        ProjectWorld world = ProjectWorld.create(api, "premove");

        world.manager1().browser().delete(members(world) + "/" + world.pmember1().id()).expectStatus(204);

        assertThat(eventProbe.memberRemovalsOf(world.pmember1().id())).singleElement().satisfies(removal -> {
            assertThat(removal.projectId()).isEqualTo(world.p1Id());
            assertThat(removal.actorId()).isEqualTo(world.manager1().id());
            assertThat(removal.membershipPresent()).as("발행 시점에 멤버십이 아직 있다(E4)").isTrue();
            assertThat(removal.threadName()).isEqualTo(Thread.currentThread().getName());
            assertThat(removal.transactionActive()).isTrue();
        });
        world.pmember1().browser().get("/api/v1/projects/" + world.p1()).expectProblem(404, "RESOURCE_NOT_FOUND");
        world.pmember1().browser().get("/api/v1/workspaces/" + world.w1()).expectStatus(200);
        world.manager1().browser().delete(members(world) + "/" + world.pmember1().id())
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(audits(world.p1Id(), world.pmember1().id())).extracting(row -> row.get("event_type"))
                .as("기준 데이터의 추가 + 이번 제거").containsExactly("PROJECT_MEMBER_ADDED", "PROJECT_MEMBER_REMOVED");

        // 암묵적 MANAGER(워크스페이스 ADMIN)도 제거할 수 있다
        world.admin1().browser().delete(members(world) + "/" + world.viewer1().id()).expectStatus(204);
        world.manager1().browser().delete(members(world) + "/" + world.manager1().id())
                .expectProblem(422, "PROJECT_OWNER_NOT_MANAGER");
        assertThat(eventProbe.memberRemovalsOf(world.manager1().id())).as("거부되면 이벤트도 없다").isEmpty();
    }

    /** AC-032·FR-031: PERSONAL 워크스페이스의 프로젝트는 소유자 1인만 구성원이다. */
    @Test
    @Tag("AC-032")
    void personalProjectsCannotGetMoreMembers() {
        RegisteredUser user = api.register("ppersonal");
        RegisteredUser other = api.register("ppersonal-other");
        String project = user.browser().get("/api/v1/projects?workspaceId=" + user.personalWorkspaceId())
                .expectStatus(200).<List<String>>json("$.items[*].id").getFirst();

        user.browser().post("/api/v1/projects/" + project + "/members",
                Map.of("userId", other.id().toString(), "role", "MEMBER")).expectProblem(422, "PERSONAL_WORKSPACE_RESTRICTED");
        user.browser().post("/api/v1/projects/" + project + "/members",
                Map.of("userId", user.id().toString(), "role", "MEMBER")).expectProblem(422, "PERSONAL_WORKSPACE_RESTRICTED");
        user.browser().post("/api/v1/projects/" + project + "/members/from-team",
                Map.of("teamId", UUID.randomUUID().toString(), "role", "MEMBER"))
                .expectProblem(422, "PERSONAL_WORKSPACE_RESTRICTED");
        user.browser().patch("/api/v1/projects/" + project + "/members/" + user.id(), Map.of("role", "MEMBER", "version", 0))
                .expectProblem(422, "PROJECT_OWNER_NOT_MANAGER");
        user.browser().delete("/api/v1/projects/" + project + "/members/" + user.id())
                .expectProblem(422, "PROJECT_OWNER_NOT_MANAGER");
        assertThat(user.browser().get("/api/v1/projects/" + project).<Integer>json("$.memberCount")).isEqualTo(1);
    }

    /** AC-033: 팀 일괄 추가 — 새 사람만 지정 역할로(added), 기존 구성원은 건너뛰고 역할 유지(skipped). */
    @Test
    @Tag("AC-033")
    void addingATeamSkipsExistingMembersAndKeepsTheirRoles() {
        ProjectWorld world = ProjectWorld.create(api, "pteam");
        String team = createTeam(world.admin1(), world.w1(), "백엔드");
        addTeamMember(world.admin1(), team, world.wsmember2());
        addTeamMember(world.admin1(), team, world.pmember1());

        ApiResponse result = world.manager1().browser().post(members(world) + "/from-team",
                Map.of("teamId", team, "role", "VIEWER")).expectStatus(200);
        assertThat(result.jsonMap()).isEqualTo(Map.of("added", 1, "skipped", 1));
        List<Map<String, Object>> items = world.manager1().browser().get(members(world)).json("$.items");
        assertThat(items).filteredOn(item -> item.get("userId").equals(world.wsmember2().id().toString()))
                .singleElement().satisfies(item -> assertThat(item).containsEntry("role", "VIEWER"));
        assertThat(items).filteredOn(item -> item.get("userId").equals(world.pmember1().id().toString()))
                .singleElement().satisfies(item -> assertThat(item).containsEntry("role", "MEMBER"));
        assertThat(audits(world.p1Id(), world.wsmember2().id())).singleElement()
                .satisfies(row -> assertThat((String) row.get("details")).contains(team));

        // 다시 하면 모두 건너뜀, 다른 워크스페이스·없는 팀은 422
        assertThat(world.manager1().browser().post(members(world) + "/from-team", Map.of("teamId", team, "role", "MEMBER"))
                .expectStatus(200).jsonMap()).isEqualTo(Map.of("added", 0, "skipped", 2));
        String otherTeam = createTeam(world.outsider(), world.w2(), "남의 팀");
        world.manager1().browser().post(members(world) + "/from-team", Map.of("teamId", otherTeam, "role", "MEMBER"))
                .expectProblem(422, "TEAM_NOT_IN_WORKSPACE");
        world.manager1().browser().post(members(world) + "/from-team",
                Map.of("teamId", UUID.randomUUID().toString(), "role", "MEMBER")).expectProblem(422, "TEAM_NOT_IN_WORKSPACE");
        assertField(world.manager1().browser().post(members(world) + "/from-team", Map.of("teamId", team)), "role",
                "REQUIRED");
    }

    @Test
    void addRequestValidation() {
        ProjectWorld world = ProjectWorld.create(api, "paddvalid");
        assertField(world.manager1().browser().post(members(world), Map.of("role", "MEMBER")), "userId", "REQUIRED");
        assertField(world.manager1().browser().post(members(world), Map.of("userId", "x", "role", "MEMBER")), "userId",
                "INVALID_FORMAT");
        assertField(world.manager1().browser().post(members(world),
                Map.of("userId", world.wsmember2().id().toString(), "role", "OWNER")), "role", "INVALID_VALUE");
        assertField(world.manager1().browser().post(members(world),
                Map.of("userId", world.wsmember2().id().toString(), "role", "MEMBER", "version", 0)), "version",
                "UNKNOWN_FIELD");
    }

    private List<Map<String, Object>> audits(UUID projectId, UUID target) {
        return jdbc.sql("""
                SELECT event_type, actor_id, workspace_id, target_type, details FROM audit_logs
                 WHERE project_id = :p AND target_id = :u ORDER BY created_at, id
                """).param("p", projectId).param("u", target).query().listOfRows();
    }
}
