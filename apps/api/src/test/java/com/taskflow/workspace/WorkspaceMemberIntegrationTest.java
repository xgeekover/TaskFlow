package com.taskflow.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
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
 * 워크스페이스 구성원 목록·추가·역할 변경 (계약 {@code listWorkspaceMembers}·{@code addWorkspaceMember}·
 * {@code updateWorkspaceMember}, AC-002·AC-005~007·AC-010, 테스트 전략 W-04~W-07·W-10·W-15·R-09·V-01~V-03).
 */
class WorkspaceMemberIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    private static String createTeam(RegisteredUser owner, String name) {
        return owner.browser().post("/api/v1/workspaces", Map.of("name", name)).expectStatus(201).json("$.id");
    }

    private static ApiResponse add(RegisteredUser actor, String workspace, String email, String role) {
        return actor.browser().post("/api/v1/workspaces/" + workspace + "/members", Map.of("email", email, "role", role));
    }

    private static Map<String, Object> member(RegisteredUser viewer, String workspace, UUID userId) {
        List<Map<String, Object>> items = viewer.browser().get("/api/v1/workspaces/" + workspace + "/members?size=100")
                .expectStatus(200).json("$.items");
        return items.stream().filter(item -> item.get("userId").equals(userId.toString())).findFirst().orElseThrow();
    }

    @Test
    @Tag("AC-005")
    void adminAddsARegisteredUserByEmail() {
        RegisteredUser owner = api.register("mowner");
        String team = createTeam(owner, "구성원");
        RegisteredUser admin = api.register("madmin");
        add(owner, team, admin.email(), "ADMIN").expectStatus(201);
        RegisteredUser newbie = api.register("newbie");

        ApiResponse added = add(admin, team, "  " + newbie.email().toUpperCase() + " ", "MEMBER").expectStatus(201);

        assertThat(added.jsonMap()).containsEntry("userId", newbie.id().toString()).containsEntry("email", newbie.email())
                .containsEntry("displayName", newbie.displayName()).containsEntry("role", "MEMBER")
                .containsEntry("version", 0).containsKey("joinedAt");
        List<Map<String, Object>> newbieWorkspaces = newbie.browser().get("/api/v1/workspaces").json("$.items");
        assertThat(newbieWorkspaces).anySatisfy(item -> assertThat(item).containsEntry("id", team)
                .containsEntry("myRole", "MEMBER").containsEntry("memberCount", 3));

        add(admin, team, newbie.email(), "MEMBER").expectProblem(409, "MEMBER_ALREADY_EXISTS");
        String ghost = TestApi.uniqueEmail("ghost");
        add(admin, team, ghost, "MEMBER").expectProblem(422, "USER_NOT_REGISTERED");

        // D-053: 미가입 이메일 시도도 감사에 남는다(422 롤백과 무관하게) — 시도한 이메일은 기록하지 않는다.
        Map<String, Object> rejected = jdbc.sql("""
                SELECT actor_id, target_type, target_id, details FROM audit_logs
                 WHERE event_type = 'WORKSPACE_MEMBER_ADD_REJECTED' AND workspace_id = :ws
                """).param("ws", java.util.UUID.fromString(team)).query().singleRow();
        assertThat(rejected.get("actor_id").toString()).isEqualTo(admin.id().toString());
        assertThat(rejected.get("target_type")).isNull();
        assertThat(rejected.get("target_id")).isNull();
        assertThat((String) rejected.get("details")).contains("USER_NOT_REGISTERED").contains("traceId")
                .doesNotContain(ghost).doesNotContain(ghost.substring(0, ghost.indexOf('@')));

        Map<String, Object> audit = jdbc.sql("""
                SELECT actor_id, workspace_id, target_type, target_id, details FROM audit_logs
                 WHERE event_type = 'WORKSPACE_MEMBER_ADDED' AND target_id = :target
                """).param("target", newbie.id()).query().singleRow();
        assertThat(audit.get("actor_id").toString()).isEqualTo(admin.id().toString());
        assertThat(audit.get("workspace_id").toString()).isEqualTo(team);
        assertThat(audit.get("target_type")).isEqualTo("USER");
        assertThat((String) audit.get("details")).contains("\"role\"").contains("MEMBER").contains("traceId");
    }

    @Test
    @Tag("AC-006")
    void membersCannotAddAndOutsidersGet404() {
        RegisteredUser owner = api.register("mperm");
        String team = createTeam(owner, "권한");
        RegisteredUser member = api.register("mmember");
        add(owner, team, member.email(), "MEMBER").expectStatus(201);
        RegisteredUser outsider = api.register("moutsider");
        RegisteredUser target = api.register("mtarget");

        add(member, team, target.email(), "MEMBER").expectProblem(403, "ACCESS_DENIED");
        add(outsider, team, target.email(), "MEMBER").expectProblem(404, "RESOURCE_NOT_FOUND");
        outsider.browser().get("/api/v1/workspaces/" + team + "/members").expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(owner.browser().get("/api/v1/workspaces/" + team).<Integer>json("$.memberCount")).isEqualTo(2);
    }

    @Test
    @Tag("AC-002")
    void personalWorkspacesCannotGetMembers() {
        RegisteredUser owner = api.register("mpersonal");
        RegisteredUser other = api.register("mother");

        add(owner, owner.personalWorkspaceId().toString(), other.email(), "MEMBER")
                .expectProblem(422, "PERSONAL_WORKSPACE_RESTRICTED");
        owner.browser().patch("/api/v1/workspaces/" + owner.personalWorkspaceId() + "/members/" + owner.id(),
                Map.of("role", "MEMBER", "version", 0)).expectProblem(422, "PERSONAL_WORKSPACE_RESTRICTED");
        assertThat(owner.browser().get("/api/v1/workspaces/" + owner.personalWorkspaceId()).<Integer>json("$.memberCount"))
                .isEqualTo(1);
    }

    @Test
    void addRequestValidation() {
        RegisteredUser owner = api.register("mvalid");
        String team = createTeam(owner, "검증");
        RegisteredUser target = api.register("mvalidtarget");

        assertField(add(owner, team, target.email(), "OWNER"), "role", "INVALID_VALUE");
        assertField(add(owner, team, "not-an-email", "MEMBER"), "email", "INVALID_FORMAT");
        assertField(owner.browser().post("/api/v1/workspaces/" + team + "/members", Map.of("email", target.email())),
                "role", "REQUIRED");
        owner.browser().post("/api/v1/workspaces/not-a-uuid/members", Map.of("email", "bad", "role", "MEMBER"))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
    }

    /**
     * AC-005·R-09: {@code member-add:actor} 30회/10분 — 미가입 이메일 시도(422)도 센다(가입 여부 탐색 완화, D-013a). 키는 행위자라
     * 다른 워크스페이스로 바꿔도 같은 카운터이고, 다른 행위자는 영향 없다.
     */
    @Test
    @Tag("AC-005")
    void memberAddRateLimitIsPerActor() {
        RegisteredUser owner = api.register("mlimit");
        String team = createTeam(owner, "한도1");
        String other = createTeam(owner, "한도2");
        for (int i = 0; i < 30; i++) {
            add(owner, i % 2 == 0 ? team : other, TestApi.uniqueEmail("probe"), "MEMBER")
                    .expectProblem(422, "USER_NOT_REGISTERED");
        }
        ApiResponse limited = add(owner, other, TestApi.uniqueEmail("probe"), "MEMBER").expectProblem(429, "RATE_LIMITED");
        assertThat(Long.parseLong(limited.header("Retry-After"))).isPositive();

        RegisteredUser coOwner = api.register("mlimitco");
        workspaceMembership(team, coOwner, owner, "ADMIN");
        add(coOwner, team, TestApi.uniqueEmail("probe"), "MEMBER").expectProblem(422, "USER_NOT_REGISTERED");
    }

    @Test
    @Tag("W-04")
    void memberListPagesSearchesAndSortsWithIdAsTheLastKey() {
        RegisteredUser owner = api.register("mlist", "ko", "가나다 소유자");
        String team = createTeam(owner, "목록");
        RegisteredUser alice = api.register("alice", "ko", "Alice Kim");
        RegisteredUser bob = api.register("bob", "ko", "bob Lee");
        RegisteredUser carol = api.register("carol", "ko", "Carol Park");
        RegisteredUser dave = api.register("dave", "ko", "Dave Choi");
        for (RegisteredUser user : List.of(alice, bob, carol, dave)) {
            add(owner, team, user.email(), "MEMBER").expectStatus(201);
        }
        String base = "/api/v1/workspaces/" + team + "/members";

        ApiResponse first = owner.browser().get(base + "?size=2").expectStatus(200);
        assertThat(first.jsonMap()).containsEntry("page", 0).containsEntry("size", 2).containsEntry("totalElements", 5)
                .containsEntry("totalPages", 3);
        assertThat(first.<List<String>>json("$.items[*].displayName")).containsExactly("Alice Kim", "bob Lee");
        assertThat(owner.browser().get(base + "?size=2&page=2").expectStatus(200).<List<String>>json("$.items[*].displayName"))
                .containsExactly("가나다 소유자");
        assertThat(owner.browser().get(base + "?size=2&page=3").expectStatus(200).<List<Object>>json("$.items")).isEmpty();

        // q: 표시 이름(대소문자 무시)·이메일 부분 일치
        assertThat(owner.browser().get(base + "?q=BOB").expectStatus(200).<List<String>>json("$.items[*].userId"))
                .containsExactly(bob.id().toString());
        assertThat(owner.browser().get(base + "?q=" + carol.email().substring(0, 8)).<List<String>>json("$.items[*].userId"))
                .contains(carol.id().toString());
        // MockMvc 는 URI 템플릿을 인코딩한다 — 글자 % 를 보내려면 인코딩하지 않은 % 를 쓴다("%25" 는 서버에 "%25" 세 글자로 간다)
        assertThat(owner.browser().get(base + "?q=%").expectStatus(200).<List<Object>>json("$.items")).as("LIKE 와일드카드는 글자 그대로")
                .isEmpty();

        // 정렬: 이메일 내림차순, 가입 순
        List<String> byEmailDesc = owner.browser().get(base + "?sort=email,desc").expectStatus(200).json("$.items[*].email");
        assertThat(byEmailDesc).isSortedAccordingTo(java.util.Comparator.reverseOrder());
        List<String> byJoined = owner.browser().get(base + "?sort=joinedAt").expectStatus(200).json("$.items[*].userId");
        assertThat(byJoined).containsExactly(owner.id().toString(), alice.id().toString(), bob.id().toString(),
                carol.id().toString(), dave.id().toString());
        List<String> byJoinedDesc = owner.browser().get(base + "?sort=joinedAt,desc&sort=email").expectStatus(200)
                .json("$.items[*].userId");
        assertThat(byJoinedDesc).containsExactly(dave.id().toString(), carol.id().toString(), bob.id().toString(),
                alice.id().toString(), owner.id().toString());
        // 회원 누구나 조회
        assertThat(alice.browser().get(base).expectStatus(200).<Integer>json("$.totalElements")).isEqualTo(5);
    }

    @Test
    void memberListParameterValidation() {
        RegisteredUser owner = api.register("mparams");
        String base = "/api/v1/workspaces/" + createTeam(owner, "파라미터") + "/members";
        assertField(owner.browser().get(base + "?size=101"), "size", "OUT_OF_RANGE");
        assertField(owner.browser().get(base + "?size=0"), "size", "OUT_OF_RANGE");
        assertField(owner.browser().get(base + "?page=-1"), "page", "OUT_OF_RANGE");
        assertField(owner.browser().get(base + "?page=abc"), "page", "INVALID_FORMAT");
        assertField(owner.browser().get(base + "?sort=password,asc"), "sort", "INVALID_VALUE");
        assertField(owner.browser().get(base + "?sort=email;DROP TABLE users"), "sort", "INVALID_VALUE");
        assertField(owner.browser().get(base + "?sort=email,sideways"), "sort", "INVALID_VALUE");
        assertField(owner.browser().get(base + "?sort=email&sort=joinedAt&sort=displayName&sort=email,desc"), "sort",
                "TOO_LONG");
        // 여러 키(반복 파라미터)는 앞이 우선 — 값 하나의 쉼표("email,desc")는 쪼개지지 않는다
        owner.browser().get(base + "?sort=joinedAt,desc&sort=email").expectStatus(200);
        assertField(owner.browser().get(base + "?q="), "q", "TOO_SHORT");
        assertField(owner.browser().get(base + "?q=" + "a".repeat(101)), "q", "TOO_LONG");
    }

    /**
     * AC-007·W-06·W-07·W-10: OWNER 지정·OWNER 인 구성원의 변경은 OWNER 만(그 외 403), 마지막 OWNER 강등 422, 옛 version 409 — 모두
     * 변화 없음. OWNER 를 하나 더 만든 뒤에는 자기 강등이 된다.
     */
    @Test
    @Tag("AC-007")
    @Tag("AC-346")
    void roleChangesFollowOwnerRulesAndOptimisticLocking() {
        RegisteredUser owner = api.register("rowner");
        String team = createTeam(owner, "역할");
        RegisteredUser admin = api.register("radmin");
        RegisteredUser member = api.register("rmember");
        add(owner, team, admin.email(), "ADMIN").expectStatus(201);
        add(owner, team, member.email(), "MEMBER").expectStatus(201);
        String base = "/api/v1/workspaces/" + team + "/members/";

        owner.browser().patch(base + owner.id(), Map.of("role", "ADMIN", "version", 0))
                .expectProblem(422, "LAST_OWNER_REQUIRED");
        admin.browser().patch(base + member.id(), Map.of("role", "OWNER", "version", 0))
                .expectProblem(403, "ACCESS_DENIED");
        admin.browser().patch(base + owner.id(), Map.of("role", "MEMBER", "version", 0))
                .expectProblem(403, "ACCESS_DENIED");
        member.browser().patch(base + member.id(), Map.of("role", "ADMIN", "version", 0))
                .expectProblem(403, "ACCESS_DENIED");

        // MEMBER ↔ ADMIN 은 ADMIN 도
        ApiResponse promoted = admin.browser().patch(base + member.id(), Map.of("role", "ADMIN", "version", 0))
                .expectStatus(200);
        assertThat(promoted.jsonMap()).containsEntry("role", "ADMIN").containsEntry("version", 1);
        // 옛 version → 409 + currentVersion, 덮어쓰지 않음
        ApiResponse stale = owner.browser().patch(base + member.id(), Map.of("role", "MEMBER", "version", 0))
                .expectProblem(409, "VERSION_CONFLICT");
        assertThat((Integer) stale.json("$.currentVersion")).isEqualTo(1);
        assertThat(member(owner, team, member.id())).containsEntry("role", "ADMIN");

        // OWNER 가 admin 을 OWNER 로 → 이제 자기 강등 가능
        owner.browser().patch(base + admin.id(), Map.of("role", "OWNER", "version", 0)).expectStatus(200);
        owner.browser().patch(base + owner.id(), Map.of("role", "ADMIN", "version", 0)).expectStatus(200);
        assertThat(member(admin, team, owner.id())).containsEntry("role", "ADMIN");
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM audit_logs WHERE event_type = 'WORKSPACE_MEMBER_ROLE_CHANGED' AND workspace_id = :ws
                """).param("ws", UUID.fromString(team)).query(Long.class).single()).isEqualTo(3);
    }

    @Test
    void roleChangeTargetsAndRequestValidation() {
        RegisteredUser owner = api.register("rtarget");
        String team = createTeam(owner, "대상");
        RegisteredUser outsider = api.register("routsider");
        String base = "/api/v1/workspaces/" + team + "/members/";

        owner.browser().patch(base + outsider.id(), Map.of("role", "MEMBER", "version", 0))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        outsider.browser().patch(base + owner.id(), Map.of("role", "MEMBER", "version", 0))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        assertField(owner.browser().patch(base + owner.id(), Map.of("role", "OWNER")), "version", "REQUIRED");
        assertField(owner.browser().patch(base + owner.id(), Map.of("role", "KING", "version", 0)), "role",
                "INVALID_VALUE");
        // 같은 역할로 바꾸면 변경 없음(version·감사 그대로)
        ApiResponse same = owner.browser().patch(base + owner.id(), Map.of("role", "OWNER", "version", 0))
                .expectStatus(200);
        assertThat(same.jsonMap()).containsEntry("role", "OWNER").containsEntry("version", 0);
    }

    /** 테스트 전략 §6.1 규칙 5·S-06: 강등 직후 같은 세션의 다음 요청부터 새 권한(세션에 권한을 캐시하지 않는다). */
    @Test
    void demotionTakesEffectOnTheNextRequestOfTheSameSession() {
        RegisteredUser owner = api.register("demote");
        String team = createTeam(owner, "강등");
        RegisteredUser admin = api.register("demoted");
        add(owner, team, admin.email(), "ADMIN").expectStatus(201);
        admin.browser().patch("/api/v1/workspaces/" + team, Map.of("name", "관리자 수정", "version", 0)).expectStatus(200);

        owner.browser().patch("/api/v1/workspaces/" + team + "/members/" + admin.id(),
                Map.of("role", "MEMBER", "version", 0)).expectStatus(200);

        admin.browser().patch("/api/v1/workspaces/" + team, Map.of("name", "강등 뒤 수정", "version", 1))
                .expectProblem(403, "ACCESS_DENIED");
    }

    /** AC-015·L-02·L-01: 워크스페이스 구성원 1,000 과 추가되는 사용자의 소속 100(PERSONAL 포함). */
    @Test
    @Tag("AC-015")
    void memberAndMembershipLimits() {
        RegisteredUser owner = api.register("bigowner");
        String big = createTeam(owner, "천 명");
        bulkMembers(UUID.fromString(big), 998); // 소유자 + 998 = 999
        RegisteredUser last = api.register("lastone");
        RegisteredUser extra = api.register("extra");

        add(owner, big, last.email(), "MEMBER").expectStatus(201); // 1,000명째
        add(owner, big, extra.email(), "MEMBER").expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(owner.browser().get("/api/v1/workspaces/" + big).<Integer>json("$.memberCount")).isEqualTo(1000);

        // 추가되는 사용자가 이미 100곳에 속함 → 422, 대상 워크스페이스 그대로
        RegisteredUser busy = api.register("busy");
        bulkWorkspacesFor(busy.id(), 99); // PERSONAL + 99 = 100
        String small = createTeam(owner, "작은 팀");
        add(owner, small, busy.email(), "MEMBER").expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(owner.browser().get("/api/v1/workspaces/" + small).<Integer>json("$.memberCount")).isEqualTo(1);
    }

    // ── 픽스처 ───────────────────────────────────────────────────────────────────

    /** 행위자 actor 가 사용자 user 를 role 로 추가한다(픽스처 — 레이트 리밋은 행위자별이라 시험 대상 행위자와 섞지 않는다). */
    private void workspaceMembership(String workspace, RegisteredUser user, RegisteredUser actor, String role) {
        jdbc.sql("""
                INSERT INTO workspace_members (workspace_id, user_id, workspace_type, role, version, joined_at, updated_at)
                VALUES (:ws, :user, 'TEAM', :role, 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """).param("ws", UUID.fromString(workspace)).param("user", user.id()).param("role", role).update();
        assertThat(actor).isNotNull();
    }

    /**
     * 상한 경계용 대량 픽스처 — API 로 999명을 가입·추가하면 행위자 레이트 리밋(30회/10분)에 걸리므로, 앱도 만들 수 있는 상태(구성원
     * 행)를 SQL 로 바로 만든다(테스트 전략 DI-4 의 예외 — 상한 경계 픽스처, 보고서). 사용자는 시퀀스 엔진으로 한 번에 만든다.
     */
    private void bulkMembers(UUID workspace, int count) {
        String tag = Long.toHexString(System.nanoTime());
        jdbc.sql("""
                INSERT INTO users (id, email, password_hash, display_name, locale, time_zone, version, created_at, updated_at)
                SELECT UUID_v7(), CONCAT('bulk-', :tag, '-', seq, '@example.com'), '{bcrypt}x', CONCAT('대량 ', seq),
                       'ko', 'Asia/Seoul', 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)
                  FROM seq_1_to_%d
                """.formatted(count)).param("tag", tag).update();
        jdbc.sql("""
                INSERT INTO workspace_members (workspace_id, user_id, workspace_type, role, version, joined_at, updated_at)
                SELECT :ws, id, 'TEAM', 'MEMBER', 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)
                  FROM users WHERE email LIKE CONCAT('bulk-', :tag, '-%')
                """).param("ws", workspace).param("tag", tag).update();
    }

    private void bulkWorkspacesFor(UUID userId, int count) {
        String tag = Long.toHexString(System.nanoTime());
        jdbc.sql("""
                INSERT INTO workspaces (id, type, name, description, created_by, archived_at, version, created_at, updated_at)
                SELECT UUID_v7(), 'TEAM', CONCAT('bulkws-', :tag, '-', seq), NULL, :user, NULL, 0, UTC_TIMESTAMP(6),
                       UTC_TIMESTAMP(6)
                  FROM seq_1_to_%d
                """.formatted(count)).param("tag", tag).param("user", userId).update();
        jdbc.sql("""
                INSERT INTO workspace_members (workspace_id, user_id, workspace_type, role, version, joined_at, updated_at)
                SELECT id, :user, 'TEAM', 'OWNER', 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)
                  FROM workspaces WHERE name LIKE CONCAT('bulkws-', :tag, '-%')
                """).param("tag", tag).param("user", userId).update();
    }

    private static void assertField(ApiResponse response, String field, String code) {
        response.expectProblem(400, "VALIDATION_FAILED");
        List<Map<String, Object>> errors = response.json("$.fieldErrors");
        assertThat(errors).as(response.body()).anySatisfy(error -> {
            assertThat(error.get("field")).isEqualTo(field);
            assertThat(error.get("code")).isEqualTo(code);
        });
    }
}
