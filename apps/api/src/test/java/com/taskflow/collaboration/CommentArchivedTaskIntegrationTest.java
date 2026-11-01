package com.taskflow.collaboration;

import static com.taskflow.support.api.CommentApi.createComment;
import static com.taskflow.support.api.CommentApi.reply;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 보관된 Task·프로젝트의 댓글 (AC-210, TS-12 의 댓글 오퍼레이션, FR-206, D-018 — 읽기 전용): 쓰기(작성·답글·수정·삭제)는 409 이고 읽기는
 * 200. 판정 순서(README §2.2): 리소스 접근 404 → 역할 403(남의 댓글 수정·VIEWER 의 남 삭제는 보관 여부와 무관하게 403) → 바깥부터
 * {@code PROJECT_ARCHIVED} → {@code TASK_ARCHIVED} → 부모 판정·삭제·멱등. 거부된 요청은 아무것도 바꾸지 않는다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CommentArchivedTaskIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "carch");
    }

    /**
     * AC-210: 보관된 Task 에 새 댓글·답글(올바른 부모·잘못된 부모 모두)·작성자의 수정·작성자의 삭제·MANAGER 의 삭제·이미 삭제된 댓글의 삭제 →
     * 모두 409 {@code TASK_ARCHIVED}(보관 판정이 부모 판정·멱등 204 보다 먼저). 남의 댓글 수정·VIEWER 의 남 삭제는 403(역할이 먼저). 목록은 200.
     */
    @Test
    @Tag("AC-210")
    @Tag("TS-12")
    void anArchivedTaskRejectsCommentWritesButStaysReadable() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "보관될 Task");
        String c1 = createComment(world.pmember1(), task, "C1");
        String r1 = reply(world.viewer1(), task, c1, "R1");
        String gone = createComment(world.pmember1(), task, "보관 전에 지움");
        CommentApi.delete(world.pmember1(), gone, 0).expectStatus(204);
        TaskApi.archive(world.pmember1(), task).expectStatus(200);
        List<Map<String, Object>> before = snapshot(task);

        CommentApi.create(world.viewer1(), task, "새 댓글").expectProblem(409, "TASK_ARCHIVED");
        CommentApi.createReply(world.manager1(), task, c1, "답글").expectProblem(409, "TASK_ARCHIVED");
        CommentApi.createReply(world.manager1(), task, r1, "답글의 답글").expectProblem(409, "TASK_ARCHIVED");
        CommentApi.createReply(world.manager1(), task, UUID.randomUUID().toString(), "없는 부모")
                .expectProblem(409, "TASK_ARCHIVED");
        CommentApi.update(world.pmember1(), c1, 0, "작성자의 수정").expectProblem(409, "TASK_ARCHIVED");
        CommentApi.delete(world.pmember1(), c1, 0).expectProblem(409, "TASK_ARCHIVED");
        CommentApi.delete(world.manager1(), r1, 0).expectProblem(409, "TASK_ARCHIVED");
        CommentApi.delete(world.pmember1(), gone, 1).expectProblem(409, "TASK_ARCHIVED");

        CommentApi.update(world.manager1(), c1, 0, "남의 댓글").expectProblem(403, "ACCESS_DENIED");
        CommentApi.delete(world.viewer1(), c1, 0).expectProblem(403, "ACCESS_DENIED");

        assertThat(snapshot(task)).as("거부된 요청은 아무것도 바꾸지 않았다").isEqualTo(before);
        List<Map<String, Object>> threads = CommentApi.threads(world.viewer1(), task);
        assertThat(threads).extracting(thread -> thread.get("id")).containsExactly(c1, gone);
        assertThat(CommentApi.replyIds(threads.getFirst())).containsExactly(r1);

        TaskApi.restore(world.pmember1(), task).expectStatus(200);
        CommentApi.create(world.viewer1(), task, "복원 뒤에는 된다").expectStatus(201);
        CommentApi.update(world.pmember1(), c1, 0, "복원 뒤 수정").expectStatus(200);
    }

    /**
     * 보관된 프로젝트(그 안의 Task 도 보관): 쓰기는 바깥 상태가 먼저 — 409 {@code PROJECT_ARCHIVED}(Task 가 보관돼 있어도). 읽기는 200, 남의
     * 댓글 수정은 403.
     */
    @Test
    @Tag("TS-12")
    void anArchivedProjectIsReportedBeforeAnArchivedTask() {
        String project = ProjectWorld.createProject(world.manager1(), world.w1(), "carch 보관 프로젝트");
        ProjectWorld.addProjectMember(world.manager1(), project, world.pmember1(), "MEMBER");
        ProjectWorld.addProjectMember(world.manager1(), project, world.viewer1(), "VIEWER");
        String activeTask = TaskApi.createTask(world.manager1(), project, "활성 Task");
        String archivedTask = TaskApi.createTask(world.manager1(), project, "보관 Task");
        String onActive = createComment(world.pmember1(), activeTask, "활성 Task 의 댓글");
        String onArchived = createComment(world.pmember1(), archivedTask, "보관 Task 의 댓글");
        TaskApi.archive(world.manager1(), archivedTask).expectStatus(200);
        world.manager1().browser().post("/api/v1/projects/" + project + "/archive",
                Map.of("version", ProjectWorld.projectVersion(world.manager1(), project))).expectStatus(200);
        List<Map<String, Object>> before = snapshot(activeTask);
        before.addAll(snapshot(archivedTask));

        for (String task : List.of(activeTask, archivedTask)) {
            CommentApi.create(world.viewer1(), task, "새 댓글").expectProblem(409, "PROJECT_ARCHIVED");
        }
        CommentApi.createReply(world.viewer1(), activeTask, onActive, "답글").expectProblem(409, "PROJECT_ARCHIVED");
        for (String comment : List.of(onActive, onArchived)) {
            CommentApi.update(world.pmember1(), comment, 0, "수정").expectProblem(409, "PROJECT_ARCHIVED");
            CommentApi.delete(world.pmember1(), comment, 0).expectProblem(409, "PROJECT_ARCHIVED");
            CommentApi.delete(world.manager1(), comment, 0).expectProblem(409, "PROJECT_ARCHIVED");
            CommentApi.update(world.manager1(), comment, 0, "남의 댓글").expectProblem(403, "ACCESS_DENIED");
        }

        List<Map<String, Object>> after = snapshot(activeTask);
        after.addAll(snapshot(archivedTask));
        assertThat(after).isEqualTo(before);
        assertThat(CommentApi.threads(world.viewer1(), archivedTask)).extracting(thread -> thread.get("id"))
                .containsExactly(onArchived);
    }

    /** 그 Task 의 댓글 행 전부(정렬 고정) — 거부 전후 비교용. */
    private List<Map<String, Object>> snapshot(String taskId) {
        return new java.util.ArrayList<>(jdbc.sql("""
                SELECT id, parent_comment_id, body, version, edited_at, deleted_at, updated_at
                  FROM task_comments WHERE task_id = :t ORDER BY id
                """).param("t", UUID.fromString(taskId)).query().listOfRows());
    }
}
