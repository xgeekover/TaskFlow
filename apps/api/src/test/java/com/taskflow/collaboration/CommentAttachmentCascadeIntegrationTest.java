package com.taskflow.collaboration;

import static com.taskflow.support.api.AttachmentApi.uploadToComment;
import static com.taskflow.support.api.CommentApi.createComment;
import static com.taskflow.support.api.CommentApi.reply;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.FailureTrigger;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.nio.file.Files;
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
 * 댓글 삭제 → 그 댓글의 첨부 소프트 삭제 (TS-11 "그 댓글의 첨부도 함께 소프트 삭제", AC-206, D-046·ADR-008 §3.8·D-076 — attachment 의
 * {@code softDeleteByComment} 를 같은 트랜잭션에서). 삭제된 첨부는 목록·미리보기·다운로드 어디에도 없고(404), 첨부마다 활동 이력
 * {@code ATTACHMENT_DELETED} 가, 감사는 {@code COMMENT_DELETED} 한 건만 남는다. 연쇄가 실패하면 댓글 삭제도 롤백된다(E-17).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CommentAttachmentCascadeIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "ccascade");
    }

    /**
     * 작성자가 첨부 둘 달린 댓글을 지우면 둘 다 소프트 삭제(삭제자 = 지운 사람) — 답글의 첨부·Task 첨부는 그대로. 목록에서 사라지고 미리보기·
     * 다운로드는 404(첨부 경로의 404 본문 — 없는 첨부와 같다), 파일은 디스크에 남는다(물리 정리는 P2 — D-025). 다시 지워도(204) 바뀌는 것이
     * 없다.
     */
    @Test
    @Tag("AC-206")
    @Tag("TS-11")
    void deletingACommentSoftDeletesItsAttachments() {
        String task = task("연쇄");
        String comment = createComment(world.pmember1(), task, "첨부 둘 달린 댓글");
        String png = uploadToComment(world.pmember1(), comment, "그림.png", Samples.png());
        String txt = uploadToComment(world.pmember1(), comment, "메모.txt", Samples.text("메모"));
        String answer = reply(world.viewer1(), task, comment, "답글");
        String onReply = uploadToComment(world.viewer1(), answer, "답글 첨부.txt", Samples.text("r"));
        String onTask = AttachmentApi.uploadToTask(world.pmember1(), task, "Task 첨부.txt", Samples.text("t"));
        long activitiesBefore = activities(task, "ATTACHMENT_DELETED");

        CommentApi.delete(world.pmember1(), comment, 0).expectStatus(204);

        assertThat(deletedBy(png)).isEqualTo(world.pmember1().id());
        assertThat(deletedBy(txt)).isEqualTo(world.pmember1().id());
        assertThat(deletedBy(onReply)).as("답글의 첨부는 그대로").isNull();
        assertThat(deletedBy(onTask)).as("Task 첨부는 그대로").isNull();
        Map<String, Object> placeholder = CommentApi.find(world.viewer1(), task, comment);
        assertThat(placeholder).containsEntry("deleted", true).containsEntry("attachments", List.of());
        assertThat(ids(CommentApi.find(world.viewer1(), task, answer).get("attachments"))).containsExactly(onReply);
        assertThat(AttachmentApi.list(world.viewer1(), task)).extracting(item -> item.get("id"))
                .containsExactlyInAnyOrder(onReply, onTask);
        Map<String, Object> missing = AttachmentApi.preview(world.viewer1().browser(), UUID.randomUUID().toString())
                .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();
        assertThat(AttachmentApi.preview(world.viewer1().browser(), png).expectProblem(404, "RESOURCE_NOT_FOUND")
                .problemWithoutTraceAndInstance()).isEqualTo(missing);
        AttachmentApi.download(world.pmember1().browser(), txt).expectProblem(404, "RESOURCE_NOT_FOUND");
        AttachmentApi.delete(world.pmember1().browser(), png).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(Files.exists(IntegrationTest.attachmentStorageRoot().resolve(storageKey(png))))
                .as("소프트 삭제 — 파일은 남는다(정리는 P2)").isTrue();

        assertThat(activities(task, "ATTACHMENT_DELETED") - activitiesBefore).as("첨부마다 활동 이력").isEqualTo(2);
        assertThat(attachmentActivityActors(task)).containsOnly(world.pmember1().id());
        assertThat(audits("COMMENT_DELETED", comment)).isEqualTo(1);
        assertThat(audits("ATTACHMENT_DELETED", png) + audits("ATTACHMENT_DELETED", txt))
                .as("첨부 연쇄는 감사를 따로 남기지 않는다 — COMMENT_DELETED 가 덮는다").isZero();

        CommentApi.delete(world.pmember1(), comment, 0).expectStatus(204);
        assertThat(activities(task, "ATTACHMENT_DELETED") - activitiesBefore).as("다시 지워도 그대로").isEqualTo(2);
        assertThat(audits("COMMENT_DELETED", comment)).isEqualTo(1);
    }

    /** MANAGER 가 남의 댓글을 지워도 연쇄한다 — 삭제자·활동 이력 행위자 = MANAGER. 첨부 없는 댓글 삭제는 이력을 남기지 않는다. */
    @Test
    @Tag("AC-208")
    void aManagerDeletingSomeoneElsesCommentCascadesToo() {
        String task = task("MANAGER 연쇄");
        String comment = createComment(world.viewer1(), task, "VIEWER 의 댓글");
        String attachment = uploadToComment(world.viewer1(), comment, "v.txt", Samples.text("v"));
        String bare = createComment(world.viewer1(), task, "첨부 없는 댓글");
        long before = activities(task, "ATTACHMENT_DELETED");

        CommentApi.delete(world.manager1(), comment, 0).expectStatus(204);
        CommentApi.delete(world.manager1(), bare, 0).expectStatus(204);

        assertThat(deletedBy(attachment)).isEqualTo(world.manager1().id());
        assertThat(activities(task, "ATTACHMENT_DELETED") - before).isEqualTo(1);
        assertThat(attachmentActivityActors(task)).containsOnly(world.manager1().id());
    }

    /**
     * 연쇄가 실패하면(첨부 UPDATE·활동 이력 INSERT 를 테스트 트리거로 실패시킨다 — E-17) 댓글 삭제 전체가 롤백된다: 500(내부 정보 없음),
     * 댓글은 본문·{@code version} 그대로, 첨부는 살아 있고, 감사·이력은 남지 않는다.
     */
    @Test
    @Tag("NFR-024")
    void aFailingCascadeRollsTheCommentDeletionBack() {
        String task = task("연쇄 실패");
        String comment = createComment(world.pmember1(), task, "지워지지 않을 댓글");
        String attachment = uploadToComment(world.pmember1(), comment, "a.txt", Samples.text("a"));
        long activitiesBefore = activities(task, "ATTACHMENT_DELETED");

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE UPDATE", "attachments",
                "NEW.comment_id = '" + comment + "'")) {
            trigger.assertConcealedFailure(CommentApi.delete(world.pmember1(), comment, 0));
        }
        assertIntact(task, comment, attachment, activitiesBefore);

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "task_activities",
                "NEW.task_id = '" + task + "' AND NEW.type = 'ATTACHMENT_DELETED'")) {
            trigger.assertConcealedFailure(CommentApi.delete(world.pmember1(), comment, 0));
        }
        assertIntact(task, comment, attachment, activitiesBefore);

        CommentApi.delete(world.pmember1(), comment, 0).expectStatus(204);
        assertThat(deletedBy(attachment)).as("트리거를 걷으면 된다").isEqualTo(world.pmember1().id());
    }

    private void assertIntact(String task, String comment, String attachment, long activitiesBefore) {
        assertThat(CommentApi.find(world.viewer1(), task, comment)).containsEntry("deleted", false)
                .containsEntry("body", "지워지지 않을 댓글").containsEntry("version", 0);
        assertThat(deletedBy(attachment)).as("첨부도 살아 있다").isNull();
        assertThat(activities(task, "ATTACHMENT_DELETED")).isEqualTo(activitiesBefore);
        assertThat(audits("COMMENT_DELETED", comment)).isZero();
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    private String task(String title) {
        return TaskApi.createTask(world.manager1(), world.p1(), title);
    }

    @SuppressWarnings("unchecked")
    private static List<String> ids(Object attachmentList) {
        return ((List<Map<String, Object>>) attachmentList).stream().map(item -> (String) item.get("id")).toList();
    }

    /** 첨부의 삭제자(삭제되지 않았으면 null). */
    private UUID deletedBy(String attachmentId) {
        List<UUID> rows = jdbc.sql("SELECT deleted_by FROM attachments WHERE id = :id")
                .param("id", UUID.fromString(attachmentId))
                .query((rs, n) -> JdbcValues.getUuid(rs, "deleted_by")).list();
        assertThat(rows).as("첨부 행 %s", attachmentId).hasSize(1);
        return rows.getFirst();
    }

    private String storageKey(String attachmentId) {
        return jdbc.sql("SELECT storage_key FROM attachments WHERE id = :id")
                .param("id", UUID.fromString(attachmentId)).query(String.class).single();
    }

    private long activities(String taskId, String type) {
        return jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE task_id = :t AND type = :type")
                .param("t", UUID.fromString(taskId)).param("type", type).query(Long.class).single();
    }

    private List<UUID> attachmentActivityActors(String taskId) {
        return jdbc.sql("""
                SELECT actor_id FROM task_activities
                 WHERE task_id = :t AND type = 'ATTACHMENT_DELETED' AND cause = 'USER'
                """).param("t", UUID.fromString(taskId))
                .query((rs, n) -> JdbcValues.getUuid(rs, "actor_id")).list();
    }

    private long audits(String eventType, String targetId) {
        return jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE event_type = :e AND target_id = :t")
                .param("e", eventType).param("t", UUID.fromString(targetId)).query(Long.class).single();
    }
}
