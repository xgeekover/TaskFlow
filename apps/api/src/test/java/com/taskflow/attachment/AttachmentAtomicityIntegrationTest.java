package com.taskflow.attachment;

import static com.taskflow.support.api.AttachmentApi.taskAttachmentsPath;
import static com.taskflow.support.api.AttachmentApi.upload;
import static com.taskflow.support.api.AttachmentApi.uploadToTask;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.attachment.application.AttachmentService;
import com.taskflow.attachment.application.UploadedFile;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.support.FailureTrigger;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.time.Clock;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 원자성 (D-073 — ADR-008 §3.3 처리 단계, 테스트 전략 E-17·U-15): 메타데이터 트랜잭션의 어느 단계가 실패해도(첨부 INSERT·활동 이력) 행은
 * 없고 저장 위치로 옮긴 파일은 지워진다 — 500 은 traceId 뿐(카나리·SQL 없음). 삭제의 감사 기록이 실패하면 삭제도 되돌려진다(같은 트랜잭션).
 * 댓글 삭제 연쇄({@code softDeleteByComment})는 전부 아니면 전무. 파일 단계 실패(이동 실패 → 행 없음)는 {@code AttachmentServiceTest}.
 * 실패는 그 테스트의 고유 ID 에만 반응하는 테스트 전용 트리거로 만든다(운영 코드에 훅 없음).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AttachmentAtomicityIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    AttachmentService attachments;

    @Autowired
    ProjectAccessService projectAccess;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    IdGenerator ids;

    @Autowired
    Clock clock;

    private ProjectWorld world;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "att-atomic");
    }

    @Test
    void failingActivityRecordRollsBackTheRowAndRemovesTheMovedFile() {
        String task = task("이력 실패");
        Set<String> before = StorageFiles.all();

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "task_activities",
                "NEW.task_id = '" + task + "' AND NEW.type = 'ATTACHMENT_ADDED'")) {
            trigger.assertConcealedFailure(upload(world.pmember1().browser(), taskAttachmentsPath(task), "a.png",
                    Samples.png()));
        }

        assertThat(rows(task)).isZero();
        assertThat(StorageFiles.all()).as("옮긴 파일·임시 파일 모두 남지 않는다").isEqualTo(before);
    }

    @Test
    void failingMetadataInsertRemovesTheMovedFile() {
        String task = task("행 실패");
        Set<String> before = StorageFiles.all();

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "attachments",
                "NEW.task_id = '" + task + "'")) {
            trigger.assertConcealedFailure(upload(world.pmember1().browser(), taskAttachmentsPath(task), "a.pdf",
                    Samples.pdf()));
        }

        assertThat(rows(task)).isZero();
        assertThat(StorageFiles.all()).isEqualTo(before);
        assertThat(activities(task, "ATTACHMENT_ADDED")).isZero();
    }

    @Test
    void failingAuditRecordUndoesTheDeletion() {
        String task = task("감사 실패");
        String id = uploadToTask(world.pmember1(), task, "남을 파일.png", Samples.png());

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "audit_logs",
                "NEW.target_id = '" + id + "'")) {
            trigger.assertConcealedFailure(world.manager1().browser().delete(AttachmentApi.attachmentPath(id)));
        }

        assertThat(AttachmentApi.list(world.viewer1(), task)).extracting(item -> item.get("id")).containsExactly(id);
        AttachmentApi.download(world.viewer1().browser(), id).expectOk();
        assertThat(activities(task, "ATTACHMENT_DELETED")).isZero();
    }

    @Test
    void commentCascadeIsAllOrNothing() {
        String task = task("연쇄 실패");
        UUID member = world.pmember1().id();
        UUID comment = SqlCommentTarget.insertComment(jdbc, ids, clock, UUID.fromString(task), member);
        for (String name : new String[] {"하나.txt", "둘.txt"}) {
            byte[] content = Samples.text(name);
            attachments.storeForComment(member, new UploadedFile(name, content.length, new ByteArrayResource(content)),
                    new SqlCommentTarget(jdbc, projectAccess, member, comment));
        }
        String second = jdbc.sql("SELECT CAST(id AS CHAR) FROM attachments WHERE comment_id = ? ORDER BY created_at DESC,"
                + " id DESC LIMIT 1").param(comment).query(String.class).single();

        try (FailureTrigger ignored = FailureTrigger.arm(jdbc, "BEFORE INSERT", "task_activities",
                "NEW.task_id = '" + task + "' AND JSON_VALUE(NEW.old_value, '$.attachmentId') = '" + second + "'")) {
            assertThatThrownBy(() -> transactions.executeWithoutResult(
                    status -> attachments.softDeleteByComment(member, UUID.fromString(task), comment)))
                    .isInstanceOf(RuntimeException.class);
        }

        assertThat(jdbc.sql("SELECT COUNT(*) FROM attachments WHERE comment_id = ? AND deleted_at IS NULL")
                .param(comment).query(Integer.class).single()).as("첫 첨부의 삭제도 되돌려진다").isEqualTo(2);
        assertThat(activities(task, "ATTACHMENT_DELETED")).isZero();
    }

    private String task(String title) {
        return TaskApi.createTask(world.pmember1(), world.p1(), title);
    }

    private int rows(String task) {
        return jdbc.sql("SELECT COUNT(*) FROM attachments WHERE task_id = ?").param(task).query(Integer.class).single();
    }

    private int activities(String task, String type) {
        return jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE task_id = ? AND type = ?").params(task, type)
                .query(Integer.class).single();
    }
}
