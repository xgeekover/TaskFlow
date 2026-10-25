package com.taskflow.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.workspace.application.WorkspaceMemberService;
import com.taskflow.workspace.domain.WorkspaceRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 집합 불변식 "TEAM 워크스페이스 OWNER 최소 1명"의 경쟁 (D-013·D-042, ADR-011 §3.4·§8 write skew ①, NFR-044). 서로 다른 행을
 * 바꾸는 두 강등은 낙관적 잠금이 못 잡는다 — 워크스페이스 행 잠금이 둘을 직렬화한다. 매 라운드 끝에 OWNER 는 정확히 1명.
 */
class LastOwnerConcurrencyIntegrationTest extends IntegrationTest {

    private static final int ROUNDS = 5;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    WorkspaceMemberService members;

    @Autowired
    JdbcClient jdbc;

    private ExecutorService pool;
    private TestApi api;

    @BeforeEach
    void setUp() {
        pool = Executors.newFixedThreadPool(2);
        api = new TestApi(mockMvc);
    }

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    /** 고전적 write skew: 두 OWNER 가 동시에 <b>자기 자신</b>을 강등 — 각자 "OWNER 가 아직 2명"을 보면 둘 다 성공해 0명이 된다. */
    @Test
    void twoOwnersDemotingThemselvesConcurrentlyLeaveExactlyOneOwner() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Pair pair = twoOwners(round);
            List<String> outcomes = race(demote(pair.first(), pair.workspace(), pair.first(), 0),
                    demote(pair.second(), pair.workspace(), pair.second(), 1));
            assertThat(outcomes).as("라운드 %d", round).containsExactlyInAnyOrder("OK", "LAST_OWNER_REQUIRED");
            assertThat(owners(pair.workspace())).isEqualTo(1);
        }
    }

    /** 서로를 강등 — 먼저 잠금을 얻은 쪽이 이기고, 진 쪽은 이미 MEMBER 라 잠금 뒤 재확인에서 403(권한을 잃었다). */
    @Test
    void twoOwnersDemotingEachOtherConcurrentlyLeaveExactlyOneOwner() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Pair pair = twoOwners(round);
            List<String> outcomes = race(demote(pair.first(), pair.workspace(), pair.second(), 1),
                    demote(pair.second(), pair.workspace(), pair.first(), 0));
            assertThat(outcomes).as("라운드 %d", round).containsExactlyInAnyOrder("OK", "ACCESS_DENIED");
            assertThat(owners(pair.workspace())).isEqualTo(1);
        }
    }

    private record Pair(UUID workspace, UUID first, UUID second) {
    }

    /** OWNER 둘(first: version 0, second: 역할 변경을 한 번 거쳐 version 1)인 TEAM 워크스페이스. */
    private Pair twoOwners(int round) {
        RegisteredUser first = api.register("owner-a");
        RegisteredUser second = api.register("owner-b");
        UUID workspace = UUID.fromString(first.browser().post("/api/v1/workspaces", Map.of("name", "경쟁 " + round))
                .expectStatus(201).json("$.id"));
        first.browser().post("/api/v1/workspaces/" + workspace + "/members",
                Map.of("email", second.email(), "role", "ADMIN")).expectStatus(201);
        first.browser().patch("/api/v1/workspaces/" + workspace + "/members/" + second.id(),
                Map.of("role", "OWNER", "version", 0)).expectStatus(200);
        return new Pair(workspace, first.id(), second.id());
    }

    private List<String> race(Callable<String> one, Callable<String> other) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        List<Future<String>> futures = new ArrayList<>();
        for (Callable<String> task : List.of(one, other)) {
            futures.add(pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return task.call();
            }));
        }
        List<String> outcomes = new ArrayList<>();
        for (Future<String> future : futures) {
            outcomes.add(future.get(30, TimeUnit.SECONDS));
        }
        return outcomes;
    }

    private Callable<String> demote(UUID actor, UUID workspace, UUID target, long version) {
        return () -> {
            try {
                members.changeRole(actor, workspace, target, WorkspaceRole.MEMBER, version, RequestOrigin.none());
                return "OK";
            } catch (DomainException e) {
                return e.errorCode().name();
            }
        };
    }

    private long owners(UUID workspace) {
        return jdbc.sql("SELECT COUNT(*) FROM workspace_members WHERE workspace_id = :ws AND role = 'OWNER'")
                .param("ws", workspace).query(Long.class).single();
    }
}
