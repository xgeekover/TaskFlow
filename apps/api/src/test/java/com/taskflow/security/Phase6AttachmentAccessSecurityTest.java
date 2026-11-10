package com.taskflow.security;

import static com.taskflow.support.api.AttachmentApi.attachmentPath;
import static com.taskflow.support.api.AttachmentApi.commentAttachmentsPath;
import static com.taskflow.support.api.AttachmentApi.downloadPath;
import static com.taskflow.support.api.AttachmentApi.previewPath;
import static com.taskflow.support.api.AttachmentApi.taskAttachmentsPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Binary;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.NotificationApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * P6-T06 — 첨부 6 오퍼레이션의 권한 매트릭스와 접근 회수(테스트 전략 §6.2 M-26 ~ M-33, TS-10). 댓글 첨부 업로드
 * {@code uploadCommentAttachment}(M-30·M-31)는 collaboration 이 들어온 뒤(2단계) 넣었다: 작성자만 — VIEWER 작성자 허용, MANAGER·암묵 MANAGER
 * 도 남의 댓글은 403, 판정 순서 D-076·D-077 — 작성자가 아니면 403 이 삭제·보관 409 보다 먼저. 구현 작업자의 {@code attachment.*IntegrationTest} 는 믿지 않고 빈 열(참여자 VIEWER·워크스페이스
 * ADMIN/OWNER 의 암묵적 MANAGER·<b>프로젝트에서 제거된 이전 업로더</b>·<b>워크스페이스에서 제거된 이전 업로더</b>·강등된 워크스페이스 ADMIN)과
 * HEAD·OPTIONS·저장 위치 비노출을 쳤다.
 *
 * <p>셀 규칙(§6.1): 상태 + 계약 코드, 대조군(MANAGER·암묵 MANAGER 는 성공), 거부 뒤 부작용 없음(첨부 행·저장 파일·삭제 흔적), 404 =
 * 무작위 UUID 요청의 problem 과 필드 단위로 같음(존재 은닉 — 읽을 수 없으면 PDF 미리보기도 422 가 아니라 404), 본문에 내부 정보·이메일 없음.
 * 셀마다 새 Task·첨부를 만든다(셀 순서와 무관).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase6AttachmentAccessSecurityTest extends IntegrationTest {

    /** 열 — §6.1 행위자 + 접근을 잃은 이전 업로더 두 종류(§6.2 각주 ²). */
    enum Who {
        ANON, OTHER, NONMEM, REMOVED, LEFT_WORKSPACE, VIEWER, PARTICIPANT_VIEWER, MEMBER, MANAGER, WS_ADMIN, WS_OWNER
    }

    private static final Set<Who> STRANGERS = Set.of(Who.OTHER, Who.NONMEM, Who.REMOVED, Who.LEFT_WORKSPACE);

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;
    private SecurityWorld world;
    /** 프로젝트 구성원이었다가 제거된 이전 업로더. */
    private RegisteredUser leaver;
    /** 워크스페이스에서 제거된 이전 업로더(그 워크스페이스의 모든 프로젝트에서 빠졌다). */
    private RegisteredUser departed;
    private String leaverOwn;
    private String departedOwn;
    /** 접근을 잃기 전에 그 사람이 쓴 댓글(M-30 의 접근 회수 칸). */
    private String leaverComment;
    private String departedComment;

    @BeforeAll
    void createWorld() {
        api = new TestApi(mockMvc);
        world = SecurityWorld.create(api, "p6att");
        leaver = joinProject("leaver", "MEMBER");
        departed = joinProject("departed", "MEMBER");
        leaverOwn = AttachmentApi.uploadToTask(leaver, TaskApi.createTask(leaver, world.project, "secret-떠난 이의 업무"),
                "secret-떠난.png", Samples.png());
        departedOwn = AttachmentApi.uploadToTask(departed, TaskApi.createTask(departed, world.project, "secret-나간 이의 업무"),
                "secret-나간.png", Samples.png());
        leaverComment = CommentApi.createComment(leaver, TaskApi.createTask(leaver, world.project, "secret-떠난 이의 댓글 업무"),
                "secret-떠난 이의 댓글");
        departedComment = CommentApi.createComment(departed, TaskApi.createTask(departed, world.project,
                "secret-나간 이의 댓글 업무"), "secret-나간 이의 댓글");
        world.manager.browser().delete("/api/v1/projects/" + world.project + "/members/" + leaver.id()).expectStatus(204);
        world.owner.browser().delete("/api/v1/workspaces/" + world.w1 + "/members/" + departed.id()).expectStatus(204);
    }

    // ── 매트릭스 ───────────────────────────────────────────────────────────────────

    /**
     * 셀의 대상 — {@code task}(경로 Task), {@code attachment}(경로 첨부), {@code actor}(그 칸의 행위자를 새 사용자로 바꿀 때 — M-32 VIEWER 칸:
     * MEMBER 로 올린 뒤 VIEWER 로 강등된 업로더, 아니면 null), {@code comment}(경로 댓글 — 댓글 첨부 업로드 행).
     */
    private record Target(String task, String attachment, RegisteredUser actor, String comment) {

        Target(String task, String attachment) {
            this(task, attachment, null, null);
        }

        Target(String task, String attachment, RegisteredUser actor) {
            this(task, attachment, actor, null);
        }

        static Target comment(String task, String comment) {
            return new Target(task, null, null, comment);
        }
    }

    /** 응답 하나 — JSON·바이너리 응답을 같은 모양으로. */
    private record Outcome(int status, String code, Map<String, Object> problem, String text, String contentType) {

        static Outcome of(ApiResponse response) {
            return new Outcome(response.status(), response.code(),
                    response.code() == null ? Map.of() : response.problemWithoutTraceAndInstance(), response.body(),
                    response.raw().getContentType());
        }

        static Outcome of(Binary binary) {
            return new Outcome(binary.status(), binary.code(), binary.problemWithoutTraceAndInstance(),
                    binary.isProblem() ? binary.text() : "(바이너리)", binary.contentType());
        }
    }

    /**
     * 행 — {@code prepare} 는 그 셀의 행위자에게 맞는 새 대상을 만들고, {@code call} 은 행위자의 브라우저로 경로 ID 에 요청한다(404 셀은
     * 같은 요청을 무작위 UUID 로 한 번 더 보내 비교한다). {@code mutating} 이면 거부 뒤 부작용 없음을 본다.
     */
    private record Row(String operationId, String cell, Function<Who, Target> prepare,
            Function<Target, String> scopeOf, BiFunction<Client, String, Outcome> call, boolean mutating,
            Map<Who, Integer> expected, Map<Who, String> codes) {

        @Override
        public String toString() {
            return operationId + " (" + cell + ")";
        }
    }

    Stream<Row> rows() {
        return Stream.of(
                // M-26 — 목록(VIEWER 포함 읽기)
                new Row("listTaskAttachments", "M-26", who -> taskWithAttachment(who, "목록"),
                        Target::task, (client, task) -> Outcome.of(client.get(taskAttachmentsPath(task))), false,
                        readers(200), Map.of()),
                // M-29 — Task 업로드(MEMBER 이상)
                new Row("uploadTaskAttachment", "M-29", who -> new Target(task(who, "업로드"), null),
                        Target::task, (client, task) -> Outcome.of(AttachmentApi.upload(client, taskAttachmentsPath(task),
                                "secret-올림.png", Samples.png())), true,
                        writers(201, 403), Map.of(Who.VIEWER, "ACCESS_DENIED", Who.PARTICIPANT_VIEWER, "ACCESS_DENIED")),
                // M-27 — 래스터 미리보기
                new Row("previewAttachment", "M-27 PNG", who -> taskWithAttachment(who, "미리보기"),
                        Target::attachment, (client, id) -> Outcome.of(AttachmentApi.preview(client, id)), false,
                        readers(200), Map.of()),
                // TS-10 — 비래스터 미리보기: 읽을 수 있으면 422, 읽을 수 없으면 형식과 관계없이 404
                new Row("previewAttachment", "TS-10 PDF", this::pdfAttachment,
                        Target::attachment, (client, id) -> Outcome.of(AttachmentApi.preview(client, id)), false,
                        readers(422), readerCodes("PREVIEW_NOT_SUPPORTED")),
                // M-28 — 다운로드
                new Row("downloadAttachment", "M-28", this::pdfAttachment,
                        Target::attachment, (client, id) -> Outcome.of(AttachmentApi.download(client, id)), false,
                        readers(200), Map.of()),
                // M-32 — 자기가 올린 첨부 삭제(업로더 — 지금 VIEWER 여도)
                new Row("deleteAttachment", "M-32 본인 것", this::ownAttachment, Target::attachment,
                        (client, id) -> Outcome.of(AttachmentApi.delete(client, id)), true, ownDeletion(),
                        Map.of()),
                // M-33 — 남이 올린 첨부 삭제(MANAGER 만)
                new Row("deleteAttachment", "M-33 남의 것", this::othersAttachment, Target::attachment,
                        (client, id) -> Outcome.of(AttachmentApi.delete(client, id)), true, othersDeletion(),
                        Map.of(Who.VIEWER, "ACCESS_DENIED", Who.PARTICIPANT_VIEWER, "ACCESS_DENIED", Who.MEMBER,
                                "ACCESS_DENIED")),
                // M-30 — 자기 댓글에 첨부(작성자만 — VIEWER 작성자 포함, D-044). 접근을 잃은 이전 작성자는 자기 댓글이어도 404(§6.2 각주 ²)
                new Row("uploadCommentAttachment", "M-30 본인 댓글", this::ownComment, Target::comment,
                        this::uploadToComment, true, ownCommentUpload(), Map.of()),
                // M-31 — 남의 댓글에 첨부(MANAGER·암묵 MANAGER 도 403 — D-044)
                new Row("uploadCommentAttachment", "M-31 남의 댓글", this::othersComment, Target::comment,
                        this::uploadToComment, true, readers(403), Map.of()),
                // D-076·D-077 판정 순서 — 삭제된 자기 댓글: 작성자 409 COMMENT_DELETED, 읽을 수 없는 사람 404(= 무작위)
                new Row("uploadCommentAttachment", "D-077 삭제된 본인 댓글", who -> deletedComment(who, true),
                        Target::comment, this::uploadToComment, true, authorsOnly(409), authorCodes("COMMENT_DELETED")),
                // 같은 순서 — 삭제된 남의 댓글: 작성자가 아니면 403 이 삭제 409 보다 먼저(삭제 여부를 보기 전)
                new Row("uploadCommentAttachment", "D-077 삭제된 남의 댓글", who -> deletedComment(who, false),
                        Target::comment, this::uploadToComment, true, readers(403), Map.of()),
                // 같은 순서 — 보관된 Task 의 자기 댓글: 작성자 409 TASK_ARCHIVED(D-018)
                new Row("uploadCommentAttachment", "D-077 보관 Task 의 본인 댓글", this::archivedTaskOwnComment,
                        Target::comment, this::uploadToComment, true, authorsOnly(409), authorCodes("TASK_ARCHIVED")));
    }

    /** 댓글 첨부 업로드 한 번(파트 이름 {@code file}, PNG). */
    private Outcome uploadToComment(Client client, String commentId) {
        return Outcome.of(AttachmentApi.upload(client, commentAttachmentsPath(commentId), "secret-댓글 첨부.png",
                Samples.png()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rows")
    @Tag("M-26")
    @Tag("TS-10")
    void everyAttachmentOperationAnswersEveryActorAsTheMatrixSays(Row row) {
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<Who, Integer> cell : row.expected().entrySet()) {
            Who who = cell.getKey();
            Target target = row.prepare().apply(who);
            Client client = target.actor() != null ? target.actor().browser() : client(who);
            String scope = row.scopeOf().apply(target);
            String label = row + " × " + who;
            Snapshot before = snapshot(target);

            Outcome outcome = row.call().apply(client, scope);

            int expected = cell.getValue();
            softly.assertThat(outcome.status()).as("%s — 상태(본문 %s)", label, outcome.text()).isEqualTo(expected);
            switch (expected) {
                case 401 -> softly.assertThat(outcome.code()).as(label).isEqualTo("AUTHENTICATION_REQUIRED");
                case 404 -> {
                    softly.assertThat(outcome.code()).as(label).isEqualTo("RESOURCE_NOT_FOUND");
                    Outcome random = row.call().apply(client, UUID.randomUUID().toString());
                    softly.assertThat(outcome.problem()).as("%s — 존재 은닉: 무작위 UUID 와 필드 단위로 같다", label)
                            .isEqualTo(random.problem());
                }
                case 403 -> softly.assertThat(outcome.code()).as(label).isEqualTo("ACCESS_DENIED");
                case 409, 422 -> softly.assertThat(outcome.code()).as(label).isEqualTo(row.codes().get(who));
                default -> softly.assertThat(outcome.code()).as("%s — 성공 응답", label).isNull();
            }
            if (row.operationId().equals("listTaskAttachments") && expected == 200) {
                ApiResponse list = client.get(taskAttachmentsPath(target.task()));
                softly.assertThat(list.<List<String>>json("$.items[*].id")).as("%s — 목록에 포함", label)
                        .contains(target.attachment());
            }
            if (row.operationId().equals("previewAttachment") && expected == 200) {
                softly.assertThat(outcome.contentType()).as("%s — 판별한 래스터 형식", label).isEqualTo("image/png");
            }
            softly.assertThat(hasInternals(outcome.text())).as("%s — 내부 정보 없음: %s", label, outcome.text())
                    .isFalse();
            softly.assertThat(outcome.text()).as("%s — 이메일 없음(UserSummary)", label).doesNotContain("@example.com");
            if (expected >= 400) {
                softly.assertThat(outcome.text()).as("%s — 거부 본문에 파일명·제목 없음", label).doesNotContain("secret-");
            }
            if (row.mutating() && expected >= 400) {
                softly.assertThat(snapshot(target)).as("%s — 거부는 아무것도 바꾸지 않는다", label).isEqualTo(before);
            }
        }
        softly.assertAll();
    }

    /** 매트릭스가 Phase 6 의 구현된 첨부 오퍼레이션을 빠짐없이 덮는다({@code uploadCommentAttachment} 포함 — P6-T02 2단계에서 implemented). */
    @Test
    void theMatrixCoversEveryImplementedAttachmentOperation() {
        Set<String> covered = rows().map(Row::operationId).collect(Collectors.toCollection(TreeSet::new));
        assertThat(covered).containsAll(SecurityWorld.implementedOperations(6, Set.of("attachment")));
    }

    // ── 접근 회수 × 대상 상태 ──────────────────────────────────────────────────────────

    /**
     * 프로젝트에서 제거된 이전 업로더·워크스페이스에서 제거된 이전 업로더·강등된 워크스페이스 ADMIN(암묵적 MANAGER 를 잃음)은 대상 상태(활성
     * 이미지·PDF·삭제됨·보관 Task·하위 Task·보관 프로젝트의 활성/보관 Task)와 무관하게 <b>자기가 올린 것까지</b> 무작위 UUID 와 필드 단위로
     * 같은 404 다(§6.2 각주 ², AC-232). 권한은 매 요청 판정한다 — 다시 구성원이 되면 다음 요청부터 보인다(§6.1 규칙 5).
     */
    @Test
    @Tag("TS-10")
    @Tag("AC-232")
    void revokedAccessHidesEveryAttachmentStateExactlyLikeARandomIdUntilAccessReturns() {
        RegisteredUser formerUploader = joinProject("former", "MEMBER");
        RegisteredUser formerAdmin = api.register("p6att-former-admin");
        ProjectWorld.addWorkspaceMember(world.owner, world.w1, formerAdmin, "ADMIN");
        Map<String, String> targets = new LinkedHashMap<>();
        String active = TaskApi.createTask(formerUploader, world.project, "secret-활성");
        targets.put("활성 이미지(본인)", AttachmentApi.uploadToTask(formerUploader, active, "secret-a.png", Samples.png()));
        targets.put("활성 PDF(본인)", AttachmentApi.uploadToTask(formerUploader, active, "secret-b.pdf", Samples.pdf()));
        targets.put("암묵 MANAGER 가 올린 것", AttachmentApi.uploadToTask(formerAdmin, active, "secret-c.png", Samples.png()));
        String deleted = AttachmentApi.uploadToTask(formerUploader, active, "secret-d.png", Samples.png());
        AttachmentApi.delete(formerUploader.browser(), deleted).expectStatus(204);
        targets.put("삭제됨", deleted);
        String archivedTask = TaskApi.createTask(formerUploader, world.project, "secret-보관");
        targets.put("보관 Task", AttachmentApi.uploadToTask(formerUploader, archivedTask, "secret-e.png", Samples.png()));
        TaskApi.archive(formerUploader, archivedTask).expectStatus(200);
        String parent = TaskApi.createTask(formerUploader, world.project, "secret-부모");
        String subtask = TaskApi.createSubtask(formerUploader, world.project, parent, "secret-하위");
        targets.put("하위 Task", AttachmentApi.uploadToTask(formerUploader, subtask, "secret-f.png", Samples.png()));
        String closed = world.freshProject(world.uniqueName("secret-보관 프로젝트"), false);
        ProjectWorld.addProjectMember(world.manager, closed, formerUploader, "MEMBER");
        String closedActive = TaskApi.createTask(formerUploader, closed, "secret-보관 프로젝트 활성");
        String closedArchived = TaskApi.createTask(formerUploader, closed, "secret-보관 프로젝트 보관");
        targets.put("보관 프로젝트 활성 Task", AttachmentApi.uploadToTask(formerUploader, closedActive, "secret-g.png",
                Samples.png()));
        targets.put("보관 프로젝트 보관 Task", AttachmentApi.uploadToTask(formerUploader, closedArchived, "secret-h.png",
                Samples.png()));
        TaskApi.archive(formerUploader, closedArchived).expectStatus(200);
        // 보관된 프로젝트는 구성원 제거도 409(읽기 전용) — 보관하기 전에 뺀다
        world.manager.browser().delete("/api/v1/projects/" + closed + "/members/" + formerUploader.id())
                .expectStatus(204);
        world.manager.browser().post("/api/v1/projects/" + closed + "/archive",
                Map.of("version", ProjectWorld.projectVersion(world.manager, closed))).expectStatus(200);
        Map<String, String> taskTargets = Map.of("활성 Task", active, "보관 Task", archivedTask, "하위 Task", subtask,
                "보관 프로젝트 활성 Task", closedActive);

        // 접근을 잃는다: 두 프로젝트에서 빠지고(보관 프로젝트는 위에서), ADMIN 은 MEMBER 로 강등(어느 프로젝트의 구성원도 아니다)
        world.manager.browser().delete("/api/v1/projects/" + world.project + "/members/" + formerUploader.id())
                .expectStatus(204);
        changeWorkspaceRole(formerAdmin, "MEMBER");
        int activeBefore = activeAttachments(world.project) + activeAttachments(closed);

        SoftAssertions softly = new SoftAssertions();
        for (RegisteredUser lost : List.of(formerUploader, formerAdmin)) {
            Client browser = lost.browser();
            String random = UUID.randomUUID().toString();
            Map<String, Object> absentPreview = AttachmentApi.preview(browser, random).problemWithoutTraceAndInstance();
            Map<String, Object> absentDownload = AttachmentApi.download(browser, random).problemWithoutTraceAndInstance();
            Map<String, Object> absentDelete = AttachmentApi.delete(browser, random).problemWithoutTraceAndInstance();
            Map<String, Object> absentList = browser.get(taskAttachmentsPath(random)).problemWithoutTraceAndInstance();
            Map<String, Object> absentUpload = AttachmentApi.upload(browser, taskAttachmentsPath(random), "a.png",
                    Samples.png()).problemWithoutTraceAndInstance();
            softly.assertThat(absentPreview).containsEntry("code", "RESOURCE_NOT_FOUND");
            targets.forEach((label, id) -> {
                String cell = lost.displayName() + " × " + label;
                softly.assertThat(AttachmentApi.preview(browser, id).problemWithoutTraceAndInstance()).as(cell + " 미리보기")
                        .isEqualTo(absentPreview);
                softly.assertThat(AttachmentApi.download(browser, id).problemWithoutTraceAndInstance())
                        .as(cell + " 다운로드").isEqualTo(absentDownload);
                ApiResponse delete = AttachmentApi.delete(browser, id);
                softly.assertThat(delete.code() == null ? Map.of() : delete.problemWithoutTraceAndInstance())
                        .as(cell + " 삭제").isEqualTo(absentDelete);
            });
            taskTargets.forEach((label, task) -> {
                String cell = lost.displayName() + " × " + label;
                ApiResponse list = browser.get(taskAttachmentsPath(task));
                softly.assertThat(list.code() == null ? Map.of() : list.problemWithoutTraceAndInstance())
                        .as(cell + " 목록").isEqualTo(absentList);
                ApiResponse upload = AttachmentApi.upload(browser, taskAttachmentsPath(task), "a.png", Samples.png());
                softly.assertThat(upload.code() == null ? Map.of() : upload.problemWithoutTraceAndInstance())
                        .as(cell + " 업로드").isEqualTo(absentUpload);
                softly.assertThat(list.body() + upload.body()).as(cell).doesNotContain("secret-");
            });
        }
        softly.assertThat(activeAttachments(world.project) + activeAttachments(closed)).as("거부는 아무것도 바꾸지 않는다")
                .isEqualTo(activeBefore);

        // 권한 회수는 즉시이고 복귀도 즉시다 — 다시 VIEWER 가 되면 읽고, 업로더라 자기 것은 지운다(D-044)
        ProjectWorld.addProjectMember(world.manager, world.project, formerUploader, "VIEWER");
        softly.assertThat(AttachmentApi.download(formerUploader.browser(), targets.get("활성 PDF(본인)")).status())
                .as("다시 VIEWER — 다운로드").isEqualTo(200);
        softly.assertThat(AttachmentApi.delete(formerUploader.browser(), targets.get("암묵 MANAGER 가 올린 것")).code())
                .as("다시 VIEWER — 남의 것은 403").isEqualTo("ACCESS_DENIED");
        softly.assertThat(AttachmentApi.delete(formerUploader.browser(), targets.get("활성 이미지(본인)")).status())
                .as("다시 VIEWER — 자기가 올린 것은 지운다(업로더)").isEqualTo(204);
        changeWorkspaceRole(formerAdmin, "ADMIN");
        softly.assertThat(AttachmentApi.preview(formerAdmin.browser(), targets.get("보관 프로젝트 보관 Task")).status())
                .as("ADMIN 복귀 — 보관 프로젝트의 보관 Task 첨부도 읽는다").isEqualTo(200);
        softly.assertAll();
    }

    // ── HEAD · OPTIONS ────────────────────────────────────────────────────────────

    /**
     * {@code HEAD} 는 {@code GET} 핸들러를 그대로 타서 권한 판정이 같다 — 읽을 수 없는 사람에게는 무작위 UUID 와 같은 404(헤더로 크기·파일명이
     * 새지 않는다), 읽는 사람에게는 계약 헤더. {@code OPTIONS} 는 리소스를 보지 않으므로 실재·무작위 ID 가 같은 답이다(존재 오라클 없음).
     */
    @Test
    @Tag("TS-10")
    void headAndOptionsFollowTheSameRulesAsGet() {
        String task = TaskApi.createTask(world.member, world.project, "HEAD");
        String id = AttachmentApi.uploadToTask(world.member, task, "secret-머리.png", Samples.png());
        String random = UUID.randomUUID().toString();
        SoftAssertions softly = new SoftAssertions();
        for (String suffix : List.of("/preview", "/download")) {
            for (RegisteredUser stranger : List.of(world.outsider, world.nonMember, leaver, departed)) {
                MockHttpServletResponse real = head(stranger.browser(), attachmentPath(id) + suffix);
                MockHttpServletResponse absent = head(stranger.browser(), attachmentPath(random) + suffix);
                softly.assertThat(real.getStatus()).as("%s HEAD %s", stranger.displayName(), suffix).isEqualTo(404);
                softly.assertThat(real.getHeader("Content-Disposition")).as("파일명 없음").isNull();
                softly.assertThat(real.getHeader("Content-Length")).as("HEAD 404 의 길이 = 무작위 UUID 의 길이")
                        .isEqualTo(absent.getHeader("Content-Length"));
                softly.assertThat(real.getContentType()).isEqualTo(absent.getContentType());
            }
            MockHttpServletResponse reader = head(world.viewer.browser(), attachmentPath(id) + suffix);
            softly.assertThat(reader.getStatus()).as("VIEWER HEAD %s", suffix).isEqualTo(200);
            softly.assertThat(reader.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
            softly.assertThat(reader.getHeader("Content-Security-Policy")).isEqualTo("sandbox; default-src 'none'");
            softly.assertThat(reader.getHeader("Cache-Control")).isEqualTo("private, no-store");
            MockHttpServletResponse optionsReal = options(world.outsider.browser(), attachmentPath(id) + suffix);
            MockHttpServletResponse optionsRandom = options(world.outsider.browser(), attachmentPath(random) + suffix);
            softly.assertThat(optionsReal.getStatus()).isEqualTo(optionsRandom.getStatus());
            softly.assertThat(optionsReal.getHeader("Allow")).as("OPTIONS — 실재·무작위 같은 답")
                    .isEqualTo(optionsRandom.getHeader("Allow"));
        }
        softly.assertAll();
    }

    // ── 저장 위치 비노출 (TS-10) ─────────────────────────────────────────────────────

    /**
     * 저장 키·저장소 경로·임시 영역·내용 해시는 어떤 응답(본문·헤더)에도 없다 — 업로드·목록·미리보기·다운로드·활동 이력·거부(403·404·409·415·
     * 422)·그리고 <b>저장 파일이 사라진 500</b>(백업 불일치 — ADR-008 §6)까지. 500 은 고정 문장 + {@code traceId} 뿐이다(D-010).
     */
    @Test
    @Tag("TS-10")
    void storageKeysPathsAndHashesNeverLeaveTheServerEvenWhenTheFileIsGone() throws IOException {
        String task = TaskApi.createTask(world.member, world.project, "저장 위치");
        byte[] content = Samples.png();
        ApiResponse uploaded = AttachmentApi.upload(world.member.browser(), taskAttachmentsPath(task), "위치.png", content)
                .expectStatus(201);
        String id = uploaded.json("$.id");
        String key = jdbc.sql("SELECT storage_key FROM attachments WHERE id = ?").param(id).query(String.class).single();
        List<String> seen = new ArrayList<>();
        seen.add(uploaded.body() + headers(uploaded.raw()));
        ApiResponse list = world.viewer.browser().get(taskAttachmentsPath(task)).expectStatus(200);
        seen.add(list.body() + headers(list.raw()));
        Binary preview = AttachmentApi.preview(world.viewer.browser(), id).expectOk();
        seen.add(headers(preview.raw()));
        Binary download = AttachmentApi.download(world.viewer.browser(), id).expectOk();
        seen.add(headers(download.raw()));
        seen.add(world.viewer.browser().get(NotificationApi.activitiesPath(task)).expectStatus(200).body());
        seen.add(AttachmentApi.delete(world.viewer.browser(), id).expectProblem(403, "ACCESS_DENIED").body());
        seen.add(AttachmentApi.upload(world.member.browser(), taskAttachmentsPath(task), "위치.exe", content)
                .expectProblem(415, "FILE_TYPE_NOT_ALLOWED").body());
        seen.add(AttachmentApi.preview(world.outsider.browser(), id).text());

        Files.delete(attachmentStorageRoot().resolve(key)); // 저장 파일이 사라졌다(백업 불일치·디스크 오류)
        Binary gone = AttachmentApi.download(world.viewer.browser(), id);
        gone.expectProblem(500, "INTERNAL_ERROR");
        seen.add(gone.text() + headers(gone.raw()));
        Binary goneImage = AttachmentApi.preview(world.viewer.browser(), id);
        goneImage.expectProblem(500, "INTERNAL_ERROR");
        seen.add(goneImage.text());

        String root = attachmentStorageRoot().toString();
        String hex = HexFormat.of().formatHex(sha256(content));
        String base64 = Base64.getEncoder().encodeToString(sha256(content));
        SoftAssertions softly = new SoftAssertions();
        for (String text : seen) {
            softly.assertThat(text).as("응답에 저장 위치·해시 없음").doesNotContain(key)
                    .doesNotContain(root).doesNotContain(".staging").doesNotContain(hex).doesNotContainIgnoringCase(base64)
                    .doesNotContain("storage");
        }
        softly.assertThat(gone.problemWithoutTraceAndInstance()).as("500 은 고정 문장뿐")
                .containsEntry("detail", "An unexpected error occurred.").containsEntry("fieldErrors", List.of());
        softly.assertThat(gone.text()).doesNotContain("NoSuchFile").doesNotContain("Attachment " + id);
        softly.assertAll();
    }

    // ── 셀 준비 ────────────────────────────────────────────────────────────────────

    private static Map<Who, Integer> readers(int readerStatus) {
        Map<Who, Integer> cells = new EnumMap<>(Who.class);
        for (Who who : Who.values()) {
            cells.put(who, who == Who.ANON ? 401 : STRANGERS.contains(who) ? 404 : readerStatus);
        }
        return cells;
    }

    private static Map<Who, String> readerCodes(String code) {
        Map<Who, String> codes = new EnumMap<>(Who.class);
        for (Who who : Who.values()) {
            codes.put(who, code);
        }
        return codes;
    }

    private static Map<Who, Integer> writers(int writerStatus, int viewerStatus) {
        Map<Who, Integer> cells = readers(writerStatus);
        cells.put(Who.VIEWER, viewerStatus);
        cells.put(Who.PARTICIPANT_VIEWER, viewerStatus);
        return cells;
    }

    /** M-32 — OTHER·NONMEM 은 해당 없음(올린 적이 없다), 접근을 잃은 업로더는 404, 업로더는 지금 VIEWER 여도 204(D-044). */
    private static Map<Who, Integer> ownDeletion() {
        Map<Who, Integer> cells = new EnumMap<>(Who.class);
        cells.put(Who.ANON, 401);
        cells.put(Who.REMOVED, 404);
        cells.put(Who.LEFT_WORKSPACE, 404);
        for (Who who : List.of(Who.VIEWER, Who.MEMBER, Who.MANAGER, Who.WS_ADMIN, Who.WS_OWNER)) {
            cells.put(who, 204);
        }
        return cells;
    }

    /** 댓글을 쓸 수 있는 칸(작성자 칸) — VIEWER 도 댓글을 쓴다(D-013). */
    private static final List<Who> AUTHORS = List.of(Who.VIEWER, Who.PARTICIPANT_VIEWER, Who.MEMBER, Who.MANAGER,
            Who.WS_ADMIN, Who.WS_OWNER);

    /** M-30 — 작성자는 지금 VIEWER 여도 201(D-044), 접근을 잃은 이전 작성자는 자기 댓글이어도 404. OTHER·NONMEM 은 해당 없음(쓴 적이 없다). */
    private static Map<Who, Integer> ownCommentUpload() {
        Map<Who, Integer> cells = new EnumMap<>(Who.class);
        cells.put(Who.ANON, 401);
        cells.put(Who.REMOVED, 404);
        cells.put(Who.LEFT_WORKSPACE, 404);
        AUTHORS.forEach(who -> cells.put(who, 201));
        return cells;
    }

    /** 작성자 칸이 {@code authorStatus}, 읽을 수 없는 칸 404, 익명 401. */
    private static Map<Who, Integer> authorsOnly(int authorStatus) {
        Map<Who, Integer> cells = new EnumMap<>(Who.class);
        cells.put(Who.ANON, 401);
        cells.put(Who.OTHER, 404);
        cells.put(Who.NONMEM, 404);
        AUTHORS.forEach(who -> cells.put(who, authorStatus));
        return cells;
    }

    private static Map<Who, String> authorCodes(String code) {
        Map<Who, String> codes = new EnumMap<>(Who.class);
        AUTHORS.forEach(who -> codes.put(who, code));
        return codes;
    }

    /** M-33 — 읽는 사람 중 MANAGER(암묵 포함)만 204. */
    private static Map<Who, Integer> othersDeletion() {
        Map<Who, Integer> cells = readers(403);
        for (Who who : List.of(Who.MANAGER, Who.WS_ADMIN, Who.WS_OWNER)) {
            cells.put(who, 204);
        }
        return cells;
    }

    private Client client(Who who) {
        return switch (who) {
            case ANON -> api.anonymous();
            case OTHER -> world.outsider.browser();
            case NONMEM -> world.nonMember.browser();
            case REMOVED -> leaver.browser();
            case LEFT_WORKSPACE -> departed.browser();
            case VIEWER, PARTICIPANT_VIEWER -> world.viewer.browser();
            case MEMBER -> world.member.browser();
            case MANAGER -> world.manager.browser();
            case WS_ADMIN -> world.admin.browser();
            case WS_OWNER -> world.owner.browser();
        };
    }

    /** 새 Task — 참여자 VIEWER 칸이면 VIEWER 를 그 Task 의 참여자로 등록한다(참여는 권한을 주지 않는다 — D-020). */
    private String task(Who who, String title) {
        String task = TaskApi.createTask(world.member, world.project, "secret-" + title);
        if (who == Who.PARTICIPANT_VIEWER) {
            TaskApi.replaceParticipants(world.member, task, List.of(world.viewer.id())).expectStatus(200);
        }
        return task;
    }

    private Target taskWithAttachment(Who who, String title) {
        String task = task(who, title);
        return new Target(task, AttachmentApi.uploadToTask(world.member, task, "secret-" + title + ".png", Samples.png()));
    }

    private Target pdfAttachment(Who who) {
        String task = task(who, "PDF");
        return new Target(task, AttachmentApi.uploadToTask(world.member, task, "secret-문서.pdf", Samples.pdf()));
    }

    /** M-32 의 대상 — 그 행위자가 올린 첨부(VIEWER 칸은 MEMBER 로 올린 뒤 VIEWER 로 강등된 새 사용자, 접근을 잃은 칸은 준비해 둔 것). */
    private Target ownAttachment(Who who) {
        return switch (who) {
            case ANON -> taskWithAttachment(who, "익명 삭제");
            case REMOVED -> new Target(null, leaverOwn);
            case LEFT_WORKSPACE -> new Target(null, departedOwn);
            case VIEWER -> {
                RegisteredUser demoted = joinProject("demoted", "MEMBER");
                String task = TaskApi.createTask(demoted, world.project, "secret-강등 전 업무");
                String id = AttachmentApi.uploadToTask(demoted, task, "secret-강등 전.png", Samples.png());
                world.manager.browser().patch("/api/v1/projects/" + world.project + "/members/" + demoted.id(),
                        Map.of("role", "VIEWER", "version", world.memberVersion(world.project, demoted.id(), jdbc)))
                        .expectStatus(200);
                yield new Target(task, id, demoted);
            }
            default -> {
                RegisteredUser uploader = world.user(SecurityWorld.Actor.valueOf(who.name()));
                String task = TaskApi.createTask(world.member, world.project, "secret-본인 삭제");
                yield new Target(task, AttachmentApi.uploadToTask(uploader, task, "secret-본인.png", Samples.png()));
            }
        };
    }

    /** 그 칸의 행위자 자신(작성자 칸) — 익명·읽을 수 없는 칸은 대신 member 가 쓴다(그 칸은 어차피 401·404). */
    private RegisteredUser authorFor(Who who) {
        return who == Who.ANON || STRANGERS.contains(who) ? world.member
                : world.user(SecurityWorld.Actor.valueOf(who.name()));
    }

    /** M-30 의 대상 — 그 칸의 행위자가 쓴 댓글(접근을 잃은 칸은 접근을 잃기 전에 쓴 것). */
    private Target ownComment(Who who) {
        return switch (who) {
            case REMOVED -> Target.comment(null, leaverComment);
            case LEFT_WORKSPACE -> Target.comment(null, departedComment);
            default -> {
                String task = task(who, "댓글 첨부");
                yield Target.comment(task, CommentApi.createComment(authorFor(who), task, "secret-본인 댓글"));
            }
        };
    }

    /** M-31 의 대상 — 남이 쓴 댓글(MEMBER 칸은 MANAGER 가, 나머지는 MEMBER 가). */
    private Target othersComment(Who who) {
        String task = task(who, "남의 댓글");
        RegisteredUser author = who == Who.MEMBER ? world.manager : world.member;
        return Target.comment(task, CommentApi.createComment(author, task, "secret-남의 댓글"));
    }

    /** 작성자가 지운 댓글 — {@code own} 이면 그 칸의 행위자가 쓴 것, 아니면 남이 쓴 것. */
    private Target deletedComment(Who who, boolean own) {
        String task = task(who, "삭제된 댓글");
        RegisteredUser author = own ? authorFor(who) : who == Who.MEMBER ? world.manager : world.member;
        String comment = CommentApi.createComment(author, task, "secret-지울 댓글");
        CommentApi.delete(author, comment, 0).expectStatus(204);
        return Target.comment(task, comment);
    }

    /** 그 칸의 행위자가 쓴 댓글이 있는 Task 를 보관한다. */
    private Target archivedTaskOwnComment(Who who) {
        String task = task(who, "보관될 업무");
        String comment = CommentApi.createComment(authorFor(who), task, "secret-보관 전 댓글");
        TaskApi.archive(world.member, task).expectStatus(200);
        return Target.comment(task, comment);
    }

    private Target othersAttachment(Who who) {
        String task = task(who, "남의 것 삭제");
        RegisteredUser uploader = who == Who.MEMBER ? world.manager : world.member;
        return new Target(task, AttachmentApi.uploadToTask(uploader, task, "secret-남의 것.png", Samples.png()));
    }

    /** W1 의 새 사용자를 공유 프로젝트에 {@code role} 로 넣는다. */
    private RegisteredUser joinProject(String purpose, String role) {
        RegisteredUser user = api.register("p6att-" + purpose);
        ProjectWorld.addWorkspaceMember(world.owner, world.w1, user, "MEMBER");
        ProjectWorld.addProjectMember(world.manager, world.project, user, role);
        return user;
    }

    private void changeWorkspaceRole(RegisteredUser user, String role) {
        long version = jdbc.sql("SELECT version FROM workspace_members WHERE workspace_id = :w AND user_id = :u")
                .param("w", UUID.fromString(world.w1)).param("u", user.id()).query(Long.class).single();
        world.owner.browser().patch("/api/v1/workspaces/" + world.w1 + "/members/" + user.id(),
                Map.of("role", role, "version", version)).expectStatus(200);
    }

    // ── 상태 비교 ──────────────────────────────────────────────────────────────────

    /** 거부 전후 비교 — 대상 Task 의 첨부 행(삭제 여부 포함)·삭제 흔적·저장 파일 수. */
    private record Snapshot(List<String> attachments, int deletionTraces, int storedFiles) {
    }

    private Snapshot snapshot(Target target) {
        String task = target.task() != null ? target.task()
                : target.attachment() != null
                        ? jdbc.sql("SELECT task_id FROM attachments WHERE id = ?").param(target.attachment())
                                .query(String.class).single()
                        : jdbc.sql("SELECT task_id FROM task_comments WHERE id = ?").param(target.comment())
                                .query(String.class).single();
        List<String> rows = jdbc.sql("SELECT CONCAT(id, ':', COALESCE(CAST(deleted_at AS CHAR), 'active'))"
                        + " FROM attachments WHERE task_id = ? ORDER BY id")
                .param(task).query(String.class).list();
        int traces = target.attachment() == null ? 0
                : jdbc.sql("SELECT (SELECT COUNT(*) FROM audit_logs WHERE event_type = 'ATTACHMENT_DELETED'"
                        + " AND target_id = :id) + (SELECT COUNT(*) FROM task_activities WHERE type = 'ATTACHMENT_DELETED'"
                        + " AND JSON_VALUE(old_value, '$.attachmentId') = :id)")
                        .param("id", target.attachment()).query(Integer.class).single();
        return new Snapshot(rows, traces, storedFiles());
    }

    private int activeAttachments(String projectId) {
        return jdbc.sql("SELECT COUNT(*) FROM attachments a JOIN tasks t ON t.id = a.task_id"
                + " WHERE a.deleted_at IS NULL AND t.project_id = ?").param(UUID.fromString(projectId))
                .query(Integer.class).single();
    }

    /** 저장소의 일반 파일 수(임시 영역 포함). */
    static int storedFiles() {
        Path root = attachmentStorageRoot();
        try (Stream<Path> paths = Files.walk(root)) {
            return (int) paths.filter(Files::isRegularFile).count();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static MockHttpServletResponse head(Client browser, String path) {
        return browser.performOutsideContract(HttpMethod.HEAD, MockMvcRequestBuilders.head(path)).getResponse();
    }

    private static MockHttpServletResponse options(Client browser, String path) {
        return browser.performOutsideContract(HttpMethod.OPTIONS, MockMvcRequestBuilders.options(path)).getResponse();
    }

    private static String headers(MockHttpServletResponse response) {
        StringBuilder all = new StringBuilder();
        for (String name : response.getHeaderNames()) {
            all.append(name).append(": ").append(response.getHeaders(name)).append('\n');
        }
        return all.toString();
    }

    private static byte[] sha256(byte[] content) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(content);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean hasInternals(String text) {
        return java.util.regex.Pattern.compile(
                "(?i)exception|sqlstate|jdbc|stack ?trace|\\bat (com|org|java)\\.|com\\.taskflow|org\\.springframework")
                .matcher(text).find();
    }
}
