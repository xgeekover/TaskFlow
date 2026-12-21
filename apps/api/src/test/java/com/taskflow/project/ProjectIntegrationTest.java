package com.taskflow.project;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createTeam;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static com.taskflow.support.api.ProjectWorld.memberVersion;
import static com.taskflow.support.api.ProjectWorld.projectVersion;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
 * 프로젝트 생성·조회·목록·수정(소유권 이전 포함)·보관·복원 (계약 {@code createProject}·{@code getProject}·{@code listProjects}·
 * {@code updateProject}·{@code archiveProject}·{@code restoreProject}, AC-021~023·AC-028~031·AC-035, FR-021~024·FR-029).
 */
class ProjectIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    // ── 생성 ─────────────────────────────────────────────────────────────────────

    @Test
    @Tag("AC-021")
    void aWorkspaceMemberCreatesAProjectAndBecomesItsOwnerAndManager() {
        ProjectWorld world = ProjectWorld.create(api, "create");

        ApiResponse created = createProject(world.wsmember2(), world.w1(), "  모바일 앱  ",
                Map.of("startDate", "2026-11-01", "dueDate", "2026-12-31", "description", " 설명 "));

        Map<String, Object> project = created.jsonMap();
        assertThat(project).containsEntry("name", "모바일 앱").containsEntry("description", "설명")
                .containsEntry("status", "ACTIVE").containsEntry("version", 0)
                .containsEntry("startDate", "2026-11-01").containsEntry("dueDate", "2026-12-31")
                .containsEntry("ownerId", world.wsmember2().id().toString()).containsEntry("myRole", "MANAGER")
                .containsEntry("memberCount", 1).containsEntry("archived", false).containsEntry("archivedAt", null)
                .containsEntry("workspaceId", world.w1());
        assertThat(project.get("taskCounts")).isEqualTo(taskCountsWithoutTasks());
        String projectId = (String) project.get("id");
        assertThat(world.wsmember2().browser().get("/api/v1/projects/" + projectId + "/workflow-statuses")
                .expectStatus(200).<List<String>>json("$.items[*].category"))
                .containsExactly("NOT_STARTED", "IN_PROGRESS", "DONE", "CANCELLED");
        assertThat(memberVersion(world.wsmember2(), projectId, world.wsmember2().id())).isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM project_settings WHERE project_id = :p")
                .param("p", UUID.fromString(projectId)).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    @Tag("AC-022")
    void outsidersCannotCreateProjectsInAWorkspaceTheyDoNotBelongTo() {
        ProjectWorld world = ProjectWorld.create(api, "create404");

        world.outsider().browser().post("/api/v1/projects", Map.of("workspaceId", world.w1(), "name", "침입"))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        world.outsider().browser().post("/api/v1/projects",
                Map.of("workspaceId", UUID.randomUUID().toString(), "name", "없는 곳")).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM projects WHERE workspace_id = :ws AND name = '침입'")
                .param("ws", world.w1Id()).query(Long.class).single()).isZero();
    }

    @Test
    @Tag("AC-023")
    void scheduleMustNotEndBeforeItStarts() {
        ProjectWorld world = ProjectWorld.create(api, "schedule");
        RegisteredUser actor = world.manager1();

        actor.browser().post("/api/v1/projects", Map.of("workspaceId", world.w1(), "name", "역순",
                "startDate", "2026-12-01", "dueDate", "2026-11-01")).expectProblem(422, "INVALID_SCHEDULE");
        createProject(actor, world.w1(), "같은 날", Map.of("startDate", "2026-11-01", "dueDate", "2026-11-01"));

        long version = projectVersion(actor, world.p1());
        actor.browser().patch("/api/v1/projects/" + world.p1(), Map.of("version", version, "dueDate", "2026-11-30"))
                .expectStatus(200);
        // 변경 후 값 기준: 저장된 dueDate(11-30)보다 늦은 startDate 만 보내도 422
        actor.browser().patch("/api/v1/projects/" + world.p1(), Map.of("version", version + 1, "startDate", "2026-12-01"))
                .expectProblem(422, "INVALID_SCHEDULE");
        assertThat(projectVersion(actor, world.p1())).isEqualTo(version + 1);
    }

    @Test
    @Tag("AC-011")
    void theTeamMustBelongToTheSameWorkspace() {
        ProjectWorld world = ProjectWorld.create(api, "team-ws");
        String w1Team = createTeam(world.owner1(), world.w1(), "백엔드");
        String w2Team = createTeam(world.outsider(), world.w2(), "남의 팀");

        ApiResponse created = createProject(world.manager1(), world.w1(), "팀 프로젝트", Map.of("teamId", w1Team));
        assertThat(created.jsonMap()).containsEntry("teamId", w1Team);
        assertThat(created.<String>json("$.team.name")).isEqualTo("백엔드");

        world.manager1().browser().post("/api/v1/projects", Map.of("workspaceId", world.w1(), "name", "x",
                "teamId", w2Team)).expectProblem(422, "TEAM_NOT_IN_WORKSPACE");
        world.manager1().browser().post("/api/v1/projects", Map.of("workspaceId", world.w1(), "name", "x",
                "teamId", UUID.randomUUID().toString())).expectProblem(422, "TEAM_NOT_IN_WORKSPACE");
        long version = projectVersion(world.manager1(), world.p1());
        world.manager1().browser().patch("/api/v1/projects/" + world.p1(), Map.of("version", version, "teamId", w2Team))
                .expectProblem(422, "TEAM_NOT_IN_WORKSPACE");
        world.manager1().browser().patch("/api/v1/projects/" + world.p1(), Map.of("version", version, "teamId", w1Team))
                .expectStatus(200);
        Map<String, Object> cleared = new HashMap<>();
        cleared.put("version", version + 1);
        cleared.put("teamId", null);
        assertThat(world.manager1().browser().patch("/api/v1/projects/" + world.p1(), cleared).expectStatus(200)
                .jsonMap()).containsEntry("teamId", null).containsEntry("team", null);
    }

    @Test
    void createRequestValidationFollowsTheContract() {
        ProjectWorld world = ProjectWorld.create(api, "create-valid");
        RegisteredUser actor = world.manager1();

        assertField(actor.browser().post("/api/v1/projects", Map.of("workspaceId", world.w1(), "name", "   ")),
                "name", "REQUIRED");
        assertField(actor.browser().post("/api/v1/projects", Map.of("workspaceId", world.w1(), "name", "가".repeat(101))),
                "name", "TOO_LONG");
        assertField(actor.browser().post("/api/v1/projects", Map.of("name", "워크스페이스 없음")), "workspaceId", "REQUIRED");
        assertField(actor.browser().post("/api/v1/projects", Map.of("workspaceId", "not-a-uuid", "name", "x")),
                "workspaceId", "INVALID_FORMAT");
        assertField(actor.browser().post("/api/v1/projects", Map.of("workspaceId", world.w1(), "name", "x",
                "status", "DONE")), "status", "INVALID_VALUE");
        Map<String, Object> nullStatus = new HashMap<>(Map.of("workspaceId", world.w1(), "name", "x"));
        nullStatus.put("status", null);
        assertField(actor.browser().post("/api/v1/projects", nullStatus), "status", "REQUIRED");
        assertField(actor.browser().post("/api/v1/projects", Map.of("workspaceId", world.w1(), "name", "x",
                "startDate", "2026-13-01")), "startDate", "INVALID_FORMAT");
        assertField(actor.browser().post("/api/v1/projects", Map.of("workspaceId", world.w1(), "name", "x",
                "ownerId", actor.id().toString())), "ownerId", "UNKNOWN_FIELD");
        assertField(actor.browser().post("/api/v1/projects", Map.of("workspaceId", world.w1(), "name", "x",
                "description", "가".repeat(5001))), "description", "TOO_LONG");
        actor.browser().post("/api/v1/projects", "{\"workspaceId\":").expectProblem(400, "MALFORMED_REQUEST");
        // 모든 상태 값과 nullable 필드의 명시적 null 은 받는다
        Map<String, Object> nullable = new LinkedHashMap<>();
        nullable.put("description", null);
        nullable.put("teamId", null);
        nullable.put("startDate", null);
        nullable.put("dueDate", null);
        nullable.put("status", "PLANNED");
        assertThat(createProject(actor, world.w1(), "선택 항목 null", nullable).jsonMap())
                .containsEntry("status", "PLANNED").containsEntry("description", null);
    }

    // ── 조회·목록 ──────────────────────────────────────────────────────────────────

    /** AC-028: 워크스페이스 MEMBER 라도 프로젝트 비구성원이면 404, 워크스페이스 ADMIN 은 구성원 행 없이 암묵적 MANAGER. */
    @Test
    @Tag("AC-028")
    void effectiveRolesDecideWhoSeesAndManagesAProject() {
        ProjectWorld world = ProjectWorld.create(api, "access");

        assertThat(listIds(world.wsmember2(), "?workspaceId=" + world.w1())).doesNotContain(world.p1());
        world.wsmember2().browser().get("/api/v1/projects/" + world.p1()).expectProblem(404, "RESOURCE_NOT_FOUND");
        world.wsmember2().browser().patch("/api/v1/projects/" + world.p1(), Map.of("version", 0, "name", "x"))
                .expectProblem(404, "RESOURCE_NOT_FOUND");

        assertThat(listIds(world.admin1(), "?workspaceId=" + world.w1())).contains(world.p1());
        assertThat(world.admin1().browser().get("/api/v1/projects/" + world.p1()).expectStatus(200)
                .<String>json("$.myRole")).isEqualTo("MANAGER");
        assertThat(world.owner1().browser().get("/api/v1/projects/" + world.p1()).expectStatus(200)
                .<String>json("$.myRole")).isEqualTo("MANAGER");
        world.admin1().browser().patch("/api/v1/projects/" + world.p1(),
                Map.of("version", projectVersion(world.admin1(), world.p1()), "name", "관리자가 바꾼 이름")).expectStatus(200);

        assertThat(world.pmember1().browser().get("/api/v1/projects/" + world.p1()).expectStatus(200)
                .<String>json("$.myRole")).isEqualTo("MEMBER");
        assertThat(world.viewer1().browser().get("/api/v1/projects/" + world.p1()).expectStatus(200)
                .<String>json("$.myRole")).isEqualTo("VIEWER");
        world.pmember1().browser().patch("/api/v1/projects/" + world.p1(), Map.of("version", 1, "name", "멤버"))
                .expectProblem(403, "ACCESS_DENIED");
        world.viewer1().browser().patch("/api/v1/projects/" + world.p1(), Map.of("version", 1, "name", "뷰어"))
                .expectProblem(403, "ACCESS_DENIED");

        // 다른 워크스페이스 사용자: 범위 파라미터가 접근 불가 워크스페이스면 404, 목록에 없음, 상세 404
        world.outsider().browser().get("/api/v1/projects?workspaceId=" + world.w1()).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(listIds(world.outsider(), "")).doesNotContain(world.p1());
        world.outsider().browser().get("/api/v1/projects/" + world.p1()).expectProblem(404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void listFiltersSortsAndPagesWithIdAsTheLastKey() {
        RegisteredUser owner = api.register("plist");
        String ws = createWorkspace(owner, "목록 워크스페이스");
        String team = createTeam(owner, ws, "필터 팀");
        String alpha = createProject(owner, ws, "Alpha", Map.of("status", "PLANNED", "dueDate", "2026-12-01"))
                .json("$.id");
        String beta = createProject(owner, ws, "beta", Map.of("status", "ON_HOLD", "teamId", team,
                "startDate", "2026-10-01")).json("$.id");
        String gamma = createProject(owner, ws, "Gamma 50%_", Map.of("dueDate", "2026-11-01")).json("$.id");
        String delta = createProject(owner, ws, "Delta", Map.of("status", "COMPLETED")).json("$.id");
        String base = "/api/v1/projects?workspaceId=" + ws;

        ApiResponse first = owner.browser().get(base + "&size=2").expectStatus(200);
        assertThat(first.jsonMap()).containsEntry("page", 0).containsEntry("size", 2).containsEntry("totalElements", 4)
                .containsEntry("totalPages", 2);
        assertThat(first.<List<String>>json("$.items[*].name")).containsExactly("Alpha", "beta");
        assertThat(owner.browser().get(base + "&size=2&page=1").<List<String>>json("$.items[*].name"))
                .containsExactly("Delta", "Gamma 50%_");
        assertThat(owner.browser().get(base + "&page=5").<List<Object>>json("$.items")).isEmpty();

        assertThat(owner.browser().get(base + "&status=PLANNED&status=COMPLETED").<List<String>>json("$.items[*].id"))
                .containsExactlyInAnyOrder(alpha, delta);
        assertThat(owner.browser().get(base + "&teamId=" + team).<List<String>>json("$.items[*].id")).containsExactly(beta);
        assertThat(owner.browser().get(base + "&teamId=" + UUID.randomUUID()).<List<Object>>json("$.items")).isEmpty();
        assertThat(owner.browser().get(base + "&q=GAMMA").<List<String>>json("$.items[*].id")).containsExactly(gamma);
        // LIKE 특수 문자(% _)는 와일드카드가 아니라 글자 그대로 — 그 글자를 가진 이름만 맞는다. (MockMvc 가 URI 템플릿을
        // 인코딩하므로 글자 % 는 인코딩하지 않고 쓴다 — "%25" 로 쓰면 서버는 "%25" 세 글자를 받는다.)
        assertThat(owner.browser().get(base + "&q=50%_").<List<String>>json("$.items[*].id")).containsExactly(gamma);
        assertThat(owner.browser().get(base + "&q=%").<List<String>>json("$.items[*].id")).containsExactly(gamma);
        assertThat(owner.browser().get(base + "&q=a%a").<List<Object>>json("$.items"))
                .as("%% 가 와일드카드였다면 Gamma 가 맞았을 것").isEmpty();
        assertThat(owner.browser().get(base + "&q=_").<List<String>>json("$.items[*].id")).containsExactly(gamma);
        assertThat(owner.browser().get(base + "&q=zzz").<List<Object>>json("$.items")).isEmpty();

        // 상태 정렬은 계약 나열 순서(PLANNED < ACTIVE < ON_HOLD < COMPLETED), 날짜 null 은 방향과 관계없이 마지막
        assertThat(owner.browser().get(base + "&sort=status").<List<String>>json("$.items[*].id"))
                .containsExactly(alpha, gamma, beta, delta);
        assertThat(owner.browser().get(base + "&sort=dueDate,desc").<List<String>>json("$.items[*].id"))
                .as("dueDate desc, null(beta·delta)은 마지막 → 마지막 키 id 도 desc").containsExactly(alpha, gamma, delta, beta);
        assertThat(owner.browser().get(base + "&sort=dueDate").<List<String>>json("$.items[*].id"))
                .containsExactly(gamma, alpha, beta, delta);
        List<String> createdDesc = owner.browser().get(base + "&sort=createdAt,desc").json("$.items[*].id");
        assertThat(createdDesc).containsExactly(delta, gamma, beta, alpha);
        List<String> byIdTie = owner.browser().get(base + "&sort=startDate").json("$.items[*].id");
        assertThat(byIdTie).as("startDate 없는 셋은 id 오름차순").containsExactly(beta, alpha, gamma, delta);

        assertField(owner.browser().get(base + "&sort=owner"), "sort", "INVALID_VALUE");
        assertField(owner.browser().get(base + "&status=DONE"), "status", "INVALID_VALUE");
        assertField(owner.browser().get(base + "&status=ACTIVE&status=ACTIVE"), "status", "DUPLICATE");
        assertField(owner.browser().get(base + "&size=101"), "size", "OUT_OF_RANGE");
        assertField(owner.browser().get(base + "&archived=maybe"), "archived", "INVALID_FORMAT");
        assertField(owner.browser().get("/api/v1/projects?workspaceId=nope"), "workspaceId", "INVALID_FORMAT");
        assertField(owner.browser().get(base + "&q="), "q", "TOO_SHORT");
    }

    @Test
    void listWithoutAWorkspaceSpansEveryAccessibleWorkspace() {
        RegisteredUser user = api.register("pspan");
        String ws = createWorkspace(user, "두 번째");
        String teamProject = createProject(user, ws, "팀 쪽");
        List<String> ids = listIds(user, "");
        assertThat(ids).hasSize(2).contains(teamProject);
        assertThat(user.browser().get("/api/v1/projects").<List<String>>json("$.items[*].workspace.type"))
                .containsExactlyInAnyOrder("PERSONAL", "TEAM");
    }

    // ── 수정·소유권 이전 ───────────────────────────────────────────────────────────

    @Test
    @Tag("AC-346")
    void updateChangesOnlySentFieldsAndRejectsStaleVersions() {
        ProjectWorld world = ProjectWorld.create(api, "update");
        RegisteredUser manager = world.manager1();
        String path = "/api/v1/projects/" + world.p1();

        Map<String, Object> change = new HashMap<>();
        change.put("version", 0);
        change.put("name", " 새 이름 ");
        change.put("status", "ON_HOLD");
        change.put("description", "설명");
        Map<String, Object> updated = manager.browser().patch(path, change).expectStatus(200).jsonMap();
        assertThat(updated).containsEntry("name", "새 이름").containsEntry("status", "ON_HOLD")
                .containsEntry("description", "설명").containsEntry("version", 1);

        // 옛 version → 409 + currentVersion, 값은 그대로(조용한 덮어쓰기 없음)
        ApiResponse conflict = manager.browser().patch(path, Map.of("version", 0, "name", "늦은 이름"))
                .expectProblem(409, "VERSION_CONFLICT");
        assertThat(conflict.<Integer>json("$.currentVersion")).isEqualTo(1);
        assertThat(manager.browser().get(path).<String>json("$.name")).isEqualTo("새 이름");

        // 같은 값으로의 수정은 변경 없이 200(version 유지 — D-053)
        assertThat(manager.browser().patch(path, Map.of("version", 1, "name", "새 이름", "status", "ON_HOLD"))
                .expectStatus(200).<Integer>json("$.version")).isEqualTo(1);

        // nullable 필드의 null 은 지운다
        Map<String, Object> clear = new HashMap<>();
        clear.put("version", 1);
        clear.put("description", null);
        assertThat(manager.browser().patch(path, clear).expectStatus(200).jsonMap())
                .containsEntry("description", null).containsEntry("version", 2);

        assertField(manager.browser().patch(path, Map.of("version", 2)), null, "REQUIRED");
        Map<String, Object> nullName = new HashMap<>();
        nullName.put("version", 2);
        nullName.put("name", null);
        assertField(manager.browser().patch(path, nullName), "name", "REQUIRED");
        Map<String, Object> nullOwner = new HashMap<>();
        nullOwner.put("version", 2);
        nullOwner.put("ownerId", null);
        assertField(manager.browser().patch(path, nullOwner), "ownerId", "REQUIRED");
        assertField(manager.browser().patch(path, Map.of("name", "x")), "version", "REQUIRED");
        assertField(manager.browser().patch(path, Map.of("version", -1, "name", "x")), "version", "OUT_OF_RANGE");
        assertField(manager.browser().patch(path, Map.of("version", 2, "workspaceId", world.w2())), "workspaceId",
                "UNKNOWN_FIELD");
        // D-148 AC9: 프로젝트 파일 상한은 시스템 관리자 전용 엔드포인트로만 — 구성원의 수정은 이 필드를 모른다
        assertField(manager.browser().patch(path, Map.of("version", 2, "attachmentMaxFileSizeBytes", 1_048_576)),
                "attachmentMaxFileSizeBytes", "UNKNOWN_FIELD");
        manager.browser().patch("/api/v1/projects/not-a-uuid", Map.of("version", 2, "name", "x"))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
    }

    /**
     * AC-035: 새 소유자는 <b>명시적</b> MANAGER 여야 한다(MEMBER·구성원 행 없는 암묵적 MANAGER 는 422). 이전되면 옛 소유자의 역할은
     * MANAGER 그대로이고, 이제 강등할 수 있다. MEMBER 는 프로젝트를 수정할 수 없다(403).
     */
    @Test
    @Tag("AC-035")
    void ownershipMovesOnlyToAnExplicitManager() {
        ProjectWorld world = ProjectWorld.create(api, "owner");
        RegisteredUser manager = world.manager1();
        String path = "/api/v1/projects/" + world.p1();
        long v = projectVersion(manager, world.p1());

        manager.browser().patch(path, Map.of("version", v, "ownerId", world.pmember1().id().toString()))
                .expectProblem(422, "PROJECT_OWNER_NOT_MANAGER");
        manager.browser().patch(path, Map.of("version", v, "ownerId", world.owner1().id().toString()))
                .expectProblem(422, "PROJECT_OWNER_NOT_MANAGER");
        manager.browser().patch(path, Map.of("version", v, "ownerId", world.outsider().id().toString()))
                .expectProblem(422, "PROJECT_OWNER_NOT_MANAGER");
        assertThat(projectVersion(manager, world.p1())).isEqualTo(v);

        addProjectMember(manager, world.p1(), world.wsmember2(), "MANAGER");
        Map<String, Object> transferred = manager.browser().patch(path,
                Map.of("version", v, "ownerId", world.wsmember2().id().toString())).expectStatus(200).jsonMap();
        assertThat(transferred).containsEntry("ownerId", world.wsmember2().id().toString()).containsEntry("version",
                (int) v + 1);
        assertThat(manager.browser().get(path).<String>json("$.myRole")).as("옛 소유자의 역할은 그대로").isEqualTo("MANAGER");

        world.wsmember2().browser().patch(path + "/members/" + manager.id(), Map.of("role", "MEMBER",
                "version", memberVersion(manager, world.p1(), manager.id()))).expectStatus(200);
        world.pmember1().browser().patch(path, Map.of("version", v + 1, "ownerId", manager.id().toString()))
                .expectProblem(403, "ACCESS_DENIED");
    }

    // ── 보관·복원 ─────────────────────────────────────────────────────────────────

    @Test
    @Tag("AC-029")
    @Tag("AC-030")
    void archivingMakesTheProjectReadOnlyAndRestoringUndoesIt() {
        ProjectWorld world = ProjectWorld.create(api, "archive");
        RegisteredUser manager = world.manager1();
        String path = "/api/v1/projects/" + world.p1();
        long v = projectVersion(manager, world.p1());

        Map<String, Object> archived = manager.browser().post(path + "/archive", Map.of("version", v)).expectStatus(200)
                .jsonMap();
        assertThat(archived).containsEntry("archived", true).containsEntry("version", (int) v + 1);
        assertThat(archived.get("archivedAt")).isNotNull();
        // 멱등: 이미 보관이면 version 검사 없이 200, 변화·감사 없음
        assertThat(manager.browser().post(path + "/archive", Map.of("version", 0)).expectStatus(200)
                .<Integer>json("$.version")).isEqualTo((int) v + 1);

        assertThat(listIds(manager, "?workspaceId=" + world.w1())).doesNotContain(world.p1());
        assertThat(listIds(manager, "?archived=true&workspaceId=" + world.w1())).containsExactly(world.p1());
        world.pmember1().browser().get(path).expectStatus(200);
        world.viewer1().browser().get(path + "/members").expectStatus(200);
        world.viewer1().browser().get(path + "/workflow-statuses").expectStatus(200);

        manager.browser().patch(path, Map.of("version", v + 1, "name", "보관 중 수정")).expectProblem(409, "PROJECT_ARCHIVED");
        manager.browser().post(path + "/members", Map.of("userId", world.wsmember2().id().toString(), "role", "MEMBER"))
                .expectProblem(409, "PROJECT_ARCHIVED");
        manager.browser().patch(path + "/members/" + world.pmember1().id(), Map.of("role", "VIEWER", "version", 0))
                .expectProblem(409, "PROJECT_ARCHIVED");
        manager.browser().delete(path + "/members/" + world.pmember1().id()).expectProblem(409, "PROJECT_ARCHIVED");
        String team = createTeam(world.owner1(), world.w1(), "보관 팀");
        manager.browser().post(path + "/members/from-team", Map.of("teamId", team, "role", "MEMBER"))
                .expectProblem(409, "PROJECT_ARCHIVED");

        manager.browser().post(path + "/restore", Map.of("version", v)).expectProblem(409, "VERSION_CONFLICT");
        Map<String, Object> restored = manager.browser().post(path + "/restore", Map.of("version", v + 1))
                .expectStatus(200).jsonMap();
        assertThat(restored).containsEntry("archived", false).containsEntry("archivedAt", null)
                .containsEntry("version", (int) v + 2);
        assertThat(manager.browser().post(path + "/restore", Map.of("version", 0)).expectStatus(200)
                .<Integer>json("$.version")).as("멱등").isEqualTo((int) v + 2);
        assertThat(listIds(manager, "?workspaceId=" + world.w1())).contains(world.p1());

        List<Map<String, Object>> audits = jdbc.sql("""
                SELECT event_type, actor_id, workspace_id, project_id, target_type, target_id FROM audit_logs
                 WHERE project_id = :p AND event_type IN ('PROJECT_ARCHIVED', 'PROJECT_RESTORED') ORDER BY created_at, id
                """).param("p", world.p1Id()).query().listOfRows();
        assertThat(audits).extracting(row -> row.get("event_type")).containsExactly("PROJECT_ARCHIVED", "PROJECT_RESTORED");
        assertThat(audits).allSatisfy(row -> {
            assertThat(row.get("actor_id").toString()).isEqualTo(manager.id().toString());
            assertThat(row.get("workspace_id").toString()).isEqualTo(world.w1());
            assertThat(row.get("target_type")).isEqualTo("PROJECT");
            assertThat(row.get("target_id").toString()).isEqualTo(world.p1());
        });
    }

    @Test
    @Tag("AC-031")
    void onlyManagersArchiveAndRestore() {
        ProjectWorld world = ProjectWorld.create(api, "archive403");
        String path = "/api/v1/projects/" + world.p1();
        world.pmember1().browser().post(path + "/archive", Map.of("version", 0)).expectProblem(403, "ACCESS_DENIED");
        world.viewer1().browser().post(path + "/restore", Map.of("version", 0)).expectProblem(403, "ACCESS_DENIED");
        world.wsmember2().browser().post(path + "/archive", Map.of("version", 0)).expectProblem(404, "RESOURCE_NOT_FOUND");
        world.manager1().browser().post(path + "/archive").expectProblem(400, "MALFORMED_REQUEST");
        assertField(world.manager1().browser().post(path + "/archive", Map.of()), "version", "REQUIRED");
        // 암묵적 MANAGER(워크스페이스 OWNER)도 보관할 수 있다
        world.owner1().browser().post(path + "/archive", Map.of("version", projectVersion(world.owner1(), world.p1())))
                .expectStatus(200);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE project_id = :p AND event_type = 'PROJECT_ARCHIVED'")
                .param("p", world.p1Id()).query(Long.class).single()).isEqualTo(1);
    }

    /** P3-T02 전에는 Task 가 없으므로 집계는 0, 진행률은 null(분모 0 — 계약 {@code TaskCounts.progress}). */
    private static Map<String, Object> taskCountsWithoutTasks() {
        Map<String, Object> counts = new LinkedHashMap<>();
        for (String key : List.of("total", "notStarted", "inProgress", "done", "cancelled", "overdue", "dueSoon")) {
            counts.put(key, 0);
        }
        counts.put("progress", null);
        return counts;
    }

    private static List<String> listIds(RegisteredUser user, String query) {
        return user.browser().get("/api/v1/projects" + query + (query.isEmpty() ? "?" : "&") + "size=100")
                .expectStatus(200).json("$.items[*].id");
    }

    static void assertField(ApiResponse response, String field, String code) {
        response.expectProblem(400, "VALIDATION_FAILED");
        List<Map<String, Object>> errors = response.json("$.fieldErrors");
        assertThat(errors).as("fieldErrors — 본문: %s", response.body())
                .anySatisfy(error -> {
                    assertThat(error.get("field")).isEqualTo(field);
                    assertThat(error.get("code")).isEqualTo(code);
                });
    }

}
