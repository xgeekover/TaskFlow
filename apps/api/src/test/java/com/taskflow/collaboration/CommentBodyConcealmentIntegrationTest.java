package com.taskflow.collaboration;

import static com.taskflow.support.api.CommentApi.createComment;
import static com.taskflow.support.api.CommentApi.reply;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.FailureTrigger;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 댓글 본문은 어떤 로그·활동 이력·감사 로그에도 남지 않고, 삭제하면 DB 에서도 지워진다 (TS-11, AC-206 "비밀 메모는 DB·로그 어디에도 남지
 * 않는다", D-046·D-048 A-01·D-051, FR-205, V-12). 본문마다 고유 카나리 문자열을 넣고 작성·수정·답글·거부(422·409·400)·실패(500)·삭제를 거친
 * 뒤 저장소 전체와 캡처한 로그를 훑는다.
 */
@ExtendWith(OutputCaptureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CommentBodyConcealmentIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "cconceal");
    }

    /**
     * 기본 로그 수준: 작성 → 수정 → 답글 → 거부된 요청(422·409·400) → DB 실패(500) → 삭제 뒤, {@code task_comments.body} 는 NULL 이고 카나리는
     * 댓글·활동 이력·감사 로그 어디에도 없으며 로그에도 없다. 댓글 쓰기는 활동 이력을 남기지 않는다(삭제만 감사 — D-051).
     */
    @Test
    @Tag("D-046")
    @Tag("V-12")
    void deletedCommentBodiesLeaveNoTraceInStorageHistoryAuditOrLogs(CapturedOutput output) {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "카나리");
        long activitiesBefore = count("SELECT COUNT(*) FROM task_activities WHERE task_id = :t", task);
        List<String> canaries = new ArrayList<>();
        String original = canary(canaries, "작성");
        String edited = canary(canaries, "수정");
        String replied = canary(canaries, "답글");

        String comment = createComment(world.pmember1(), task, original);
        CommentApi.update(world.pmember1(), comment, 0, edited).expectStatus(200);
        String answer = reply(world.viewer1(), task, comment, replied);
        CommentApi.createReply(world.viewer1(), task, answer, canary(canaries, "답글의 답글"))
                .expectProblem(422, "INVALID_PARENT_COMMENT");
        CommentApi.create(world.viewer1(), task, canary(canaries, "너무 김") + "x".repeat(10_000))
                .expectProblem(400, "VALIDATION_FAILED");
        CommentApi.update(world.manager1(), comment, 1, canary(canaries, "남의 수정")).expectProblem(403, "ACCESS_DENIED");
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "task_comments",
                "NEW.task_id = '" + task + "'")) {
            trigger.assertConcealedFailure(CommentApi.create(world.pmember1(), task, canary(canaries, "DB 실패")));
        }
        CommentApi.delete(world.viewer1(), answer, 0).expectStatus(204);
        CommentApi.delete(world.manager1(), comment, 1).expectStatus(204);
        CommentApi.createReply(world.viewer1(), task, comment, canary(canaries, "삭제된 부모에 답글"))
                .expectProblem(409, "COMMENT_DELETED");

        assertThat(jdbc.sql("SELECT COUNT(*) FROM task_comments WHERE task_id = :t AND body IS NOT NULL")
                .param("t", UUID.fromString(task)).query(Long.class).single()).as("삭제된 두 댓글의 본문은 NULL").isZero();
        assertThat(count("SELECT COUNT(*) FROM task_comments WHERE task_id = :t", task)).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM task_activities WHERE task_id = :t", task))
                .as("댓글은 활동 이력이 아니다(D-051)").isEqualTo(activitiesBefore);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE event_type = 'COMMENT_DELETED' "
                + "AND JSON_VALUE(details, '$.taskId') = :t", task)).as("삭제 감사 2건").isEqualTo(2);
        String logs = output.getAll();
        for (String secret : canaries) {
            assertThat(stored(secret)).as("저장소 어디에도 없다 — %s", secret).isZero();
            assertThat(logs).as("로그에 없다 — %s", secret).doesNotContain(secret);
        }
    }

    /**
     * DEBUG 웹 로그(요청 본문 바인딩 "Read … to […]"·응답 "Writing […]"·예외 처리 "Resolved […]")를 켜도 성공·도메인 거부 경로에서 본문이 새지
     * 않는다 — 요청·응답·도메인 객체의 {@code toString} 이 본문 대신 길이만 싣는다(D-046).
     */
    @Test
    @Tag("D-046")
    void commentBodiesStayOutOfDebugWebLogs(CapturedOutput output) {
        LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
        String task = TaskApi.createTask(world.manager1(), world.p1(), "DEBUG 카나리");
        List<String> canaries = new ArrayList<>();
        logging.setLogLevel("org.springframework.web", LogLevel.DEBUG);
        logging.setLogLevel("com.taskflow", LogLevel.DEBUG);
        try {
            String comment = createComment(world.pmember1(), task, canary(canaries, "DEBUG 작성"));
            CommentApi.update(world.pmember1(), comment, 0, canary(canaries, "DEBUG 수정")).expectStatus(200);
            String answer = reply(world.viewer1(), task, comment, canary(canaries, "DEBUG 답글"));
            CommentApi.createReply(world.viewer1(), task, answer, canary(canaries, "DEBUG 422"))
                    .expectProblem(422, "INVALID_PARENT_COMMENT");
            CommentApi.update(world.pmember1(), comment, 0, canary(canaries, "DEBUG 409"))
                    .expectProblem(409, "VERSION_CONFLICT");
            CommentApi.threads(world.viewer1(), task);
            CommentApi.delete(world.pmember1(), comment, 1).expectStatus(204);
        } finally {
            logging.setLogLevel("org.springframework.web", null);
            logging.setLogLevel("com.taskflow", null);
        }
        String logs = output.getAll();
        assertThat(logs).as("DEBUG 로그가 실제로 켜졌다(전제)").contains("Read \"application/json");
        for (String secret : canaries) {
            assertThat(logs).as("DEBUG 로그에 없다 — %s", secret).doesNotContain(secret);
        }
    }

    private static String canary(List<String> canaries, String label) {
        String canary = "CANARY-" + UUID.randomUUID() + "-" + label;
        canaries.add(canary);
        return canary;
    }

    /** 본문이 들어갈 수 있는 모든 저장 위치(댓글·활동 이력 값·감사 상세·알림 키)에서 카나리가 나오는 행 수. */
    private long stored(String secret) {
        String like = "%" + secret + "%";
        return jdbc.sql("""
                SELECT (SELECT COUNT(*) FROM task_comments WHERE body LIKE :like)
                     + (SELECT COUNT(*) FROM task_activities
                         WHERE CAST(old_value AS CHAR) LIKE :like OR CAST(new_value AS CHAR) LIKE :like)
                     + (SELECT COUNT(*) FROM audit_logs
                         WHERE CAST(details AS CHAR) LIKE :like OR user_agent LIKE :like)
                     + (SELECT COUNT(*) FROM notifications WHERE dedupe_key LIKE :like)
                """).param("like", like).query(Long.class).single();
    }

    private long count(String sql, String taskId) {
        return jdbc.sql(sql).param("t", taskId).query(Long.class).single();
    }
}
