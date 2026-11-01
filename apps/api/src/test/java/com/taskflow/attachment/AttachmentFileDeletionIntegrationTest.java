package com.taskflow.attachment;

import static com.taskflow.support.api.AttachmentApi.uploadToTask;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.FailureTrigger;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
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
 * 첨부 삭제({@code deleteAttachment})의 파일 — D-078 P6-S-01: 메타데이터는 소프트 삭제 그대로, 바이너리는 <b>삭제가 커밋된 뒤</b> 디스크에서
 * 지운다(지운 첨부의 파일이 남아 "올리기 → 지우기" 반복으로 디스크를 채우지 않게). 롤백되면(소프트 삭제 뒤의 이력·감사 실패, 그 앞의 보관
 * 409) 파일은 남고 첨부도 그대로 내려받힌다. 커밋 뒤 지우기가 실패해도 응답(204)은 그대로이고 로그에는 첨부 ID·저장 키만 남는다(파일명 없음
 * — ADR-008 §6). 댓글 삭제 연쇄의 파일은 {@code collaboration.CommentAttachmentCascadeIntegrationTest}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
@Tag("P6-S-01")
class AttachmentFileDeletionIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "att-fdel");
    }

    /**
     * 업로더 본인의 삭제·MANAGER 의 남의 첨부 삭제 모두 커밋 뒤 그 첨부의 파일만 지운다 — 같은 Task·다른 Task 의 다른 첨부 파일은 그대로,
     * 행은 남는다(소프트 삭제 — 삭제자·시각). 임시 영역에도 아무것도 남지 않는다. 다시 지우면 404(D-048 A-17) — 바뀌는 것이 없다.
     */
    @Test
    void deletingAnAttachmentRemovesItsFileOnceTheDeletionCommits() throws IOException {
        String task = task("파일 삭제");
        String other = task("다른 Task");
        byte[] keptBytes = Samples.text("남을 내용");
        String own = uploadToTask(world.pmember1(), task, "내 것.pdf", Samples.pdf());
        String someoneElses = uploadToTask(world.pmember1(), task, "남의 것.png", Samples.png());
        String sameTask = uploadToTask(world.pmember1(), task, "같은 Task.txt", keptBytes);
        String otherTask = uploadToTask(world.pmember1(), other, "다른 Task.txt", keptBytes);
        assertThat(file(own)).exists();

        AttachmentApi.delete(world.pmember1().browser(), own).expectStatus(204);
        AttachmentApi.delete(world.manager1().browser(), someoneElses).expectStatus(204);

        assertThat(file(own)).as("업로더가 지운 첨부의 파일 — 커밋 뒤 사라진다").doesNotExist();
        assertThat(file(someoneElses)).as("MANAGER 가 지운 남의 첨부의 파일도").doesNotExist();
        assertThat(Files.readAllBytes(file(sameTask))).as("같은 Task 의 다른 첨부 파일은 그대로").isEqualTo(keptBytes);
        assertThat(Files.readAllBytes(file(otherTask))).as("다른 Task 의 첨부 파일은 그대로").isEqualTo(keptBytes);
        assertThat(deletedBy(own)).as("메타데이터는 소프트 삭제 — 행은 남는다").isEqualTo(world.pmember1().id());
        assertThat(deletedBy(someoneElses)).isEqualTo(world.manager1().id());
        assertThat(StorageFiles.staging()).isEmpty();

        AttachmentApi.delete(world.pmember1().browser(), own).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(Files.readAllBytes(file(sameTask))).isEqualTo(keptBytes);
    }

    /**
     * 소프트 삭제 <b>뒤</b>의 단계가 실패하면(활동 이력 INSERT·감사 INSERT 를 그 첨부에만 반응하는 테스트 트리거로 실패시킨다 — E-17)
     * 삭제 전체가 롤백된다: 500(내부 정보 없음), 행은 살아 있고 파일도 남아 같은 바이트가 내려받힌다 — 커밋 뒤 콜백은 롤백에서 불리지
     * 않는다(먼저 지웠다면 "메타데이터만 있고 파일 없음"이 됐을 것이다). 트리거를 걷으면 지워지고 파일도 사라진다.
     */
    @Test
    void aDeletionThatRollsBackAfterTheSoftDeleteKeepsTheFile() throws IOException {
        String task = task("롤백");
        byte[] content = Samples.text("롤백되면 남는다");
        String id = uploadToTask(world.pmember1(), task, "남을 파일.txt", content);

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "task_activities",
                "NEW.task_id = '" + task + "' AND NEW.type = 'ATTACHMENT_DELETED'")) {
            trigger.assertConcealedFailure(AttachmentApi.delete(world.pmember1().browser(), id));
        }
        assertIntact(id, content);

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "audit_logs",
                "NEW.target_id = '" + id + "'")) {
            trigger.assertConcealedFailure(AttachmentApi.delete(world.pmember1().browser(), id));
        }
        assertIntact(id, content);

        AttachmentApi.delete(world.pmember1().browser(), id).expectStatus(204);
        assertThat(file(id)).as("트리거를 걷으면 커밋되고 파일이 사라진다").doesNotExist();
    }

    /** 소프트 삭제 앞에서 거부되는 보관(D-018 — 409 {@code TASK_ARCHIVED}·{@code PROJECT_ARCHIVED})도 파일을 건드리지 않는다. */
    @Test
    void archivedTasksAndProjectsRejectTheDeletionAndKeepTheFile() throws IOException {
        byte[] content = Samples.text("보관");
        String task = task("보관될 Task");
        String onArchivedTask = uploadToTask(world.pmember1(), task, "보관 Task.txt", content);
        TaskApi.archive(world.manager1(), task).expectStatus(200);
        String closed = ProjectWorld.createProject(world.manager1(), world.w1(), "att-fdel 보관 프로젝트");
        ProjectWorld.addProjectMember(world.manager1(), closed, world.pmember1(), "MEMBER");
        String closedTask = TaskApi.createTask(world.manager1(), closed, "보관 프로젝트의 Task");
        String onClosedProject = uploadToTask(world.pmember1(), closedTask, "보관 프로젝트.txt", content);
        world.manager1().browser().post("/api/v1/projects/" + closed + "/archive",
                Map.of("version", ProjectWorld.projectVersion(world.manager1(), closed))).expectStatus(200);

        AttachmentApi.delete(world.pmember1().browser(), onArchivedTask).expectProblem(409, "TASK_ARCHIVED");
        AttachmentApi.delete(world.pmember1().browser(), onClosedProject).expectProblem(409, "PROJECT_ARCHIVED");

        assertIntact(onArchivedTask, content);
        assertIntact(onClosedProject, content);
    }

    /**
     * 커밋 뒤 파일을 지우지 못해도(키 자리에 비어 있지 않은 디렉터리 — 실제 어댑터의 {@code IOException}) 삭제는 성공한 그대로다: 204,
     * 소프트 삭제·활동 이력·감사가 남는다. 로그에는 첨부 ID·저장 키가 있고 <b>파일명은 없다</b>(카나리 — ADR-008 §6). 남은 것은 고아 정리
     * (P2)의 몫이다.
     */
    @Test
    void aFileThatCannotBeRemovedAfterTheCommitDoesNotChangeTheResponse(CapturedOutput output) throws IOException {
        String canary = "canary" + UUID.randomUUID().toString().substring(0, 8);
        String task = task("지우기 실패");
        String id = uploadToTask(world.pmember1(), task, canary + "-비밀 보고서.pdf", Samples.pdf());
        String key = storageKey(id);
        Path blocked = blockRemoval(key);
        try {
            AttachmentApi.delete(world.pmember1().browser(), id).expectStatus(204);

            assertThat(deletedBy(id)).as("삭제는 커밋됐다").isEqualTo(world.pmember1().id());
            assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE event_type = 'ATTACHMENT_DELETED' AND target_id = ?",
                    id)).isEqualTo(1);
            assertThat(count("SELECT COUNT(*) FROM task_activities WHERE task_id = ? AND type = 'ATTACHMENT_DELETED'",
                    task)).isEqualTo(1);
            AttachmentApi.download(world.pmember1().browser(), id).expectProblem(404, "RESOURCE_NOT_FOUND");
            assertThat(output.getAll()).as("지우기 실패는 첨부 ID·저장 키로 남는다").contains(id).contains(key);
            assertThat(output.getAll()).as("로그에 파일명 없음").doesNotContain(canary);
        } finally {
            deleteRecursively(blocked);
        }
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    private String task(String title) {
        return TaskApi.createTask(world.manager1(), world.p1(), title);
    }

    /** 첨부가 살아 있다 — 행(삭제 표시 없음)·같은 바이트의 파일과 다운로드(업로더 — 두 프로젝트 모두의 구성원). */
    private void assertIntact(String id, byte[] content) throws IOException {
        assertThat(deletedBy(id)).as("첨부 %s 는 지워지지 않았다", id).isNull();
        assertThat(file(id)).as("파일도 남는다").exists();
        assertThat(Files.readAllBytes(file(id))).isEqualTo(content);
        assertThat(AttachmentApi.download(world.pmember1().browser(), id).expectOk().body()).isEqualTo(content);
    }

    /** 키 자리의 파일을 비어 있지 않은 디렉터리로 바꿔 지우기가 실패하게 한다 — 돌려준 경로를 테스트가 지운다. */
    private static Path blockRemoval(String key) throws IOException {
        Path path = StorageFiles.of(key);
        Files.delete(path);
        Files.createDirectories(path);
        Files.write(path.resolve("blocker"), new byte[] {1});
        return path;
    }

    private static void deleteRecursively(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(path)) {
            for (Path each : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(each);
            }
        }
    }

    private Path file(String attachmentId) {
        return StorageFiles.of(storageKey(attachmentId));
    }

    private String storageKey(String attachmentId) {
        return jdbc.sql("SELECT storage_key FROM attachments WHERE id = ?").param(attachmentId).query(String.class)
                .single();
    }

    private UUID deletedBy(String attachmentId) {
        return jdbc.sql("SELECT CAST(deleted_by AS CHAR) FROM attachments WHERE id = ?").param(attachmentId)
                .query(String.class).optional().map(UUID::fromString).orElse(null);
    }

    private int count(String sql, String id) {
        return jdbc.sql(sql).param(id).query(Integer.class).single();
    }
}
