package com.taskflow.collaboration;

import static com.taskflow.support.api.CommentApi.createComment;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 최상위 댓글당 대댓글 500 — <b>삭제된 대댓글 포함</b>(L-13, AC-212, D-049 — 자리 표시로 {@code replies} 에 남으므로)과 그 경쟁(ADR-011 §3.4
 * — 잠그는 행 = 부모 댓글, README §4.1 "동시 요청이 경쟁해도 상한을 넘지 않는다"). 499 개까지는 SQL 픽스처(앱이 만들 수 있는 값만 — 상한
 * Given, DI-4 예외)로 채우고 500번째·501번째는 실제 API 로.
 *
 * <p>잠금은 결정적으로 잰다(D-059): 별도 연결({@link CommentRowLock})이 부모 행을 <b>공유</b> 잠금으로 쥔 동안 답글 둘이 그 행의
 * {@code FOR UPDATE} 를 기다리는지 본다 — 부모 잠금(가드)을 빼면 요청의 FK 검사(공유)는 기다리지 않아 대기가 보이지 않는다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CommentReplyLimitIntegrationTest extends IntegrationTest {

    private static final long RESPONSE_TIMEOUT_SECONDS = 90;
    private static final DateTimeFormatter DATETIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS");
    private static final int ROUNDS = 8;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    DataSource dataSource;

    @Autowired
    IdGenerator idGenerator;

    private ProjectWorld world;
    private ExecutorService pool;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "climit");
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterAll
    void stopPool() {
        pool.shutdownNow();
    }

    /**
     * AC-212: 대댓글 500(삭제되지 않은 499 + 삭제된 1)인 Cr 에 답글 → 422 {@code LIMIT_EXCEEDED}, 답글 없음 — 삭제된 것도 센다. 499 개인 Cs 에
     * 답글 → 201(500번째), 하나 더 → 422. 목록의 스레드는 {@code replyCount} 500 과 앞쪽 일부(미리보기 — D-080 응답 상한)만 싣고, 대댓글
     * 목록({@code listCommentReplies})이 삭제 자리 표시를 포함한 500건을 주며 마지막이 새 답글이다.
     */
    @Test
    @Tag("L-13")
    @Tag("AC-212")
    void aThreadTakesFiveHundredRepliesCountingDeletedOnes() {
        String task = task("AC-212");
        String cr = createComment(world.pmember1(), task, "Cr");
        insertReplies(task, cr, 500, 1); // 삭제되지 않은 499 + 삭제된 1
        String cs = createComment(world.pmember1(), task, "Cs");
        insertReplies(task, cs, 499, 0);

        ApiResponse full = CommentApi.createReply(world.pmember1(), task, cr, "501번째(삭제 포함)");
        full.expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(replyCount(cr)).isEqualTo(500);

        String fiveHundredth = CommentApi.reply(world.viewer1(), task, cs, "500번째");
        CommentApi.createReply(world.manager1(), task, cs, "501번째").expectProblem(422, "LIMIT_EXCEEDED");
        assertThat(replyCount(cs)).isEqualTo(500);

        Map<String, Object> thread = CommentApi.find(world.viewer1(), task, cs);
        assertThat(thread).containsEntry("replyCount", 500);
        assertThat(CommentApi.replyIds(thread)).as("목록은 미리보기만").hasSizeLessThan(500);
        assertThat(CommentApi.allReplies(world.viewer1(), cs)).hasSize(500).last()
                .satisfies(reply -> assertThat(reply).containsEntry("id", fiveHundredth));
        assertThat(CommentApi.find(world.viewer1(), task, cr)).containsEntry("replyCount", 500);
        assertThat(CommentApi.allReplies(world.viewer1(), cr)).hasSize(500)
                .filteredOn(reply -> Boolean.TRUE.equals(reply.get("deleted")))
                .singleElement().satisfies(reply -> assertThat(reply).containsEntry("body", null));
    }

    /**
     * 경쟁(결정적): 499 개인 부모를 별도 연결이 공유 잠금으로 쥔 동안 답글 둘을 보낸다 — 둘 다 부모 행 {@code FOR UPDATE} 를 기다리고(가드),
     * 놓으면 하나만 201·하나는 422, 대댓글은 정확히 500. 부모 잠금을 빼면 대기가 보이지 않아 이 테스트가 실패한다.
     */
    @Test
    @Tag("L-13")
    @Tag("NFR-044")
    void concurrentRepliesAtTheLimitWaitForTheParentRowAndOnlyOneGetsIn() throws Exception {
        String task = task("결정적 경쟁");
        String parent = createComment(world.pmember1(), task, "경쟁 부모");
        insertReplies(task, parent, 499, 3);
        List<ApiResponse> responses;
        try (CommentRowLock blocker = CommentRowLock.lock(dataSource, CommentRowLock.COMMENT_SHARE, parent)) {
            Future<ApiResponse> first = pool.submit(() -> CommentApi.createReply(world.viewer1(), task, parent, "경쟁 A"));
            LockWaits.awaitAtLeast(1, "답글이 부모 댓글 행의 배타 잠금을 기다려야 한다");
            Future<ApiResponse> second = pool.submit(() -> CommentApi.createReply(world.manager1(), task, parent, "경쟁 B"));
            LockWaits.awaitAtLeast(2, "두 번째 답글도 부모 행을 기다려야 한다");
            blocker.release();
            responses = List.of(first.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    second.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        }
        assertThat(responses).extracting(ApiResponse::status).containsExactlyInAnyOrder(201, 422);
        assertThat(responses).filteredOn(response -> response.status() == 422).singleElement()
                .satisfies(response -> assertThat(response.code()).isEqualTo("LIMIT_EXCEEDED"));
        assertThat(replyCount(parent)).isEqualTo(500);
    }

    /** 경쟁(배리어 {@value #ROUNDS}회): 499 개에서 동시 답글 둘 → 매회 201 하나·422 하나, 500 을 넘지 않는다(500 없음·교착 없음). */
    @Test
    @Tag("L-13")
    @Tag("NFR-044")
    void racingRepliesNeverExceedTheLimit() throws Exception {
        String task = task("배리어 경쟁");
        for (int round = 0; round < ROUNDS; round++) {
            String parent = createComment(world.pmember1(), task, "배리어 부모 " + round);
            insertReplies(task, parent, 499, round % 2);
            CyclicBarrier barrier = new CyclicBarrier(2);
            List<Future<ApiResponse>> racers = new ArrayList<>();
            for (var replier : List.of(world.viewer1(), world.manager1())) {
                racers.add(pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return CommentApi.createReply(replier, task, parent, "배리어 답글");
                }));
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<ApiResponse> racer : racers) {
                statuses.add(racer.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS).status());
            }
            assertThat(statuses).as("round %d", round).containsExactlyInAnyOrder(201, 422);
            assertThat(replyCount(parent)).as("round %d", round).isEqualTo(500);
        }
    }

    /**
     * 부모 삭제 ↔ 답글(결정적): 별도 연결이 부모 행을 배타 잠금하고 소프트 삭제한 채(미커밋) 답글을 보낸다 — 답글은 부모 행을 기다렸다가 삭제
     * 커밋 뒤 잠근 값으로 409 {@code COMMENT_DELETED}(삭제된 부모 아래 새 답글이 생기지 않는다). 잠그기 전 읽기로 판정하면 201 이 된다.
     */
    @Test
    @Tag("TS-11")
    void aReplyRacingTheParentsDeletionSeesTheDeletion() throws Exception {
        String task = task("삭제 경쟁");
        String parent = createComment(world.pmember1(), task, "곧 삭제될 부모");
        Future<ApiResponse> reply;
        try (CommentRowLock blocker = CommentRowLock.lock(dataSource, CommentRowLock.COMMENT_EXCLUSIVE, parent)) {
            blocker.execute("""
                    UPDATE task_comments SET body = NULL, deleted_at = ?, deleted_by = ?, updated_at = ?,
                           version = version + 1
                     WHERE id = ?""", now(), world.pmember1().id().toString(), now(), parent);
            reply = pool.submit(() -> CommentApi.createReply(world.viewer1(), task, parent, "삭제 경쟁 답글"));
            LockWaits.awaitAtLeast(1, "답글이 부모 행을 기다려야 한다");
            blocker.release();
        }
        reply.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS).expectProblem(409, "COMMENT_DELETED");
        assertThat(replyCount(parent)).isZero();
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    /**
     * 부모 아래 대댓글 {@code count} 개를 SQL 로 넣는다(앞쪽 {@code deleted} 개는 삭제 자리 표시 — 본문 NULL·삭제자·삭제 시각). 시각은 부모
     * 작성 시각 뒤로 1µs 씩 — 새 답글(실제 API)이 맨 뒤에 온다.
     */
    private void insertReplies(String task, String parentId, int count, int deleted) {
        UUID parent = UUID.fromString(parentId);
        Instant base = jdbc.sql("SELECT created_at FROM task_comments WHERE id = :id").param("id", parent)
                .query((rs, n) -> JdbcValues.getInstant(rs, "created_at")).single();
        UUID author = world.pmember1().id();
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Instant at = base.plusNanos((i + 1) * 1_000L);
            boolean gone = i < deleted;
            rows.add(new Object[] {idGenerator.newId(), UUID.fromString(task), parent, author,
                    gone ? null : "픽스처 답글 " + i, gone ? JdbcValues.utc(at) : null, gone ? author : null,
                    gone ? 1 : 0, JdbcValues.utc(at), JdbcValues.utc(at)});
        }
        jdbcTemplate.batchUpdate("""
                INSERT INTO task_comments (id, task_id, parent_comment_id, author_id, body, deleted_at, deleted_by,
                                           version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, rows);
        assertThat(replyCount(parentId)).isEqualTo(count);
    }

    private long replyCount(String parentId) {
        return jdbc.sql("SELECT COUNT(*) FROM task_comments WHERE parent_comment_id = :p")
                .param("p", UUID.fromString(parentId)).query(Long.class).single();
    }

    private String task(String title) {
        return TaskApi.createTask(world.manager1(), world.p1(), title);
    }

    /** 별도 연결에 문자열로 바인딩할 UTC 시각({@code DATETIME(6)} 형식). */
    private static String now() {
        return JdbcValues.utc(Instant.now()).format(DATETIME);
    }
}
