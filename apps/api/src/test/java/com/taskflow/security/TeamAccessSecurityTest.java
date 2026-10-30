package com.taskflow.security;

import static com.taskflow.security.ProjectAccessSecurityTest.assertSameProblem;
import static com.taskflow.security.ProjectAccessSecurityTest.assertUnknownField;
import static com.taskflow.security.ProjectAccessSecurityTest.withField;
import static com.taskflow.support.api.ProjectWorld.addTeamMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createTeam;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Phase 3 의 팀 오퍼레이션 6개와 워크스페이스 구성원 제거({@code removeWorkspaceMember} — 연쇄가 필요해 계약상 Phase 3)의 보안 부정
 * 테스트 (P3-T05 — 테스트 전략 §6.3 W-07 ~ W-09·W-12·W-13, 가설 1·2·6·7·12). 열은 워크스페이스 역할이다(팀은 워크스페이스 범위 —
 * D-013: 팀 소속은 권한을 주지 않는다). 규칙은 {@link ProjectAccessSecurityTest} 와 같다(상태 + 코드, 대조군, 부작용 없음, 404 =
 * 무작위 UUID 의 본문).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TeamAccessSecurityTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;
    private SecurityWorld world;

    @BeforeAll
    void createWorld() {
        api = new TestApi(mockMvc);
        world = SecurityWorld.create(api, "wsec");
    }

    /** §6.3 W 표의 열 — 워크스페이스 역할. */
    private enum WsActor {
        ANON,
        OTHER,
        WS_MEMBER,
        WS_ADMIN,
        WS_OWNER
    }

    private enum Scope {
        WORKSPACE,
        TEAM
    }

    /**
     * @param scopeId 숨겨야 하는 ID(워크스페이스 또는 팀)
     * @param user    대상 사용자 ID(없으면 null)
     * @param actor   이 셀만의 행위자(본인 탈퇴 — 공유 행위자를 워크스페이스에서 빼지 않으려고 새 사용자) 또는 null
     */
    private record Target(String scopeId, String user, RegisteredUser actor) {
    }

    private record Expect(int status, String code, boolean hidden) {

        static final Expect UNAUTHENTICATED = new Expect(401, "AUTHENTICATION_REQUIRED", false);
        static final Expect HIDDEN = new Expect(404, "RESOURCE_NOT_FOUND", true);
        static final Expect FORBIDDEN = new Expect(403, "ACCESS_DENIED", false);

        static Expect ok(int status) {
            return new Expect(status, null, false);
        }

        @Override
        public String toString() {
            return status + (code == null ? "" : " " + code);
        }
    }

    private record Row(String label, String operationId, HttpMethod method, Scope scope,
            Function<WsActor, Target> prepare, BiFunction<Target, String, String> path,
            BiFunction<Target, String, Object> body, WsActor control, boolean emailsAllowed,
            BiConsumer<WsActor, ApiResponse> onSuccess, Map<WsActor, Expect> cells) {

        @Override
        public String toString() {
            return label;
        }
    }

    private static Map<WsActor, Expect> cells(Expect anon, Expect other, Expect member, Expect admin, Expect owner) {
        Map<WsActor, Expect> cells = new EnumMap<>(WsActor.class);
        cells.put(WsActor.ANON, anon);
        cells.put(WsActor.OTHER, other);
        cells.put(WsActor.WS_MEMBER, member);
        cells.put(WsActor.WS_ADMIN, admin);
        cells.put(WsActor.WS_OWNER, owner);
        return cells;
    }

    private RegisteredUser user(WsActor actor) {
        return switch (actor) {
            case ANON -> null;
            case OTHER -> world.outsider;
            case WS_MEMBER -> world.member;
            case WS_ADMIN -> world.admin;
            case WS_OWNER -> world.owner;
        };
    }

    private Client client(WsActor actor, Target target) {
        if (target.actor() != null && actor != WsActor.ANON && actor != WsActor.OTHER) {
            return target.actor().browser();
        }
        RegisteredUser user = user(actor);
        return user == null ? api.anonymous() : user.browser();
    }

    /** W1 의 새 구성원(셀마다 — 제거 대상). OWNER 는 추가할 때 줄 수 없어(계약 W-05) MEMBER 로 넣고 OWNER 가 역할을 바꾼다(W-07). */
    private RegisteredUser freshMember(String role) {
        RegisteredUser user = api.register("wsec-" + role.toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 6));
        addWorkspaceMember(world.owner, world.w1, user, role.equals("OWNER") ? "MEMBER" : role);
        if (role.equals("OWNER")) {
            world.owner.browser().patch("/api/v1/workspaces/" + world.w1 + "/members/" + user.id(),
                    Map.of("role", "OWNER", "version", 0)).expectStatus(200);
        }
        return user;
    }

    private List<Row> rows() {
        Expect a = Expect.UNAUTHENTICATED;
        Expect h = Expect.HIDDEN;
        Expect f = Expect.FORBIDDEN;
        Expect ok = Expect.ok(200);
        Expect created = Expect.ok(201);
        Expect noContent = Expect.ok(204);
        Function<WsActor, Target> workspace = actor -> new Target(world.w1, null, null);
        Function<WsActor, Target> sharedTeam = actor -> new Target(world.team, null, null);
        Function<WsActor, Target> freshTeam = actor -> new Target(createTeam(world.owner, world.w1, world.uniqueName("팀")),
                null, null);
        Function<WsActor, Target> freshTeamWithSpare = actor -> {
            String team = createTeam(world.owner, world.w1, world.uniqueName("팀"));
            addTeamMember(world.owner, team, world.spare);
            return new Target(team, world.spare.id().toString(), null);
        };
        return List.of(
                // W-12
                new Row("listTeams", "listTeams", HttpMethod.GET, Scope.WORKSPACE, workspace,
                        (t, scope) -> "/api/v1/workspaces/" + scope + "/teams", null, WsActor.WS_OWNER, false,
                        (actor, response) -> assertThat(response.<List<String>>json("$.items[*].id"))
                                .contains(world.team).doesNotContain(world.outsiderTeam),
                        cells(a, h, ok, ok, ok)),
                new Row("listTeamMembers", "listTeamMembers", HttpMethod.GET, Scope.TEAM, sharedTeam,
                        (t, scope) -> "/api/v1/teams/" + scope + "/members", null, WsActor.WS_OWNER, true,
                        (actor, response) -> assertThat(response.<List<String>>json("$.items[*].userId"))
                                .containsExactly(world.spare.id().toString()),
                        cells(a, h, ok, ok, ok)),
                // W-13 — 팀 관리는 OWNER·ADMIN(MEMBER 403)
                new Row("createTeam", "createTeam", HttpMethod.POST, Scope.WORKSPACE, workspace,
                        (t, scope) -> "/api/v1/workspaces/" + scope + "/teams",
                        (t, scope) -> Map.of("name", world.uniqueName("새 팀")), WsActor.WS_OWNER, false, null,
                        cells(a, h, f, created, created)),
                new Row("updateTeam", "updateTeam", HttpMethod.PATCH, Scope.TEAM, freshTeam,
                        (t, scope) -> "/api/v1/teams/" + scope, (t, scope) -> Map.of("version", 0, "name", world.uniqueName("새 이름")),
                        WsActor.WS_OWNER, false, null,
                        cells(a, h, f, ok, ok)),
                new Row("addTeamMember", "addTeamMember", HttpMethod.POST, Scope.TEAM, freshTeam,
                        (t, scope) -> "/api/v1/teams/" + scope + "/members",
                        (t, scope) -> Map.of("userId", world.spare.id().toString()), WsActor.WS_OWNER, true, null,
                        cells(a, h, f, created, created)),
                new Row("removeTeamMember", "removeTeamMember", HttpMethod.DELETE, Scope.TEAM, freshTeamWithSpare,
                        (t, scope) -> "/api/v1/teams/" + scope + "/members/" + t.user(), null, WsActor.WS_OWNER, false,
                        null, cells(a, h, f, noContent, noContent)),
                // W-08 — 타인(OWNER 아님) 제거는 OWNER·ADMIN
                new Row("removeWorkspaceMember", "removeWorkspaceMember", HttpMethod.DELETE, Scope.WORKSPACE,
                        actor -> new Target(world.w1, freshMember("MEMBER").id().toString(), null),
                        (t, scope) -> "/api/v1/workspaces/" + scope + "/members/" + t.user(), null, WsActor.WS_OWNER,
                        false, null, cells(a, h, f, noContent, noContent)),
                // W-07 — OWNER 인 구성원의 제거는 OWNER 만(ADMIN 403)
                new Row("removeWorkspaceMember(OWNER)", "removeWorkspaceMember", HttpMethod.DELETE, Scope.WORKSPACE,
                        actor -> new Target(world.w1, freshMember("OWNER").id().toString(), null),
                        (t, scope) -> "/api/v1/workspaces/" + scope + "/members/" + t.user(), null, WsActor.WS_OWNER,
                        false, null, cells(a, h, f, f, noContent)),
                // W-09 — 본인 탈퇴는 역할 무관(마지막 OWNER 가 아니면 — OWNER 행위자는 새로 추가한 두 번째 OWNER)
                new Row("removeWorkspaceMember(self)", "removeWorkspaceMember", HttpMethod.DELETE, Scope.WORKSPACE,
                        actor -> switch (actor) {
                            case ANON -> new Target(world.w1, world.spare.id().toString(), null);
                            case OTHER -> new Target(world.w1, world.outsider.id().toString(), null);
                            case WS_MEMBER -> self(freshMember("MEMBER"));
                            case WS_ADMIN -> self(freshMember("ADMIN"));
                            case WS_OWNER -> self(freshMember("OWNER"));
                        },
                        (t, scope) -> "/api/v1/workspaces/" + scope + "/members/" + t.user(), null, null, false, null,
                        cells(a, h, noContent, noContent, noContent)));
    }

    private Target self(RegisteredUser leaver) {
        return new Target(world.w1, leaver.id().toString(), leaver);
    }

    Stream<Arguments> matrix() {
        return rows().stream().flatMap(row -> row.cells().entrySet().stream()
                .map(cell -> Arguments.of(row.label() + " × " + cell.getKey() + " → " + cell.getValue(), row,
                        cell.getKey())));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("matrix")
    void everyTeamOperationAnswersEveryWorkspaceRoleAsTheMatrixSays(String cell, Row row, WsActor actor) {
        Expect expect = row.cells().get(actor);
        Target target = row.prepare().apply(actor);
        Object before = state(row.scope(), target.scopeId());

        ApiResponse response = send(row, target, actor, target.scopeId());
        assertThat(response.status()).as("%s — 본문: %s", cell, response.body()).isEqualTo(expect.status());
        if (expect.code() != null) {
            assertThat(response.code()).as("%s — 오류 코드", cell).isEqualTo(expect.code());
        }
        SecurityWorld.assertNoInternals(cell, response);
        if (!row.emailsAllowed()) {
            SecurityWorld.assertNoEmails(cell, response);
        }
        if (expect.status() >= 300) {
            assertThat(state(row.scope(), target.scopeId())).as("%s — 거부 뒤 부작용 없음", cell).isEqualTo(before);
            if (expect.hidden()) {
                ApiResponse absent = send(row, target, actor, UUID.randomUUID().toString());
                assertThat(absent.status()).as("%s — 무작위 UUID", cell).isEqualTo(404);
                assertThat(response.problemWithoutTraceAndInstance()).as("%s — 존재 은닉", cell)
                        .isEqualTo(absent.problemWithoutTraceAndInstance());
            }
            if (row.control() != null && row.control() != actor) {
                ApiResponse control = send(row, target, row.control(), target.scopeId());
                assertThat(control.status()).as("%s — 대조군 %s: %s", cell, row.control(), control.body())
                        .isEqualTo(row.cells().get(row.control()).status());
            }
            return;
        }
        if (row.method() != HttpMethod.GET) {
            assertThat(state(row.scope(), target.scopeId())).as("%s — 허용된 쓰기는 실제로 반영된다", cell).isNotEqualTo(before);
        }
        if (row.onSuccess() != null) {
            row.onSuccess().accept(actor, response);
        }
    }

    /** 가드: Phase 3 의 {@code team} 오퍼레이션과 {@code removeWorkspaceMember} 가 모두 행이 있고, 각 행은 그 operationId 에 닿는다. */
    @Test
    void theMatrixCoversEveryPhase3TeamOperationAndWorkspaceMemberRemoval() {
        List<Row> rows = rows();
        Set<String> expected = new TreeSet<>(SecurityWorld.implementedOperations(3, Set.of("team")));
        expected.addAll(SecurityWorld.implementedOperations(3, Set.of("workspace")));
        assertThat(rows.stream().map(Row::operationId).collect(Collectors.toSet()))
                .containsExactlyInAnyOrderElementsOf(expected).hasSize(7);
        for (Row row : rows) {
            Target sample = new Target(UUID.randomUUID().toString(), UUID.randomUUID().toString(), null);
            assertThat(SecurityWorld.operationIdOf(row.method(), row.path().apply(sample, sample.scopeId())))
                    .as(row.label()).isEqualTo(row.operationId());
        }
    }

    /**
     * 다른 워크스페이스 사용자를 팀에 넣거나 경로로 가리키면 없는 사용자와 같은 응답이다(422 {@code NOT_WORKSPACE_MEMBER} · 404) — 남의
     * 사용자가 있다는 것을 알 수 없다. 팀·워크스페이스 구성원은 그대로다.
     */
    @Test
    void foreignUsersFailExactlyLikeMissingOnes() {
        Client owner = world.owner.browser();
        String random = UUID.randomUUID().toString();
        String team = createTeam(world.owner, world.w1, world.uniqueName("외부 사용자 팀"));
        Object before = state(Scope.TEAM, team);
        Object workspaceBefore = state(Scope.WORKSPACE, world.w1);
        assertSameProblem("addTeamMember.userId", 422, "NOT_WORKSPACE_MEMBER",
                owner.post("/api/v1/teams/" + team + "/members", Map.of("userId", world.outsider.id().toString())),
                owner.post("/api/v1/teams/" + team + "/members", Map.of("userId", random)));
        assertSameProblem("removeTeamMember.userId", 404, "RESOURCE_NOT_FOUND",
                owner.delete("/api/v1/teams/" + team + "/members/" + world.outsider.id()),
                owner.delete("/api/v1/teams/" + team + "/members/" + random));
        assertSameProblem("removeWorkspaceMember.userId", 404, "RESOURCE_NOT_FOUND",
                owner.delete("/api/v1/workspaces/" + world.w1 + "/members/" + world.outsider.id()),
                owner.delete("/api/v1/workspaces/" + world.w1 + "/members/" + random));
        // 다른 워크스페이스의 팀을 W1 의 경로처럼 다루지 못한다 — 팀 경로는 팀이 속한 워크스페이스의 역할로만 판정(404)
        assertSameProblem("updateTeam(외부 팀)", 404, "RESOURCE_NOT_FOUND",
                owner.patch("/api/v1/teams/" + world.outsiderTeam, Map.of("version", 0, "name", "탈취")),
                owner.patch("/api/v1/teams/" + random, Map.of("version", 0, "name", "탈취")));
        assertThat(state(Scope.TEAM, team)).isEqualTo(before);
        assertThat(state(Scope.WORKSPACE, world.w1)).isEqualTo(workspaceBefore);
    }

    /**
     * 팀의 서버 소유 값(워크스페이스·ID·구성원 수·만든 사람·version — 생성 시)과 DTO 의 내부 "보냄" 표시 필드는 본문으로 보낼 수 없다 —
     * 400 {@code UNKNOWN_FIELD}. 팀을 다른 워크스페이스로 옮기거나 팀 구성원에 역할을 붙일 수 없다.
     */
    @Test
    void serverOwnedAndUnknownFieldsAreRejectedNotBound() {
        Client owner = world.owner.browser();
        Object workspaceBefore = state(Scope.WORKSPACE, world.w1);
        Map<String, Object> forged = new LinkedHashMap<>();
        forged.put("workspaceId", world.w2);
        forged.put("id", UUID.randomUUID().toString());
        forged.put("memberCount", 9);
        forged.put("version", 3);
        forged.put("createdBy", world.outsider.id().toString());
        forged.forEach((field, value) -> assertUnknownField("createTeam", field, owner.post("/api/v1/workspaces/"
                + world.w1 + "/teams", withField(Map.of("name", world.uniqueName("위조 팀")), field, value))));
        assertThat(state(Scope.WORKSPACE, world.w1)).as("위조 요청으로 만들어진 팀 없음").isEqualTo(workspaceBefore);

        String team = createTeam(world.owner, world.w1, world.uniqueName("위조 대상 팀"));
        Object before = state(Scope.TEAM, team);
        Map<String, Object> forgedUpdate = new LinkedHashMap<>();
        forgedUpdate.put("workspaceId", world.w2);
        forgedUpdate.put("memberCount", 0);
        forgedUpdate.put("nameSent", true);
        forgedUpdate.put("descriptionSent", true);
        forgedUpdate.forEach((field, value) -> assertUnknownField("updateTeam", field, owner.patch("/api/v1/teams/" + team,
                withField(Map.of("version", 0, "name", "위조"), field, value))));
        assertUnknownField("addTeamMember", "role", owner.post("/api/v1/teams/" + team + "/members",
                Map.of("userId", world.spare.id().toString(), "role", "OWNER")));
        assertUnknownField("addTeamMember", "workspaceId", owner.post("/api/v1/teams/" + team + "/members",
                Map.of("userId", world.spare.id().toString(), "workspaceId", world.w2)));
        assertThat(state(Scope.TEAM, team)).as("위조 요청 뒤 팀 그대로").isEqualTo(before);
    }

    /**
     * 같은 사람을 같은 팀에 동시에 두 번 추가 — 팀 구성원 추가는 워크스페이스 행을 <b>공유</b> 잠금만 하므로 두 요청 모두 사전 중복 검사를
     * 통과할 수 있다. 그래도 기본 키가 막고 409 {@code MEMBER_ALREADY_EXISTS} 로 답해야 한다(500 아님), 구성원은 한 명(가설 9).
     */
    @Test
    void addingTheSameTeamMemberConcurrentlyYieldsOneMembershipAndA409() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 5; round++) {
                String team = createTeam(world.owner, world.w1, world.uniqueName("동시 추가"));
                CyclicBarrier barrier = new CyclicBarrier(2);
                List<Future<ApiResponse>> futures = new ArrayList<>();
                for (RegisteredUser adder : List.of(world.owner, world.admin)) {
                    futures.add(pool.submit(() -> {
                        barrier.await(10, TimeUnit.SECONDS);
                        return adder.browser().post("/api/v1/teams/" + team + "/members",
                                Map.of("userId", world.spare.id().toString()));
                    }));
                }
                List<Integer> statuses = new ArrayList<>();
                for (Future<ApiResponse> future : futures) {
                    ApiResponse response = future.get(60, TimeUnit.SECONDS);
                    assertThat(response.status()).as("500 없음 — 본문 %s", response.body()).isIn(201, 409);
                    statuses.add(response.status());
                }
                assertThat(statuses).as("라운드 %d", round).containsExactlyInAnyOrder(201, 409);
                assertThat(jdbc.sql("SELECT COUNT(*) FROM team_members WHERE team_id = :t").param("t", UUID.fromString(team))
                        .query(Long.class).single()).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private ApiResponse send(Row row, Target target, WsActor actor, String scopeId) {
        Object body = row.body() == null ? null : row.body().apply(target, scopeId);
        return client(actor, target).perform(row.method(), row.path().apply(target, scopeId), body);
    }

    /** 워크스페이스: 팀 수 + 구성원(역할). 팀: 팀 행 + 팀 구성원. */
    private Object state(Scope scope, String scopeId) {
        UUID id = UUID.fromString(scopeId);
        Map<String, Object> state = new LinkedHashMap<>();
        if (scope == Scope.WORKSPACE) {
            state.put("teams", jdbc.sql("SELECT COUNT(*) FROM teams WHERE workspace_id = :w").param("w", id)
                    .query(Long.class).single());
            state.put("members", jdbc.sql("SELECT user_id, role, version FROM workspace_members WHERE workspace_id = :w ORDER BY user_id")
                    .param("w", id).query().listOfRows());
        } else {
            state.put("team", jdbc.sql("SELECT workspace_id, name, description, version FROM teams WHERE id = :t")
                    .param("t", id).query().singleRow());
            state.put("members", jdbc.sql("SELECT user_id FROM team_members WHERE team_id = :t ORDER BY user_id")
                    .param("t", id).query().listOfRows());
        }
        return state;
    }
}
