package com.taskflow.security;

import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.identity.application.RateLimitRules;
import com.taskflow.identity.application.RateLimiter;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.IntegrationTestBoundaries;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P8-T20 2단계 — 영역 (a)·(j): 프로젝트 생성 한도(D-093 {@code project-create:user} 20회/1시간, P8-T02)를 비켜 가는 길이 있는가.
 *
 * <p>가설 1: 한도 키가 워크스페이스마다 따로라면 워크스페이스를 여러 개 가진 사용자는 워크스페이스 수 × 20 개를 만든다.
 * 반증: 키는 사용자 하나다 — 두 워크스페이스에 10개씩 만든 뒤에는 어느 워크스페이스(새로 만든 것 포함)에도 만들 수 없다(429).
 * 가설 2: 기본 프로젝트는 세지 않으므로(가입·워크스페이스 생성), 워크스페이스 생성(한도 없음 — 사용자당 100개 상한뿐)이 세지 않는
 * 프로젝트를 만드는 무한 경로다. 반증: 기본 프로젝트는 PERSONAL 워크스페이스(가입 때 하나 — 가입은 IP 당 한도)에만 생기고,
 * 팀 워크스페이스 생성은 프로젝트를 만들지 않는다 — 한도가 찬 뒤에도 프로젝트 수가 늘지 않는다.
 *
 * <p>이 컨텍스트의 리미터만 운영 기본 한도({@link RateLimitRules#defaults()})다 — 통합 테스트 기본 컨텍스트는 쓰기 한도를
 * 100,000 으로 올린다({@code IntegrationTest#TEST_WRITE_RATE_LIMIT}). 가입 2회(가입 IP 한도 10회/1시간 안).
 */
@Import({IntegrationTestBoundaries.class, Phase8Stage2WriteLimitSecurityTest.DefaultWriteLimits.class})
class Phase8Stage2WriteLimitSecurityTest extends IntegrationTest {

    private static final int PROJECT_CREATE_LIMIT = 20;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    @Test
    void theProjectCreateLimitIsOneBucketPerUserAcrossAllOfTheirWorkspaces() {
        RegisteredUser owner = api.register("p8s2-projects");
        String first = createWorkspace(owner, "p8s2 한도 A");
        String second = createWorkspace(owner, "p8s2 한도 B");
        for (int i = 0; i < PROJECT_CREATE_LIMIT / 2; i++) {
            createProject(owner, first, "A " + i);
            createProject(owner, second, "B " + i);
        }
        assertThat(countProjects(first)).isEqualTo(PROJECT_CREATE_LIMIT / 2);
        assertThat(countProjects(second)).isEqualTo(PROJECT_CREATE_LIMIT / 2);

        // 두 워크스페이스 어느 쪽도 아직 20 개가 아니지만 사용자의 창은 찼다
        assertLimited(createProjectRaw(owner, first, "A 11번째"));
        assertLimited(createProjectRaw(owner, second, "B 11번째"));

        // 새 워크스페이스(워크스페이스 생성에는 한도가 없다)에서도 같은 창이다
        String third = createWorkspace(owner, "p8s2 한도 C");
        assertLimited(createProjectRaw(owner, third, "C 첫째"));

        assertThat(countProjects(first)).isEqualTo(PROJECT_CREATE_LIMIT / 2);
        assertThat(countProjects(second)).isEqualTo(PROJECT_CREATE_LIMIT / 2);
        assertThat(countProjects(third)).isZero();
    }

    @Test
    void creatingTeamWorkspacesAddsNoUncountedProjectsAfterTheLimitIsFull() {
        RegisteredUser owner = api.register("p8s2-workspaces");
        String filler = createWorkspace(owner, "p8s2 채움");
        for (int i = 0; i < PROJECT_CREATE_LIMIT; i++) {
            createProject(owner, filler, "채움 " + i);
        }
        assertLimited(createProjectRaw(owner, filler, "21번째"));

        // 한도가 찬 사용자가 팀 워크스페이스를 계속 만들어도 프로젝트는 하나도 생기지 않는다(기본 프로젝트는 PERSONAL 에만)
        for (int i = 0; i < 3; i++) {
            String workspace = createWorkspace(owner, "p8s2 빈 워크스페이스 " + i);
            assertThat(countProjects(workspace)).as("팀 워크스페이스 %d 의 프로젝트 수", i).isZero();
        }
        assertThat(countProjects(filler)).isEqualTo(PROJECT_CREATE_LIMIT);
    }

    private static ApiResponse createProjectRaw(RegisteredUser actor, String workspaceId, String name) {
        return actor.browser().post("/api/v1/projects", Map.of("workspaceId", workspaceId, "name", name));
    }

    private static void assertLimited(ApiResponse response) {
        response.expectProblem(429, "RATE_LIMITED");
        assertThat(Long.parseLong(response.header("Retry-After"))).isBetween(1L, 3600L);
    }

    private long countProjects(String workspaceId) {
        return jdbc.sql("SELECT COUNT(*) FROM projects WHERE workspace_id = ?")
                .param(UUID.fromString(workspaceId))
                .query(Long.class)
                .single();
    }

    /** 이 컨텍스트의 리미터 — 운영 기본 한도, 실제 시계(1시간 창 안에서 끝난다). */
    @TestConfiguration(proxyBeanMethods = false)
    static class DefaultWriteLimits {

        @Bean
        @Primary
        RateLimiter phase8Stage2DefaultLimitsRateLimiter() {
            return new RateLimiter(Clock.systemUTC(), RateLimitRules.defaults());
        }
    }
}
