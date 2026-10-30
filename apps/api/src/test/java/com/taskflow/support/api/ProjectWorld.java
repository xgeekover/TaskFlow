package com.taskflow.support.api;

import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 수용 기준 공통 기준 데이터(acceptance-criteria §0)를 <b>실제 API 로</b> 만든다 — 테스트마다 새 사용자·워크스페이스(DI-1, 롤백 없음).
 *
 * <ul>
 *   <li>{@code W1}: TEAM. {@code owner1}=OWNER, {@code admin1}=ADMIN, {@code manager1}·{@code pmember1}·{@code viewer1}·
 *       {@code wsmember2}=MEMBER</li>
 *   <li>{@code W2}: TEAM. {@code outsider}=OWNER(W1 비구성원)</li>
 *   <li>{@code P1}: W1 의 프로젝트, manager1 이 만들었다(소유자 + 명시적 MANAGER). pmember1=MEMBER, viewer1=VIEWER. wsmember2·
 *       owner1·admin1 은 구성원 행 없음(owner1·admin1 은 암묵적 MANAGER)</li>
 * </ul>
 */
public record ProjectWorld(RegisteredUser owner1, RegisteredUser admin1, RegisteredUser manager1,
        RegisteredUser pmember1, RegisteredUser viewer1, RegisteredUser wsmember2, RegisteredUser outsider, String w1,
        String w2, String p1) {

    public static ProjectWorld create(TestApi api, String tag) {
        RegisteredUser owner1 = api.register(tag + "-owner1", "ko", tag + " 소유자");
        RegisteredUser admin1 = api.register(tag + "-admin1", "ko", tag + " 관리자");
        RegisteredUser manager1 = api.register(tag + "-manager1", "ko", tag + " 매니저");
        RegisteredUser pmember1 = api.register(tag + "-pmember1", "ko", tag + " 멤버");
        RegisteredUser viewer1 = api.register(tag + "-viewer1", "ko", tag + " 뷰어");
        RegisteredUser wsmember2 = api.register(tag + "-wsmember2", "ko", tag + " 워크스페이스멤버");
        RegisteredUser outsider = api.register(tag + "-outsider", "ko", tag + " 외부인");
        String w1 = createWorkspace(owner1, tag + " W1");
        addWorkspaceMember(owner1, w1, admin1, "ADMIN");
        for (RegisteredUser member : List.of(manager1, pmember1, viewer1, wsmember2)) {
            addWorkspaceMember(owner1, w1, member, "MEMBER");
        }
        String w2 = createWorkspace(outsider, tag + " W2");
        String p1 = createProject(manager1, w1, tag + " P1");
        addProjectMember(manager1, p1, pmember1, "MEMBER");
        addProjectMember(manager1, p1, viewer1, "VIEWER");
        return new ProjectWorld(owner1, admin1, manager1, pmember1, viewer1, wsmember2, outsider, w1, w2, p1);
    }

    public UUID w1Id() {
        return UUID.fromString(w1);
    }

    public UUID p1Id() {
        return UUID.fromString(p1);
    }

    // ── 공용 API 단계 ──────────────────────────────────────────────────────────────

    /** TEAM 워크스페이스를 만들고 ID 를 돌려준다(만든 사람 OWNER). */
    public static String createWorkspace(RegisteredUser owner, String name) {
        return owner.browser().post("/api/v1/workspaces", Map.of("name", name)).expectStatus(201).json("$.id");
    }

    public static void addWorkspaceMember(RegisteredUser actor, String workspaceId, RegisteredUser member,
            String role) {
        actor.browser().post("/api/v1/workspaces/" + workspaceId + "/members",
                Map.of("email", member.email(), "role", role)).expectStatus(201);
    }

    /** 이름만으로 프로젝트를 만들고 ID 를 돌려준다. */
    public static String createProject(RegisteredUser actor, String workspaceId, String name) {
        return createProject(actor, workspaceId, name, Map.of()).json("$.id");
    }

    /** 추가 필드를 함께 보내 프로젝트를 만든다(201 단언). */
    public static ApiResponse createProject(RegisteredUser actor, String workspaceId, String name,
            Map<String, Object> extra) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("workspaceId", workspaceId);
        body.put("name", name);
        body.putAll(extra);
        return actor.browser().post("/api/v1/projects", body).expectStatus(201);
    }

    public static void addProjectMember(RegisteredUser actor, String projectId, RegisteredUser member, String role) {
        actor.browser().post("/api/v1/projects/" + projectId + "/members",
                Map.of("userId", member.id().toString(), "role", role)).expectStatus(201);
    }

    /** 팀을 만들고 ID 를 돌려준다(OWNER·ADMIN). */
    public static String createTeam(RegisteredUser actor, String workspaceId, String name) {
        return actor.browser().post("/api/v1/workspaces/" + workspaceId + "/teams", Map.of("name", name))
                .expectStatus(201).json("$.id");
    }

    public static void addTeamMember(RegisteredUser actor, String teamId, RegisteredUser member) {
        actor.browser().post("/api/v1/teams/" + teamId + "/members", Map.of("userId", member.id().toString()))
                .expectStatus(201);
    }

    /** 프로젝트의 현재 {@code version}. */
    public static long projectVersion(RegisteredUser viewer, String projectId) {
        return ((Number) viewer.browser().get("/api/v1/projects/" + projectId).expectStatus(200).json("$.version"))
                .longValue();
    }

    /** 프로젝트 구성원 행의 현재 {@code version}. */
    public static long memberVersion(RegisteredUser viewer, String projectId, UUID userId) {
        List<Map<String, Object>> items = viewer.browser().get("/api/v1/projects/" + projectId + "/members")
                .expectStatus(200).json("$.items");
        return items.stream().filter(item -> item.get("userId").equals(userId.toString())).findFirst()
                .map(item -> ((Number) item.get("version")).longValue())
                .orElseThrow(() -> new AssertionError("구성원이 아니다: " + userId));
    }
}
