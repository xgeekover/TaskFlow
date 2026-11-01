package com.taskflow.collaboration;

import static com.taskflow.support.api.CommentApi.commentPath;
import static com.taskflow.support.api.CommentApi.commentsPath;
import static com.taskflow.support.api.CommentApi.createComment;
import static com.taskflow.support.api.CommentApi.deletePath;
import static com.taskflow.support.api.CommentApi.reply;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 댓글 권한 매트릭스(testing-strategy §6.2 M-20~M-25 + 워크스페이스 OWNER·ADMIN 의 암묵적 MANAGER — D-013)와 존재 은닉(IDOR — D-010).
 *
 * <ul>
 *   <li>행위자: ANON(유효한 CSRF 토큰은 가진 익명), OTHER(다른 워크스페이스), NONMEM(같은 워크스페이스·프로젝트 비구성원), VIEWER,
 *       MEMBER, MANAGER, WS_ADMIN·WS_OWNER(구성원 행 없는 암묵적 MANAGER), 그리고 각주 ² 의 "예전에 구성원으로서 쓴 댓글의 주인이 제거됨".</li>
 *   <li>IDOR: 경로에 프로젝트가 없는 {@code /comments/{id}}(수정·삭제)와 {@code /tasks/{id}/comments}(목록·작성)를 대상 상태 전부(활성·답글·
 *       삭제된 댓글·보관 Task 의 댓글·보관 프로젝트의 댓글·다른 프로젝트·다른 워크스페이스·다른 종류의 ID)로 쳐서 OTHER·NONMEM 의 응답이
 *       무작위 UUID 의 problem 과 필드 단위로 같은지(이름·본문 없음, 부작용 없음) 본다. 답글의 부모로 남의 댓글을 보내도 "없는 부모"와 같은
 *       422 다.</li>
 * </ul>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CommentAccessIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;
    private ProjectWorld world;

    private enum Actor { ANON, OTHER, NONMEM, VIEWER, MEMBER, MANAGER, WS_ADMIN, WS_OWNER }

    @BeforeAll
    void createWorld() {
        api = new TestApi(mockMvc);
        world = ProjectWorld.create(api, "caccess");
    }

    // ── M-20 ~ M-25 ─────────────────────────────────────────────────────────────────

    /** M-20 목록·M-21 작성: ANON 401, OTHER·NONMEM 404, VIEWER 이상(암묵적 MANAGER 포함) 2xx — VIEWER 도 댓글을 쓴다(D-013). */
    @Test
    @Tag("M-20")
    @Tag("M-21")
    void everyReaderListsAndWritesCommentsAndNobodyElseCan() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "M-20·M-21");
        Map<Actor, Integer> listExpected = expect(401, 404, 404, 200, 200, 200, 200, 200);
        Map<Actor, Integer> createExpected = expect(401, 404, 404, 201, 201, 201, 201, 201);

        SoftAssertions softly = new SoftAssertions();
        for (Actor actor : Actor.values()) {
            softly.assertThat(client(actor).get(commentsPath(task)).status()).as("목록 × %s", actor)
                    .isEqualTo(listExpected.get(actor));
            ApiResponse created = client(actor).post(commentsPath(task), Map.of("body", "작성 " + actor));
            softly.assertThat(created.status()).as("작성 × %s — %s", actor, created.body())
                    .isEqualTo(createExpected.get(actor));
            if (created.status() == 201) {
                softly.assertThat(created.<String>json("$.author.id")).as("작성자 × %s", actor)
                        .isEqualTo(user(actor).id().toString());
            }
        }
        softly.assertAll();
        assertThat(commentCount(task)).as("VIEWER·MEMBER·MANAGER·WS_ADMIN·WS_OWNER 의 댓글만").isEqualTo(5);
    }

    /**
     * M-22 본인 것 수정·M-24 본인 것 삭제: 프로젝트를 읽을 수 있는 작성자 누구나 2xx(VIEWER 포함). 각주 ² — 구성원으로서 쓴 댓글의 주인이
     * 프로젝트에서 제거되면 주인이어도 404(읽을 권한이 없으면 존재를 숨긴다). ANON 401.
     */
    @Test
    @Tag("M-22")
    @Tag("M-24")
    void authorsEditAndDeleteTheirOwnCommentsWhileTheyCanReadTheProject() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "M-22·M-24");
        SoftAssertions softly = new SoftAssertions();
        for (Actor actor : List.of(Actor.VIEWER, Actor.MEMBER, Actor.MANAGER, Actor.WS_ADMIN, Actor.WS_OWNER)) {
            String own = createComment(user(actor), task, "내 댓글 " + actor);
            softly.assertThat(CommentApi.update(user(actor), own, 0, "내가 고침").status()).as("수정 × %s", actor)
                    .isEqualTo(200);
            softly.assertThat(CommentApi.delete(user(actor), own, 1).status()).as("삭제 × %s", actor).isEqualTo(204);
        }
        String anonymousTarget = createComment(world.pmember1(), task, "익명 대상");
        softly.assertThat(api.anonymous().patch(commentPath(anonymousTarget), Map.of("version", 0, "body", "x"))
                .status()).as("수정 × ANON").isEqualTo(401);
        softly.assertThat(api.anonymous().delete(deletePath(anonymousTarget, 0)).status()).as("삭제 × ANON")
                .isEqualTo(401);
        softly.assertAll();

        RegisteredUser leaver = api.register("caccess-leaver", "ko", "caccess 떠날 사람");
        ProjectWorld.addWorkspaceMember(world.owner1(), world.w1(), leaver, "MEMBER");
        ProjectWorld.addProjectMember(world.manager1(), world.p1(), leaver, "MEMBER");
        String leftBehind = createComment(leaver, task, "떠나기 전에 쓴 댓글");
        world.manager1().browser().delete("/api/v1/projects/" + world.p1() + "/members/" + leaver.id())
                .expectStatus(204);
        ApiResponse random = CommentApi.update(leaver, UUID.randomUUID().toString(), 0, "x");
        ApiResponse edit = CommentApi.update(leaver, leftBehind, 0, "제거된 뒤 수정").expectProblem(404, "RESOURCE_NOT_FOUND");
        ApiResponse delete = CommentApi.delete(leaver, leftBehind, 0).expectProblem(404, "RESOURCE_NOT_FOUND");
        assertThat(edit.problemWithoutTraceAndInstance()).isEqualTo(random.problemWithoutTraceAndInstance());
        assertThat(delete.problemWithoutTraceAndInstance()).isEqualTo(random.problemWithoutTraceAndInstance());
        assertThat(CommentApi.find(world.viewer1(), task, leftBehind)).containsEntry("body", "떠나기 전에 쓴 댓글")
                .containsEntry("version", 0);
    }

    /**
     * M-23 남의 것 수정: OTHER·NONMEM 404, VIEWER·MEMBER·MANAGER·WS_ADMIN·WS_OWNER <b>403</b>(MANAGER 도 — 작성자만, D-013). M-25 남의 것
     * 삭제: OTHER·NONMEM 404, VIEWER·MEMBER 403, MANAGER·WS_ADMIN·WS_OWNER 204. 거부된 요청은 댓글을 바꾸지 않는다.
     */
    @Test
    @Tag("M-23")
    @Tag("M-25")
    void othersCommentsAreEditedByNobodyAndDeletedOnlyByManagers() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "M-23·M-25");
        Map<Actor, Integer> editExpected = expect(401, 404, 404, 403, 403, 403, 403, 403);
        Map<Actor, Integer> deleteExpected = expect(401, 404, 404, 403, 403, 204, 204, 204);

        SoftAssertions softly = new SoftAssertions();
        for (Actor actor : Actor.values()) {
            RegisteredUser author = actor == Actor.MEMBER ? world.viewer1() : world.pmember1();
            String target = createComment(author, task, "남의 댓글 — " + actor);
            ApiResponse edit = client(actor).patch(commentPath(target), Map.of("version", 0, "body", "남이 고침"));
            softly.assertThat(edit.status()).as("수정 × %s — %s", actor, edit.body()).isEqualTo(editExpected.get(actor));
            softly.assertThat(CommentApi.find(world.viewer1(), task, target)).as("수정 거부 뒤 그대로 × %s", actor)
                    .containsEntry("body", "남의 댓글 — " + actor).containsEntry("version", 0);
            ApiResponse delete = client(actor).delete(deletePath(target, 0));
            softly.assertThat(delete.status()).as("삭제 × %s — %s", actor, delete.body())
                    .isEqualTo(deleteExpected.get(actor));
            softly.assertThat(CommentApi.find(world.viewer1(), task, target).get("deleted")).as("삭제 결과 × %s", actor)
                    .isEqualTo(deleteExpected.get(actor) == 204);
        }
        softly.assertAll();
    }

    /** CSRF 헤더가 없는 쓰기(위조 요청) → 403 {@code CSRF_INVALID}, 아무것도 바뀌지 않는다(SameSite 에만 기대지 않는다 — CLAUDE.md §5). */
    @Test
    @Tag("C-01")
    void writesWithoutTheCsrfHeaderAreRejectedWithoutEffect() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "CSRF");
        String own = createComment(world.pmember1(), task, "CSRF 대상");
        Client forged = world.pmember1().browser().withoutCsrfHeader();

        forged.post(commentsPath(task), Map.of("body", "위조 작성")).expectProblem(403, "CSRF_INVALID");
        forged.patch(commentPath(own), Map.of("version", 0, "body", "위조 수정")).expectProblem(403, "CSRF_INVALID");
        forged.delete(deletePath(own, 0)).expectProblem(403, "CSRF_INVALID");
        AttachmentApi.send(forged, AttachmentApi.commentAttachmentsPath(own),
                AttachmentApi.filePart("file", "위조.txt", "text/plain", Samples.text("x")),
                AttachmentApi.textPart("_csrf", world.pmember1().browser().csrfToken()))
                .expectProblem(403, "CSRF_INVALID"); // multipart 의 _csrf 필드는 읽지 않는다 — 헤더 전용(D-012a)

        assertThat(commentCount(task)).isEqualTo(1);
        assertThat(CommentApi.find(world.viewer1(), task, own)).containsEntry("body", "CSRF 대상")
                .containsEntry("deleted", false).containsEntry("version", 0).containsEntry("attachments", List.of());
    }

    // ── IDOR ─────────────────────────────────────────────────────────────────────

    /** @param outsiders 다른 워크스페이스(W2 — OTHER 자신의 것)의 대상 — OTHER 에게는 읽을 수 있는 리소스라 OTHER 셀에서 뺀다 */
    private record Target(String label, String id, boolean outsiders) {

        Target(String label, String id) {
            this(label, id, false);
        }
    }

    /**
     * 경로에 프로젝트가 없는 {@code PATCH·DELETE /comments/{id}} — 대상 상태 전부 × OTHER·NONMEM → 404 이고 problem 이 무작위 UUID 의 것과
     * 필드 단위로 같다(존재·삭제·보관·종류를 알 수 없다). 응답에 본문·제목 없음, DB 는 그대로. 같은 대상을 읽을 수 있는 VIEWER(작성자 아님)는
     * 대상 상태와 무관하게 403 — 역할이 상태 판정보다 먼저다(삭제·보관된 댓글이어도).
     */
    @Test
    @Tag("TS-01")
    @Tag("IDOR")
    void pathlessCommentEndpointsHideEveryTargetStateExactlyLikeRandomIds() {
        Foreign foreign = foreignWorld();
        List<Target> targets = new ArrayList<>(foreign.comments());
        targets.addAll(foreign.otherIds());
        List<Map<String, Object>> before = commentRows();

        SoftAssertions softly = new SoftAssertions();
        for (Actor actor : List.of(Actor.OTHER, Actor.NONMEM)) {
            Client browser = client(actor);
            Map<String, Function<String, ApiResponse>> operations = new LinkedHashMap<>();
            operations.put("updateComment", id -> browser.patch(commentPath(id), Map.of("version", 0, "body", "엿보기")));
            operations.put("deleteComment", id -> browser.delete(deletePath(id, 0)));
            for (Map.Entry<String, Function<String, ApiResponse>> operation : operations.entrySet()) {
                Map<String, Object> absent = operation.getValue().apply(UUID.randomUUID().toString())
                        .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();
                for (Target target : targets) {
                    if (actor == Actor.OTHER && target.outsiders()) {
                        continue;
                    }
                    String cell = operation.getKey() + " × " + actor + " × " + target.label();
                    ApiResponse response = operation.getValue().apply(target.id());
                    softly.assertThat(response.status()).as("%s — %s", cell, response.body()).isEqualTo(404);
                    softly.assertThat(response.code()).as(cell).isEqualTo("RESOURCE_NOT_FOUND");
                    softly.assertThat(response.problemWithoutTraceAndInstance()).as("%s — 무작위 UUID 와 같은 problem", cell)
                            .isEqualTo(absent);
                    softly.assertThat(response.body()).as("%s — 본문·이름 없음", cell).doesNotContain("secret");
                }
            }
        }
        for (Target target : foreign.readableByViewer()) {
            ApiResponse edit = CommentApi.update(world.viewer1(), target.id(), 0, "남의 댓글");
            softly.assertThat(edit.code()).as("VIEWER 수정 × %s — 역할이 먼저: %s", target.label(), edit.body())
                    .isEqualTo("ACCESS_DENIED");
            ApiResponse delete = CommentApi.delete(world.viewer1(), target.id(), 0);
            softly.assertThat(delete.code()).as("VIEWER 삭제 × %s — 역할이 먼저: %s", target.label(), delete.body())
                    .isEqualTo("ACCESS_DENIED");
        }
        softly.assertAll();
        assertThat(commentRows()).as("거부된 요청은 아무것도 바꾸지 않았다").isEqualTo(before);
    }

    /**
     * {@code GET·POST /tasks/{id}/comments} — 대상 Task 상태 전부(활성·보관·보관 프로젝트·다른 프로젝트·다른 워크스페이스·다른 종류의 ID) ×
     * OTHER·NONMEM → 무작위 UUID 와 같은 404, 제목·본문 없음, 댓글이 생기지 않는다.
     */
    @Test
    @Tag("TS-01")
    @Tag("IDOR")
    void taskScopedCommentEndpointsHideEveryTaskStateExactlyLikeRandomIds() {
        Foreign foreign = foreignWorld();
        List<Target> targets = new ArrayList<>(foreign.tasks());
        foreign.comments().forEach(comment -> targets.add(new Target("댓글 ID — " + comment.label(), comment.id(),
                comment.outsiders())));
        List<Map<String, Object>> before = commentRows();

        SoftAssertions softly = new SoftAssertions();
        for (Actor actor : List.of(Actor.OTHER, Actor.NONMEM)) {
            Client browser = client(actor);
            Map<String, Function<String, ApiResponse>> operations = new LinkedHashMap<>();
            operations.put("listComments", id -> browser.get(commentsPath(id)));
            operations.put("createComment", id -> browser.post(commentsPath(id), Map.of("body", "엿보기")));
            for (Map.Entry<String, Function<String, ApiResponse>> operation : operations.entrySet()) {
                Map<String, Object> absent = operation.getValue().apply(UUID.randomUUID().toString())
                        .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();
                for (Target target : targets) {
                    if (actor == Actor.OTHER && target.outsiders()) {
                        continue;
                    }
                    String cell = operation.getKey() + " × " + actor + " × " + target.label();
                    ApiResponse response = operation.getValue().apply(target.id());
                    softly.assertThat(response.status()).as("%s — %s", cell, response.body()).isEqualTo(404);
                    softly.assertThat(response.problemWithoutTraceAndInstance()).as("%s — 무작위 UUID 와 같은 problem", cell)
                            .isEqualTo(absent);
                    softly.assertThat(response.body()).as("%s — 제목·본문 없음", cell).doesNotContain("secret");
                }
            }
        }
        softly.assertAll();
        assertThat(commentRows()).isEqualTo(before);
    }

    /**
     * 경로에 프로젝트가 없는 {@code POST /comments/{id}/attachments} — 대상 상태 전부(활성·답글·삭제된 댓글·보관 Task·보관 프로젝트·다른
     * 프로젝트·다른 워크스페이스·다른 종류의 ID) × OTHER·NONMEM → 무작위 UUID 와 같은 404(본문·이름 없음), 첨부 행·저장 파일이 생기지 않는다.
     * 같은 대상에 읽을 수 있는 VIEWER(작성자 아님)는 상태와 무관하게 403 — 작성자 판정이 상태 판정보다 먼저다.
     */
    @Test
    @Tag("TS-10")
    @Tag("IDOR")
    void commentAttachmentUploadsHideEveryTargetStateExactlyLikeRandomIds() {
        Foreign foreign = foreignWorld();
        List<Target> targets = new ArrayList<>(foreign.comments());
        targets.addAll(foreign.otherIds());
        long attachmentsBefore = attachmentRows();
        Set<String> filesBefore = CommentAttachmentIntegrationTest.storedFiles();

        SoftAssertions softly = new SoftAssertions();
        for (Actor actor : List.of(Actor.OTHER, Actor.NONMEM)) {
            Client browser = client(actor);
            Map<String, Object> absent = AttachmentApi.uploadToComment(browser, UUID.randomUUID().toString(), "x.txt",
                    Samples.text("x")).expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();
            for (Target target : targets) {
                if (actor == Actor.OTHER && target.outsiders()) {
                    continue;
                }
                String cell = "uploadCommentAttachment × " + actor + " × " + target.label();
                ApiResponse response = AttachmentApi.uploadToComment(browser, target.id(), "엿보기.txt",
                        Samples.text("x"));
                softly.assertThat(response.status()).as("%s — %s", cell, response.body()).isEqualTo(404);
                softly.assertThat(response.problemWithoutTraceAndInstance()).as("%s — 무작위 UUID 와 같은 problem", cell)
                        .isEqualTo(absent);
                softly.assertThat(response.body()).as("%s — 본문·이름 없음", cell).doesNotContain("secret");
            }
        }
        for (Target target : foreign.readableByViewer()) {
            ApiResponse response = AttachmentApi.uploadToComment(world.viewer1().browser(), target.id(), "남의.txt",
                    Samples.text("x"));
            softly.assertThat(response.code()).as("VIEWER × %s — 작성자 판정이 먼저: %s", target.label(), response.body())
                    .isEqualTo("ACCESS_DENIED");
        }
        softly.assertAll();
        assertThat(attachmentRows()).as("첨부 행이 생기지 않았다").isEqualTo(attachmentsBefore);
        assertThat(CommentAttachmentIntegrationTest.storedFiles()).as("파일이 남지 않았다").isEqualTo(filesBefore);
    }

    /**
     * 답글의 부모로 남의 댓글(다른 워크스페이스·읽을 수 없는 프로젝트·읽을 수 있는 다른 프로젝트·같은 프로젝트의 다른 Task 의 활성·삭제·답글·
     * 보관 프로젝트의 댓글)을 보내면 "없는 부모"와 같은 422 {@code INVALID_PARENT_COMMENT} — 다른 Task 댓글의 삭제 여부(409)도 드러나지
     * 않는다(참조 판정이 먼저 — D-065 원칙). 답글은 생기지 않는다.
     */
    @Test
    @Tag("TS-11")
    @Tag("IDOR")
    void foreignParentsAreIndistinguishableFromMissingOnes() {
        Foreign foreign = foreignWorld();
        String task = TaskApi.createTask(world.manager1(), world.p1(), "부모 참조 대상");
        List<Map<String, Object>> before = commentRows();
        Map<String, Object> absent = CommentApi.createReply(world.pmember1(), task, UUID.randomUUID().toString(), "x")
                .expectProblem(422, "INVALID_PARENT_COMMENT").problemWithoutTraceAndInstance();

        SoftAssertions softly = new SoftAssertions();
        List<Target> parents = new ArrayList<>(foreign.comments());
        parents.addAll(foreign.otherIds());
        for (Target parent : parents) {
            ApiResponse response = CommentApi.createReply(world.pmember1(), task, parent.id(), "남의 부모");
            softly.assertThat(response.status()).as("%s — %s", parent.label(), response.body()).isEqualTo(422);
            softly.assertThat(response.problemWithoutTraceAndInstance()).as("%s — 없는 부모와 같은 problem", parent.label())
                    .isEqualTo(absent);
            softly.assertThat(response.body()).as(parent.label()).doesNotContain("secret");
        }
        softly.assertAll();
        assertThat(commentRows()).isEqualTo(before);
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    /**
     * IDOR 대상 한 벌(호출마다 새로). {@code comments}: P1(pmember1·viewer1 이 읽음)의 활성·답글·삭제·보관 Task 의 댓글, 보관된 프로젝트의
     * 댓글, 읽을 수 있는 다른 프로젝트 P2 의 댓글, pmember1 이 읽을 수 없는 P3 의 댓글, 다른 워크스페이스 W2 의 댓글. {@code tasks}: 그 Task
     * 들. {@code otherIds}: 다른 종류의 ID(프로젝트·워크스페이스·사용자).
     */
    private record Foreign(List<Target> comments, List<Target> tasks, List<Target> otherIds,
            List<Target> readableByViewer) {
    }

    private Foreign foreignWorld() {
        RegisteredUser member = world.pmember1();
        List<Target> comments = new ArrayList<>();
        List<Target> tasks = new ArrayList<>();
        List<Target> readable = new ArrayList<>();

        String p1Task = TaskApi.createTask(world.manager1(), world.p1(), "secret-P1 Task");
        String active = createComment(member, p1Task, "secret-P1 활성");
        String reply = reply(world.manager1(), p1Task, active, "secret-P1 답글");
        String deleted = createComment(member, p1Task, "secret-P1 삭제");
        CommentApi.delete(member, deleted, 0).expectStatus(204);
        String archivedTask = TaskApi.createTask(world.manager1(), world.p1(), "secret-P1 보관 Task");
        String onArchived = createComment(member, archivedTask, "secret-P1 보관 Task 의 댓글");
        TaskApi.archive(world.manager1(), archivedTask).expectStatus(200);
        comments.add(new Target("P1 활성 댓글", active));
        comments.add(new Target("P1 답글", reply));
        comments.add(new Target("P1 삭제된 댓글", deleted));
        comments.add(new Target("P1 보관 Task 의 댓글", onArchived));
        tasks.add(new Target("P1 활성 Task", p1Task));
        tasks.add(new Target("P1 보관 Task", archivedTask));
        readable.addAll(comments);

        String closed = ProjectWorld.createProject(world.manager1(), world.w1(), "caccess secret-보관 프로젝트");
        ProjectWorld.addProjectMember(world.manager1(), closed, member, "MEMBER");
        ProjectWorld.addProjectMember(world.manager1(), closed, world.viewer1(), "VIEWER");
        String closedTask = TaskApi.createTask(world.manager1(), closed, "secret-보관 프로젝트 Task");
        String onClosed = createComment(member, closedTask, "secret-보관 프로젝트의 댓글");
        world.manager1().browser().post("/api/v1/projects/" + closed + "/archive",
                Map.of("version", ProjectWorld.projectVersion(world.manager1(), closed))).expectStatus(200);
        comments.add(new Target("보관 프로젝트의 댓글", onClosed));
        tasks.add(new Target("보관 프로젝트의 Task", closedTask));
        readable.add(new Target("보관 프로젝트의 댓글", onClosed));

        String p2 = ProjectWorld.createProject(world.manager1(), world.w1(), "caccess secret-P2");
        ProjectWorld.addProjectMember(world.manager1(), p2, member, "MEMBER");
        String p2Task = TaskApi.createTask(world.manager1(), p2, "secret-P2 Task");
        comments.add(new Target("P2(member 가 읽음) 댓글", createComment(member, p2Task, "secret-P2 댓글")));
        tasks.add(new Target("P2 Task", p2Task));

        String p3 = ProjectWorld.createProject(world.manager1(), world.w1(), "caccess secret-P3");
        String p3Task = TaskApi.createTask(world.manager1(), p3, "secret-P3 Task");
        String p3Comment = createComment(world.manager1(), p3Task, "secret-P3 댓글");
        String p3Deleted = createComment(world.manager1(), p3Task, "secret-P3 삭제된 댓글");
        CommentApi.delete(world.manager1(), p3Deleted, 0).expectStatus(204);
        comments.add(new Target("P3(member 가 못 읽음) 댓글", p3Comment));
        comments.add(new Target("P3 삭제된 댓글", p3Deleted));
        comments.add(new Target("P3 답글", reply(world.manager1(), p3Task, p3Comment, "secret-P3 답글")));
        tasks.add(new Target("P3 Task", p3Task));

        String w2Project = ProjectWorld.createProject(world.outsider(), world.w2(), "caccess secret-W2");
        String w2Task = TaskApi.createTask(world.outsider(), w2Project, "secret-W2 Task");
        comments.add(new Target("W2 댓글", createComment(world.outsider(), w2Task, "secret-W2 댓글"), true));
        tasks.add(new Target("W2 Task", w2Task, true));

        List<Target> otherIds = List.of(
                new Target("P1 프로젝트 ID", world.p1()),
                new Target("W1 워크스페이스 ID", world.w1()),
                new Target("사용자 ID", member.id().toString()),
                new Target("P1 Task ID(댓글 경로에)", p1Task));
        List<Target> taskTargets = new ArrayList<>(tasks);
        taskTargets.add(new Target("P1 프로젝트 ID(Task 경로에)", world.p1()));
        taskTargets.add(new Target("사용자 ID(Task 경로에)", member.id().toString()));
        return new Foreign(comments, taskTargets, otherIds, readable);
    }

    /** 이 클래스가 만든 모든 댓글 행(정렬 고정) — 거부 전후 비교용. */
    private List<Map<String, Object>> commentRows() {
        return jdbc.sql("""
                SELECT id, task_id, parent_comment_id, body, version, edited_at, deleted_at, updated_at
                  FROM task_comments ORDER BY id
                """).query().listOfRows();
    }

    private long attachmentRows() {
        return jdbc.sql("SELECT COUNT(*) FROM attachments").query(Long.class).single();
    }

    private long commentCount(String taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM task_comments WHERE task_id = :t").param("t", UUID.fromString(taskId))
                .query(Long.class).single();
    }

    private RegisteredUser user(Actor actor) {
        return switch (actor) {
            case ANON -> null;
            case OTHER -> world.outsider();
            case NONMEM -> world.wsmember2();
            case VIEWER -> world.viewer1();
            case MEMBER -> world.pmember1();
            case MANAGER -> world.manager1();
            case WS_ADMIN -> world.admin1();
            case WS_OWNER -> world.owner1();
        };
    }

    private Client client(Actor actor) {
        RegisteredUser user = user(actor);
        return user == null ? api.anonymous() : user.browser();
    }

    /** ANON·OTHER·NONMEM·VIEWER·MEMBER·MANAGER·WS_ADMIN·WS_OWNER 순서의 기대 상태. */
    private static Map<Actor, Integer> expect(int... statuses) {
        Map<Actor, Integer> expected = new LinkedHashMap<>();
        Actor[] actors = Actor.values();
        for (int i = 0; i < actors.length; i++) {
            expected.put(actors[i], statuses[i]);
        }
        return expected;
    }
}
