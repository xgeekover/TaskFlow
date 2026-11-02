package com.taskflow.security;

import static com.taskflow.support.api.AttachmentApi.commentAttachmentsPath;
import static com.taskflow.support.api.CommentApi.commentPath;
import static com.taskflow.support.api.CommentApi.commentsPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.NotificationApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Pattern;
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
import org.springframework.test.web.servlet.MockMvc;

/**
 * P6-T06 2단계 — 댓글 4 오퍼레이션의 권한 매트릭스·접근 회수·알림 수신자 조작·삭제 뒤 표면(테스트 전략 §6.2 M-20 ~ M-25, TS-11, D-013·
 * D-044·D-046·D-077, ADR-012 §3.3). 구현 작업자의 {@code collaboration.CommentAccessIntegrationTest}(8열 — ANON·OTHER·NONMEM·VIEWER·MEMBER·
 * MANAGER·WS_ADMIN·WS_OWNER, 프로젝트에서 제거된 작성자의 수정·삭제 1건)는 믿지 않고 <b>빈 열</b>을 더해 친다: 워크스페이스에서 제거된 이전
 * 작성자, 강등된 워크스페이스 ADMIN(암묵 MANAGER 를 잃어 구성원이 아님), VIEWER 로 강등된 MANAGER(남의 댓글 삭제 권한을 잃음), 참여자
 * VIEWER(참여는 권한을 주지 않는다 — D-020), 그리고 접근을 잃었다가 되찾는 <b>같은 세션</b>의 즉시 반영(§6.1 규칙 5).
 *
 * <p>셀 규칙(§6.1): 상태 + 계약 코드, 대조군(MANAGER·작성자는 성공), 거부 뒤 부작용 없음(그 Task 의 댓글 행·알림·삭제 감사), 404 = 무작위
 * UUID 요청의 problem 과 필드 단위로 같음, 본문에 내부 정보·이메일·제목/본문 카나리 없음. 셀마다 새 Task·댓글을 만든다(셀 순서와 무관).
 * P6-FIX-B2 에서 대댓글 목록({@code listCommentReplies} — D-080, 목록과 같은 권한) 행을 더했다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Phase6CommentAccessSecurityTest extends IntegrationTest {

    /** 열 — §6.1 행위자 + 접근을 잃은 이전 작성자 세 종류(§6.2 각주 ²) + VIEWER 로 강등된 MANAGER. */
    enum Who {
        ANON, OTHER, NONMEM, REMOVED, LEFT_WORKSPACE, DEMOTED_ADMIN, VIEWER, PARTICIPANT_VIEWER, MEMBER,
        DEMOTED_MANAGER, MANAGER, WS_ADMIN, WS_OWNER
    }

    /** 그 프로젝트를 읽을 수 없는 열 — 무엇이든 404 = 무작위 UUID. */
    private static final Set<Who> STRANGERS = Set.of(Who.OTHER, Who.NONMEM, Who.REMOVED, Who.LEFT_WORKSPACE,
            Who.DEMOTED_ADMIN);
    /** 접근을 잃기 전에 그 프로젝트에서 댓글을 쓴 열(자기 댓글이어도 404 — §6.2 각주 ²). */
    private static final Set<Who> LOST = Set.of(Who.REMOVED, Who.LEFT_WORKSPACE, Who.DEMOTED_ADMIN);
    private static final Pattern INTERNALS = Pattern.compile(
            "(?i)exception|sqlstate|jdbc|stack ?trace|\\bat (com|org|java)\\.|com\\.taskflow|org\\.springframework");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private TestApi api;
    private SecurityWorld world;
    /** 프로젝트 구성원이었다가 제거된 사람. */
    private RegisteredUser leaver;
    /** 워크스페이스에서 제거된 사람(그 워크스페이스의 모든 프로젝트에서 빠졌다). */
    private RegisteredUser departed;
    /** 워크스페이스 ADMIN 이었다가(프로젝트 구성원 행 없음 — 암묵 MANAGER) MEMBER 로 강등된 사람. */
    private RegisteredUser exAdmin;
    /** 프로젝트 MANAGER 였다가 VIEWER 로 강등된 사람(여전히 읽고 댓글을 쓴다). */
    private RegisteredUser exManager;
    /** 접근을 잃은 열의 "자기 댓글"(잃기 전에 쓴 것) — 행마다 하나씩 쓴다. */
    private final Map<Who, List<Target>> lostOwn = new EnumMap<>(Who.class);

    @BeforeAll
    void createWorld() {
        api = new TestApi(mockMvc);
        world = SecurityWorld.create(api, "p6cmt");
        leaver = joinProject("leaver", "MEMBER");
        departed = joinProject("departed", "MEMBER");
        exAdmin = api.register("p6cmt-exadmin");
        ProjectWorld.addWorkspaceMember(world.owner, world.w1, exAdmin, "ADMIN");
        exManager = joinProject("exmanager", "MANAGER");
        for (Map.Entry<Who, RegisteredUser> lost : Map.of(Who.REMOVED, leaver, Who.LEFT_WORKSPACE, departed,
                Who.DEMOTED_ADMIN, exAdmin).entrySet()) {
            List<Target> own = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                String task = TaskApi.createTask(world.manager, world.project, "secret-잃기 전 업무 " + i);
                own.add(new Target(task, CommentApi.createComment(lost.getValue(), task, "secret-잃기 전 댓글 " + i)));
            }
            lostOwn.put(lost.getKey(), own);
        }
        world.manager.browser().delete("/api/v1/projects/" + world.project + "/members/" + leaver.id()).expectStatus(204);
        world.owner.browser().delete("/api/v1/workspaces/" + world.w1 + "/members/" + departed.id()).expectStatus(204);
        changeWorkspaceRole(exAdmin, "MEMBER");
        changeProjectRole(world.project, exManager, "VIEWER");
    }

    // ── 매트릭스 ───────────────────────────────────────────────────────────────────

    /** 셀의 대상 — {@code task}(경로 Task), {@code comment}(경로 댓글 — Task 경로 행이면 답글의 부모 또는 null). */
    private record Target(String task, String comment) {
    }

    /**
     * 행 — {@code prepare} 는 그 셀의 행위자에게 맞는 새 대상을 만들고, {@code call} 은 행위자의 브라우저로 {@code scope}(Task 또는 댓글
     * ID)에 요청한다(404 셀은 같은 요청을 무작위 UUID 로 한 번 더 보내 비교한다). {@code path} 는 그 요청의 경로(ID → 경로 — 계약 대조용).
     */
    private record Row(String operationId, String cell, HttpMethod method, Function<Who, Target> prepare,
            boolean commentScoped, BiFunction<Client, Target, ApiResponse> call, Map<Who, Integer> expected,
            Function<String, String> path) {

        /** 경로가 {@code /tasks/{id}/comments} 또는 {@code /comments/{id}} 인 행. */
        Row(String operationId, String cell, HttpMethod method, Function<Who, Target> prepare, boolean commentScoped,
                BiFunction<Client, Target, ApiResponse> call, Map<Who, Integer> expected) {
            this(operationId, cell, method, prepare, commentScoped, call, expected,
                    commentScoped ? CommentApi::commentPath : CommentApi::commentsPath);
        }

        @Override
        public String toString() {
            return operationId + " (" + cell + ")";
        }
    }

    Stream<Row> rows() {
        return Stream.of(
                // M-20 — 목록(VIEWER 포함 읽기)
                new Row("listComments", "M-20", HttpMethod.GET, who -> new Target(task(who, "목록"), null), false,
                        (client, target) -> client.get(commentsPath(target.task())), readers(200)),
                // M-20 — 대댓글 목록(D-080 — 목록과 같은 권한, 접근을 잃은 작성자는 자기 스레드도 404)
                new Row("listCommentReplies", "M-20 대댓글", HttpMethod.GET, this::threadWithReplies, true,
                        (client, target) -> client.get(CommentApi.repliesPath(target.comment())), readers(200),
                        CommentApi::repliesPath),
                // M-21 — 최상위 댓글 작성(VIEWER 도 쓴다 — D-013)
                new Row("createComment", "M-21 최상위", HttpMethod.POST, who -> new Target(task(who, "작성"), null), false,
                        (client, target) -> client.post(commentsPath(target.task()), Map.of("body", "secret-작성 본문")),
                        readers(201)),
                // M-21 — 답글(부모 = 같은 Task 의 MEMBER 댓글)
                new Row("createComment", "M-21 답글", HttpMethod.POST, this::parentOnFreshTask, false,
                        (client, target) -> client.post(commentsPath(target.task()), Map.of("body", "secret-답글 본문",
                                "parentCommentId", target.comment())), readers(201)),
                // M-22 — 자기 댓글 수정(작성자만 — 접근을 잃은 작성자는 자기 것이어도 404)
                new Row("updateComment", "M-22 본인", HttpMethod.PATCH, who -> ownComment(who, 0), true,
                        (client, target) -> client.patch(commentPath(target.comment()), Map.of("version", 0, "body",
                                "secret-고친 본문")), own(200)),
                // M-23 — 남의 댓글 수정(MANAGER·암묵 MANAGER 도 403)
                new Row("updateComment", "M-23 남의 것", HttpMethod.PATCH, this::othersComment, true,
                        (client, target) -> client.patch(commentPath(target.comment()), Map.of("version", 0, "body",
                                "secret-남이 고침")), readers(403)),
                // M-24 — 자기 댓글 삭제
                new Row("deleteComment", "M-24 본인", HttpMethod.DELETE, who -> ownComment(who, 1), true,
                        (client, target) -> client.delete(CommentApi.deletePath(target.comment(), 0)), own(204)),
                // M-25 — 남의 댓글 삭제(유효 MANAGER 만 — 강등된 MANAGER 는 403)
                new Row("deleteComment", "M-25 남의 것", HttpMethod.DELETE, this::othersComment, true,
                        (client, target) -> client.delete(CommentApi.deletePath(target.comment(), 0)), othersDeletion()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rows")
    @Tag("M-20")
    @Tag("TS-11")
    void everyCommentOperationAnswersEveryActorAsTheMatrixSays(Row row) {
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<Who, Integer> cell : row.expected().entrySet()) {
            Who who = cell.getKey();
            Target target = row.prepare().apply(who);
            Client client = client(who);
            String label = row + " × " + who;
            Snapshot before = snapshot(target.task());

            ApiResponse response = row.call().apply(client, target);

            int expected = cell.getValue();
            softly.assertThat(response.status()).as("%s — 상태(본문 %s)", label, response.body()).isEqualTo(expected);
            switch (expected) {
                case 401 -> softly.assertThat(response.code()).as(label).isEqualTo("AUTHENTICATION_REQUIRED");
                case 404 -> {
                    softly.assertThat(response.code()).as(label).isEqualTo("RESOURCE_NOT_FOUND");
                    Target random = row.commentScoped() ? new Target(target.task(), UUID.randomUUID().toString())
                            : new Target(UUID.randomUUID().toString(), target.comment());
                    softly.assertThat(response.problemWithoutTraceAndInstance())
                            .as("%s — 존재 은닉: 무작위 UUID 와 필드 단위로 같다", label)
                            .isEqualTo(row.call().apply(client, random).problemWithoutTraceAndInstance());
                }
                case 403 -> softly.assertThat(response.code()).as(label).isEqualTo("ACCESS_DENIED");
                default -> softly.assertThat(response.code()).as("%s — 성공 응답", label).isNull();
            }
            if (expected == 201) {
                softly.assertThat(response.<String>json("$.author.id")).as("%s — 작성자 = 세션 사용자", label)
                        .isEqualTo(user(who).id().toString());
            }
            if (expected == 200 && row.method() == HttpMethod.PATCH) {
                softly.assertThat(response.<Integer>json("$.version")).as("%s — 수정됨", label).isEqualTo(1);
            }
            if (expected == 204) {
                softly.assertThat(isDeleted(target.comment())).as("%s — 실제로 지워졌다", label).isTrue();
            }
            softly.assertThat(INTERNALS.matcher(response.body()).find()).as("%s — 내부 정보 없음: %s", label,
                    response.body()).isFalse();
            softly.assertThat(response.body()).as("%s — 이메일 없음(UserSummary)", label).doesNotContain("@example.com");
            if (expected >= 400) {
                softly.assertThat(response.body()).as("%s — 거부 본문에 제목·본문 없음", label).doesNotContain("secret-");
                softly.assertThat(snapshot(target.task())).as("%s — 거부는 아무것도 바꾸지 않는다", label).isEqualTo(before);
            }
        }
        softly.assertAll();
    }

    /** 매트릭스가 Phase 6 의 구현된 collaboration 오퍼레이션을 빠짐없이 덮고, 행 이름이 실제 요청의 오퍼레이션과 같다. */
    @Test
    void theMatrixCoversEveryImplementedCommentOperation() {
        Set<String> covered = rows().map(Row::operationId).collect(Collectors.toCollection(TreeSet::new));
        assertThat(covered).containsAll(SecurityWorld.implementedOperations(6, Set.of("collaboration")));
        String any = UUID.randomUUID().toString();
        rows().forEach(row -> assertThat(SecurityWorld.operationIdOf(row.method(), row.path().apply(any)))
                .as(row.toString()).isEqualTo(row.operationId()));
    }

    // ── 접근 회수 × 대상 상태 + 같은 세션의 복귀 ──────────────────────────────────────────────

    /**
     * 프로젝트에서 제거된·워크스페이스에서 제거된·강등된 ADMIN 은 접근을 잃은 <b>다음 요청부터</b>(같은 세션) 대상 상태(자기 활성 댓글·자기
     * 답글·자기가 지운 댓글·보관된 Task 의 자기 댓글·남의 댓글·남의 부모)와 무관하게 수정·삭제·첨부·목록·작성·답글이 무작위 UUID 와 필드
     * 단위로 같은 404 다 — 아무것도 바뀌지 않는다. 다시 접근을 얻으면 다음 요청부터 역할대로 답한다(VIEWER 로 돌아온 작성자는 자기 댓글을
     * 고치고 첨부하고 지우지만 남의 것은 403, ADMIN 으로 돌아온 사람은 암묵 MANAGER 라 남의 댓글도 지운다).
     */
    @Test
    @Tag("M-22")
    @Tag("M-24")
    void losingAccessByAnyRouteHidesEveryCommentStateLikeARandomIdAndReturningRestoresItAtOnce() {
        Map<String, RegisteredUser> people = new LinkedHashMap<>();
        people.put("프로젝트에서 제거", joinProject("r-leaver", "MEMBER"));
        people.put("워크스페이스에서 제거", joinProject("r-departed", "MEMBER"));
        RegisteredUser admin = api.register("p6cmt-r-admin");
        ProjectWorld.addWorkspaceMember(world.owner, world.w1, admin, "ADMIN");
        people.put("ADMIN 강등", admin);
        Map<String, Scene> scenes = new LinkedHashMap<>();
        people.forEach((label, person) -> scenes.put(label, scene(person)));

        world.manager.browser().delete("/api/v1/projects/" + world.project + "/members/"
                + people.get("프로젝트에서 제거").id()).expectStatus(204);
        world.owner.browser().delete("/api/v1/workspaces/" + world.w1 + "/members/"
                + people.get("워크스페이스에서 제거").id()).expectStatus(204);
        changeWorkspaceRole(admin, "MEMBER");

        SoftAssertions softly = new SoftAssertions();
        scenes.forEach((label, scene) -> {
            Client browser = scene.person().browser();
            Snapshot t1 = snapshot(scene.task());
            Snapshot t2 = snapshot(scene.archivedTask());
            Map<String, Object> absentComment = Map.of(
                    "updateComment", browser.patch(commentPath(UUID.randomUUID().toString()), Map.of("version", 0, "body",
                            "secret-x")).problemWithoutTraceAndInstance(),
                    "deleteComment", browser.delete(CommentApi.deletePath(UUID.randomUUID().toString(), 0))
                            .problemWithoutTraceAndInstance(),
                    "uploadCommentAttachment", AttachmentApi.upload(browser, commentAttachmentsPath(
                            UUID.randomUUID().toString()), "secret-x.png", Samples.png()).problemWithoutTraceAndInstance());
            for (Map.Entry<String, String> target : scene.comments().entrySet()) {
                String cell = label + " × " + target.getKey();
                check(softly, cell + " × updateComment", browser.patch(commentPath(target.getValue()),
                        Map.of("version", 0, "body", "secret-되살린 수정")), absentComment.get("updateComment"));
                check(softly, cell + " × deleteComment", browser.delete(CommentApi.deletePath(target.getValue(), 0)),
                        absentComment.get("deleteComment"));
                check(softly, cell + " × uploadCommentAttachment", AttachmentApi.upload(browser,
                        commentAttachmentsPath(target.getValue()), "secret-되살린.png", Samples.png()),
                        absentComment.get("uploadCommentAttachment"));
            }
            String random = UUID.randomUUID().toString();
            for (String task : List.of(scene.task(), scene.archivedTask())) {
                check(softly, label + " × listComments", browser.get(commentsPath(task)),
                        browser.get(commentsPath(random)).problemWithoutTraceAndInstance());
                check(softly, label + " × createComment", browser.post(commentsPath(task), Map.of("body", "secret-x")),
                        browser.post(commentsPath(random), Map.of("body", "secret-x")).problemWithoutTraceAndInstance());
                check(softly, label + " × createComment(답글)", browser.post(commentsPath(task), Map.of("body",
                                "secret-x", "parentCommentId", scene.comments().get("자기 활성 댓글"))),
                        browser.post(commentsPath(random), Map.of("body", "secret-x", "parentCommentId",
                                scene.comments().get("자기 활성 댓글"))).problemWithoutTraceAndInstance());
            }
            softly.assertThat(snapshot(scene.task())).as("%s — 활성 Task 그대로", label).isEqualTo(t1);
            softly.assertThat(snapshot(scene.archivedTask())).as("%s — 보관 Task 그대로", label).isEqualTo(t2);
        });
        softly.assertAll();

        // 복귀 — 같은 세션의 다음 요청부터 역할대로
        ProjectWorld.addProjectMember(world.manager, world.project, people.get("프로젝트에서 제거"), "VIEWER");
        ProjectWorld.addWorkspaceMember(world.owner, world.w1, people.get("워크스페이스에서 제거"), "MEMBER");
        ProjectWorld.addProjectMember(world.manager, world.project, people.get("워크스페이스에서 제거"), "VIEWER");
        changeWorkspaceRole(admin, "ADMIN");
        scenes.forEach((label, scene) -> {
            Client browser = scene.person().browser();
            String own = scene.comments().get("자기 활성 댓글");
            String others = scene.comments().get("남의 댓글");
            assertThat(browser.get(commentsPath(scene.task())).<List<String>>json("$.items[*].id")).as(label)
                    .contains(own, others);
            assertThat(browser.patch(commentPath(own), Map.of("version", 0, "body", "돌아와서 고침")).status())
                    .as("%s — 자기 댓글 수정", label).isEqualTo(200);
            assertThat(AttachmentApi.upload(browser, commentAttachmentsPath(own), "돌아와서.png", Samples.png())
                    .status()).as("%s — 자기 댓글 첨부(VIEWER 작성자도 — D-044)", label).isEqualTo(201);
            assertThat(browser.patch(commentPath(others), Map.of("version", 0, "body", "남의 것")).code())
                    .as("%s — 남의 댓글 수정은 누구도", label).isEqualTo("ACCESS_DENIED");
            assertThat(browser.delete(CommentApi.deletePath(scene.comments().get("자기가 지운 댓글"), 7)).status())
                    .as("%s — 이미 지운 댓글은 version 과 무관하게 204", label).isEqualTo(204);
            assertThat(browser.patch(commentPath(scene.comments().get("보관 Task 의 자기 댓글")), Map.of("version", 0,
                    "body", "보관 뒤")).code()).as("%s — 보관 Task", label).isEqualTo("TASK_ARCHIVED");
            int othersDeletion = label.equals("ADMIN 강등") ? 204 : 403;
            assertThat(browser.delete(CommentApi.deletePath(others, 0)).status())
                    .as("%s — 남의 댓글 삭제(ADMIN 으로 돌아오면 암묵 MANAGER)", label).isEqualTo(othersDeletion);
            assertThat(browser.delete(CommentApi.deletePath(own, 1)).status()).as("%s — 자기 댓글 삭제", label)
                    .isEqualTo(204);
        });
    }

    /** 접근을 잃을 사람의 장면 — 활성 Task 의 댓글들과 보관될 Task 의 자기 댓글. */
    private record Scene(RegisteredUser person, String task, String archivedTask, Map<String, String> comments) {
    }

    private Scene scene(RegisteredUser person) {
        String task = TaskApi.createTask(world.manager, world.project, "secret-회수 업무");
        String othersParent = CommentApi.createComment(world.member, task, "secret-남의 부모");
        Map<String, String> comments = new LinkedHashMap<>();
        comments.put("자기 활성 댓글", CommentApi.createComment(person, task, "secret-자기 활성"));
        comments.put("자기 답글", CommentApi.reply(person, task, othersParent, "secret-자기 답글"));
        String deleted = CommentApi.createComment(person, task, "secret-자기가 지울");
        CommentApi.delete(person, deleted, 0).expectStatus(204);
        comments.put("자기가 지운 댓글", deleted);
        comments.put("남의 댓글", CommentApi.createComment(world.member, task, "secret-남의 것"));
        comments.put("남의 부모", othersParent);
        String archived = TaskApi.createTask(world.manager, world.project, "secret-보관될 업무");
        comments.put("보관 Task 의 자기 댓글", CommentApi.createComment(person, archived, "secret-보관 전"));
        TaskApi.archive(world.manager, archived).expectStatus(200);
        return new Scene(person, task, archived, comments);
    }

    private static void check(SoftAssertions softly, String cell, ApiResponse response, Object absent) {
        softly.assertThat(response.status()).as("%s — %s", cell, response.body()).isEqualTo(404);
        softly.assertThat(response.problemWithoutTraceAndInstance()).as("%s — 무작위 UUID 와 같은 problem", cell)
                .isEqualTo(absent);
        softly.assertThat(response.body()).as("%s — 본문·제목 없음", cell).doesNotContain("secret-");
    }

    // ── 알림 수신자 조작 (CommentCreated — 서버가 정한 값만) ─────────────────────────────────────────

    /**
     * {@code CommentCreated} 의 수신자는 서버가 정한다 — 남의 부모로 답글을 시도해도(같은 프로젝트의 다른 Task·다른 워크스페이스·삭제된 부모·
     * 답글인 부모·보관된 Task) 거부(422·409)되고 <b>누구에게도</b> 알림이 생기지 않는다(부모 작성자에게 "답글" 알림을 쏘는 우회 없음). 정상
     * 답글은 부모 작성자에게 {@code COMMENT_REPLIED} 하나, 담당자·참여자에게 {@code TASK_COMMENTED}, 행위자 자신에게는 없음, 알림의 행위자·
     * 프로젝트·Task 는 실제 값. 프로젝트에서 제거된 부모 작성자에게도 행은 생기지만(생성 때 권한 검사 없음 — ADR-012 §3.3) 그 사람의 목록·
     * 미읽음 수에는 접근을 되찾기 전까지 보이지 않는다.
     */
    @Test
    @Tag("TS-11")
    @Tag("N-01")
    void commentNotificationsReachOnlyThePeopleTheCommentConcerns() {
        String project = world.freshProject(world.uniqueName("알림 조작"), true);
        String task = TaskApi.createTask(world.manager, project, "secret-알림 대상", Map.of("assigneeId",
                world.member.id().toString())).json("$.id");
        TaskApi.replaceParticipants(world.manager, task, List.of(world.spare.id())).expectStatus(200);
        String otherTask = TaskApi.createTask(world.manager, project, "secret-다른 업무");
        String otherTaskParent = CommentApi.createComment(world.manager, otherTask, "secret-다른 업무의 부모");
        String foreignParent = CommentApi.createComment(world.outsider, world.outsiderTask, "secret-외부 부모");
        String top = CommentApi.createComment(world.manager, task, "secret-최상위");
        String replyAsParent = CommentApi.reply(world.manager, task, top, "secret-답글");
        String deletedParent = CommentApi.createComment(world.manager, task, "secret-지운 부모");
        CommentApi.delete(world.manager, deletedParent, 0).expectStatus(204);
        String archived = TaskApi.createTask(world.manager, project, "secret-보관 업무");
        String archivedParent = CommentApi.createComment(world.manager, archived, "secret-보관 업무의 부모");
        TaskApi.archive(world.manager, archived).expectStatus(200);
        List<RegisteredUser> everyone = List.of(world.member, world.spare, world.manager, world.viewer, world.outsider,
                world.owner, world.admin);

        Map<UUID, Long> before = notificationCounts(everyone);
        long rowsBefore = commentCount(task) + commentCount(otherTask) + commentCount(archived);
        Map<String, Object> missing = CommentApi.createReply(world.viewer, task, UUID.randomUUID().toString(), "x")
                .expectProblem(422, "INVALID_PARENT_COMMENT").problemWithoutTraceAndInstance();
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, String> parent : Map.of("같은 프로젝트의 다른 Task 댓글", otherTaskParent,
                "다른 워크스페이스 댓글", foreignParent, "답글(최상위 아님)", replyAsParent).entrySet()) {
            ApiResponse rejected = CommentApi.createReply(world.viewer, task, parent.getValue(), "secret-엉뚱한 답글");
            softly.assertThat(rejected.code()).as(parent.getKey()).isEqualTo("INVALID_PARENT_COMMENT");
            softly.assertThat(rejected.problemWithoutTraceAndInstance()).as("%s — 없는 부모와 같은 problem",
                    parent.getKey()).isEqualTo(missing);
        }
        softly.assertThat(CommentApi.createReply(world.viewer, task, deletedParent, "secret-x").code())
                .as("삭제된 부모").isEqualTo("COMMENT_DELETED");
        softly.assertThat(CommentApi.createReply(world.viewer, archived, archivedParent, "secret-x").code())
                .as("보관된 Task").isEqualTo("TASK_ARCHIVED");
        softly.assertAll();
        assertThat(notificationCounts(everyone)).as("거부된 답글은 누구에게도 알림을 만들지 않는다").isEqualTo(before);
        assertThat(commentCount(task) + commentCount(otherTask) + commentCount(archived)).isEqualTo(rowsBefore);

        // 정상 답글 — 부모 작성자(manager) COMMENT_REPLIED 하나, 담당자(member)·참여자(spare) TASK_COMMENTED, 행위자(viewer) 없음
        String reply = CommentApi.reply(world.viewer, task, top, "정상 답글");
        Map<UUID, Long> after = notificationCounts(everyone);
        assertThat(delta(before, after)).as("수신자별 증가").isEqualTo(Map.of(world.manager.id(), 1L,
                world.member.id(), 1L, world.spare.id(), 1L));
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT CAST(recipient_id AS CHAR) AS recipient, type, CAST(actor_id AS CHAR) AS actor,
                       CAST(project_id AS CHAR) AS project, CAST(task_id AS CHAR) AS task
                  FROM notifications WHERE comment_id = :c ORDER BY type, recipient_id
                """).param("c", UUID.fromString(reply)).query().listOfRows();
        assertThat(rows).extracting(row -> row.get("type") + ":" + row.get("recipient")).containsExactlyInAnyOrder(
                "COMMENT_REPLIED:" + world.manager.id(), "TASK_COMMENTED:" + world.member.id(),
                "TASK_COMMENTED:" + world.spare.id());
        assertThat(rows).allSatisfy(row -> assertThat(row).containsEntry("actor", world.viewer.id().toString())
                .containsEntry("project", project).containsEntry("task", task));

        // 자기 댓글과 그 답글 — 자기에게는 없다(담당자·참여자에게 TASK_COMMENTED 두 번씩)
        Map<UUID, Long> beforeSelf = notificationCounts(everyone);
        String own = CommentApi.createComment(world.viewer, task, "내 최상위");
        CommentApi.reply(world.viewer, task, own, "내 답글");
        assertThat(delta(beforeSelf, notificationCounts(everyone))).as("자기 댓글·자기 답글 — 담당자·참여자만")
                .isEqualTo(Map.of(world.member.id(), 2L, world.spare.id(), 2L));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM notifications WHERE task_id = :t AND type = 'COMMENT_REPLIED' "
                + "AND recipient_id = :v").param("t", UUID.fromString(task)).param("v", world.viewer.id())
                .query(Long.class).single()).as("자기 답글로 자기에게 COMMENT_REPLIED 없음").isZero();
        Map<UUID, Long> beforeAssignee = notificationCounts(everyone);
        CommentApi.createComment(world.member, task, "담당자 자신의 댓글");
        assertThat(delta(beforeAssignee, notificationCounts(everyone))).as("담당자가 쓰면 참여자만 — 자기 자신 제외(D-026)")
                .isEqualTo(Map.of(world.spare.id(), 1L));

        // 제거된 부모 작성자 — 행은 생기지만 접근을 되찾기 전까지 어디에도 보이지 않는다
        RegisteredUser gone = api.register("p6cmt-gone");
        ProjectWorld.addWorkspaceMember(world.owner, world.w1, gone, "MEMBER");
        ProjectWorld.addProjectMember(world.manager, project, gone, "MEMBER");
        String goneParent = CommentApi.createComment(gone, task, "secret-떠날 사람의 부모");
        world.manager.browser().delete("/api/v1/projects/" + project + "/members/" + gone.id()).expectStatus(204);
        String toGone = CommentApi.reply(world.viewer, task, goneParent, "떠난 사람에게 답글");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM notifications WHERE comment_id = :c AND recipient_id = :r "
                + "AND type = 'COMMENT_REPLIED'").param("c", UUID.fromString(toGone)).param("r", gone.id())
                .query(Long.class).single()).as("생성 때 권한 검사 없음(ADR-012 §3.3)").isEqualTo(1);
        assertThat(NotificationApi.notificationsFor(gone, task)).as("접근을 잃은 동안 목록에 없다").isEmpty();
        assertThat(NotificationApi.unreadCount(gone)).as("미읽음 수에도 없다").isZero();
        assertThat(gone.browser().get(NotificationApi.NOTIFICATIONS + "?size=100").body()).as("제목 카나리 없음")
                .doesNotContain("secret-");
        ProjectWorld.addProjectMember(world.manager, project, gone, "VIEWER");
        assertThat(NotificationApi.notificationsFor(gone, task)).as("되찾으면 보인다")
                .extracting(item -> item.get("commentId")).contains(toGone);
    }

    // ── 삭제 뒤 모든 표면 (D-046·D-048 A-17·계약 Comment·TaskActivity) ────────────────────────────────

    /**
     * MANAGER 가 남의 댓글(첨부·답글이 있는)을 지우면: 목록은 계약의 자리 표시(본문 null·첨부 []·작성자는 남음 — 계약 {@code Comment},
     * <b>삭제한 사람은 어디에도 없다</b>), 답글은 그대로, 그 첨부는 누구에게나 미리보기·다운로드·목록에서 무작위 UUID 와 같은 404·없음,
     * 그 첨부의 파일은 커밋 뒤 디스크에서 사라지고 같은 Task 의 다른 첨부 파일은 남는다(P6-S-01 조치 — D-078, P6-FIX-B1 의 연쇄 테스트가
     * 보지 않는 MANAGER 경로), 본문 카나리는 목록·알림·활동 이력 응답·DB·감사 어디에도 없다. 지운 댓글의 첨부 파일명은 활동 이력에 추가·삭제 두 번 남는다 — 계약
     * {@code TaskActivity} 표("그 시점의 표시용 스냅샷 — `{"attachmentId","fileName"}`")대로라 현재 동작을 고정한다(관찰 — D-046 의 "지운
     * 내용"에 파일명을 넣을지는 Queen 판단). 지운 뒤 수정·첨부·답글은 409 {@code COMMENT_DELETED}, 다시 지우기는 204.
     */
    @Test
    @Tag("D-046")
    @Tag("TS-11")
    void deletingACommentLeavesOnlyTheContractPlaceholderOnEverySurface() {
        String project = world.freshProject(world.uniqueName("삭제 표면"), true);
        String task = TaskApi.createTask(world.manager, project, "삭제 표면", Map.of("assigneeId",
                world.spare.id().toString())).json("$.id");
        String body = "CANARY-" + UUID.randomUUID() + "-지울 본문";
        String fileName = "secret-cmt-" + UUID.randomUUID().toString().substring(0, 8) + ".pdf";
        String comment = CommentApi.createComment(world.member, task, body);
        String attachment = AttachmentApi.uploadToComment(world.member, comment, fileName, Samples.pdf());
        String onTask = AttachmentApi.uploadToTask(world.member, task, "secret-Task 첨부.txt", Samples.text("t"));
        String replyBody = "남는 답글 " + UUID.randomUUID();
        String reply = CommentApi.reply(world.viewer, task, comment, replyBody);
        assertThat(NotificationApi.notificationsFor(world.spare, task)).as("전제: 담당자가 그 댓글의 알림을 받았다")
                .extracting(item -> item.get("commentId")).contains(comment);
        Path commentFile = storedFile(attachment);
        Path taskFile = storedFile(onTask);
        assertThat(commentFile).as("전제: 댓글 첨부의 파일이 있다").exists();

        CommentApi.delete(world.manager, comment, 0).expectStatus(204);

        // 디스크 — P6-S-01 조치(D-078, P6-FIX-B1): MANAGER 가 남의 댓글을 지운 연쇄에서도 커밋 뒤 그 첨부의 파일만 사라진다
        assertThat(commentFile).as("지운 댓글 첨부의 파일은 커밋 뒤 사라진다(MANAGER 경로)").doesNotExist();
        assertThat(taskFile).as("같은 Task 의 다른 첨부 파일은 그대로").exists();

        ApiResponse list = world.viewer.browser().get(commentsPath(task) + "?size=100").expectStatus(200);
        Map<String, Object> thread = list.<List<Map<String, Object>>>json("$.items").getFirst();
        assertThat(thread).containsEntry("id", comment).containsEntry("deleted", true).containsEntry("body", null)
                .containsEntry("attachments", List.of()).doesNotContainKeys("deletedBy", "deletedById");
        assertThat(thread.get("deletedAt")).isNotNull();
        assertThat(((Map<?, ?>) thread.get("author")).get("id")).as("작성자는 계약대로 남는다")
                .isEqualTo(world.member.id().toString());
        assertThat(CommentApi.replyIds(thread)).containsExactly(reply);
        assertThat(list.body()).as("목록 — 본문 없음, 답글 본문은 남음").doesNotContain(body).contains(replyBody)
                .doesNotContain(world.manager.id().toString());
        assertThat(jdbc.sql("SELECT body IS NULL FROM task_comments WHERE id = :c").param("c", UUID.fromString(comment))
                .query(Boolean.class).single()).as("DB 본문 NULL").isTrue();

        for (RegisteredUser reader : List.of(world.member, world.manager, world.viewer)) {
            Client browser = reader.browser();
            for (String path : List.of(AttachmentApi.previewPath(attachment), AttachmentApi.downloadPath(attachment))) {
                AttachmentApi.Binary gone = AttachmentApi.fetch(browser, path);
                AttachmentApi.Binary random = AttachmentApi.fetch(browser,
                        path.replace(attachment, UUID.randomUUID().toString()));
                assertThat(gone.status()).as("%s %s", reader.displayName(), path).isEqualTo(404);
                assertThat(gone.problemWithoutTraceAndInstance()).isEqualTo(random.problemWithoutTraceAndInstance());
            }
            assertThat(AttachmentApi.list(reader, task)).extracting(item -> item.get("id")).doesNotContain(attachment);
        }
        String activities = world.viewer.browser().get(NotificationApi.activitiesPath(task) + "?size=100")
                .expectStatus(200).body();
        assertThat(activities).as("활동 이력에 본문 없음").doesNotContain(body);
        assertThat(activities.split(Pattern.quote(fileName), -1).length - 1)
                .as("관찰 — 계약 TaskActivity 표대로 파일명이 추가·삭제 두 번 남는다").isEqualTo(2);
        String notifications = world.spare.browser().get(NotificationApi.NOTIFICATIONS + "?size=100").expectStatus(200)
                .body();
        assertThat(notifications).as("알림은 댓글 ID 만 — 본문 없음").contains(comment).doesNotContain(body);
        assertThat(jdbc.sql("""
                SELECT (SELECT COUNT(*) FROM task_comments WHERE body LIKE :b)
                     + (SELECT COUNT(*) FROM audit_logs WHERE CAST(details AS CHAR) LIKE :b)
                     + (SELECT COUNT(*) FROM task_activities
                         WHERE CAST(old_value AS CHAR) LIKE :b OR CAST(new_value AS CHAR) LIKE :b)
                """).param("b", "%" + body + "%").query(Long.class).single()).as("저장소 어디에도 본문 없음").isZero();

        assertThat(CommentApi.update(world.member, comment, 1, "되살리기").code()).isEqualTo("COMMENT_DELETED");
        assertThat(AttachmentApi.upload(world.member.browser(), commentAttachmentsPath(comment), "다시.png",
                Samples.png()).code()).isEqualTo("COMMENT_DELETED");
        assertThat(CommentApi.createReply(world.viewer, task, comment, "삭제된 부모에").code()).isEqualTo("COMMENT_DELETED");
        assertThat(CommentApi.delete(world.member, comment, 0).status()).as("이미 삭제 — 멱등").isEqualTo(204);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE event_type = 'COMMENT_DELETED' AND target_id = :c")
                .param("c", UUID.fromString(comment)).query(Long.class).single()).as("감사는 실제 삭제 한 번").isEqualTo(1);
    }

    // ── 셀 준비 ─────────────────────────────────────────────────────────────────────

    /** 읽는 사람 칸이 {@code status}, 읽을 수 없는 칸 404, 익명 401. */
    private static Map<Who, Integer> readers(int status) {
        Map<Who, Integer> cells = new EnumMap<>(Who.class);
        for (Who who : Who.values()) {
            cells.put(who, who == Who.ANON ? 401 : STRANGERS.contains(who) ? 404 : status);
        }
        return cells;
    }

    /** M-22·M-24 — 자기 댓글: 읽는 사람이면 {@code status}, 접근을 잃은 작성자는 자기 것이어도 404. */
    private static Map<Who, Integer> own(int status) {
        return readers(status);
    }

    /** M-25 — 남의 댓글 삭제: 유효 MANAGER(명시·암묵)만 204, 강등된 MANAGER 를 포함한 나머지 읽는 사람은 403. */
    private static Map<Who, Integer> othersDeletion() {
        Map<Who, Integer> cells = readers(403);
        for (Who manager : List.of(Who.MANAGER, Who.WS_ADMIN, Who.WS_OWNER)) {
            cells.put(manager, 204);
        }
        return cells;
    }

    /** 그 칸을 위한 새 Task(MANAGER 가 만든다) — 참여자 VIEWER 칸은 viewer 를 그 Task 의 참여자로. */
    private String task(Who who, String label) {
        String task = TaskApi.createTask(world.manager, world.project, "secret-" + label + " " + who);
        if (who == Who.PARTICIPANT_VIEWER) {
            TaskApi.replaceParticipants(world.manager, task, List.of(world.viewer.id())).expectStatus(200);
        }
        return task;
    }

    /** 답글 행의 대상 — 새 Task 와 그 Task 의 MEMBER 최상위 댓글(부모). */
    private Target parentOnFreshTask(Who who) {
        String task = task(who, "답글");
        return new Target(task, CommentApi.createComment(world.member, task, "secret-부모"));
    }

    /**
     * 대댓글 목록 행의 대상(D-080) — 새 Task 의 MEMBER 최상위 댓글과 답글 둘. 접근을 잃은 칸은 잃기 전에 쓴 자기 최상위 댓글(그 칸은 자기
     * 스레드여도 404 — 읽기만 하므로 다른 행과 겹쳐도 상관없다).
     */
    private Target threadWithReplies(Who who) {
        if (LOST.contains(who)) {
            return lostOwn.get(who).getFirst();
        }
        Target thread = parentOnFreshTask(who);
        CommentApi.reply(world.viewer, thread.task(), thread.comment(), "secret-대댓글 1");
        CommentApi.reply(world.manager, thread.task(), thread.comment(), "secret-대댓글 2");
        return thread;
    }

    /**
     * 자기 댓글 — 접근을 잃은 칸은 잃기 전에 쓴 것({@code index} 번째), 익명·OTHER·NONMEM 은 쓴 적이 없어 MEMBER 의 것(그 칸은 어차피
     * 401·404), 나머지는 그 칸의 행위자가 지금 쓴다(강등된 MANAGER 도 VIEWER 로서 쓴다).
     */
    private Target ownComment(Who who, int index) {
        if (LOST.contains(who)) {
            return lostOwn.get(who).get(index);
        }
        String task = task(who, "본인 댓글");
        RegisteredUser author = who == Who.ANON || STRANGERS.contains(who) ? world.member : user(who);
        return new Target(task, CommentApi.createComment(author, task, "secret-본인 댓글"));
    }

    /** 남의 댓글 — MEMBER 칸은 MANAGER 가, 나머지는 MEMBER 가 쓴 것. */
    private Target othersComment(Who who) {
        String task = task(who, "남의 댓글");
        RegisteredUser author = who == Who.MEMBER ? world.manager : world.member;
        return new Target(task, CommentApi.createComment(author, task, "secret-남의 댓글"));
    }

    private RegisteredUser user(Who who) {
        return switch (who) {
            case ANON -> null;
            case OTHER -> world.outsider;
            case NONMEM -> world.nonMember;
            case REMOVED -> leaver;
            case LEFT_WORKSPACE -> departed;
            case DEMOTED_ADMIN -> exAdmin;
            case VIEWER, PARTICIPANT_VIEWER -> world.viewer;
            case MEMBER -> world.member;
            case DEMOTED_MANAGER -> exManager;
            case MANAGER -> world.manager;
            case WS_ADMIN -> world.admin;
            case WS_OWNER -> world.owner;
        };
    }

    private Client client(Who who) {
        RegisteredUser user = user(who);
        return user == null ? api.anonymous() : user.browser();
    }

    /** W1 의 새 사용자를 공유 프로젝트에 {@code role} 로 넣는다. */
    private RegisteredUser joinProject(String purpose, String role) {
        RegisteredUser user = api.register("p6cmt-" + purpose);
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

    private void changeProjectRole(String project, RegisteredUser user, String role) {
        world.manager.browser().patch("/api/v1/projects/" + project + "/members/" + user.id(),
                Map.of("role", role, "version", world.memberVersion(project, user.id(), jdbc))).expectStatus(200);
    }

    // ── 상태 비교 ──────────────────────────────────────────────────────────────────

    /** 거부 전후 비교 — 그 Task 의 댓글 행(본문·version·수정·삭제)·첨부 행·알림 수·삭제 감사 수. */
    private record Snapshot(List<Map<String, Object>> comments, List<String> attachments, long notifications,
            long deletionAudits) {
    }

    private Snapshot snapshot(String task) {
        UUID taskId = UUID.fromString(task);
        List<Map<String, Object>> comments = jdbc.sql("""
                SELECT CAST(id AS CHAR) AS id, body, version, CAST(edited_at AS CHAR) AS edited,
                       CAST(deleted_at AS CHAR) AS deleted
                  FROM task_comments WHERE task_id = :t ORDER BY id
                """).param("t", taskId).query().listOfRows();
        List<String> attachments = jdbc.sql("SELECT CONCAT(id, ':', COALESCE(CAST(deleted_at AS CHAR), 'active'))"
                + " FROM attachments WHERE task_id = :t ORDER BY id").param("t", taskId).query(String.class).list();
        long notifications = jdbc.sql("SELECT COUNT(*) FROM notifications WHERE task_id = :t").param("t", taskId)
                .query(Long.class).single();
        long audits = jdbc.sql("""
                SELECT COUNT(*) FROM audit_logs
                 WHERE event_type = 'COMMENT_DELETED' AND JSON_VALUE(details, '$.taskId') = :t
                """).param("t", task).query(Long.class).single();
        return new Snapshot(comments, attachments, notifications, audits);
    }

    /** 첨부의 저장 파일 경로(통합 테스트 저장소 — JVM 에 하나). */
    private Path storedFile(String attachment) {
        return attachmentStorageRoot().resolve(jdbc.sql("SELECT storage_key FROM attachments WHERE id = :a")
                .param("a", UUID.fromString(attachment)).query(String.class).single());
    }

    /** 지워졌는가 — null 안전(가드를 부숴 204 가 아닌 응답이 와도 단언에서 빨강이 되게 — 예외로 끊기지 않게). */
    private boolean isDeleted(String comment) {
        return jdbc.sql("SELECT deleted_at IS NOT NULL FROM task_comments WHERE id = :c")
                .param("c", UUID.fromString(comment)).query(Boolean.class).single();
    }

    private long commentCount(String task) {
        return jdbc.sql("SELECT COUNT(*) FROM task_comments WHERE task_id = :t").param("t", UUID.fromString(task))
                .query(Long.class).single();
    }

    /** 사람마다 받은 알림 행 수(보이는지와 무관 — DB 의 행). */
    private Map<UUID, Long> notificationCounts(List<RegisteredUser> people) {
        Map<UUID, Long> counts = new LinkedHashMap<>();
        for (RegisteredUser person : people) {
            counts.put(person.id(), jdbc.sql("SELECT COUNT(*) FROM notifications WHERE recipient_id = :r")
                    .param("r", person.id()).query(Long.class).single());
        }
        return counts;
    }

    private static Map<UUID, Long> delta(Map<UUID, Long> before, Map<UUID, Long> after) {
        Map<UUID, Long> changed = new LinkedHashMap<>();
        after.forEach((id, count) -> {
            long diff = count - before.getOrDefault(id, 0L);
            if (diff != 0) {
                changed.put(id, diff);
            }
        });
        return changed;
    }
}
