package com.taskflow.project;

import static com.taskflow.support.api.ProjectWorld.addTeamMember;
import static com.taskflow.support.api.ProjectWorld.createTeam;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P3-T01 의 19개 오퍼레이션 — 무인증 401, CSRF 헤더 없음 403, 그리고 다른 워크스페이스 사용자(IDOR)의 404 가 <b>없는 ID 의 404 와 같은
 * 본문</b>이라 존재가 드러나지 않음(AC-010·AC-028 공통 규칙 "404 동일 응답", D-010). 상태 변경은 하나도 일어나지 않는다.
 */
class ProjectTeamSecurityIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    /** 경로의 주인 — 실재 대상 ID 를 어디서 가져올지. */
    private enum Scope {
        WORKSPACE,
        PROJECT,
        TEAM
    }

    /**
     * 한 오퍼레이션 — 경로·본문 틀의 {@code id} 자리에 대상(실재) 또는 무작위 ID 를 넣는다({@code createProject} 만 대상 ID 가 본문의
     * {@code workspaceId} 에 들어간다).
     */
    private record Operation(String name, HttpMethod method, Scope scope, BiFunction<Target, String, String> path,
            BiFunction<Target, String, Map<String, Object>> body) {

        String realId(Target target) {
            return switch (scope) {
                case WORKSPACE -> target.workspace();
                case PROJECT -> target.project();
                case TEAM -> target.team();
            };
        }

        ApiResponse send(Client client, Target target, String id) {
            return client.perform(method, path.apply(target, id), body.apply(target, id));
        }
    }

    /** 실재 대상(다른 워크스페이스의 리소스). */
    private record Target(String workspace, String project, String team, String user) {
    }

    private static Operation op(String name, HttpMethod method, Scope scope, BiFunction<Target, String, String> path,
            Map<String, Object> body) {
        return new Operation(name, method, scope, path, (t, id) -> body);
    }

    private static List<Operation> operations() {
        Map<String, Object> version = Map.of("version", 0);
        return List.of(
                op("listProjects", HttpMethod.GET, Scope.WORKSPACE, (t, id) -> "/api/v1/projects?workspaceId=" + id, null),
                new Operation("createProject", HttpMethod.POST, Scope.WORKSPACE, (t, id) -> "/api/v1/projects",
                        (t, id) -> Map.of("workspaceId", id, "name", "침입 프로젝트")),
                op("getProject", HttpMethod.GET, Scope.PROJECT, (t, id) -> "/api/v1/projects/" + id, null),
                op("updateProject", HttpMethod.PATCH, Scope.PROJECT, (t, id) -> "/api/v1/projects/" + id,
                        Map.of("version", 0, "name", "x")),
                op("archiveProject", HttpMethod.POST, Scope.PROJECT, (t, id) -> "/api/v1/projects/" + id + "/archive",
                        version),
                op("restoreProject", HttpMethod.POST, Scope.PROJECT, (t, id) -> "/api/v1/projects/" + id + "/restore",
                        version),
                op("listProjectMembers", HttpMethod.GET, Scope.PROJECT,
                        (t, id) -> "/api/v1/projects/" + id + "/members", null),
                op("addProjectMember", HttpMethod.POST, Scope.PROJECT, (t, id) -> "/api/v1/projects/" + id + "/members",
                        Map.of("userId", UUID.randomUUID().toString(), "role", "MEMBER")),
                op("addProjectMembersFromTeam", HttpMethod.POST, Scope.PROJECT,
                        (t, id) -> "/api/v1/projects/" + id + "/members/from-team",
                        Map.of("teamId", UUID.randomUUID().toString(), "role", "MEMBER")),
                op("updateProjectMember", HttpMethod.PATCH, Scope.PROJECT,
                        (t, id) -> "/api/v1/projects/" + id + "/members/" + t.user(), Map.of("version", 0, "role", "VIEWER")),
                op("removeProjectMember", HttpMethod.DELETE, Scope.PROJECT,
                        (t, id) -> "/api/v1/projects/" + id + "/members/" + t.user(), null),
                op("listWorkflowStatuses", HttpMethod.GET, Scope.PROJECT,
                        (t, id) -> "/api/v1/projects/" + id + "/workflow-statuses", null),
                op("listTeams", HttpMethod.GET, Scope.WORKSPACE, (t, id) -> "/api/v1/workspaces/" + id + "/teams", null),
                op("createTeam", HttpMethod.POST, Scope.WORKSPACE, (t, id) -> "/api/v1/workspaces/" + id + "/teams",
                        Map.of("name", "침입 팀")),
                op("updateTeam", HttpMethod.PATCH, Scope.TEAM, (t, id) -> "/api/v1/teams/" + id,
                        Map.of("version", 0, "name", "x")),
                op("listTeamMembers", HttpMethod.GET, Scope.TEAM, (t, id) -> "/api/v1/teams/" + id + "/members", null),
                op("addTeamMember", HttpMethod.POST, Scope.TEAM, (t, id) -> "/api/v1/teams/" + id + "/members",
                        Map.of("userId", UUID.randomUUID().toString())),
                op("removeTeamMember", HttpMethod.DELETE, Scope.TEAM,
                        (t, id) -> "/api/v1/teams/" + id + "/members/" + t.user(), null),
                op("removeWorkspaceMember", HttpMethod.DELETE, Scope.WORKSPACE,
                        (t, id) -> "/api/v1/workspaces/" + id + "/members/" + t.user(), null));
    }

    @Test
    void theListCoversAllNineteenOperations() {
        assertThat(operations()).hasSize(19).extracting(Operation::name).doesNotHaveDuplicates();
    }

    /** 다른 워크스페이스 사용자는 19개 모두 404 이고, 무작위 ID 의 404 와 본문이 같다(traceId·instance 제외). */
    @Test
    @Tag("AC-010")
    @Tag("AC-028")
    void outsidersGetTheSame404AsForMissingResourcesAndNothingChanges() {
        ProjectWorld world = ProjectWorld.create(api, "idor");
        String team = createTeam(world.owner1(), world.w1(), "격리 팀");
        addTeamMember(world.owner1(), team, world.pmember1());
        Target target = new Target(world.w1(), world.p1(), team, world.pmember1().id().toString());
        Client outsider = world.outsider().browser();

        SoftAssertions softly = new SoftAssertions();
        for (Operation operation : operations()) {
            ApiResponse forbidden = operation.send(outsider, target, operation.realId(target));
            ApiResponse absent = operation.send(outsider, target, UUID.randomUUID().toString());
            softly.assertThat(forbidden.status()).as("%s 실재 대상", operation.name()).isEqualTo(404);
            softly.assertThat(forbidden.code()).as("%s", operation.name()).isEqualTo("RESOURCE_NOT_FOUND");
            softly.assertThat(forbidden.problemWithoutTraceAndInstance()).as("%s — 404 동일 응답", operation.name())
                    .isEqualTo(absent.problemWithoutTraceAndInstance());
            // instance 는 요청 경로 그대로(호출자가 보낸 ID)라 비교에서 뺀다 — 그 밖에 대상 정보가 실리지 않는다
            softly.assertThat(forbidden.problemWithoutTraceAndInstance().toString())
                    .as("%s 본문에 대상 정보 없음", operation.name()).doesNotContain(world.p1()).doesNotContain(team)
                    .doesNotContain(world.pmember1().email()).doesNotContain(world.pmember1().id().toString());
        }
        softly.assertAll();

        // 아무것도 바뀌지 않았다
        assertThat(world.manager1().browser().get("/api/v1/projects/" + world.p1()).<Integer>json("$.version")).isZero();
        assertThat(world.manager1().browser().get("/api/v1/projects/" + world.p1() + "/members")
                .<List<Object>>json("$.items")).hasSize(3);
        assertThat(world.owner1().browser().get("/api/v1/teams/" + team + "/members").<List<Object>>json("$.items"))
                .hasSize(1);
        assertThat(world.owner1().browser().get("/api/v1/workspaces/" + world.w1()).<Integer>json("$.memberCount"))
                .isEqualTo(6);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM teams WHERE workspace_id = :ws").param("ws", world.w1Id())
                .query(Long.class).single()).isEqualTo(1);
    }

    /** 워크스페이스 MEMBER 라도 프로젝트 비구성원이면 프로젝트의 모든 오퍼레이션이 404(FR-028) — 팀 소속도 권한을 주지 않는다(AC-011). */
    @Test
    @Tag("AC-011")
    void workspaceMembersWithoutProjectMembershipGet404EvenThroughATeam() {
        ProjectWorld world = ProjectWorld.create(api, "nonmember");
        String team = createTeam(world.admin1(), world.w1(), "백엔드");
        addTeamMember(world.admin1(), team, world.wsmember2());
        world.manager1().browser().patch("/api/v1/projects/" + world.p1(), Map.of("version", 0, "teamId", team))
                .expectStatus(200);
        Client wsmember = world.wsmember2().browser();
        Target target = new Target(world.w1(), world.p1(), team, world.pmember1().id().toString());

        SoftAssertions softly = new SoftAssertions();
        for (Operation operation : operations()) {
            if (operation.scope() != Scope.PROJECT) {
                continue; // 프로젝트 경로만
            }
            ApiResponse response = operation.send(wsmember, target, world.p1());
            softly.assertThat(response.status()).as("%s", operation.name()).isEqualTo(404);
        }
        softly.assertAll();
        assertThat(wsmember.get("/api/v1/projects?workspaceId=" + world.w1() + "&teamId=" + team)
                .<List<Object>>json("$.items")).as("팀 필터로도 보이지 않는다").isEmpty();
    }

    /** 무인증 401, CSRF 헤더 없음 403(인증보다 먼저) — 19개 모두(계약 보안 선언과 같다 — {@code ContractSecurityCrossCheckTest} 보강). */
    @Test
    void everyOperationRequiresASessionAndStateChangesRequireTheCsrfHeader() {
        ProjectWorld world = ProjectWorld.create(api, "authn");
        Target target = new Target(world.w1(), world.p1(), UUID.randomUUID().toString(), world.pmember1().id().toString());
        Client anonymous = api.anonymous();
        Client forged = world.manager1().browser().withoutCsrfHeader();

        SoftAssertions softly = new SoftAssertions();
        for (Operation operation : operations()) {
            ApiResponse unauthenticated = operation.send(anonymous, target, operation.realId(target));
            softly.assertThat(unauthenticated.status()).as("%s 무인증", operation.name()).isEqualTo(401);
            softly.assertThat(unauthenticated.code()).as("%s", operation.name()).isEqualTo("AUTHENTICATION_REQUIRED");
            if (operation.method() != HttpMethod.GET) {
                ApiResponse noCsrf = operation.send(forged, target, operation.realId(target));
                softly.assertThat(noCsrf.status()).as("%s CSRF 없음", operation.name()).isEqualTo(403);
                softly.assertThat(noCsrf.code()).as("%s", operation.name()).isEqualTo("CSRF_INVALID");
            }
        }
        softly.assertAll();
        assertThat(world.manager1().browser().get("/api/v1/projects/" + world.p1() + "/members")
                .<List<Object>>json("$.items")).as("CSRF 없는 제거 시도는 반영되지 않았다").hasSize(3);
    }

    /** VIEWER·MEMBER 는 읽을 수 있지만 관리 동작은 403 이고, 워크스페이스 MEMBER 는 팀 관리 403. */
    @Test
    void readersWithoutTheRoleGet403() {
        ProjectWorld world = ProjectWorld.create(api, "roles");
        String team = createTeam(world.owner1(), world.w1(), "역할 팀");
        for (RegisteredUser reader : List.of(world.viewer1(), world.pmember1())) {
            reader.browser().get("/api/v1/projects/" + world.p1()).expectStatus(200);
            reader.browser().patch("/api/v1/projects/" + world.p1(), Map.of("version", 0, "name", "x"))
                    .expectProblem(403, "ACCESS_DENIED");
        }
        Client member = world.pmember1().browser();
        member.get("/api/v1/workspaces/" + world.w1() + "/teams").expectStatus(200);
        member.get("/api/v1/teams/" + team + "/members").expectStatus(200);
        member.post("/api/v1/workspaces/" + world.w1() + "/teams", Map.of("name", "멤버 팀")).expectProblem(403, "ACCESS_DENIED");
        member.patch("/api/v1/teams/" + team, Map.of("version", 0, "name", "x")).expectProblem(403, "ACCESS_DENIED");
        member.post("/api/v1/teams/" + team + "/members", Map.of("userId", world.viewer1().id().toString()))
                .expectProblem(403, "ACCESS_DENIED");
        member.delete("/api/v1/teams/" + team + "/members/" + world.viewer1().id()).expectProblem(403, "ACCESS_DENIED");
        member.delete("/api/v1/workspaces/" + world.w1() + "/members/" + world.viewer1().id())
                .expectProblem(403, "ACCESS_DENIED");
    }
}
