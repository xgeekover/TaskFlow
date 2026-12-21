package com.taskflow.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.workspace.application.WorkspaceService;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 워크스페이스 목록·생성·조회·수정 (계약 {@code listWorkspaces}·{@code createWorkspace}·{@code getWorkspace}·
 * {@code updateWorkspace}, AC-002~004·AC-006·AC-010·AC-014·AC-015, 테스트 전략 W-01~W-03·W-14·L-01).
 */
class WorkspaceIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    WorkspaceService workspaceService;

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

    @Test
    @Tag("AC-003")
    void createdTeamWorkspaceHasTheCreatorAsOwner() {
        RegisteredUser owner = api.register("wsowner");

        ApiResponse created = owner.browser().post("/api/v1/workspaces",
                Map.of("name", "  디자인팀 ", "description", "UI 설계")).expectStatus(201);

        assertThat(created.jsonMap()).containsEntry("type", "TEAM").containsEntry("name", "디자인팀")
                .containsEntry("description", "UI 설계").containsEntry("myRole", "OWNER").containsEntry("memberCount", 1)
                .containsEntry("version", 0);
        String id = created.json("$.id");
        ApiResponse fetched = owner.browser().get("/api/v1/workspaces/" + id).expectStatus(200);
        assertThat(fetched.jsonMap()).isEqualTo(created.jsonMap());
        List<String> ids = owner.browser().get("/api/v1/workspaces").json("$.items[*].id");
        assertThat(ids).contains(id);
    }

    /** 계약 고정 정렬: PERSONAL 먼저 → 이름 오름차순(대소문자 무시 콜레이션) → id. */
    @Test
    void listIsPersonalFirstThenByName() {
        RegisteredUser owner = api.register("wsorder");
        createTeam(owner, "Zeta");
        createTeam(owner, "alpha");
        createTeam(owner, "Beta");
        createTeam(owner, "beta");

        List<Map<String, Object>> items = owner.browser().get("/api/v1/workspaces").json("$.items");

        assertThat(items).extracting(item -> item.get("type")).containsExactly("PERSONAL", "TEAM", "TEAM", "TEAM", "TEAM");
        assertThat(items.subList(1, 5)).extracting(item -> ((String) item.get("name")).toLowerCase())
                .containsExactly("alpha", "beta", "beta", "zeta");
        // 같은 이름(대소문자 무시)이면 id 오름차순
        String first = (String) items.get(2).get("id");
        String second = (String) items.get(3).get("id");
        assertThat(UUID.fromString(first).compareTo(UUID.fromString(second)) < 0
                || first.compareTo(second) < 0).isTrue();
    }

    @Test
    @Tag("AC-004")
    void invalidCreateRequestsAreRejected() {
        RegisteredUser owner = api.register("wsinvalid");
        assertField(owner.browser().post("/api/v1/workspaces", Map.of("name", "")), "name", "REQUIRED");
        assertField(owner.browser().post("/api/v1/workspaces", Map.of("name", "   ")), "name", "REQUIRED");
        assertField(owner.browser().post("/api/v1/workspaces", Map.of("name", "가".repeat(101))), "name", "TOO_LONG");
        assertField(owner.browser().post("/api/v1/workspaces", Map.of("name", "x", "description", "가".repeat(1001))),
                "description", "TOO_LONG");
        assertField(owner.browser().post("/api/v1/workspaces", Map.of("name", "x", "type", "PERSONAL")),
                "type", "UNKNOWN_FIELD");
        assertThat(owner.browser().get("/api/v1/workspaces").<List<Object>>json("$.items")).hasSize(1);
    }

    /** AC-010·W-02·W-14: 비구성원(남의 PERSONAL 포함)은 존재를 숨기는 404 — 무작위 ID 와 같은 응답. */
    @Test
    @Tag("AC-010")
    void outsidersCannotSeeAWorkspace() {
        RegisteredUser owner = api.register("wsprivate");
        String team = createTeam(owner, "비공개팀");
        RegisteredUser outsider = api.register("outsider");

        ApiResponse hidden = outsider.browser().get("/api/v1/workspaces/" + team).expectProblem(404, "RESOURCE_NOT_FOUND");
        ApiResponse missing = outsider.browser().get("/api/v1/workspaces/" + UUID.randomUUID())
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(hidden.problemWithoutTraceAndInstance()).isEqualTo(missing.problemWithoutTraceAndInstance());
        outsider.browser().get("/api/v1/workspaces/" + owner.personalWorkspaceId()).expectProblem(404, "RESOURCE_NOT_FOUND");
        outsider.browser().get("/api/v1/workspaces/not-a-uuid").expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(outsider.browser().get("/api/v1/workspaces").<List<String>>json("$.items[*].id")).doesNotContain(team);
        api.anonymous().get("/api/v1/workspaces/" + team).expectProblem(401, "AUTHENTICATION_REQUIRED");
        api.anonymous().get("/api/v1/workspaces").expectProblem(401, "AUTHENTICATION_REQUIRED");
    }

    @Test
    @Tag("AC-014")
    @Tag("AC-346")
    void updateUsesOptimisticLockingAndNeverSilentlyOverwrites() {
        RegisteredUser owner = api.register("wsupdate");
        String team = createTeam(owner, "디자인");

        ApiResponse updated = owner.browser().patch("/api/v1/workspaces/" + team,
                Map.of("name", "디자인본부", "version", 0)).expectStatus(200);
        assertThat(updated.jsonMap()).containsEntry("name", "디자인본부").containsEntry("version", 1);

        ApiResponse conflict = owner.browser().patch("/api/v1/workspaces/" + team,
                Map.of("name", "다른 이름", "version", 0)).expectProblem(409, "VERSION_CONFLICT");
        assertThat((Integer) conflict.json("$.currentVersion")).isEqualTo(1);
        assertThat((String) owner.browser().get("/api/v1/workspaces/" + team).json("$.name")).isEqualTo("디자인본부");

        assertField(owner.browser().patch("/api/v1/workspaces/" + team, Map.of("name", "  ", "version", 1)), "name",
                "REQUIRED");
        assertField(owner.browser().patch("/api/v1/workspaces/" + team, Map.of("name", "x")), "version", "REQUIRED");
        ApiResponse nothing = owner.browser().patch("/api/v1/workspaces/" + team, Map.of("version", 1))
                .expectProblem(400, "VALIDATION_FAILED");
        assertThat(nothing.<List<Map<String, Object>>>json("$.fieldErrors")).singleElement()
                .satisfies(error -> assertThat(error.get("field")).isNull());
    }

    @Test
    void descriptionCanBeClearedWithNullAndIsKeptWhenOmitted() {
        RegisteredUser owner = api.register("wsdesc");
        String team = owner.browser().post("/api/v1/workspaces", Map.of("name", "설명", "description", "처음"))
                .expectStatus(201).json("$.id");

        ApiResponse renamed = owner.browser().patch("/api/v1/workspaces/" + team, Map.of("name", "설명2", "version", 0))
                .expectStatus(200);
        assertThat((String) renamed.json("$.description")).isEqualTo("처음");
        Map<String, Object> clear = new HashMap<>();
        clear.put("description", null);
        clear.put("version", 1);
        ApiResponse cleared = owner.browser().patch("/api/v1/workspaces/" + team, clear).expectStatus(200);
        assertThat(cleared.jsonMap()).containsEntry("description", null).containsEntry("name", "설명2");
        Map<String, Object> nullName = new HashMap<>();
        nullName.put("name", null);
        nullName.put("version", 2);
        assertField(owner.browser().patch("/api/v1/workspaces/" + team, nullName), "name", "REQUIRED");
    }

    /**
     * D-055(D-053 정렬): 같은 값으로의 수정은 200 이지만 변경이 아니다 — version·updatedAt 유지(앞뒤 공백을 지운 이름·같은 설명).
     * 프로젝트·팀·구성원 역할·Task 와 같은 규칙. 값이 바뀌면 그때 version +1.
     */
    @Test
    void sameValueUpdatesKeepTheVersion() {
        RegisteredUser owner = api.register("wssame");
        String team = owner.browser().post("/api/v1/workspaces", Map.of("name", "같은 값", "description", "설명"))
                .expectStatus(201).json("$.id");
        Map<String, Object> before = owner.browser().get("/api/v1/workspaces/" + team).expectStatus(200).jsonMap();

        ApiResponse same = owner.browser().patch("/api/v1/workspaces/" + team,
                Map.of("name", "  같은 값 ", "description", "설명", "version", 0)).expectStatus(200);
        assertThat(same.jsonMap()).isEqualTo(before);
        assertThat(owner.browser().patch("/api/v1/workspaces/" + team, Map.of("description", "설명", "version", 0))
                .expectStatus(200).<Integer>json("$.version")).isZero();

        assertThat(owner.browser().patch("/api/v1/workspaces/" + team, Map.of("name", "다른 값", "version", 0))
                .expectStatus(200).<Integer>json("$.version")).isEqualTo(1);
        // 같은 값이어도 version 은 검사한다(오래된 version → 409)
        owner.browser().patch("/api/v1/workspaces/" + team, Map.of("name", "다른 값", "version", 0))
                .expectProblem(409, "VERSION_CONFLICT");
    }

    /** AC-006·W-03: MEMBER 는 403(읽을 수는 있다), 비구성원은 404 — 둘 다 변화 없음. */
    @Test
    @Tag("AC-006")
    void onlyOwnersAndAdminsCanUpdate() {
        RegisteredUser owner = api.register("wsrole");
        String team = createTeam(owner, "권한");
        RegisteredUser member = api.register("wsmember");
        RegisteredUser admin = api.register("wsadmin");
        owner.browser().post("/api/v1/workspaces/" + team + "/members", Map.of("email", member.email(), "role", "MEMBER"))
                .expectStatus(201);
        owner.browser().post("/api/v1/workspaces/" + team + "/members", Map.of("email", admin.email(), "role", "ADMIN"))
                .expectStatus(201);
        RegisteredUser outsider = api.register("wsoutsider");

        member.browser().get("/api/v1/workspaces/" + team).expectStatus(200);
        member.browser().patch("/api/v1/workspaces/" + team, Map.of("name", "멤버가 바꿈", "version", 0))
                .expectProblem(403, "ACCESS_DENIED");
        outsider.browser().patch("/api/v1/workspaces/" + team, Map.of("name", "외부인이 바꿈", "version", 0))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(owner.browser().get("/api/v1/workspaces/" + team).jsonMap()).containsEntry("name", "권한")
                .containsEntry("version", 0);
        admin.browser().patch("/api/v1/workspaces/" + team, Map.of("name", "관리자가 바꿈", "version", 0)).expectStatus(200);
    }

    /** AC-002: 워크스페이스 삭제 오퍼레이션은 없다 — 405 + Allow, 워크스페이스 그대로. */
    @Test
    @Tag("AC-002")
    void deletingAWorkspaceIsNotAnOperation() throws Exception {
        RegisteredUser owner = api.register("wsdelete");
        MvcResult result = owner.browser().performOutsideContract(HttpMethod.DELETE,
                delete("/api/v1/workspaces/" + owner.personalWorkspaceId()));
        assertThat(result.getResponse().getStatus()).isEqualTo(405);
        assertThat(result.getResponse().getHeader("Allow")).contains("GET").contains("PATCH");
        assertThat((String) JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.code"))
                .isEqualTo("METHOD_NOT_ALLOWED");
        owner.browser().get("/api/v1/workspaces/" + owner.personalWorkspaceId()).expectStatus(200);
    }

    /** AC-015·L-01: 사용자당 소속 워크스페이스 100(PERSONAL 포함) — 100번째 생성 201, 101번째 422, 수 그대로. */
    @Test
    @Tag("AC-015")
    void aUserBelongsToAtMostOneHundredWorkspaces() {
        RegisteredUser user = api.register("wslimit");
        for (int i = 0; i < 98; i++) {
            workspaceService.createTeamWorkspace(user.id(), "채우기 " + i, null);
        }
        assertThat(user.browser().get("/api/v1/workspaces").<List<Object>>json("$.items")).hasSize(99);

        user.browser().post("/api/v1/workspaces", Map.of("name", "백 번째")).expectStatus(201);
        user.browser().post("/api/v1/workspaces", Map.of("name", "백한 번째")).expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(user.browser().get("/api/v1/workspaces").<List<Object>>json("$.items")).hasSize(100);
    }

    @Test
    void personalWorkspaceCanBeRenamedByItsOwner() {
        RegisteredUser owner = api.register("wspersonal");
        owner.browser().patch("/api/v1/workspaces/" + owner.personalWorkspaceId(),
                Map.of("name", "나의 공간", "version", 0)).expectStatus(200);
        assertThat((String) owner.browser().get("/api/v1/auth/me").json("$.personalWorkspaceId"))
                .isEqualTo(owner.personalWorkspaceId().toString());
    }

    // ── 첨부 한도 (D-148, AC7) ──────────────────────────────────────────────────────────

    private static final long MIB = 1_048_576L;
    private static final long SERVER_FILE = 20 * MIB;
    private static final long SERVER_QUOTA = 2048 * MIB;

    private static Map<String, Object> limits(long version, Object maxFileSize, Object quota) {
        Map<String, Object> body = new HashMap<>();
        body.put("version", version);
        body.put("attachmentMaxFileSizeBytes", maxFileSize);
        body.put("attachmentQuotaBytes", quota);
        return body;
    }

    /** OWNER·ADMIN 은 두 값을 두고 지운다 — 응답·조회·목록에 설정값, null 은 서버 값을 따른다는 뜻. */
    @Test
    @Tag("AC7")
    void ownersAndAdminsSetAndClearTheAttachmentLimits() {
        RegisteredUser owner = api.register("wslimitowner");
        String team = createTeam(owner, "첨부 한도");
        RegisteredUser admin = api.register("wslimitadmin");
        owner.browser().post("/api/v1/workspaces/" + team + "/members", Map.of("email", admin.email(), "role", "ADMIN"))
                .expectStatus(201);
        ApiResponse created = owner.browser().get("/api/v1/workspaces/" + team).expectStatus(200);
        assertThat(created.jsonMap()).containsEntry("attachmentMaxFileSizeBytes", null)
                .containsEntry("attachmentQuotaBytes", null);

        ApiResponse set = owner.browser().patch("/api/v1/workspaces/" + team, limits(0, 10 * MIB, 512 * MIB))
                .expectStatus(200);
        assertThat(set.jsonMap()).containsEntry("attachmentMaxFileSizeBytes", (int) (10 * MIB))
                .containsEntry("attachmentQuotaBytes", (int) (512 * MIB)).containsEntry("version", 1);
        assertThat(owner.browser().get("/api/v1/workspaces/" + team).jsonMap()).isEqualTo(set.jsonMap());
        List<Object> listed = owner.browser().get("/api/v1/workspaces").json(
                "$.items[?(@.id == '" + team + "')].attachmentQuotaBytes");
        assertThat(listed).containsExactly((int) (512 * MIB));

        ApiResponse cleared = admin.browser().patch("/api/v1/workspaces/" + team, limits(1, null, null)).expectStatus(200);
        assertThat(cleared.jsonMap()).containsEntry("attachmentMaxFileSizeBytes", null)
                .containsEntry("attachmentQuotaBytes", null).containsEntry("version", 2);
        // 한쪽만 보내면 다른 쪽은 그대로
        admin.browser().patch("/api/v1/workspaces/" + team, Map.of("version", 2, "attachmentQuotaBytes", SERVER_QUOTA))
                .expectStatus(200);
        assertThat(owner.browser().patch("/api/v1/workspaces/" + team, Map.of("version", 3, "name", "이름만")).jsonMap())
                .containsEntry("attachmentQuotaBytes", SERVER_QUOTA).containsEntry("attachmentMaxFileSizeBytes", null)
                .containsEntry("version", 4);
    }

    /** MEMBER 403·비구성원 404(존재를 숨김 — 서버 값 판정보다 먼저), 둘 다 변화 없음. */
    @Test
    @Tag("AC7")
    void membersAndOutsidersCannotChangeTheAttachmentLimits() {
        RegisteredUser owner = api.register("wslimitrole");
        String team = createTeam(owner, "권한 한도");
        RegisteredUser member = api.register("wslimitmember");
        owner.browser().post("/api/v1/workspaces/" + team + "/members", Map.of("email", member.email(), "role", "MEMBER"))
                .expectStatus(201);
        RegisteredUser outsider = api.register("wslimitoutsider");

        member.browser().patch("/api/v1/workspaces/" + team, limits(0, 10 * MIB, null)).expectProblem(403, "ACCESS_DENIED");
        outsider.browser().patch("/api/v1/workspaces/" + team, limits(0, 10 * MIB, null))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        outsider.browser().patch("/api/v1/workspaces/" + team, limits(0, SERVER_FILE + MIB, null))
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(owner.browser().get("/api/v1/workspaces/" + team).jsonMap()).containsEntry("version", 0)
                .containsEntry("attachmentMaxFileSizeBytes", null);
    }

    /** 정적 범위(1 MiB 배수·1 MiB 이상)는 400, 서버 값과 같으면 200, 넘으면 422 LIMIT_EXCEEDED + fieldErrors. */
    @Test
    @Tag("AC7")
    void staticBoundsAre400AndValuesAboveTheServerAre422() {
        RegisteredUser owner = api.register("wslimitbounds");
        String team = createTeam(owner, "범위");
        String path = "/api/v1/workspaces/" + team;

        for (long invalid : new long[] {0, MIB - 1, MIB + 1}) {
            assertField(owner.browser().patch(path, Map.of("version", 0, "attachmentMaxFileSizeBytes", invalid)),
                    "attachmentMaxFileSizeBytes", "OUT_OF_RANGE");
            assertField(owner.browser().patch(path, Map.of("version", 0, "attachmentQuotaBytes", invalid)),
                    "attachmentQuotaBytes", "OUT_OF_RANGE");
        }
        assertLimitExceeded(owner.browser().patch(path, Map.of("version", 0, "attachmentMaxFileSizeBytes",
                SERVER_FILE + MIB)), "attachmentMaxFileSizeBytes");
        assertLimitExceeded(owner.browser().patch(path, Map.of("version", 0, "attachmentQuotaBytes",
                SERVER_QUOTA + MIB)), "attachmentQuotaBytes");
        assertThat(owner.browser().get(path).jsonMap()).containsEntry("version", 0);

        // 409 가 422 보다 먼저 — 낡은 version + 서버 값을 넘는 값
        owner.browser().patch(path, Map.of("version", 0, "name", "먼저 바꿈")).expectStatus(200);
        owner.browser().patch(path, Map.of("version", 0, "attachmentMaxFileSizeBytes", SERVER_FILE + MIB))
                .expectProblem(409, "VERSION_CONFLICT");

        ApiResponse atServer = owner.browser().patch(path, limits(1, SERVER_FILE, SERVER_QUOTA)).expectStatus(200);
        assertThat(atServer.jsonMap()).containsEntry("attachmentMaxFileSizeBytes", (int) SERVER_FILE)
                .containsEntry("attachmentQuotaBytes", SERVER_QUOTA);
        // 같은 값을 다시 보내면 변경 없이 200(version 유지)
        assertThat(owner.browser().patch(path, limits(2, SERVER_FILE, SERVER_QUOTA)).expectStatus(200).jsonMap())
                .containsEntry("version", 2);
    }

    /**
     * 바꾸지 않은 값은 서버 값과 다시 비교하지 않는다(D-148 — 패스 1 결정 1, Queen 수용): 운영자가 서버 값을 낮춘 뒤 남은 더 큰 저장값(SQL 로 재현)이
     * 있어도, 두 값을 늘 함께 보내는 설정 폼의 이름만 바꾸기는 200 이고 값은 그대로다. 값을 <b>바꾸면</b> 다시 판정한다(422). 업로드는 안전망으로 깎는다
     * (AC10).
     */
    @Test
    @Tag("AC7")
    void unchangedStoredValuesAboveALoweredServerValueDoNotBlockOtherEdits() {
        RegisteredUser owner = api.register("wslimitstale");
        String team = createTeam(owner, "낮아진 서버 값");
        String path = "/api/v1/workspaces/" + team;
        assertThat(jdbc.sql("UPDATE workspaces SET attachment_max_file_size_bytes = :file, attachment_quota_bytes = :quota"
                + " WHERE id = :id").param("file", 2 * SERVER_FILE).param("quota", 2 * SERVER_QUOTA)
                .param("id", UUID.fromString(team)).update()).isEqualTo(1);

        Map<String, Object> form = limits(0, 2 * SERVER_FILE, 2 * SERVER_QUOTA);
        form.put("name", "이름만 바꿈");
        ApiResponse renamed = owner.browser().patch(path, form).expectStatus(200);
        assertThat(renamed.jsonMap()).containsEntry("name", "이름만 바꿈").containsEntry("version", 1)
                .containsEntry("attachmentMaxFileSizeBytes", (int) (2 * SERVER_FILE))
                .containsEntry("attachmentQuotaBytes", 2 * SERVER_QUOTA);
        owner.browser().patch(path, Map.of("version", 1, "name", "이름만 또")).expectStatus(200);

        assertLimitExceeded(owner.browser().patch(path, limits(2, 2 * SERVER_FILE - MIB, 2 * SERVER_QUOTA)),
                "attachmentMaxFileSizeBytes");
        assertThat(owner.browser().get(path).jsonMap()).containsEntry("version", 2)
                .containsEntry("attachmentMaxFileSizeBytes", (int) (2 * SERVER_FILE));
    }

    /** PERSONAL 의 OWNER 도 바꾼다. 용량을 지금 쓰는 양보다 낮추는 것도 허용(새 업로드만 막힌다 — AC10). */
    @Test
    @Tag("AC7")
    void personalOwnersSetLimitsAndAQuotaBelowUsageIsAccepted() {
        RegisteredUser owner = api.register("wslimitpersonal");
        String path = "/api/v1/workspaces/" + owner.personalWorkspaceId();
        long version = ((Number) owner.browser().get(path).json("$.version")).longValue();
        String projectId = com.taskflow.support.api.ProjectWorld.createProject(owner,
                owner.personalWorkspaceId().toString(), "용량 시험");
        String taskId = com.taskflow.support.api.TaskApi.createTask(owner, projectId, "첨부");
        byte[] twoMib = new byte[(int) (2 * MIB)];
        java.util.Arrays.fill(twoMib, (byte) 'a');
        com.taskflow.support.api.AttachmentApi.uploadToTask(owner, taskId, "big.txt", twoMib);

        ApiResponse lowered = owner.browser().patch(path, limits(version, 5 * MIB, MIB)).expectStatus(200);
        assertThat(lowered.jsonMap()).containsEntry("type", "PERSONAL").containsEntry("attachmentQuotaBytes", (int) MIB)
                .containsEntry("attachmentMaxFileSizeBytes", (int) (5 * MIB));
    }

    private static void assertLimitExceeded(ApiResponse response, String field) {
        response.expectProblem(422, "LIMIT_EXCEEDED");
        List<Map<String, Object>> errors = response.json("$.fieldErrors");
        assertThat(errors).as(response.body()).singleElement().satisfies(error -> {
            assertThat(error.get("field")).isEqualTo(field);
            assertThat(error.get("code")).isEqualTo("OUT_OF_RANGE");
        });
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
