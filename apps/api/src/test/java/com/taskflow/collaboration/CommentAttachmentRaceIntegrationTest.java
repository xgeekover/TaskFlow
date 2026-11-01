package com.taskflow.collaboration;

import static com.taskflow.support.api.AttachmentApi.uploadToComment;
import static com.taskflow.support.api.CommentApi.createComment;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 댓글 쓰기 ↔ 첨부 쓰기 경쟁 — <b>교착(MariaDB 1213 → 500)·잠금 대기 시한(1205) 없음</b>과 경쟁 뒤 상태의 정합(ADR-011 §3.4 잠금 순서
 * projects → tasks → task_comments, D-076). 같은 댓글·같은 Task 를 건드리는 두 요청을 배리어로 동시에 놓아 {@value #ROUNDS}회씩 돌린다.
 *
 * <p>잠금 모양(코드가 정본):
 * <ul>
 *   <li>댓글 작성·답글·수정·삭제: 프로젝트 행 공유 → Task 행 <b>공유</b>({@code TaskComments}) → 댓글 행 배타(답글은 부모) → (삭제) 첨부 행 →
 *       활동 이력 INSERT(Task 행 FK 공유 잠금)</li>
 *   <li>댓글 첨부 업로드: (트랜잭션 밖 판정·파일 이동) → 프로젝트 행 공유 → Task 행 <b>배타</b>({@code TaskAttachments}) → 댓글 행 배타 →
 *       INSERT·활동 이력. Task 첨부 업로드·첨부 삭제·Task 수정: 프로젝트 행 공유 → Task 행 배타.</li>
 * </ul>
 * 두 경로가 같은 순서로 잠그고, 공유를 쥔 채 같은 Task 행을 배타로 다시 잡는 곳이 없어야 교착이 없다 — 특히 같은 Task 의 댓글 삭제 둘
 * (둘 다 Task 행 공유)이 연쇄에서 Task 행을 배타로 올리면 서로를 기다린다(가드 깨뜨려 보기로 확인).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("NFR-044")
class CommentAttachmentRaceIntegrationTest extends IntegrationTest {

    private static final int ROUNDS = 8;
    private static final long RESPONSE_TIMEOUT_SECONDS = 90;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;
    private ExecutorService pool;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "crace");
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterAll
    void stopPool() {
        pool.shutdownNow();
    }

    /**
     * 같은 댓글: 삭제 ↔ 첨부 업로드 — 삭제는 204, 업로드는 201(먼저 커밋 — 그다음 삭제가 연쇄로 지운다) 또는 409 {@code COMMENT_DELETED}
     * (삭제가 먼저). 어느 쪽이든 끝나면 그 댓글의 살아 있는 첨부는 0 이다.
     */
    @Test
    void deletingACommentRacingAnUploadToItNeverDeadlocks() throws Exception {
        String task = task("삭제 ↔ 업로드");
        for (int round = 0; round < ROUNDS; round++) {
            String comment = createComment(world.pmember1(), task, "경쟁 " + round);
            uploadToComment(world.pmember1(), comment, "기존.txt", Samples.text("old"));
            List<ApiResponse> responses = race(
                    () -> CommentApi.delete(world.pmember1(), comment, 0),
                    () -> uploadToComment(world.pmember1().browser(), comment, "경쟁.txt", Samples.text("new")));
            assertNoServerError("round " + round, responses);
            assertThat(responses.get(0).status()).as("round %d 삭제", round).isEqualTo(204);
            assertThat(responses.get(1).status()).as("round %d 업로드 — %s", round, responses.get(1).body())
                    .isIn(201, 409);
            if (responses.get(1).status() == 409) {
                assertThat(responses.get(1).code()).isEqualTo("COMMENT_DELETED");
            }
            assertThat(liveAttachments(comment)).as("round %d — 삭제된 댓글에 살아 있는 첨부 없음", round).isZero();
        }
    }

    /** 같은 댓글: 수정 ↔ 첨부 업로드 — 200 + 201(둘 다 댓글 행 배타 — Task 행에서 먼저 줄 선다). */
    @Test
    void editingACommentRacingAnUploadToItNeverDeadlocks() throws Exception {
        String task = task("수정 ↔ 업로드");
        for (int round = 0; round < ROUNDS; round++) {
            String comment = createComment(world.pmember1(), task, "경쟁 " + round);
            List<ApiResponse> responses = race(
                    () -> CommentApi.update(world.pmember1(), comment, 0, "고침 " + comment),
                    () -> uploadToComment(world.pmember1().browser(), comment, "경쟁.txt", Samples.text("x")));
            assertNoServerError("round " + round, responses);
            assertThat(responses).extracting(ApiResponse::status).as("round %d", round).containsExactly(200, 201);
        }
    }

    /** 부모 댓글: 답글 ↔ 부모에 첨부 업로드 — 201 + 201(답글은 부모 행 배타, 업로드는 Task 배타 → 같은 행). */
    @Test
    void replyingRacingAnUploadToTheParentNeverDeadlocks() throws Exception {
        String task = task("답글 ↔ 업로드");
        for (int round = 0; round < ROUNDS; round++) {
            String parent = createComment(world.pmember1(), task, "부모 " + round);
            List<ApiResponse> responses = race(
                    () -> CommentApi.createReply(world.viewer1(), task, parent, "답글 " + parent),
                    () -> uploadToComment(world.pmember1().browser(), parent, "부모 첨부.txt", Samples.text("x")));
            assertNoServerError("round " + round, responses);
            assertThat(responses).extracting(ApiResponse::status).as("round %d", round).containsExactly(201, 201);
        }
    }

    /** 같은 Task: 댓글 작성 ↔ Task 첨부 업로드 — 201 + 201(Task 행 공유 ↔ 배타 — 하나가 기다릴 뿐). */
    @Test
    void writingCommentsRacingTaskUploadsNeverDeadlocks() throws Exception {
        String task = task("작성 ↔ Task 업로드");
        for (int round = 0; round < ROUNDS; round++) {
            int current = round;
            List<ApiResponse> responses = race(
                    () -> CommentApi.create(world.viewer1(), task, "댓글 " + current),
                    () -> AttachmentApi.upload(world.pmember1().browser(), AttachmentApi.taskAttachmentsPath(task),
                            "task-" + current + ".txt", Samples.text("t")));
            assertNoServerError("round " + round, responses);
            assertThat(responses).extracting(ApiResponse::status).as("round %d", round).containsExactly(201, 201);
        }
    }

    /**
     * 같은 Task: 첨부 달린 댓글 삭제 둘 — 204 + 204, 두 댓글의 첨부 모두 소프트 삭제. 둘 다 Task 행을 공유로 쥔 채 연쇄가 Task 행을 배타로
     * 다시 잡으면 서로를 기다려 교착한다 — 연쇄({@code softDeleteByComment})는 Task 행을 잠그지 않는다.
     */
    @Test
    void twoCommentDeletionsOnTheSameTaskNeverDeadlock() throws Exception {
        String task = task("삭제 둘");
        for (int round = 0; round < ROUNDS; round++) {
            String first = createComment(world.pmember1(), task, "첫째 " + round);
            String second = createComment(world.viewer1(), task, "둘째 " + round);
            uploadToComment(world.pmember1(), first, "a.txt", Samples.text("a"));
            uploadToComment(world.viewer1(), second, "b.txt", Samples.text("b"));
            List<ApiResponse> responses = race(
                    () -> CommentApi.delete(world.pmember1(), first, 0),
                    () -> CommentApi.delete(world.viewer1(), second, 0));
            assertNoServerError("round " + round, responses);
            assertThat(responses).extracting(ApiResponse::status).as("round %d", round).containsExactly(204, 204);
            assertThat(liveAttachments(first) + liveAttachments(second)).as("round %d", round).isZero();
        }
    }

    /** 같은 Task: 첨부 달린 댓글 삭제 ↔ Task 수정(Task 행 배타) — 204 + 200. */
    @Test
    void deletingACommentRacingATaskUpdateNeverDeadlocks() throws Exception {
        String task = task("삭제 ↔ Task 수정");
        for (int round = 0; round < ROUNDS; round++) {
            String comment = createComment(world.pmember1(), task, "경쟁 " + round);
            uploadToComment(world.pmember1(), comment, "a.txt", Samples.text("a"));
            long version = TaskApi.version(world.manager1(), task);
            int current = round;
            List<ApiResponse> responses = race(
                    () -> CommentApi.delete(world.pmember1(), comment, 0),
                    () -> world.manager1().browser().patch(TaskApi.taskPath(task),
                            Map.of("version", version, "title", "고친 제목 " + current)));
            assertNoServerError("round " + round, responses);
            assertThat(responses).extracting(ApiResponse::status).as("round %d", round).containsExactly(204, 200);
        }
    }

    /**
     * 같은 첨부: 그 댓글의 삭제 ↔ 그 첨부의 삭제 — 댓글 삭제 204, 첨부 삭제는 204(먼저 — 연쇄가 지울 것이 없다) 또는 404(연쇄가 먼저 — 이미
     * 삭제된 첨부, D-048 A-17). 그 첨부의 {@code ATTACHMENT_DELETED} 이력은 정확히 한 건.
     */
    @Test
    void deletingACommentRacingTheDeletionOfItsAttachment() throws Exception {
        String task = task("댓글 삭제 ↔ 첨부 삭제");
        for (int round = 0; round < ROUNDS; round++) {
            String comment = createComment(world.pmember1(), task, "경쟁 " + round);
            String attachment = uploadToComment(world.pmember1(), comment, "a.txt", Samples.text("a"));
            List<ApiResponse> responses = race(
                    () -> CommentApi.delete(world.pmember1(), comment, 0),
                    () -> AttachmentApi.delete(world.pmember1().browser(), attachment));
            assertNoServerError("round " + round, responses);
            assertThat(responses.get(0).status()).as("round %d 댓글 삭제", round).isEqualTo(204);
            assertThat(responses.get(1).status()).as("round %d 첨부 삭제 — %s", round, responses.get(1).body())
                    .isIn(204, 404);
            assertThat(deletionActivities(task, attachment)).as("round %d — 이력 한 건", round).isEqualTo(1);
        }
    }

    /** 같은 댓글: 삭제 ↔ 답글 — 204 + (201 또는 409 {@code COMMENT_DELETED}), 삭제된 부모 아래 새 답글은 삭제보다 먼저 커밋된 것뿐. */
    @Test
    void deletingACommentRacingAReplyToItNeverDeadlocks() throws Exception {
        String task = task("삭제 ↔ 답글");
        for (int round = 0; round < ROUNDS; round++) {
            String parent = createComment(world.pmember1(), task, "부모 " + round);
            uploadToComment(world.pmember1(), parent, "a.txt", Samples.text("a"));
            List<ApiResponse> responses = race(
                    () -> CommentApi.delete(world.pmember1(), parent, 0),
                    () -> CommentApi.createReply(world.viewer1(), task, parent, "답글 " + parent));
            assertNoServerError("round " + round, responses);
            assertThat(responses.get(0).status()).isEqualTo(204);
            assertThat(responses.get(1).status()).as("round %d 답글 — %s", round, responses.get(1).body())
                    .isIn(201, 409);
        }
    }

    /** 댓글 첨부 10 의 경쟁: 9 개인 댓글에 동시 업로드 둘 → 201 하나·422 하나, 정확히 10(Task 행 배타가 직렬화). */
    @Test
    @Tag("L-10")
    void concurrentUploadsAtTheCommentLimitLetExactlyOneIn() throws Exception {
        String task = task("댓글 10 경쟁");
        for (int round = 0; round < ROUNDS; round++) {
            String comment = createComment(world.viewer1(), task, "경쟁 " + round);
            for (int i = 0; i < 9; i++) {
                uploadToComment(world.viewer1(), comment, "c-" + i + ".txt", Samples.text("c"));
            }
            List<ApiResponse> responses = race(
                    () -> uploadToComment(world.viewer1().browser(), comment, "x.txt", Samples.text("x")),
                    () -> uploadToComment(world.viewer1().browser(), comment, "y.txt", Samples.text("y")));
            assertNoServerError("round " + round, responses);
            assertThat(responses).extracting(ApiResponse::status).as("round %d", round)
                    .containsExactlyInAnyOrder(201, 422);
            assertThat(liveAttachments(comment)).as("round %d", round).isEqualTo(10);
        }
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    /** 두 요청을 배리어로 함께 놓고 둘 다 끝날 때까지 기다린다(응답 순서 = 인자 순서). */
    private List<ApiResponse> race(Callable<ApiResponse> first, Callable<ApiResponse> second) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        Future<ApiResponse> a = pool.submit(() -> {
            barrier.await(10, TimeUnit.SECONDS);
            return first.call();
        });
        Future<ApiResponse> b = pool.submit(() -> {
            barrier.await(10, TimeUnit.SECONDS);
            return second.call();
        });
        return List.of(a.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS), b.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
    }

    private static void assertNoServerError(String label, List<ApiResponse> responses) {
        for (ApiResponse response : responses) {
            assertThat(response.status()).as("%s — 500 없음(교착 1213·잠금 대기 시한 1205 등): %s", label, response.body())
                    .isLessThan(500);
        }
    }

    private String task(String title) {
        return TaskApi.createTask(world.manager1(), world.p1(), title);
    }

    private long liveAttachments(String commentId) {
        return jdbc.sql("SELECT COUNT(*) FROM attachments WHERE comment_id = :c AND deleted_at IS NULL")
                .param("c", UUID.fromString(commentId)).query(Long.class).single();
    }

    private long deletionActivities(String taskId, String attachmentId) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM task_activities
                 WHERE task_id = :t AND type = 'ATTACHMENT_DELETED'
                   AND JSON_VALUE(old_value, '$.attachmentId') = :a
                """).param("t", UUID.fromString(taskId)).param("a", attachmentId).query(Long.class).single();
    }
}
