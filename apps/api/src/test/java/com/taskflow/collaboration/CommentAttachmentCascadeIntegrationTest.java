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
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 댓글 삭제 → 그 댓글의 첨부 소프트 삭제 (TS-11 "그 댓글의 첨부도 함께 소프트 삭제", AC-206, D-046·ADR-008 §3.8·D-076 — attachment 의
 * {@code softDeleteByComment} 를 같은 트랜잭션에서). 삭제된 첨부는 목록·미리보기·다운로드 어디에도 없고(404), 첨부마다 활동 이력
 * {@code ATTACHMENT_DELETED} 가, 감사는 {@code COMMENT_DELETED} 한 건만 남는다. 연쇄가 실패하면 댓글 삭제도 롤백된다(E-17). 지운 첨부의
 * 파일은 댓글 삭제가 <b>커밋된 뒤</b> 디스크에서 사라지고(D-078 P6-S-01), 롤백되면(연쇄 중·연쇄 뒤 감사 실패) 남는다. 커밋 뒤 지우기가
 * 실패해도 응답은 그대로이고 로그에 파일명이 없다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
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
     * 다운로드는 404(첨부 경로의 404 본문 — 없는 첨부와 같다), 두 파일은 커밋 뒤 디스크에서 사라진다(D-078 — 답글·Task 첨부의 파일은
     * 그대로). 다시 지워도(204) 바뀌는 것이 없다.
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
        assertThat(storedFile(png)).as("D-078: 지운 댓글 첨부의 파일은 커밋 뒤 디스크에서 사라진다").doesNotExist();
        assertThat(storedFile(txt)).as("D-078: 그 댓글의 첨부 전부").doesNotExist();
        assertThat(storedFile(onReply)).as("답글의 첨부 파일은 그대로").exists();
        assertThat(storedFile(onTask)).as("Task 첨부 파일은 그대로").exists();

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
        assertThat(storedFile(attachment)).as("커밋되면 파일도 사라진다").doesNotExist();
    }

    /**
     * 연쇄가 <b>끝난 뒤</b>의 단계(감사 {@code COMMENT_DELETED})가 실패하면 — 첨부 소프트 삭제와 커밋 뒤 콜백 등록까지 마친 다음의 롤백 —
     * 댓글·첨부가 모두 되살아나고 두 파일도 디스크에 그대로다(D-078: 콜백은 커밋에서만 불린다). 그 앞의 버전 충돌(409 — 연쇄 전 거부)도
     * 파일을 건드리지 않는다. 트리거를 걷으면 지워지고 두 파일이 사라진다.
     */
    @Test
    @Tag("P6-S-01")
    void aCommentDeletionThatFailsAfterTheCascadeKeepsEveryFile() {
        String task = task("연쇄 뒤 실패");
        String comment = createComment(world.pmember1(), task, "지워지지 않을 댓글");
        String first = uploadToComment(world.pmember1(), comment, "하나.txt", Samples.text("1"));
        String second = uploadToComment(world.pmember1(), comment, "둘.png", Samples.png());
        long activitiesBefore = activities(task, "ATTACHMENT_DELETED");

        CommentApi.delete(world.pmember1(), comment, 7).expectProblem(409, "VERSION_CONFLICT");
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "audit_logs",
                "NEW.target_id = '" + comment + "' AND NEW.event_type = 'COMMENT_DELETED'")) {
            trigger.assertConcealedFailure(CommentApi.delete(world.pmember1(), comment, 0));
        }

        assertIntact(task, comment, first, activitiesBefore);
        assertThat(deletedBy(second)).isNull();
        assertThat(storedFile(second)).as("연쇄 뒤에 롤백돼도 파일은 남는다").exists();

        CommentApi.delete(world.pmember1(), comment, 0).expectStatus(204);
        assertThat(storedFile(first)).doesNotExist();
        assertThat(storedFile(second)).doesNotExist();
    }

    /**
     * 커밋 뒤 한 파일을 지우지 못해도(키 자리에 비어 있지 않은 디렉터리 — 실제 어댑터의 {@code IOException}) 댓글 삭제는 204 그대로이고
     * 다른 첨부의 파일은 지워진다. 로그에는 첨부 ID·저장 키만 있고 파일명은 없다(카나리 — ADR-008 §6).
     */
    @Test
    @Tag("P6-S-01")
    void aCascadeFileThatCannotBeRemovedDoesNotChangeTheResponse(CapturedOutput output) throws IOException {
        String canary = "canary" + UUID.randomUUID().toString().substring(0, 8);
        String task = task("연쇄 지우기 실패");
        String comment = createComment(world.pmember1(), task, "첨부 둘");
        String stuck = uploadToComment(world.pmember1(), comment, canary + "-막힌.txt", Samples.text("s"));
        String removed = uploadToComment(world.pmember1(), comment, canary + "-지워질.txt", Samples.text("r"));
        Path blocked = storedFile(stuck);
        Files.delete(blocked);
        Files.createDirectories(blocked);
        Files.write(blocked.resolve("blocker"), new byte[] {1});
        try {
            CommentApi.delete(world.pmember1(), comment, 0).expectStatus(204);

            assertThat(deletedBy(stuck)).as("삭제는 커밋됐다").isEqualTo(world.pmember1().id());
            assertThat(deletedBy(removed)).isEqualTo(world.pmember1().id());
            assertThat(storedFile(removed)).as("한 파일의 실패가 나머지를 막지 않는다").doesNotExist();
            assertThat(output.getAll()).as("지우기 실패는 첨부 ID·저장 키로 남는다").contains(stuck)
                    .contains(storageKey(stuck));
            assertThat(output.getAll()).as("로그에 파일명 없음").doesNotContain(canary);
        } finally {
            Files.deleteIfExists(blocked.resolve("blocker"));
            Files.deleteIfExists(blocked);
        }
    }

    private void assertIntact(String task, String comment, String attachment, long activitiesBefore) {
        assertThat(CommentApi.find(world.viewer1(), task, comment)).containsEntry("deleted", false)
                .containsEntry("body", "지워지지 않을 댓글").containsEntry("version", 0);
        assertThat(deletedBy(attachment)).as("첨부도 살아 있다").isNull();
        assertThat(storedFile(attachment)).as("롤백되면 파일도 남는다(D-078)").exists();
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

    /** 첨부의 저장 파일 경로(통합 테스트 저장소 — JVM 에 하나). */
    private Path storedFile(String attachmentId) {
        return IntegrationTest.attachmentStorageRoot().resolve(storageKey(attachmentId));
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
