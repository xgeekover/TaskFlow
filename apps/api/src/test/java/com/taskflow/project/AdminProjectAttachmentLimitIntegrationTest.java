package com.taskflow.project;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static com.taskflow.support.api.ProjectWorld.projectVersion;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.SystemAdmins;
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
 * 시스템 관리 — 프로젝트 첨부 파일 상한 (계약 {@code updateAdminProjectAttachmentLimit}, D-148 AC8) 과 워크스페이스 파일 상한을 프로젝트 값 아래로
 * 낮추는 수정의 거부(F4). 서버 값은 테스트 기본값 20MB(파일)·2 GiB(용량).
 */
@Tag("AC8")
class AdminProjectAttachmentLimitIntegrationTest extends IntegrationTest {

    private static final long MIB = 1_048_576L;
    private static final long SERVER_FILE = 20 * MIB;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;
    private Client admin;
    private RegisteredUser owner;
    private String workspaceId;
    private String projectId;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
        admin = SystemAdmins.signIn(api).user().browser();
        owner = api.register("limitowner");
        workspaceId = createWorkspace(owner, "한도 팀 " + UUID.randomUUID().toString().substring(0, 8));
        projectId = createProject(owner, workspaceId, "한도 프로젝트");
    }

    private static String path(String project) {
        return "/api/v1/admin/projects/" + project + "/attachment-limits";
    }

    private static Map<String, Object> body(long version, Long maxFileSizeBytes) {
        Map<String, Object> body = new HashMap<>();
        body.put("version", version);
        body.put("maxFileSizeBytes", maxFileSizeBytes);
        return body;
    }

    private long version() {
        return projectVersion(owner, projectId);
    }

    private ApiResponse patchWorkspace(Map<String, Object> changes) {
        long version = ((Number) owner.browser().get("/api/v1/workspaces/" + workspaceId).json("$.version")).longValue();
        Map<String, Object> body = new HashMap<>(changes);
        body.put("version", version);
        return owner.browser().patch("/api/v1/workspaces/" + workspaceId, body);
    }

    private List<Map<String, Object>> auditRows(String project) {
        return jdbc.sql("""
                SELECT actor_id, workspace_id, project_id, target_type, target_id,
                       JSON_VALUE(details, '$.previousMaxFileSizeBytes') AS previous_value,
                       JSON_VALUE(details, '$.newMaxFileSizeBytes') AS new_value
                  FROM audit_logs WHERE event_type = 'PROJECT_ATTACHMENT_LIMIT_CHANGED' AND project_id = :projectId
                 ORDER BY created_at, id
                """).param("projectId", UUID.fromString(project))
                .query((rs, n) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("actorId", JdbcValues.getUuid(rs, "actor_id"));
                    row.put("workspaceId", JdbcValues.getUuid(rs, "workspace_id"));
                    row.put("projectId", JdbcValues.getUuid(rs, "project_id"));
                    row.put("targetType", rs.getString("target_type"));
                    row.put("targetId", JdbcValues.getUuid(rs, "target_id"));
                    row.put("previous", rs.getString("previous_value"));
                    row.put("new", rs.getString("new_value"));
                    return row;
                }).list();
    }

    private static void assertLimitExceeded(ApiResponse response, String field) {
        response.expectProblem(422, "LIMIT_EXCEEDED");
        List<Map<String, Object>> errors = response.json("$.fieldErrors");
        assertThat(errors).as(response.body()).singleElement().satisfies(error -> {
            assertThat(error.get("field")).isEqualTo(field);
            assertThat(error.get("code")).isEqualTo("OUT_OF_RANGE");
        });
    }

    @Test
    void anAdministratorWhoIsNotAMemberSetsTheOverrideAndItIsAudited() {
        long before = version();
        ApiResponse set = admin.put(path(projectId), body(before, 5 * MIB)).expectStatus(200);

        assertThat(set.jsonMap()).containsEntry("id", projectId).containsEntry("version", (int) before + 1)
                .containsEntry("attachmentMaxFileSizeBytes", (int) (5 * MIB))
                .containsEntry("workspaceAttachmentMaxFileSizeBytes", (int) SERVER_FILE)
                .containsEntry("effectiveAttachmentMaxFileSizeBytes", (int) (5 * MIB));
        assertThat(version()).as("프로젝트 version 이 올라 구성원의 낡은 폼은 409").isEqualTo(before + 1);
        // 관리자라고 일반 API 접근이 넓어지지 않는다
        admin.get("/api/v1/projects/" + projectId).expectProblem(404, "RESOURCE_NOT_FOUND");

        List<Map<String, Object>> rows = auditRows(projectId);
        UUID adminId = UUID.fromString(admin.get("/api/v1/auth/me").json("$.id"));
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row).containsEntry("actorId", adminId).containsEntry("workspaceId", UUID.fromString(workspaceId))
                    .containsEntry("projectId", UUID.fromString(projectId)).containsEntry("targetType", "PROJECT")
                    .containsEntry("targetId", UUID.fromString(projectId)).containsEntry("previous", null)
                    .containsEntry("new", String.valueOf(5 * MIB));
        });

        // 같은 값 → 변경 없이 200(version 유지, 감사 없음)
        ApiResponse unchanged = admin.put(path(projectId), body(before + 1, 5 * MIB)).expectStatus(200);
        assertThat(unchanged.jsonMap()).containsEntry("version", (int) before + 1);
        // 지움 → 200, 유효 값은 워크스페이스(서버) 값, 감사에 이전 값만
        ApiResponse cleared = admin.put(path(projectId), body(before + 1, null)).expectStatus(200);
        assertThat(cleared.jsonMap()).containsEntry("attachmentMaxFileSizeBytes", null)
                .containsEntry("effectiveAttachmentMaxFileSizeBytes", (int) SERVER_FILE)
                .containsEntry("version", (int) before + 2);
        assertThat(auditRows(projectId)).hasSize(2).last().satisfies(row -> assertThat(row)
                .containsEntry("previous", String.valueOf(5 * MIB)).containsEntry("new", null));
    }

    @Test
    void nonAdministratorsGet404AndAnonymousOrCsrfLessRequestsAreRejectedFirst() {
        RegisteredUser manager = api.register("limitmanager");
        addWorkspaceMember(owner, workspaceId, manager, "MEMBER");
        addProjectMember(owner, projectId, manager, "MANAGER");
        long version = version();

        owner.browser().put(path(projectId), body(version, 5 * MIB)).expectProblem(404, "RESOURCE_NOT_FOUND");
        manager.browser().put(path(projectId), body(version, 5 * MIB)).expectProblem(404, "RESOURCE_NOT_FOUND");
        // 관리자가 아니면 본문 형식 400 보다도 404 가 먼저
        owner.browser().put(path(projectId), body(version, 1L)).expectProblem(404, "RESOURCE_NOT_FOUND");
        api.anonymous().put(path(projectId), body(version, 5 * MIB)).expectProblem(401, "AUTHENTICATION_REQUIRED");
        admin.withoutCsrfHeader().put(path(projectId), body(version, 5 * MIB)).expectProblem(403, "CSRF_INVALID");
        admin.put(path(UUID.randomUUID().toString()), body(0, 5 * MIB)).expectProblem(404, "RESOURCE_NOT_FOUND");

        assertThat(version()).isEqualTo(version);
        assertThat(auditRows(projectId)).isEmpty();
    }

    @Test
    void valuesAreCheckedAgainstTheWorkspaceLimitAfterTheVersion() {
        long version = version();
        // 정적 범위는 관리자에게 400
        admin.put(path(projectId), body(version, MIB + 1)).expectProblem(400, "VALIDATION_FAILED");
        Map<String, Object> missing = new HashMap<>(Map.of("version", version));
        admin.put(path(projectId), missing).expectProblem(400, "VALIDATION_FAILED");
        // 워크스페이스 값 null → 서버 값 초과 422, 서버 값과 같음 200
        assertLimitExceeded(admin.put(path(projectId), body(version, SERVER_FILE + MIB)), "maxFileSizeBytes");
        // 409 가 422 보다 먼저
        admin.put(path(projectId), body(version + 5, SERVER_FILE + MIB)).expectProblem(409, "VERSION_CONFLICT");
        admin.put(path(projectId), body(version, SERVER_FILE)).expectStatus(200);
        version++;
        admin.put(path(projectId), body(version, null)).expectStatus(200);
        version++;

        patchWorkspace(Map.of("attachmentMaxFileSizeBytes", 10 * MIB)).expectStatus(200);
        assertLimitExceeded(admin.put(path(projectId), body(version, 11 * MIB)), "maxFileSizeBytes");
        ApiResponse atWorkspace = admin.put(path(projectId), body(version, 10 * MIB)).expectStatus(200);
        assertThat(atWorkspace.jsonMap()).containsEntry("workspaceAttachmentMaxFileSizeBytes", (int) (10 * MIB))
                .containsEntry("effectiveAttachmentMaxFileSizeBytes", (int) (10 * MIB));
        assertThat(auditRows(projectId)).as("거부·같은 값은 감사 없음 — 바꾼 3번만").hasSize(3);
    }

    /**
     * 바꾸지 않은 값은 다시 판정하지 않는다(D-148 — 패스 1 결정 1): 워크스페이스 값을 넘는 프로젝트 값이 남아 있어도(서버 값을 낮춘 뒤의 재현 — SQL)
     * 같은 값을 다시 보내면 변경 없이 200 이고 version·감사가 그대로다. 다른 값으로 바꾸면 422.
     */
    @Test
    void anUnchangedStoredValueAboveTheWorkspaceLimitIsNotRecheckedButAChangeIs() {
        assertThat(jdbc.sql("UPDATE projects SET attachment_max_file_size_bytes = :value WHERE id = :id")
                .param("value", 2 * SERVER_FILE).param("id", UUID.fromString(projectId)).update()).isEqualTo(1);
        long version = version();

        ApiResponse unchanged = admin.put(path(projectId), body(version, 2 * SERVER_FILE)).expectStatus(200);
        assertThat(unchanged.jsonMap()).containsEntry("version", (int) version)
                .containsEntry("attachmentMaxFileSizeBytes", (int) (2 * SERVER_FILE))
                .containsEntry("effectiveAttachmentMaxFileSizeBytes", (int) SERVER_FILE);
        assertLimitExceeded(admin.put(path(projectId), body(version, 2 * SERVER_FILE - MIB)), "maxFileSizeBytes");
        assertThat(version()).isEqualTo(version);
        assertThat(auditRows(projectId)).isEmpty();
    }

    @Test
    void loweringTheWorkspaceLimitBelowAProjectOverrideIsRejectedEvenForArchivedProjects() {
        String archived = createProject(owner, workspaceId, "보관될 프로젝트");
        admin.put(path(projectId), body(version(), 6 * MIB)).expectStatus(200);
        admin.put(path(archived), body(projectVersion(owner, archived), 8 * MIB)).expectStatus(200);
        owner.browser().post("/api/v1/projects/" + archived + "/archive",
                Map.of("version", projectVersion(owner, archived))).expectStatus(200);
        Map<String, Object> before = owner.browser().get("/api/v1/workspaces/" + workspaceId).jsonMap();

        assertLimitExceeded(patchWorkspace(Map.of("attachmentMaxFileSizeBytes", 7 * MIB)), "attachmentMaxFileSizeBytes");
        assertLimitExceeded(patchWorkspace(Map.of("attachmentMaxFileSizeBytes", 7 * MIB, "name", "함께 바꿈")),
                "attachmentMaxFileSizeBytes");
        assertThat(owner.browser().get("/api/v1/workspaces/" + workspaceId).jsonMap()).as("아무것도 쓰지 않는다")
                .isEqualTo(before);

        patchWorkspace(Map.of("name", "이름만 바꿈")).expectStatus(200);
        assertThat(patchWorkspace(Map.of("attachmentMaxFileSizeBytes", 8 * MIB)).expectStatus(200).jsonMap())
                .as("가장 큰 프로젝트 값과 같게").containsEntry("attachmentMaxFileSizeBytes", (int) (8 * MIB));
        Map<String, Object> clear = new HashMap<>();
        clear.put("attachmentMaxFileSizeBytes", null);
        assertThat(patchWorkspace(clear).expectStatus(200).jsonMap()).as("지움(서버 값)은 늘 허용")
                .containsEntry("attachmentMaxFileSizeBytes", null);
    }
}
