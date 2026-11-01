package com.taskflow.collaboration;

import static com.taskflow.support.api.CommentApi.createComment;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 댓글 쓰기의 잠금 (ADR-011 §3.4 — projects → tasks → task_comments, D-018·D-069·D-071), 결정적으로(D-059 — 별도 연결 {@link CommentRowLock}
 * 이 행을 쥔 채 요청을 보내고 {@code LockWaits} 로 대기를 확인한 뒤 놓는다).
 *
 * <ul>
 *   <li><b>Task 보관 ↔ 댓글 쓰기</b>: 별도 연결이 Task 행을 배타 잠금하고 보관(미커밋)한 채 작성·수정·삭제를 보낸다 — 요청은 Task 행 공유
 *       잠금에서 기다렸다가 보관 커밋 뒤 잠근 값으로 409 {@code TASK_ARCHIVED}. 보관된 Task 에 댓글 쓰기가 커밋되는 경쟁이 없다. 공유 잠금을
 *       빼면 작성은 잠그지 않은 읽기로 판정해 201, 수정·삭제는 기다리지조차 않는다.</li>
 *   <li><b>소속 확인 전에 남의 행을 잠그지 않는다</b>(D-069 P5-S-02·D-071): 다른 워크스페이스·다른 Task 의 댓글 행, 읽을 수 없는 Task 의 행을
 *       별도 연결이 배타 잠금한 채 그것을 부모·대상으로 보내도 요청은 기다리지 않고 바로 422·404 다(잠금 대기로 존재·사용 중이 드러나지 않는다).</li>
 * </ul>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CommentLockIntegrationTest extends IntegrationTest {

    private static final long RESPONSE_TIMEOUT_SECONDS = 90;
    /** 잠금을 기다리지 않는 요청이 끝나야 하는 시간 — 서버 잠금 대기 시한보다 훨씬 짧다. */
    private static final long PROMPT_SECONDS = 10;
    private static final DateTimeFormatter DATETIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS");
    private static final String PROJECT_EXCLUSIVE = "SELECT id FROM projects WHERE id = ? FOR UPDATE";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    private TestApi api;
    private ProjectWorld world;
    private ExecutorService pool;

    @BeforeAll
    void createWorld() {
        api = new TestApi(mockMvc);
        world = ProjectWorld.create(api, "clock");
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterAll
    void stopPool() {
        pool.shutdownNow();
    }

    // ── Task 보관 ↔ 댓글 쓰기 ────────────────────────────────────────────────────────────

    @Test
    @Tag("TS-12")
    void aCommentRacingTheTasksArchivalSeesTheArchival() throws Exception {
        String task = task("보관 경쟁 — 작성");
        ApiResponse response = whileArchiving(task, () -> CommentApi.create(world.viewer1(), task, "보관 경쟁 댓글"));
        response.expectProblem(409, "TASK_ARCHIVED");
        assertThat(commentCount(task)).as("보관된 Task 에 댓글이 생기지 않았다").isZero();
    }

    @Test
    @Tag("TS-12")
    void aReplyRacingTheTasksArchivalSeesTheArchival() throws Exception {
        String task = task("보관 경쟁 — 답글");
        String parent = createComment(world.pmember1(), task, "부모");
        ApiResponse response = whileArchiving(task,
                () -> CommentApi.createReply(world.viewer1(), task, parent, "보관 경쟁 답글"));
        response.expectProblem(409, "TASK_ARCHIVED");
        assertThat(commentCount(task)).isEqualTo(1);
    }

    @Test
    @Tag("TS-12")
    void anEditRacingTheTasksArchivalSeesTheArchival() throws Exception {
        String task = task("보관 경쟁 — 수정");
        String comment = createComment(world.pmember1(), task, "고칠 댓글");
        ApiResponse response = whileArchiving(task, () -> CommentApi.update(world.pmember1(), comment, 0, "보관 중 수정"));
        response.expectProblem(409, "TASK_ARCHIVED");
        assertThat(CommentApi.find(world.viewer1(), task, comment)).containsEntry("body", "고칠 댓글")
                .containsEntry("version", 0).containsEntry("editedAt", null);
    }

    @Test
    @Tag("TS-12")
    void aDeletionRacingTheTasksArchivalSeesTheArchival() throws Exception {
        String task = task("보관 경쟁 — 삭제");
        String comment = createComment(world.pmember1(), task, "지울 댓글");
        ApiResponse response = whileArchiving(task, () -> CommentApi.delete(world.manager1(), comment, 0));
        response.expectProblem(409, "TASK_ARCHIVED");
        assertThat(CommentApi.find(world.viewer1(), task, comment)).containsEntry("deleted", false)
                .containsEntry("body", "지울 댓글");
    }

    /**
     * 별도 연결이 Task 행을 {@code FOR UPDATE} 로 쥐고 보관 UPDATE(미커밋)를 한 채 {@code request} 를 보낸다 — 요청이 그 Task 행을 기다리는지
     * 확인한 뒤 보관을 커밋하고 응답을 돌려준다.
     */
    private ApiResponse whileArchiving(String task, Callable<ApiResponse> request) throws Exception {
        Future<ApiResponse> response;
        try (CommentRowLock archiver = CommentRowLock.lock(dataSource, CommentRowLock.TASK_EXCLUSIVE, task)) {
            archiver.execute("UPDATE tasks SET archived_at = ?, archived_by = ?, version = version + 1 WHERE id = ?",
                    JdbcValues.utc(Instant.now()).format(DATETIME), world.manager1().id().toString(), task);
            response = pool.submit(request);
            LockWaits.awaitAtLeast(1, "댓글 쓰기가 Task 행 공유 잠금에서 보관을 기다려야 한다");
            archiver.release();
        }
        return response.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    // ── 역할은 잠근 뒤에 다시 판정한다 ──────────────────────────────────────────────────────

    /**
     * 삭제 권한(작성자 또는 MANAGER)은 프로젝트 행 공유 잠금을 얻은 <b>뒤</b>의 역할로 다시 판정한다: MANAGER 가 남의 댓글을 지우는 동안 다른
     * 연결이 프로젝트 행을 배타 잠금하고(역할 변경과 같은 잠금 — ADR-011 §3.4) 그 MANAGER 를 MEMBER 로 강등(미커밋)하면, 삭제는 프로젝트 행을
     * 기다렸다가 강등 커밋 뒤 403 — 강등된 사람의 삭제가 커밋되지 않는다(잠그기 전 판정만 하면 204).
     */
    @Test
    @Tag("M-25")
    void aManagerDemotedWhileDeletingCannotDelete() throws Exception {
        RegisteredUser deputy = api.register("clock-deputy", "ko", "clock 부매니저");
        ProjectWorld.addWorkspaceMember(world.owner1(), world.w1(), deputy, "MEMBER");
        ProjectWorld.addProjectMember(world.manager1(), world.p1(), deputy, "MANAGER");
        String task = task("강등 경쟁");
        String comment = createComment(world.pmember1(), task, "남의 댓글");
        Future<ApiResponse> delete;
        try (CommentRowLock demotion = CommentRowLock.lock(dataSource, PROJECT_EXCLUSIVE, world.p1())) {
            demotion.execute("UPDATE project_members SET role = 'MEMBER', version = version + 1"
                    + " WHERE project_id = ? AND user_id = ?", world.p1(), deputy.id().toString());
            delete = pool.submit(() -> CommentApi.delete(deputy, comment, 0));
            LockWaits.awaitAtLeast(1, "삭제가 프로젝트 행 공유 잠금에서 강등을 기다려야 한다");
            demotion.release();
        }
        delete.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS).expectProblem(403, "ACCESS_DENIED");
        assertThat(CommentApi.find(world.viewer1(), task, comment)).containsEntry("deleted", false)
                .containsEntry("body", "남의 댓글");
    }

    // ── 소속 확인 전에 잠그지 않는다 ─────────────────────────────────────────────────────────

    /**
     * 부모 후보(다른 워크스페이스의 댓글·같은 프로젝트의 다른 Task 의 댓글)를 별도 연결이 배타 잠금한 채 그것을 부모로 답글을 보낸다 — 요청은
     * 잠그지 않는 읽기로 "같은 Task 의 최상위 댓글이 아님"을 판정해 기다리지 않고 바로 422(없는 부모와 같은 problem).
     */
    @Test
    @Tag("D-071")
    @Tag("IDOR")
    void foreignParentRowsAreNotLockedBeforeMembershipIsConfirmed() throws Exception {
        String task = task("부모 소속 판정");
        String w2Project = ProjectWorld.createProject(world.outsider(), world.w2(), "clock W2");
        String w2Comment = createComment(world.outsider(), TaskApi.createTask(world.outsider(), w2Project, "W2 Task"),
                "W2 댓글");
        String sibling = createComment(world.pmember1(), task("같은 프로젝트의 다른 Task"), "다른 Task 의 댓글");
        Map<String, Object> absent = CommentApi.createReply(world.pmember1(), task, UUID.randomUUID().toString(), "x")
                .expectProblem(422, "INVALID_PARENT_COMMENT").problemWithoutTraceAndInstance();

        for (String foreign : List.of(w2Comment, sibling)) {
            try (CommentRowLock holder = CommentRowLock.lock(dataSource, CommentRowLock.COMMENT_EXCLUSIVE, foreign)) {
                Future<ApiResponse> reply = pool.submit(
                        () -> CommentApi.createReply(world.pmember1(), task, foreign, "남의 부모"));
                ApiResponse response = reply.get(PROMPT_SECONDS, TimeUnit.SECONDS);
                response.expectProblem(422, "INVALID_PARENT_COMMENT");
                assertThat(response.problemWithoutTraceAndInstance()).isEqualTo(absent);
            }
        }
        assertThat(commentCount(task)).isZero();
    }

    /**
     * 읽을 수 없는 Task(다른 워크스페이스)·댓글의 행을 별도 연결이 배타 잠금한 채 그 Task 에 작성·그 댓글을 수정·삭제한다 — 접근 판정(404)이
     * 잠금보다 먼저라 기다리지 않는다.
     */
    @Test
    @Tag("D-071")
    @Tag("IDOR")
    void unreadableRowsAreNotLockedBeforeAccessIsConfirmed() throws Exception {
        String w2Project = ProjectWorld.createProject(world.outsider(), world.w2(), "clock W2 접근");
        String w2Task = TaskApi.createTask(world.outsider(), w2Project, "W2 Task");
        String w2Comment = createComment(world.outsider(), w2Task, "W2 댓글");

        try (CommentRowLock holder = CommentRowLock.lock(dataSource, CommentRowLock.TASK_EXCLUSIVE, w2Task)) {
            pool.submit(() -> CommentApi.create(world.pmember1(), w2Task, "엿보기")).get(PROMPT_SECONDS, TimeUnit.SECONDS)
                    .expectProblem(404, "RESOURCE_NOT_FOUND");
            pool.submit(() -> CommentApi.update(world.pmember1(), w2Comment, 0, "엿보기"))
                    .get(PROMPT_SECONDS, TimeUnit.SECONDS).expectProblem(404, "RESOURCE_NOT_FOUND");
        }
        try (CommentRowLock holder = CommentRowLock.lock(dataSource, CommentRowLock.COMMENT_EXCLUSIVE, w2Comment)) {
            pool.submit(() -> CommentApi.delete(world.pmember1(), w2Comment, 0)).get(PROMPT_SECONDS, TimeUnit.SECONDS)
                    .expectProblem(404, "RESOURCE_NOT_FOUND");
        }
        assertThat(commentCount(w2Task)).isEqualTo(1);
    }

    private String task(String title) {
        return TaskApi.createTask(world.manager1(), world.p1(), title);
    }

    private long commentCount(String taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM task_comments WHERE task_id = :t").param("t", UUID.fromString(taskId))
                .query(Long.class).single();
    }
}
