package com.taskflow.attachment;

import static com.taskflow.support.api.AttachmentApi.attachmentPath;
import static com.taskflow.support.api.AttachmentApi.taskAttachmentsPath;
import static com.taskflow.support.api.AttachmentApi.upload;
import static com.taskflow.support.api.AttachmentApi.uploadToTask;

import com.taskflow.attachment.application.AttachmentService;
import com.taskflow.attachment.application.UploadedFile;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Binary;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 경로에 프로젝트가 없는 {@code /attachments/{id}/preview|download}·{@code DELETE /attachments/{id}} 와 Task 경로
 * {@code /tasks/{id}/attachments}(GET·POST) 의 존재 은닉 — 대상 상태 전부 × 읽을 수 없는 사람(OTHER·NONMEM) 의 응답이 <b>무작위 UUID 와
 * problem 필드 단위로 같다</b>(P4-T05 방식, D-010·TS-10, NFR-002): 활성 이미지·PDF(비래스터 — 422 가 아니라 404)·삭제됨·댓글 첨부·보관
 * Task·하위 Task·보관 프로젝트(활성·보관 Task) 의 첨부, 그리고 다른 종류의 ID(Task·프로젝트·사용자·댓글·워크스페이스). 이름·내부 정보 없음,
 * 부작용 없음. 읽을 수 있는 사람에게는 상태가 보인다(VIEWER 삭제 → 403 이 보관 판정보다 먼저, MANAGER 삭제 → 바깥부터 409).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AttachmentPathlessIdorIntegrationTest extends IntegrationTest {

    private static final Pattern INTERNALS = Pattern.compile(
            "(?i)exception|sqlstate|jdbc|stack ?trace|\\bat (com|org|java)\\.|com\\.taskflow|org\\.springframework"
                    + "|storage|staging|select .* from");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    AttachmentService attachments;

    @Autowired
    ProjectAccessService projectAccess;

    @Autowired
    IdGenerator ids;

    @Autowired
    Clock clock;

    private ProjectWorld world;
    private final Map<String, String> attachmentTargets = new LinkedHashMap<>();
    private final Map<String, String> taskTargets = new LinkedHashMap<>();
    private String commentId;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "att-idor");
        RegisteredUser member = world.pmember1();
        String project = world.p1();
        String active = TaskApi.createTask(member, project, "secret-활성 업무");
        String archived = TaskApi.createTask(member, project, "secret-보관 업무");
        String parent = TaskApi.createTask(member, project, "secret-부모");
        String subtask = TaskApi.createSubtask(member, project, parent, "secret-하위");

        attachmentTargets.put("활성 이미지", uploadToTask(member, active, "secret-그림.png", Samples.png()));
        attachmentTargets.put("활성 PDF", uploadToTask(member, active, "secret-문서.pdf", Samples.pdf()));
        String deleted = uploadToTask(member, active, "secret-지움.png", Samples.png());
        member.browser().delete(attachmentPath(deleted)).expectStatus(204);
        attachmentTargets.put("삭제된 첨부", deleted);
        UUID comment = SqlCommentTarget.insertComment(jdbc, ids, clock, UUID.fromString(active), member.id());
        commentId = comment.toString();
        attachmentTargets.put("댓글 첨부", attachments.storeForComment(member.id(),
                new UploadedFile("secret-댓글.png", Samples.png().length, new ByteArrayResource(Samples.png())),
                new SqlCommentTarget(jdbc, projectAccess, member.id(), comment)).id().toString());
        attachmentTargets.put("보관 Task 의 첨부", uploadToTask(member, archived, "secret-보관.png", Samples.png()));
        TaskApi.archive(member, archived).expectStatus(200);
        attachmentTargets.put("하위 Task 의 첨부", uploadToTask(member, subtask, "secret-하위.png", Samples.png()));

        String closed = ProjectWorld.createProject(world.manager1(), world.w1(), "secret-보관 프로젝트");
        ProjectWorld.addProjectMember(world.manager1(), closed, member, "MEMBER");
        ProjectWorld.addProjectMember(world.manager1(), closed, world.viewer1(), "VIEWER");
        String closedActive = TaskApi.createTask(member, closed, "secret-보관 프로젝트 활성");
        String closedArchived = TaskApi.createTask(member, closed, "secret-보관 프로젝트 보관");
        attachmentTargets.put("보관 프로젝트 활성 Task 의 첨부", uploadToTask(member, closedActive, "secret-a.png", Samples.png()));
        attachmentTargets.put("보관 프로젝트 보관 Task 의 첨부",
                uploadToTask(member, closedArchived, "secret-b.png", Samples.png()));
        TaskApi.archive(member, closedArchived).expectStatus(200);
        world.manager1().browser().post("/api/v1/projects/" + closed + "/archive",
                Map.of("version", ProjectWorld.projectVersion(world.manager1(), closed))).expectStatus(200);

        taskTargets.put("활성 Task", active);
        taskTargets.put("보관 Task", archived);
        taskTargets.put("하위 Task", subtask);
        taskTargets.put("보관 프로젝트의 활성 Task", closedActive);
        taskTargets.put("보관 프로젝트의 보관 Task", closedArchived);
    }

    @Test
    void attachmentIdEndpointsHideEveryTargetStateExactlyLikeARandomId() {
        Map<String, String> probes = new LinkedHashMap<>(attachmentTargets);
        probes.put("Task ID", taskTargets.get("활성 Task"));
        probes.put("프로젝트 ID", world.p1());
        probes.put("워크스페이스 ID", world.w1());
        probes.put("사용자 ID", world.pmember1().id().toString());
        probes.put("댓글 ID", commentId);
        int activeBefore = activeAttachments();
        int tracesBefore = traces();

        SoftAssertions softly = new SoftAssertions();
        for (RegisteredUser outsider : List.of(world.outsider(), world.wsmember2())) {
            Client browser = outsider.browser();
            String random = UUID.randomUUID().toString();
            Map<String, Object> absentPreview = AttachmentApi.preview(browser, random).problemWithoutTraceAndInstance();
            Map<String, Object> absentDownload = AttachmentApi.download(browser, random).problemWithoutTraceAndInstance();
            Map<String, Object> absentDelete = problem(AttachmentApi.delete(browser, random));
            softly.assertThat(absentPreview).containsEntry("code", "RESOURCE_NOT_FOUND").containsEntry("status", 404);
            probes.forEach((label, id) -> {
                String cell = outsider.displayName() + " × " + label;
                Binary preview = AttachmentApi.preview(browser, id);
                softly.assertThat(preview.problemWithoutTraceAndInstance()).as("%s 미리보기", cell)
                        .isEqualTo(absentPreview);
                Binary download = AttachmentApi.download(browser, id);
                softly.assertThat(download.problemWithoutTraceAndInstance()).as("%s 다운로드", cell)
                        .isEqualTo(absentDownload);
                ApiResponse delete = AttachmentApi.delete(browser, id);
                softly.assertThat(problem(delete)).as("%s 삭제", cell).isEqualTo(absentDelete);
                for (String body : List.of(preview.text(), download.text(), delete.body())) {
                    softly.assertThat(body).as("%s — 이름·내부 정보 없음", cell).doesNotContain("secret");
                    softly.assertThat(INTERNALS.matcher(body).find()).as("%s — %s", cell, body).isFalse();
                }
            });
        }
        softly.assertThat(activeAttachments()).as("거부는 아무것도 지우지 않는다").isEqualTo(activeBefore);
        softly.assertThat(traces()).as("거부는 이력·감사를 남기지 않는다").isEqualTo(tracesBefore);
        softly.assertAll();
    }

    @Test
    void taskPathEndpointsHideEveryTaskStateExactlyLikeARandomId() {
        Map<String, String> probes = new LinkedHashMap<>(taskTargets);
        probes.put("첨부 ID", attachmentTargets.get("활성 이미지"));
        probes.put("프로젝트 ID", world.p1());
        probes.put("댓글 ID", commentId);

        SoftAssertions softly = new SoftAssertions();
        for (RegisteredUser outsider : List.of(world.outsider(), world.wsmember2())) {
            Client browser = outsider.browser();
            String random = UUID.randomUUID().toString();
            Map<String, Object> absentList = problem(browser.get(taskAttachmentsPath(random)));
            Map<String, Object> absentUpload = problem(upload(browser, taskAttachmentsPath(random), "a.png",
                    Samples.png()));
            softly.assertThat(absentUpload).containsEntry("code", "RESOURCE_NOT_FOUND");
            probes.forEach((label, id) -> {
                String cell = outsider.displayName() + " × " + label;
                ApiResponse list = browser.get(taskAttachmentsPath(id));
                softly.assertThat(problem(list)).as("%s 목록", cell).isEqualTo(absentList);
                ApiResponse uploaded = upload(browser, taskAttachmentsPath(id), "a.png", Samples.png());
                softly.assertThat(problem(uploaded)).as("%s 업로드", cell).isEqualTo(absentUpload);
                softly.assertThat(list.body() + uploaded.body()).as(cell).doesNotContain("secret");
            });
        }
        softly.assertAll();
    }

    @Test
    void readersSeeStatesInTheContractOrder() {
        SoftAssertions softly = new SoftAssertions();
        Client viewer = world.viewer1().browser();
        Client manager = world.manager1().browser();
        String random = UUID.randomUUID().toString();
        Map<String, Object> absent = problem(AttachmentApi.delete(manager, random));
        attachmentTargets.forEach((label, id) -> {
            if (label.equals("삭제된 첨부")) {
                softly.assertThat(problem(AttachmentApi.delete(viewer, id))).as("VIEWER × " + label).isEqualTo(absent);
                softly.assertThat(problem(AttachmentApi.delete(manager, id))).as("MANAGER × " + label)
                        .isEqualTo(absent);
                softly.assertThat(AttachmentApi.preview(viewer, id).code()).isEqualTo("RESOURCE_NOT_FOUND");
                return;
            }
            softly.assertThat(AttachmentApi.delete(viewer, id).code()).as("VIEWER × %s — 역할이 보관보다 먼저", label)
                    .isEqualTo("ACCESS_DENIED");
            softly.assertThat(AttachmentApi.download(viewer, id).status()).as("VIEWER × %s 다운로드(보관 포함)", label)
                    .isEqualTo(200);
            softly.assertThat(AttachmentApi.preview(viewer, id).code()).as("VIEWER × %s 미리보기", label)
                    .isEqualTo(label.equals("활성 PDF") ? "PREVIEW_NOT_SUPPORTED" : null);
        });
        softly.assertThat(AttachmentApi.delete(manager, attachmentTargets.get("보관 Task 의 첨부")).code())
                .isEqualTo("TASK_ARCHIVED");
        softly.assertThat(AttachmentApi.delete(manager, attachmentTargets.get("보관 프로젝트 활성 Task 의 첨부")).code())
                .isEqualTo("PROJECT_ARCHIVED");
        softly.assertThat(AttachmentApi.delete(manager, attachmentTargets.get("보관 프로젝트 보관 Task 의 첨부")).code())
                .as("바깥부터 — PROJECT_ARCHIVED 가 TASK_ARCHIVED 보다 먼저").isEqualTo("PROJECT_ARCHIVED");
        softly.assertAll();
    }

    private static Map<String, Object> problem(ApiResponse response) {
        return response.code() == null ? Map.of() : response.problemWithoutTraceAndInstance();
    }

    private int activeAttachments() {
        return jdbc.sql("SELECT COUNT(*) FROM attachments a JOIN tasks t ON t.id = a.task_id"
                        + " WHERE a.deleted_at IS NULL AND t.project_id IN (SELECT id FROM projects WHERE workspace_id = ?)")
                .param(world.w1()).query(Integer.class).single();
    }

    private int traces() {
        int activities = jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE type = 'ATTACHMENT_DELETED'"
                + " AND project_id IN (SELECT id FROM projects WHERE workspace_id = ?)").param(world.w1())
                .query(Integer.class).single();
        int audits = jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE event_type = 'ATTACHMENT_DELETED'"
                + " AND workspace_id = ?").param(world.w1()).query(Integer.class).single();
        return activities + audits;
    }
}
