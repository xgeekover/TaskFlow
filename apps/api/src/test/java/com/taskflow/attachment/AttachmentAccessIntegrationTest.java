package com.taskflow.attachment;

import static com.taskflow.support.api.AttachmentApi.taskAttachmentsPath;
import static com.taskflow.support.api.AttachmentApi.upload;
import static com.taskflow.support.api.AttachmentApi.uploadToTask;
import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 첨부 권한 매트릭스(테스트 전략 §6.2 M-26~M-29·M-32·M-33 + WS-ADMIN — D-013·D-025·D-044)·보관(TS-12 — D-018)·삭제(TS-10, D-048 A-17)·
 * 권한 변경 즉시 반영. 404 셀은 무작위 UUID 와 같은 problem, 부정 셀마다 MANAGER 대조군, 거부 뒤 부작용 없음(§6.1 규칙). 경로에 프로젝트가
 * 없는 {@code /attachments/{id}…} 의 대상 상태 전부는 {@link AttachmentPathlessIdorIntegrationTest}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AttachmentAccessIntegrationTest extends IntegrationTest {

    private static final String RANDOM = "0192f1a0-0000-7000-8000-000000000000";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;
    private ProjectWorld world;
    private String task;
    private String image;
    private String pdf;

    @BeforeAll
    void createWorld() {
        api = new TestApi(mockMvc);
        world = ProjectWorld.create(api, "att-access");
        task = TaskApi.createTask(world.pmember1(), world.p1(), "권한 매트릭스");
        image = uploadToTask(world.pmember1(), task, "그림.png", Samples.png());
        pdf = uploadToTask(world.pmember1(), task, "문서.pdf", Samples.pdf());
    }

    // ── 읽기 (M-26·M-27·M-28) ──────────────────────────────────────────────────────

    @Test
    void readersSeeListPreviewAndDownloadAndOthersGetTheSame404AsARandomId() {
        SoftAssertions softly = new SoftAssertions();
        for (RegisteredUser reader : List.of(world.viewer1(), world.pmember1(), world.manager1(), world.owner1(),
                world.admin1())) {
            String who = reader.displayName();
            softly.assertThat(AttachmentApi.list(reader, task)).as(who).extracting(item -> item.get("id"))
                    .containsExactly(pdf, image); // 최신순
            softly.assertThat(AttachmentApi.preview(reader.browser(), image).status()).as(who).isEqualTo(200);
            softly.assertThat(AttachmentApi.preview(reader.browser(), pdf).code()).as(who + " PDF 미리보기")
                    .isEqualTo("PREVIEW_NOT_SUPPORTED");
            softly.assertThat(AttachmentApi.download(reader.browser(), pdf).body()).as(who).isEqualTo(Samples.pdf());
        }
        for (RegisteredUser outsider : List.of(world.outsider(), world.wsmember2())) {
            Client browser = outsider.browser();
            String who = outsider.displayName();
            Map<String, Object> absentTask = browser.get(taskAttachmentsPath(RANDOM)).expectStatus(404)
                    .problemWithoutTraceAndInstance();
            softly.assertThat(problem(browser.get(taskAttachmentsPath(task)))).as(who + " 목록").isEqualTo(absentTask);
            Map<String, Object> absentPreview = AttachmentApi.preview(browser, RANDOM).problemWithoutTraceAndInstance();
            softly.assertThat(AttachmentApi.preview(browser, image).problemWithoutTraceAndInstance()).as(who)
                    .isEqualTo(absentPreview);
            softly.assertThat(AttachmentApi.preview(browser, pdf).problemWithoutTraceAndInstance())
                    .as(who + " — 읽을 수 없으면 형식과 관계없이 404(422 아님 — TS-10)").isEqualTo(absentPreview);
            softly.assertThat(AttachmentApi.download(browser, pdf).problemWithoutTraceAndInstance()).as(who)
                    .isEqualTo(AttachmentApi.download(browser, RANDOM).problemWithoutTraceAndInstance());
            softly.assertThat(absentPreview).containsEntry("code", "RESOURCE_NOT_FOUND");
        }
        Client anonymous = api.anonymous();
        softly.assertThat(anonymous.get(taskAttachmentsPath(task)).code()).isEqualTo("AUTHENTICATION_REQUIRED");
        softly.assertThat(AttachmentApi.preview(anonymous, image).code()).isEqualTo("AUTHENTICATION_REQUIRED");
        softly.assertThat(AttachmentApi.download(anonymous, image).code()).isEqualTo("AUTHENTICATION_REQUIRED");
        softly.assertAll();
    }

    // ── 업로드 (M-29) ─────────────────────────────────────────────────────────────

    @Test
    void uploadNeedsMemberOrAboveAndReadAccess() {
        String target = TaskApi.createTask(world.pmember1(), world.p1(), "업로드 권한");
        Set<String> before = StorageFiles.all();

        upload(world.viewer1().browser(), taskAttachmentsPath(target), "a.png", Samples.png())
                .expectProblem(403, "ACCESS_DENIED");
        for (RegisteredUser outsider : List.of(world.outsider(), world.wsmember2())) {
            ApiResponse response = upload(outsider.browser(), taskAttachmentsPath(target), "a.png", Samples.png());
            assertThat(problem(response)).as(outsider.displayName()).isEqualTo(
                    problem(upload(outsider.browser(), taskAttachmentsPath(RANDOM), "a.png", Samples.png())));
            assertThat(response.code()).isEqualTo("RESOURCE_NOT_FOUND");
        }
        upload(api.anonymous(), taskAttachmentsPath(target), "a.png", Samples.png())
                .expectProblem(401, "AUTHENTICATION_REQUIRED");
        assertThat(rows(target)).isZero();
        assertThat(StorageFiles.all()).as("거부된 업로드는 파일을 남기지 않는다").isEqualTo(before);

        for (RegisteredUser writer : List.of(world.pmember1(), world.manager1(), world.owner1(), world.admin1())) {
            upload(writer.browser(), taskAttachmentsPath(target), "ok.png", Samples.png()).expectStatus(201);
        }
        assertThat(rows(target)).isEqualTo(4);
    }

    // ── 삭제 (M-32·M-33) ─────────────────────────────────────────────────────────────

    @Test
    void uploaderOrManagerDeletesOthersGet403Or404WithoutSideEffects() {
        String target = TaskApi.createTask(world.pmember1(), world.p1(), "삭제 권한");
        String byMember = uploadToTask(world.pmember1(), target, "멤버 것.png", Samples.png());
        RegisteredUser otherMember = projectMember("다른 멤버", "MEMBER");

        otherMember.browser().delete(AttachmentApi.attachmentPath(byMember)).expectProblem(403, "ACCESS_DENIED");
        world.viewer1().browser().delete(AttachmentApi.attachmentPath(byMember)).expectProblem(403, "ACCESS_DENIED");
        for (RegisteredUser outsider : List.of(world.outsider(), world.wsmember2())) {
            assertThat(problem(outsider.browser().delete(AttachmentApi.attachmentPath(byMember))))
                    .isEqualTo(problem(outsider.browser().delete(AttachmentApi.attachmentPath(RANDOM))))
                    .containsEntry("code", "RESOURCE_NOT_FOUND");
        }
        api.anonymous().delete(AttachmentApi.attachmentPath(byMember)).expectProblem(401, "AUTHENTICATION_REQUIRED");
        assertThat(AttachmentApi.list(world.viewer1(), target)).hasSize(1);
        assertThat(deletionTraces(byMember)).as("거부는 이력·감사를 남기지 않는다").isZero();

        // 대조군 — 업로더 본인, MANAGER(명시·암묵) 는 지운다
        world.pmember1().browser().delete(AttachmentApi.attachmentPath(byMember)).expectStatus(204);
        for (RegisteredUser manager : List.of(world.manager1(), world.owner1(), world.admin1())) {
            String someone = uploadToTask(world.pmember1(), target, "지울 것.png", Samples.png());
            manager.browser().delete(AttachmentApi.attachmentPath(someone)).expectStatus(204);
        }
        assertThat(AttachmentApi.list(world.viewer1(), target)).isEmpty();
    }

    @Test
    @Tag("AC-232")
    void anUploaderDemotedToViewerStillDeletesTheirOwnButARemovedOneCannot() {
        String target = TaskApi.createTask(world.pmember1(), world.p1(), "본인 삭제");
        RegisteredUser demoted = projectMember("강등될 멤버", "MEMBER");
        RegisteredUser removed = projectMember("제거될 멤버", "MEMBER");
        String mine = uploadToTask(demoted, target, "내 것.png", Samples.png());
        String theirs = uploadToTask(removed, target, "그 사람 것.png", Samples.png());

        changeRole(demoted, "VIEWER");
        upload(demoted.browser(), taskAttachmentsPath(target), "또.png", Samples.png())
                .expectProblem(403, "ACCESS_DENIED"); // 권한 변경이 같은 세션의 다음 요청부터 반영된다
        demoted.browser().delete(AttachmentApi.attachmentPath(mine)).expectStatus(204); // M-32 VIEWER 본인

        world.manager1().browser().delete("/api/v1/projects/" + world.p1() + "/members/" + removed.id())
                .expectStatus(204);
        assertThat(problem(removed.browser().delete(AttachmentApi.attachmentPath(theirs))))
                .as("주인이어도 접근을 잃으면 404(M-32 ²)")
                .isEqualTo(problem(removed.browser().delete(AttachmentApi.attachmentPath(RANDOM))));
        assertThat(AttachmentApi.preview(removed.browser(), theirs).code()).isEqualTo("RESOURCE_NOT_FOUND"); // AC-232
        assertThat(AttachmentApi.download(removed.browser(), theirs).code()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(removed.browser().get(taskAttachmentsPath(target)).code()).isEqualTo("RESOURCE_NOT_FOUND");
    }

    @Test
    void deletedAttachmentIsGoneEverywhereAndLeavesActivityAndAudit() {
        String target = TaskApi.createTask(world.pmember1(), world.p1(), "삭제 뒤");
        String id = uploadToTask(world.pmember1(), target, "지울 파일.pdf", Samples.pdf());
        long version = TaskApi.version(world.pmember1(), target);

        world.manager1().browser().delete(AttachmentApi.attachmentPath(id)).expectStatus(204);

        assertThat(AttachmentApi.list(world.manager1(), target)).isEmpty();
        Client browser = world.manager1().browser();
        assertThat(AttachmentApi.preview(browser, id).problemWithoutTraceAndInstance())
                .isEqualTo(AttachmentApi.preview(browser, RANDOM).problemWithoutTraceAndInstance());
        assertThat(AttachmentApi.download(browser, id).problemWithoutTraceAndInstance())
                .isEqualTo(AttachmentApi.download(browser, RANDOM).problemWithoutTraceAndInstance());
        assertThat(problem(browser.delete(AttachmentApi.attachmentPath(id))))
                .as("이미 삭제된 첨부를 다시 지우면 404(D-048 A-17 — 댓글의 204 와 의도된 차이)")
                .isEqualTo(problem(browser.delete(AttachmentApi.attachmentPath(RANDOM))));
        assertThat(TaskApi.version(world.manager1(), target)).isEqualTo(version);

        Map<String, Object> row = jdbc.sql("SELECT deleted_at, CAST(deleted_by AS CHAR) AS deleted_by FROM attachments"
                + " WHERE id = ?").param(id).query().singleRow();
        assertThat(row.get("deleted_at")).isNotNull();
        assertThat(row.get("deleted_by")).isEqualTo(world.manager1().id().toString());
        Map<String, Object> activity = jdbc.sql("SELECT cause, CAST(actor_id AS CHAR) AS actor_id, old_value, new_value"
                + " FROM task_activities WHERE task_id = ? AND type = 'ATTACHMENT_DELETED'").param(target).query()
                .singleRow();
        assertThat(activity).containsEntry("cause", "USER").containsEntry("actor_id", world.manager1().id().toString());
        assertThat((Object) activity.get("new_value")).isNull();
        assertThat(JsonPath.<Map<String, Object>>read((String) activity.get("old_value"), "$"))
                .containsExactly(Map.entry("attachmentId", id), Map.entry("fileName", "지울 파일.pdf"));
        Map<String, Object> audit = jdbc.sql("SELECT event_type, CAST(actor_id AS CHAR) AS actor_id,"
                + " CAST(workspace_id AS CHAR) AS workspace_id, CAST(project_id AS CHAR) AS project_id, target_type,"
                + " details FROM audit_logs WHERE target_id = ?").param(id).query().singleRow();
        assertThat(audit).containsEntry("event_type", "ATTACHMENT_DELETED").containsEntry("target_type", "ATTACHMENT")
                .containsEntry("actor_id", world.manager1().id().toString())
                .containsEntry("workspace_id", world.w1()).containsEntry("project_id", world.p1());
        Map<String, Object> details = JsonPath.read((String) audit.get("details"), "$");
        assertThat(details).containsEntry("taskId", target).containsKey("traceId");
        assertThat((String) audit.get("details")).as("파일명은 감사 상세에 넣지 않는다").doesNotContain("지울 파일");
    }

    // ── 보관 (TS-12 — D-018) ────────────────────────────────────────────────────────

    @Test
    void archivedTaskAttachmentsAreReadableButNotWritable() {
        String target = TaskApi.createTask(world.pmember1(), world.p1(), "보관될 업무");
        String id = uploadToTask(world.pmember1(), target, "보관 전.png", Samples.png());
        TaskApi.archive(world.pmember1(), target).expectStatus(200);

        upload(world.pmember1().browser(), taskAttachmentsPath(target), "보관 뒤.png", Samples.png())
                .expectProblem(409, "TASK_ARCHIVED");
        world.manager1().browser().delete(AttachmentApi.attachmentPath(id)).expectProblem(409, "TASK_ARCHIVED");
        upload(world.viewer1().browser(), taskAttachmentsPath(target), "보관 뒤.png", Samples.png())
                .expectProblem(403, "ACCESS_DENIED"); // 역할이 보관보다 먼저
        world.viewer1().browser().delete(AttachmentApi.attachmentPath(id)).expectProblem(403, "ACCESS_DENIED");

        assertThat(AttachmentApi.list(world.viewer1(), target)).extracting(item -> item.get("id")).containsExactly(id);
        AttachmentApi.preview(world.viewer1().browser(), id).expectOk();
        AttachmentApi.download(world.viewer1().browser(), id).expectOk();
        assertThat(rows(target)).isEqualTo(1);
    }

    @Test
    void archivedProjectComesBeforeArchivedTask() {
        String project = ProjectWorld.createProject(world.manager1(), world.w1(), "보관될 프로젝트");
        ProjectWorld.addProjectMember(world.manager1(), project, world.pmember1(), "MEMBER");
        String active = TaskApi.createTask(world.pmember1(), project, "활성");
        String archived = TaskApi.createTask(world.pmember1(), project, "보관");
        String id = uploadToTask(world.pmember1(), active, "그림.png", Samples.png());
        TaskApi.archive(world.pmember1(), archived).expectStatus(200);
        world.manager1().browser().post("/api/v1/projects/" + project + "/archive",
                Map.of("version", ProjectWorld.projectVersion(world.manager1(), project))).expectStatus(200);

        upload(world.pmember1().browser(), taskAttachmentsPath(active), "a.png", Samples.png())
                .expectProblem(409, "PROJECT_ARCHIVED");
        upload(world.pmember1().browser(), taskAttachmentsPath(archived), "a.png", Samples.png())
                .expectProblem(409, "PROJECT_ARCHIVED"); // 바깥부터
        world.manager1().browser().delete(AttachmentApi.attachmentPath(id)).expectProblem(409, "PROJECT_ARCHIVED");
        AttachmentApi.preview(world.pmember1().browser(), id).expectOk();
        AttachmentApi.download(world.pmember1().browser(), id).expectOk();
        assertThat(AttachmentApi.list(world.pmember1(), active)).hasSize(1);
    }

    // ── 도구 ──────────────────────────────────────────────────────────────────────

    /** W1 의 새 구성원을 P1 에 {@code role} 로 넣는다(변경하는 셀마다 새 대상 — DI-2). */
    private RegisteredUser projectMember(String purpose, String role) {
        RegisteredUser user = api.register("att-access-" + role.toLowerCase(java.util.Locale.ROOT), "ko",
                purpose + " " + System.nanoTime());
        ProjectWorld.addWorkspaceMember(world.owner1(), world.w1(), user, "MEMBER");
        ProjectWorld.addProjectMember(world.manager1(), world.p1(), user, role);
        return user;
    }

    private void changeRole(RegisteredUser member, String role) {
        world.manager1().browser().patch("/api/v1/projects/" + world.p1() + "/members/" + member.id(),
                Map.of("version", ProjectWorld.memberVersion(world.manager1(), world.p1(), member.id()), "role", role))
                .expectStatus(200);
    }

    private static Map<String, Object> problem(ApiResponse response) {
        return response.code() == null ? Map.of() : response.problemWithoutTraceAndInstance();
    }

    private int rows(String taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM attachments WHERE task_id = ?").param(taskId).query(Integer.class)
                .single();
    }

    /** 그 첨부의 삭제 흔적(활동 이력 ATTACHMENT_DELETED + 감사) 수. */
    private int deletionTraces(String attachmentId) {
        int activities = jdbc.sql("SELECT COUNT(*) FROM task_activities WHERE type = 'ATTACHMENT_DELETED'"
                + " AND JSON_VALUE(old_value, '$.attachmentId') = ?").param(attachmentId).query(Integer.class).single();
        int audits = jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE target_id = ?").param(attachmentId)
                .query(Integer.class).single();
        return activities + audits;
    }
}
