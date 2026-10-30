package com.taskflow.project;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.EventProbe;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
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
 * 가입 연쇄 완성 (D-053, AC-001, FR-001·FR-141·FR-328, overview §4.4 T1): {@code UserRegistered} → PERSONAL 워크스페이스 →
 * {@code WorkspaceCreated} → 기본 프로젝트("내 할 일"/"My Tasks", 소유자 = 명시적 MANAGER) → {@code ProjectCreated} → 기본 상태 4종.
 * 한 트랜잭션이라 어느 단계든 실패하면 아무것도 남지 않는다.
 */
class SignUpChainIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    EventProbe eventProbe;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    @Test
    @Tag("AC-001")
    void signUpCreatesTheDefaultProjectWithFourStatusesInKorean() {
        RegisteredUser user = api.register("chain-ko", "ko");

        List<Map<String, Object>> projects = user.browser()
                .get("/api/v1/projects?workspaceId=" + user.personalWorkspaceId()).expectStatus(200).json("$.items");
        assertThat(projects).singleElement().satisfies(project -> {
            assertThat(project).containsEntry("name", "내 할 일").containsEntry("status", "ACTIVE")
                    .containsEntry("ownerId", user.id().toString()).containsEntry("myRole", "MANAGER")
                    .containsEntry("memberCount", 1).containsEntry("archived", false).containsEntry("version", 0)
                    .containsEntry("teamId", null).containsEntry("team", null);
            assertThat(project.get("workspace")).isEqualTo(Map.of("id", user.personalWorkspaceId().toString(),
                    "name", "개인 워크스페이스", "type", "PERSONAL"));
            assertThat(project.get("owner")).isEqualTo(Map.of("id", user.id().toString(),
                    "displayName", user.displayName()));
        });
        String projectId = (String) projects.getFirst().get("id");

        List<Map<String, Object>> members = user.browser().get("/api/v1/projects/" + projectId + "/members")
                .expectStatus(200).json("$.items");
        assertThat(members).singleElement().satisfies(member -> assertThat(member)
                .containsEntry("userId", user.id().toString()).containsEntry("role", "MANAGER"));

        List<Map<String, Object>> statuses = user.browser()
                .get("/api/v1/projects/" + projectId + "/workflow-statuses").expectStatus(200).json("$.items");
        assertThat(statuses).extracting(status -> status.get("category"))
                .containsExactly("NOT_STARTED", "IN_PROGRESS", "DONE", "CANCELLED");
        assertThat(statuses).extracting(status -> status.get("nameKo")).containsExactly("할 일", "진행 중", "완료", "취소");
        assertThat(statuses).extracting(status -> status.get("nameEn"))
                .containsExactly("To Do", "In Progress", "Done", "Cancelled");
        assertThat(statuses).extracting(status -> status.get("position")).containsExactly(0, 1, 2, 3);
        assertThat(statuses).extracting(status -> status.get("isDefault")).containsExactly(true, false, false, false);

        // 프로젝트 설정 행(1:1, enforce_transitions = false — D-015)
        Map<String, Object> settings = jdbc.sql("SELECT enforce_transitions, version FROM project_settings WHERE project_id = :p")
                .param("p", UUID.fromString(projectId)).query().singleRow();
        assertThat(settings.get("enforce_transitions")).isEqualTo(false);
        assertThat(((Number) settings.get("version")).longValue()).isZero();
    }

    @Test
    @Tag("AC-001")
    void theDefaultProjectIsNamedInTheSignUpLanguage() {
        RegisteredUser user = api.register("chain-en", "en");
        List<String> names = user.browser().get("/api/v1/projects?workspaceId=" + user.personalWorkspaceId())
                .expectStatus(200).json("$.items[*].name");
        assertThat(names).containsExactly("My Tasks");
    }

    /**
     * AC-001 "가입이 실패하면 사용자·워크스페이스·프로젝트 어느 것도 남지 않는다" — 연쇄의 마지막 단계(기본 상태 INSERT)를 이 테스트의
     * 이메일에만 반응하는 DB 트리거로 실패시키면 500 이고, 사용자·PERSONAL 워크스페이스·기본 프로젝트·멤버십·설정 모두 롤백된다.
     */
    @Test
    @Tag("AC-001")
    void signUpIsAtomicWhenTheStatusSeedingStepFails() {
        String email = TestApi.uniqueEmail("chain-atomic");
        String trigger = "trg_test_" + Long.toHexString(System.nanoTime());
        jdbc.sql("CREATE TRIGGER " + trigger + " BEFORE INSERT ON workflow_statuses FOR EACH ROW BEGIN "
                + "IF NEW.project_id IN (SELECT p.id FROM projects p JOIN users u ON u.id = p.owner_id "
                + "WHERE u.email = '" + email + "') THEN "
                + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'seed-canary'; END IF; END").update();
        try {
            ApiResponse failed = api.anonymous().post("/api/v1/auth/register", Map.of("email", email,
                    "password", "Passw0rd!chain", "displayName", "연쇄 원자성")).expectProblem(500, "INTERNAL_ERROR");
            assertThat(failed.body()).doesNotContain("seed-canary").doesNotContain("workflow_statuses");
            assertThat(failed.setCookieHeaders()).noneMatch(cookie -> cookie.startsWith(Client.SESSION_COOKIE + "=")
                    && !cookie.startsWith(Client.SESSION_COOKIE + "=;"));
        } finally {
            jdbc.sql("DROP TRIGGER IF EXISTS " + trigger).update();
        }
        assertThat(jdbc.sql("SELECT COUNT(*) FROM users WHERE email = :email").param("email", email)
                .query(Long.class).single()).as("사용자 롤백").isZero();
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM projects p WHERE p.owner_id NOT IN (SELECT id FROM users)
                """).query(Long.class).single()).as("고아 프로젝트 없음").isZero();
        // 트리거를 지운 뒤에는 같은 이메일로 가입된다 — 실패가 아무것도 남기지 않았다
        api.anonymous().post("/api/v1/auth/register", Map.of("email", email, "password", "Passw0rd!chain",
                "displayName", "연쇄 원자성")).expectStatus(201);
    }

    /** 연쇄의 프로젝트 단계도 가입 요청의 스레드·트랜잭션에서 동기로 실행된다(AR-11 의 실행 의미). */
    @Test
    void theProjectStepRunsSynchronouslyInsideTheSignUpTransaction() {
        RegisteredUser user = api.register("chain-sync");
        UUID projectId = jdbc.sql("SELECT id FROM projects WHERE workspace_id = :ws")
                .param("ws", user.personalWorkspaceId()).query(UUID.class).single();
        EventProbe.Observation observation = eventProbe.observedProjectCreation(projectId);
        assertThat(observation).isNotNull();
        assertThat(observation.threadName()).isEqualTo(Thread.currentThread().getName());
        assertThat(observation.transactionActive()).isTrue();
    }

    /** TEAM 워크스페이스를 만들면 기본 프로젝트가 생기지 않는다(PERSONAL 에만 반응). */
    @Test
    void teamWorkspacesStartWithoutProjects() {
        RegisteredUser user = api.register("chain-team");
        String team = user.browser().post("/api/v1/workspaces", Map.of("name", "빈 팀")).expectStatus(201).json("$.id");
        assertThat(user.browser().get("/api/v1/projects?workspaceId=" + team).expectStatus(200)
                .<List<Object>>json("$.items")).isEmpty();
    }
}
