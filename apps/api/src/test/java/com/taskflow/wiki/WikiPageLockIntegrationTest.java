package com.taskflow.wiki;

import static com.taskflow.support.api.WikiApi.create;
import static com.taskflow.support.api.WikiApi.createPage;
import static com.taskflow.support.api.WikiApi.move;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 위키 구조 변경 잠금 (ADR-013 §3.3, AC-358 — 동시 순환 경쟁). 별도 연결({@link Blocker})이 워크스페이스 행을 <b>공유</b> 잠금으로 쥔 동안 이동·생성은
 * 워크스페이스 행 배타 잠금({@code lockForUpdate})에서 기다린다({@link LockWaits} — 타이밍 운 없음). 공유 blocker 인 이유: 이동의 다른 문장(접근
 * 판정 읽기·INSERT 의 FK 검사)은 공유 잠금과 충돌하지 않으므로, 운영 코드에서 배타 잠금을 빼면 기다리지 않고 끝나 이 테스트가 실패한다(D-062 교훈).
 * 같은 blocker 아래 "A 를 B 의 자손 아래로"와 "B 를 A 의 자손 아래로"를 함께 기다리게 하면 놓았을 때 정확히 하나만 200, 다른 하나는 잠근 뒤 다시 읽은
 * 트리로 422 {@code WIKI_MOVE_INVALID} — 트리는 비순환이다. 이어서 배리어 경쟁.
 */
@Tag("TS-08")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WikiPageLockIntegrationTest extends IntegrationTest {

    private static final long RESPONSE_TIMEOUT_SECONDS = 90;
    private static final int RACE_ROUNDS = 20;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    private ProjectWorld world;
    private ExecutorService pool;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "wikilock");
    }

    @BeforeEach
    void startPool() {
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    @Test
    void creatingAPageWaitsForTheWorkspaceRow() throws Exception {
        ApiResponse response;
        try (Blocker blocker = Blocker.shareWorkspaceRow(dataSource, world.w1())) {
            Future<String> created = pool.submit(() -> createPage(world.wsmember2(), world.w1(), "잠금 생성"));
            LockWaits.awaitAtLeast(1, "페이지 생성이 워크스페이스 행 배타 잠금을 기다려야 한다(ADR-013 §3.3)");
            assertThat(created.isDone()).as("워크스페이스 행을 놓기 전에는 끝나지 않는다").isFalse();
            blocker.release();
            response = world.wsmember2().browser().get("/api/v1/wiki/pages/" + created.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS))
                    .expectStatus(200);
        }
        assertThat(response.<String>json("$.title")).isEqualTo("잠금 생성");
    }

    /**
     * W4 리뷰 R4 — 잠근 뒤 다시 하는 구성원 판정(생성): 생성이 워크스페이스 행 배타 잠금을 기다리는 동안 별도 연결이 그 사람의 구성원 행을 지우고
     * 커밋하면, 놓인 뒤 404 이고 무작위 워크스페이스 ID 와 같은 problem 이다. 페이지는 생기지 않는다. 가드 깨뜨려 보기: {@code WikiPageService#create}
     * 의 잠근 뒤 {@code requireMember} 를 빼면 201 이 되어 빨갛다(작업자 보고에 기록).
     */
    @Test
    void aWaitingCreateIsRejectedWhenTheMemberIsRemovedMeanwhile() throws Exception {
        RegisteredUser owner = world.owner1();
        RegisteredUser leaving = new TestApi(mockMvc).register("wikilock-leave-create");
        String w = ProjectWorld.createWorkspace(owner, "위키 잠금 탈퇴 생성");
        ProjectWorld.addWorkspaceMember(owner, w, leaving, "MEMBER");
        Map<String, Object> random = create(leaving, UUID.randomUUID().toString(), "무작위", null, null)
                .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();

        ApiResponse response;
        try (Blocker blocker = Blocker.shareWorkspaceRow(dataSource, w)) {
            Future<ApiResponse> created = pool.submit(() -> create(leaving, w, "탈퇴 중 생성", null, null));
            LockWaits.awaitAtLeast(1, "생성이 워크스페이스 행 배타 잠금을 기다려야 한다(첫 판정은 통과)");
            removeMembership(w, leaving);
            assertThat(created.isDone()).as("워크스페이스 행을 놓기 전에는 끝나지 않는다").isFalse();
            blocker.release();
            response = created.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        assertThat(response.expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance())
                .as("무작위 워크스페이스 ID 와 같은 404").isEqualTo(random);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM wiki_pages WHERE workspace_id = :w").param("w", UUID.fromString(w))
                .query(Integer.class).single()).as("페이지가 생기지 않았다").isZero();
    }

    /**
     * W4 리뷰 R4 — 잠근 뒤 다시 하는 구성원 판정(이동): 위와 같은 순서로 이동이 기다리는 동안 구성원 행이 지워지면 404 이고 무작위 페이지 ID 와
     * 같은 problem 이다. 페이지는 제자리. 가드 깨뜨려 보기: {@code WikiPageService#move} 의 잠근 뒤 {@code requireMemberOf} 를 빼면 200 이 되어
     * 빨갛다(작업자 보고에 기록).
     */
    @Test
    void aWaitingMoveIsRejectedWhenTheMemberIsRemovedMeanwhile() throws Exception {
        RegisteredUser owner = world.owner1();
        RegisteredUser leaving = new TestApi(mockMvc).register("wikilock-leave-move");
        String w = ProjectWorld.createWorkspace(owner, "위키 잠금 탈퇴 이동");
        ProjectWorld.addWorkspaceMember(owner, w, leaving, "MEMBER");
        String parent = createPage(owner, w, "새 부모");
        String page = createPage(owner, w, "옮길 페이지");
        Map<String, Object> random = move(leaving, UUID.randomUUID().toString(), null, null)
                .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();

        ApiResponse response;
        try (Blocker blocker = Blocker.shareWorkspaceRow(dataSource, w)) {
            Future<ApiResponse> moved = pool.submit(() -> move(leaving, page, parent, null));
            LockWaits.awaitAtLeast(1, "이동이 워크스페이스 행 배타 잠금을 기다려야 한다(첫 판정은 통과)");
            removeMembership(w, leaving);
            assertThat(moved.isDone()).as("워크스페이스 행을 놓기 전에는 끝나지 않는다").isFalse();
            blocker.release();
            response = moved.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        assertThat(response.expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance())
                .as("무작위 페이지 ID 와 같은 404").isEqualTo(random);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM wiki_pages WHERE id = :id AND parent_id IS NULL AND deleted_at IS NULL")
                .param("id", UUID.fromString(page)).query(Integer.class).single()).as("페이지는 루트에 그대로").isEqualTo(1);
    }

    /** AC-358: 두 이동이 함께 기다린 뒤 놓이면 하나만 200, 다른 하나는 최신 트리를 보고 422 — 트리는 비순환. */
    @Test
    @Tag("AC-358")
    void twoCrossingMovesWaitingForTheWorkspaceRowLetExactlyOneIn() throws Exception {
        String w = world.w1();
        RegisteredUser one = world.wsmember2();
        RegisteredUser other = world.admin1();
        String a = createPage(one, w, "대기 A");
        String a1 = createPage(one, w, "대기 A1", a, null);
        String b = createPage(one, w, "대기 B");
        String b1 = createPage(one, w, "대기 B1", b, null);

        List<ApiResponse> responses;
        try (Blocker blocker = Blocker.shareWorkspaceRow(dataSource, w)) {
            Future<ApiResponse> first = pool.submit(() -> move(one, a, b1, null));
            LockWaits.awaitAtLeast(1, "A → B1 이동이 워크스페이스 행을 기다려야 한다");
            Future<ApiResponse> second = pool.submit(() -> move(other, b, a1, null));
            LockWaits.awaitAtLeast(2, "B → A1 이동도 워크스페이스 행을 기다려야 한다");
            blocker.release();
            responses = List.of(first.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    second.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        }
        assertThat(responses).extracting(ApiResponse::status).containsExactlyInAnyOrder(200, 422);
        assertThat(responses).filteredOn(response -> response.status() == 422).singleElement()
                .satisfies(response -> assertThat(response.code()).isEqualTo("WIKI_MOVE_INVALID"));
        assertThat(acyclic(UUID.fromString(w))).isTrue();
    }

    /** AC-358: 같은 교차 이동을 배리어로 동시에 {@value #RACE_ROUNDS}회 — 매번 하나만 200·하나 422, 500 없음, 트리는 매회 비순환. */
    @Test
    @Tag("AC-358")
    void concurrentCrossingMovesNeverFormACycle() throws Exception {
        String w = ProjectWorld.createWorkspace(world.owner1(), "위키 경쟁");
        RegisteredUser owner = world.owner1();
        SoftAssertions softly = new SoftAssertions();
        for (int round = 0; round < RACE_ROUNDS; round++) {
            String a = createPage(owner, w, "경쟁 A " + round);
            String a1 = createPage(owner, w, "경쟁 A1 " + round, a, null);
            String b = createPage(owner, w, "경쟁 B " + round);
            String b1 = createPage(owner, w, "경쟁 B1 " + round, b, null);
            List<ApiResponse> responses = race(() -> move(owner, a, b1, null), () -> move(owner, b, a1, null));
            softly.assertThat(responses).extracting(ApiResponse::status).as("라운드 %d: %s", round,
                    responses.stream().map(ApiResponse::body).toList()).containsExactlyInAnyOrder(200, 422);
            responses.stream().filter(response -> response.status() == 422)
                    .forEach(loser -> softly.assertThat(loser.code()).isEqualTo("WIKI_MOVE_INVALID"));
            softly.assertThat(acyclic(UUID.fromString(w))).as("라운드 %d — 비순환", round).isTrue();
        }
        softly.assertAll();
    }

    private List<ApiResponse> race(Callable<ApiResponse> one, Callable<ApiResponse> other) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        List<Future<ApiResponse>> futures = new ArrayList<>();
        for (Callable<ApiResponse> request : List.of(one, other)) {
            futures.add(pool.submit(() -> {
                barrier.await(30, TimeUnit.SECONDS);
                return request.call();
            }));
        }
        List<ApiResponse> responses = new ArrayList<>();
        for (Future<ApiResponse> future : futures) {
            ApiResponse response = future.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertThat(response.status()).as("500 없음 — 본문: %s", response.body()).isLessThan(500);
            responses.add(response);
        }
        return responses;
    }

    /** 구성원 행을 별도 연결(자동 커밋)로 바로 지운다 — 구성원 제거 API 는 워크스페이스 행을 잠가 blocker 뒤에서 기다리므로 쓰지 않는다. */
    private void removeMembership(String workspaceId, RegisteredUser member) {
        int removed = jdbc.sql("DELETE FROM workspace_members WHERE workspace_id = :w AND user_id = :u")
                .param("w", UUID.fromString(workspaceId)).param("u", member.id()).update();
        assertThat(removed).as("지운 구성원 행").isEqualTo(1);
    }

    /** 살아 있는 페이지마다 부모를 따라 올라가 루트에 닿는가(페이지 수보다 많이 오르면 순환). */
    private boolean acyclic(UUID workspaceId) {
        Map<UUID, UUID> parentById = new HashMap<>();
        jdbc.sql("SELECT id, parent_id FROM wiki_pages WHERE workspace_id = :w").param("w", workspaceId)
                .query((rs, rowNum) -> parentById.put(rs.getObject("id", UUID.class), rs.getObject("parent_id", UUID.class)))
                .list();
        for (UUID start : parentById.keySet()) {
            int steps = 0;
            for (UUID current = start; current != null; current = parentById.get(current)) {
                if (++steps > parentById.size()) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 워크스페이스 행을 공유 잠금으로 쥔 별도 연결(READ COMMITTED). 닫으면 롤백한다(단언이 실패해도 요청들이 끝나게). */
    private static final class Blocker implements AutoCloseable {

        private final Connection connection;

        private Blocker(Connection connection) {
            this.connection = connection;
        }

        static Blocker shareWorkspaceRow(DataSource dataSource, String workspaceId) throws SQLException {
            Connection connection = dataSource.getConnection();
            connection.setAutoCommit(false);
            Blocker blocker = new Blocker(connection);
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT id FROM workspaces WHERE id = ? LOCK IN SHARE MODE")) {
                statement.setString(1, workspaceId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    assertThat(resultSet.next()).as("blocker 가 잠근 워크스페이스 행").isTrue();
                }
            } catch (SQLException | RuntimeException e) {
                blocker.close();
                throw e;
            }
            return blocker;
        }

        void release() throws SQLException {
            connection.commit();
        }

        @Override
        public void close() throws SQLException {
            try {
                connection.rollback();
            } finally {
                connection.close();
            }
        }
    }
}
