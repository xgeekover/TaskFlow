package com.taskflow.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P2-T04 보안 검토 — 워크스페이스 구성원 관리의 교차 테넌트 IDOR(결함 없음을 증명하는 부정 테스트, D-010·D-013).
 *
 * <p>다른 사용자의 TEAM 워크스페이스 ID 를 알아도 비구성원은 구성원 목록 조회·추가·역할 변경 어느 것도 할 수 없다 — 모두
 * <b>404 {@code RESOURCE_NOT_FOUND}</b>(403·422 가 아니라 존재를 숨긴다). 그리고 그 404 본문이 아예 없는 임의 UUID 워크스페이스의
 * 404 와 같아(존재 오라클 없음), 구성원 목록을 통해 구성원 이메일이 새지 않으며, 대상 워크스페이스의 멤버십은 그대로다.
 *
 * <p>이 부정 테스트들은 가드가 살아 있으면 통과한다. 가드를 부숴 빨간불을 본 결과는 보고서에 기록했다(프로덕션 코드는 되돌림).
 */
class WorkspaceMemberIdorTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
    }

    @Test
    void aNonMemberCannotReadAddOrChangeMembersOfAnotherUsersWorkspace() {
        RegisteredUser owner = api.register("idor-owner");
        String team = owner.browser().post("/api/v1/workspaces", Map.of("name", "격리 팀")).expectStatus(201).json("$.id");
        RegisteredUser outsider = api.register("idor-outsider");
        RegisteredUser victim = api.register("idor-victim"); // 추가 시도 대상(가입은 돼 있으나 이 팀 구성원 아님)
        String missing = UUID.randomUUID().toString(); // 존재하지 않는 워크스페이스

        // 구성원 목록: 비구성원은 404 이고, 존재하지 않는 워크스페이스의 404 와 본문이 같다(존재 오라클·이메일 노출 없음).
        ApiResponse forbidden = outsider.browser().get("/api/v1/workspaces/" + team + "/members")
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        ApiResponse absent = outsider.browser().get("/api/v1/workspaces/" + missing + "/members")
                .expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(forbidden.problemWithoutTraceAndInstance()).isEqualTo(absent.problemWithoutTraceAndInstance());
        assertThat(forbidden.body()).doesNotContain(owner.email());

        // 구성원 추가: 비구성원은 404(PERSONAL 422·권한 403 보다 먼저 존재를 숨긴다).
        outsider.browser().post("/api/v1/workspaces/" + team + "/members",
                Map.of("email", victim.email(), "role", "MEMBER")).expectProblem(404, "RESOURCE_NOT_FOUND");

        // 역할 변경: 비구성원은 소유자 대상이든(실재) 404.
        outsider.browser().patch("/api/v1/workspaces/" + team + "/members/" + owner.id(),
                Map.of("role", "MEMBER", "version", 0)).expectProblem(404, "RESOURCE_NOT_FOUND");

        // 대상 워크스페이스의 멤버십은 하나도 바뀌지 않았다(소유자 1명 그대로).
        long members = jdbc.sql("SELECT COUNT(*) FROM workspace_members WHERE workspace_id = :ws")
                .param("ws", UUID.fromString(team)).query(Long.class).single();
        assertThat(members).isEqualTo(1);
        assertThat(owner.browser().get("/api/v1/workspaces/" + team).<Integer>json("$.memberCount")).isEqualTo(1);
    }
}
