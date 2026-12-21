package com.taskflow.project;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static com.taskflow.support.api.ProjectWorld.projectVersion;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.SystemAdmins;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 시스템 관리 — 모든 프로젝트 목록 (계약 {@code listAdminProjects}, D-147, AC6 의 성공 쪽). 관리자는 구성원이 아닌 TEAM 워크스페이스·남의
 * PERSONAL 워크스페이스·보관된 프로젝트까지 본다. 관리자가 아닌 사용자·비로그인·CSRF 는 {@code security.SystemAdminAreaSecurityTest}.
 *
 * <p>DB 는 JVM 의 모든 테스트가 함께 쓰므로 목록에는 다른 테스트의 프로젝트도 있다 — 찾는 프로젝트는 페이지를 넘기며 찾는다(이름 앞의 {@code !}
 * 는 고정 순서에서 앞쪽에 오게 할 뿐이고 단언은 그것에 기대지 않는다).
 */
@Tag("AC6")
class AdminProjectIntegrationTest extends IntegrationTest {

    private static final int MAX_PAGES = 500;

    @Autowired
    MockMvc mockMvc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    @Test
    void anAdministratorSeesATeamProjectOfAWorkspaceTheAdministratorDoesNotBelongTo() {
        Client admin = SystemAdmins.signIn(api).user().browser();
        RegisteredUser owner = api.register("adminlistowner", "ko", "팀 주인 " + UUID.randomUUID().toString().substring(0, 8));
        String workspaceName = "!관리 목록 팀 " + UUID.randomUUID().toString().substring(0, 8);
        String workspaceId = createWorkspace(owner, workspaceName);
        String projectId = createProject(owner, workspaceId, "관리 대상 프로젝트");

        Map<String, Object> item = find(admin, projectId).orElseThrow(() -> new AssertionError("목록에 없음: " + projectId));

        assertThat(item).containsEntry("id", projectId).containsEntry("name", "관리 대상 프로젝트")
                .containsEntry("archived", false).containsEntry("archivedAt", null)
                .containsOnlyKeys("id", "name", "workspace", "owner", "archived", "archivedAt", "version",
                        "attachmentMaxFileSizeBytes", "workspaceAttachmentMaxFileSizeBytes",
                        "effectiveAttachmentMaxFileSizeBytes");
        // D-148: 설정이 없으면 설정값 null, 워크스페이스·유효 값은 서버 값(20MB)
        assertThat(item).containsEntry("attachmentMaxFileSizeBytes", null)
                .containsEntry("workspaceAttachmentMaxFileSizeBytes", 20 * 1_048_576)
                .containsEntry("effectiveAttachmentMaxFileSizeBytes", 20 * 1_048_576);
        assertThat(item.get("workspace")).isEqualTo(Map.of("id", workspaceId, "name", workspaceName, "type", "TEAM"));
        assertThat(item.get("owner")).as("소유자는 표시 이름만 — 이메일 없음")
                .isEqualTo(Map.of("id", owner.id().toString(), "displayName", owner.displayName()));

        // 관리자라고 일반 API 의 접근이 넓어지지 않는다 — 구성원이 아닌 워크스페이스의 프로젝트는 여전히 404
        admin.get("/api/v1/projects/" + projectId).expectProblem(404, "RESOURCE_NOT_FOUND");
        admin.get("/api/v1/projects?workspaceId=" + workspaceId).expectProblem(404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void personalWorkspaceProjectsAndArchivedProjectsAreListed() {
        Client admin = SystemAdmins.signIn(api).user().browser();
        RegisteredUser someone = api.register("adminlistpersonal");
        String personalProject = createProject(someone, someone.personalWorkspaceId().toString(), "!개인 프로젝트");
        String archived = createProject(someone, someone.personalWorkspaceId().toString(), "!보관할 프로젝트");
        someone.browser().post("/api/v1/projects/" + archived + "/archive",
                Map.of("version", projectVersion(someone, archived))).expectStatus(200);

        Map<String, Object> personal = find(admin, personalProject).orElseThrow();
        @SuppressWarnings("unchecked")
        Map<String, Object> personalWorkspace = (Map<String, Object>) personal.get("workspace");
        assertThat(personalWorkspace).containsEntry("id", someone.personalWorkspaceId().toString())
                .containsEntry("type", "PERSONAL");
        assertThat(personal.get("owner")).isEqualTo(Map.of("id", someone.id().toString(), "displayName", someone.displayName()));

        Map<String, Object> archivedItem = find(admin, archived).orElseThrow();
        assertThat(archivedItem).containsEntry("archived", true);
        assertThat(archivedItem.get("archivedAt")).isNotNull();
    }

    @Test
    void theOrderIsFixedByWorkspaceNameThenProjectNameThenId() {
        Client admin = SystemAdmins.signIn(api).user().browser();
        RegisteredUser owner = api.register("adminlistorder");
        String workspaceId = createWorkspace(owner, "!관리 순서 " + UUID.randomUUID().toString().substring(0, 8));
        String later = createProject(owner, workspaceId, "beta");
        String earlier = createProject(owner, workspaceId, "Alpha"); // 대소문자 무시 콜레이션 — Alpha < beta
        String sameNameFirst = createProject(owner, workspaceId, "Gamma");
        String sameNameSecond = createProject(owner, workspaceId, "Gamma");

        List<String> ids = scanUntil(admin, List.of(later, earlier, sameNameFirst, sameNameSecond));

        assertThat(ids.indexOf(earlier)).isLessThan(ids.indexOf(later));
        assertThat(ids.indexOf(later)).isLessThan(ids.indexOf(sameNameFirst));
        // 이름이 같으면 id(UUIDv7 — 만든 순서) 오름차순
        assertThat(ids.indexOf(sameNameFirst)).isLessThan(ids.indexOf(sameNameSecond));
        assertThat(sameNameFirst.compareTo(sameNameSecond)).isNegative();
        // 같은 워크스페이스의 프로젝트는 이어져 있다
        assertThat(ids.indexOf(sameNameSecond) - ids.indexOf(earlier)).isEqualTo(3);
    }

    @Test
    void pagingFollowsTheContract() {
        Client admin = SystemAdmins.signIn(api).user().browser();
        RegisteredUser someone = api.register("adminlistpaging");
        createProject(someone, someone.personalWorkspaceId().toString(), "!페이지 시험");
        ApiResponse first = admin.get("/api/v1/admin/projects?page=0&size=1").expectStatus(200);
        assertThat((Integer) first.json("$.page")).isZero();
        assertThat((Integer) first.json("$.size")).isEqualTo(1);
        assertThat(first.<List<?>>json("$.items")).hasSize(1);
        long total = ((Number) first.json("$.totalElements")).longValue();
        assertThat(total).isPositive();
        assertThat(((Number) first.json("$.totalPages")).longValue()).isEqualTo(total);

        ApiResponse defaults = admin.get("/api/v1/admin/projects").expectStatus(200);
        assertThat((Integer) defaults.json("$.size")).isEqualTo(20);

        ApiResponse beyond = admin.get("/api/v1/admin/projects?page=" + (total + 1) + "&size=1").expectStatus(200);
        assertThat(beyond.<List<?>>json("$.items")).isEmpty();

        admin.get("/api/v1/admin/projects?size=101").expectProblem(400, "VALIDATION_FAILED");
        admin.get("/api/v1/admin/projects?page=-1").expectProblem(400, "VALIDATION_FAILED");
        admin.get("/api/v1/admin/projects?page=abc").expectProblem(400, "VALIDATION_FAILED");
    }

    /** 그 프로젝트의 항목 — 페이지(100개)를 넘기며 찾는다. */
    private static Optional<Map<String, Object>> find(Client admin, String projectId) {
        for (int page = 0; page < MAX_PAGES; page++) {
            ApiResponse response = admin.get("/api/v1/admin/projects?size=100&page=" + page).expectStatus(200);
            List<Map<String, Object>> items = response.json("$.items");
            for (Map<String, Object> item : items) {
                if (projectId.equals(item.get("id"))) {
                    return Optional.of(item);
                }
            }
            if (page + 1 >= ((Number) response.json("$.totalPages")).intValue()) {
                break;
            }
        }
        return Optional.empty();
    }

    /** 목록 순서대로의 ID — 찾는 ID 가 모두 나올 때까지. */
    private static List<String> scanUntil(Client admin, List<String> wanted) {
        List<String> ids = new ArrayList<>();
        for (int page = 0; page < MAX_PAGES; page++) {
            ApiResponse response = admin.get("/api/v1/admin/projects?size=100&page=" + page).expectStatus(200);
            List<Map<String, Object>> items = response.json("$.items");
            items.forEach(item -> ids.add((String) item.get("id")));
            if (ids.containsAll(wanted) || page + 1 >= ((Number) response.json("$.totalPages")).intValue()) {
                break;
            }
        }
        assertThat(ids).containsAll(wanted);
        return ids;
    }
}
