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

    private static void assertField(ApiResponse response, String field, String code) {
        response.expectProblem(400, "VALIDATION_FAILED");
        List<Map<String, Object>> errors = response.json("$.fieldErrors");
        assertThat(errors).as(response.body()).anySatisfy(error -> {
            assertThat(error.get("field")).isEqualTo(field);
            assertThat(error.get("code")).isEqualTo(code);
        });
    }
}
