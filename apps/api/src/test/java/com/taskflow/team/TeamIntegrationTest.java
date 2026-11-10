package com.taskflow.team;

import static com.taskflow.support.api.ProjectWorld.addTeamMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createTeam;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.team.application.TeamService;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * 팀 목록·생성·수정·구성원 (계약 {@code listTeams}·{@code createTeam}·{@code updateTeam}·{@code listTeamMembers}·
 * {@code addTeamMember}·{@code removeTeamMember}, AC-011·AC-016, FR-009, D-013·D-044·D-048 A-23).
 */
class TeamIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    TeamService teams;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    @Test
    @Tag("AC-346")
    void adminsCreateAndRenameTeamsAndEveryMemberCanList() {
        ProjectWorld world = ProjectWorld.create(api, "team");
        String base = "/api/v1/workspaces/" + world.w1() + "/teams";

        ApiResponse created = world.admin1().browser().post(base, Map.of("name", "  백엔드 ", "description", "서버"))
                .expectStatus(201);
        assertThat(created.jsonMap()).containsEntry("name", "백엔드").containsEntry("description", "서버")
                .containsEntry("workspaceId", world.w1()).containsEntry("memberCount", 0).containsEntry("version", 0);
        String backend = created.json("$.id");
        String alpha = createTeam(world.owner1(), world.w1(), "Alpha");

        assertThat(world.wsmember2().browser().get(base).expectStatus(200).<List<String>>json("$.items[*].id"))
                .as("이름 오름차순 → id").containsExactly(alpha, backend);

        // AC-016: version 0 으로 이름 변경 → 같은 요청 다시는 409
        ApiResponse renamed = world.admin1().browser().patch("/api/v1/teams/" + backend,
                Map.of("name", "플랫폼", "version", 0)).expectStatus(200);
        assertThat(renamed.jsonMap()).containsEntry("name", "플랫폼").containsEntry("version", 1);
        ApiResponse conflict = world.admin1().browser().patch("/api/v1/teams/" + backend,
                Map.of("name", "플랫폼", "version", 0)).expectProblem(409, "VERSION_CONFLICT");
        assertThat(conflict.<Integer>json("$.currentVersion")).isEqualTo(1);
        // 같은 값은 변화 없음(version 유지), null 설명은 지움
        assertThat(world.admin1().browser().patch("/api/v1/teams/" + backend, Map.of("name", "플랫폼", "version", 1))
                .expectStatus(200).<Integer>json("$.version")).isEqualTo(1);
        Map<String, Object> clear = new HashMap<>();
        clear.put("version", 1);
        clear.put("description", null);
        assertThat(world.admin1().browser().patch("/api/v1/teams/" + backend, clear).expectStatus(200).jsonMap())
                .containsEntry("description", null).containsEntry("version", 2);
        Map<String, Object> nullName = new HashMap<>();
        nullName.put("version", 2);
        nullName.put("name", null);
        assertField(world.admin1().browser().patch("/api/v1/teams/" + backend, nullName), "name", "REQUIRED");
        assertField(world.admin1().browser().patch("/api/v1/teams/" + backend, Map.of("version", 2)), null, "REQUIRED");
        assertField(world.admin1().browser().post(base, Map.of("name", " ")), "name", "REQUIRED");
        assertField(world.admin1().browser().post(base, Map.of("name", "가".repeat(101))), "name", "TOO_LONG");
        assertField(world.admin1().browser().post(base, Map.of("name", "x", "description", "가".repeat(1001))),
                "description", "TOO_LONG");
    }

    /** AC-016: 팀 삭제·보관 오퍼레이션은 없다(D-044) — 405, 팀은 그대로. */
    @Test
    @Tag("AC-016")
    void teamsCannotBeDeleted() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "teamdel");
        String team = createTeam(world.admin1(), world.w1(), "삭제 불가");
        MvcResult result = world.admin1().browser().performOutsideContract(HttpMethod.DELETE,
                MockMvcRequestBuilders.delete("/api/v1/teams/" + team));
        assertThat(result.getResponse().getStatus()).isEqualTo(405);
        assertThat(world.admin1().browser().get("/api/v1/workspaces/" + world.w1() + "/teams")
                .<List<String>>json("$.items[*].id")).containsExactly(team);
    }

    @Test
    void personalWorkspacesHaveNoTeamsAndMembersCannotManageTeams() {
        RegisteredUser user = api.register("teampersonal");
        user.browser().post("/api/v1/workspaces/" + user.personalWorkspaceId() + "/teams", Map.of("name", "개인 팀"))
                .expectProblem(422, "PERSONAL_WORKSPACE_RESTRICTED");
        assertThat(user.browser().get("/api/v1/workspaces/" + user.personalWorkspaceId() + "/teams")
                .expectStatus(200).<List<Object>>json("$.items")).isEmpty();

        ProjectWorld world = ProjectWorld.create(api, "teamperm");
        world.pmember1().browser().post("/api/v1/workspaces/" + world.w1() + "/teams", Map.of("name", "멤버 팀"))
                .expectProblem(403, "ACCESS_DENIED");
        world.outsider().browser().post("/api/v1/workspaces/" + world.w1() + "/teams", Map.of("name", "외부 팀"))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        world.outsider().browser().get("/api/v1/workspaces/" + world.w1() + "/teams")
                .expectProblem(404, "RESOURCE_NOT_FOUND");
    }

    /** AC-011: 팀 구성원은 그 워크스페이스의 구성원만(422), 중복 409, 팀 구성원 제거는 프로젝트 멤버십에 영향 없음. */
    @Test
    @Tag("AC-011")
    void teamMembersMustBelongToTheWorkspace() {
        ProjectWorld world = ProjectWorld.create(api, "teammem");
        String team = createTeam(world.admin1(), world.w1(), "백엔드");
        String members = "/api/v1/teams/" + team + "/members";

        ApiResponse added = world.admin1().browser().post(members, Map.of("userId", world.wsmember2().id().toString()))
                .expectStatus(201);
        assertThat(added.jsonMap()).containsEntry("userId", world.wsmember2().id().toString())
                .containsEntry("email", world.wsmember2().email()).containsEntry("displayName", world.wsmember2().displayName())
                .containsKey("joinedAt");
        addTeamMember(world.admin1(), team, world.pmember1());
        world.admin1().browser().post(members, Map.of("userId", world.wsmember2().id().toString()))
                .expectProblem(409, "MEMBER_ALREADY_EXISTS");
        world.admin1().browser().post(members, Map.of("userId", world.outsider().id().toString()))
                .expectProblem(422, "NOT_WORKSPACE_MEMBER");
        world.admin1().browser().post(members, Map.of("userId", UUID.randomUUID().toString()))
                .expectProblem(422, "NOT_WORKSPACE_MEMBER");
        assertField(world.admin1().browser().post(members, Map.of()), "userId", "REQUIRED");

        List<Map<String, Object>> list = world.viewer1().browser().get(members).expectStatus(200).json("$.items");
        assertThat(list).extracting(item -> (String) item.get("displayName")).isSorted();
        assertThat(list).hasSize(2);
        assertThat(world.viewer1().browser().get("/api/v1/workspaces/" + world.w1() + "/teams")
                .<Integer>json("$.items[0].memberCount")).isEqualTo(2);

        // 팀 소속은 권한이 아니다 — 팀 구성원 제거는 프로젝트 멤버십을 건드리지 않는다
        world.admin1().browser().delete(members + "/" + world.pmember1().id()).expectStatus(204);
        world.admin1().browser().delete(members + "/" + world.pmember1().id()).expectProblem(404, "RESOURCE_NOT_FOUND");
        world.pmember1().browser().get("/api/v1/projects/" + world.p1()).expectStatus(200);
        assertThat(world.viewer1().browser().get(members).<List<String>>json("$.items[*].userId"))
                .containsExactly(world.wsmember2().id().toString());
    }

    /** AC-016: 워크스페이스당 팀 200개 — 199 → 200 은 생성, 201번째는 422(팀 수 그대로). 경계 픽스처는 SQL(DI-4 예외). */
    @Test
    @Tag("AC-016")
    void theTwoHundredthTeamIsTheLast() {
        RegisteredUser owner = api.register("teamlimit");
        String workspace = createWorkspace(owner, "팀 상한");
        insertTeams(UUID.fromString(workspace), owner.id(), 199);

        createTeam(owner, workspace, "200번째");
        owner.browser().post("/api/v1/workspaces/" + workspace + "/teams", Map.of("name", "201번째"))
                .expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(teamCount(workspace)).isEqualTo(200);
        assertThat(owner.browser().get("/api/v1/workspaces/" + workspace + "/teams").<List<Object>>json("$.items"))
                .hasSize(200);
    }

    /** 199개에서 두 생성이 동시에 오면 워크스페이스 행 잠금으로 직렬화되어 하나만 성공한다(ADR-011 §3.4 세부 표). */
    @Test
    void concurrentCreationsCannotPassTheLimit() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 3; round++) {
                RegisteredUser owner = api.register("teamrace");
                RegisteredUser admin = api.register("teamrace-admin");
                String workspace = createWorkspace(owner, "팀 경쟁 " + round);
                addWorkspaceMember(owner, workspace, admin, "ADMIN");
                insertTeams(UUID.fromString(workspace), owner.id(), 199);
                CyclicBarrier barrier = new CyclicBarrier(2);
                List<Future<String>> futures = new ArrayList<>();
                for (UUID actor : List.of(owner.id(), admin.id())) {
                    Callable<String> create = () -> {
                        barrier.await(10, TimeUnit.SECONDS);
                        try {
                            teams.create(actor, UUID.fromString(workspace), "경쟁 " + actor, null);
                            return "OK";
                        } catch (DomainException e) {
                            return e.errorCode().name();
                        }
                    };
                    futures.add(pool.submit(create));
                }
                List<String> outcomes = new ArrayList<>();
                for (Future<String> future : futures) {
                    outcomes.add(future.get(30, TimeUnit.SECONDS));
                }
                assertThat(outcomes).as("라운드 %d", round).containsExactlyInAnyOrder("OK", "LIMIT_EXCEEDED");
                assertThat(teamCount(workspace)).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** 다른 워크스페이스 사용자에게 팀은 없는 것과 같다 — 실재 팀과 없는 팀의 404 본문이 같다. */
    @Test
    void teamsOfOtherWorkspacesAreInvisible() {
        ProjectWorld world = ProjectWorld.create(api, "teamidor");
        String team = createTeam(world.owner1(), world.w1(), "비밀 팀");
        String missing = UUID.randomUUID().toString();
        ApiResponse realList = world.outsider().browser().get("/api/v1/teams/" + team + "/members")
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        ApiResponse absentList = world.outsider().browser().get("/api/v1/teams/" + missing + "/members")
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(realList.problemWithoutTraceAndInstance()).isEqualTo(absentList.problemWithoutTraceAndInstance());
        ApiResponse real = world.outsider().browser().patch("/api/v1/teams/" + team, Map.of("version", 0, "name", "탈취"))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        ApiResponse absent = world.outsider().browser().patch("/api/v1/teams/" + missing,
                Map.of("version", 0, "name", "탈취")).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(real.problemWithoutTraceAndInstance()).isEqualTo(absent.problemWithoutTraceAndInstance());
        assertThat(world.owner1().browser().get("/api/v1/workspaces/" + world.w1() + "/teams")
                .<List<String>>json("$.items[*].name")).containsExactly("비밀 팀");
    }

    private void insertTeams(UUID workspace, UUID creator, int count) {
        LocalDateTime at = LocalDateTime.of(2026, 10, 25, 0, 0);
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            rows.add(new Object[] {UUID.randomUUID().toString(), workspace.toString(), "채움 팀 " + i, creator.toString(),
                    at, at});
        }
        jdbcTemplate.batchUpdate("""
                INSERT INTO teams (id, workspace_id, name, created_by, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 0, ?, ?)
                """, rows);
    }

    private long teamCount(String workspace) {
        return jdbc.sql("SELECT COUNT(*) FROM teams WHERE workspace_id = :ws").param("ws", UUID.fromString(workspace))
                .query(Long.class).single();
    }

    private static void assertField(ApiResponse response, String field, String code) {
        response.expectProblem(400, "VALIDATION_FAILED");
        List<Map<String, Object>> errors = response.json("$.fieldErrors");
        assertThat(errors).as("fieldErrors — 본문: %s", response.body()).anySatisfy(error -> {
            assertThat(error.get("field")).isEqualTo(field);
            assertThat(error.get("code")).isEqualTo(code);
        });
    }
}
