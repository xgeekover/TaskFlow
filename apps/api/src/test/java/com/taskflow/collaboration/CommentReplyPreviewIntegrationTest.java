package com.taskflow.collaboration;

import static com.taskflow.support.api.CommentApi.commentsPath;
import static com.taskflow.support.api.CommentApi.createComment;
import static com.taskflow.support.api.CommentApi.repliesPath;
import static com.taskflow.support.api.CommentApi.reply;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.collaboration.application.CommentSettings;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 댓글 목록의 대댓글 응답 상한과 대댓글 목록 (D-080 — 보안 검토 P6-S-04): {@code listComments} 는 스레드마다 대댓글의 <b>앞쪽
 * {@code reply-preview-size} 건</b>(작성순 — {@code createdAt} → {@code id}, 삭제 자리 표시 포함)과 전체 수 {@code replyCount}(≤ 500)만
 * 싣고, 나머지는 {@code listCommentReplies}({@code GET /comments/{id}/replies})가 페이지로 준다. 응답은 {@code Client} 가 계약
 * ({@code CommentThread.replyCount} 필수·{@code CommentPage})으로 검증한다.
 *
 * <p>픽스처: ProjectWorld(P1 — manager1=MANAGER, pmember1=MEMBER, viewer1=VIEWER, owner1·admin1 = 암묵적 MANAGER, wsmember2 = 같은
 * 워크스페이스 비구성원, outsider = 다른 워크스페이스). 경계(N·N+1·500)의 대댓글은 SQL 픽스처(앱이 만들 수 있는 값만 — DI-4 예외, 같은 방식
 * {@code CommentReplyLimitIntegrationTest})로 넣고, 기대 순서는 DB 의 {@code ORDER BY created_at, id} 를 정답으로 쓴다(UUID 의 정렬은 DB
 * 의 것).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CommentReplyPreviewIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    IdGenerator idGenerator;

    @Autowired
    CommentSettings settings;

    private TestApi api;
    private ProjectWorld world;
    private int preview;

    @BeforeAll
    void createWorld() {
        api = new TestApi(mockMvc);
        world = ProjectWorld.create(api, "cpreview");
        preview = settings.replyPreviewSize();
        assertThat(preview).as("전제: application.yml 의 기본값(D-080)").isEqualTo(5);
    }

    // ── listComments: 미리보기 + replyCount ───────────────────────────────────────────────

    /**
     * 경계: 대댓글 0·1·N(=미리보기)·N+1·500(상한 — 삭제 포함) 인 스레드 다섯. 각 스레드의 {@code replies} 는 DB 작성순의 앞쪽
     * {@code min(전체, N)} 건 그대로(순서·ID 가 같다), {@code replyCount} 는 전체 수, {@code totalElements} 는 최상위 수. 보조 평면 문자
     * 본문도 그대로 온다.
     */
    @Test
    @Tag("D-080")
    @Tag("FR-201")
    void eachThreadCarriesItsFirstRepliesInWritingOrderAndTheirTotal() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "미리보기 경계");
        Map<String, Integer> totals = new LinkedHashMap<>();
        totals.put(createComment(world.pmember1(), task, "없음"), 0);
        String one = createComment(world.pmember1(), task, "하나");
        reply(world.viewer1(), task, one, "😀 하나뿐인 답글");
        totals.put(one, 1);
        for (int count : List.of(preview, preview + 1, 500)) {
            String parent = createComment(world.pmember1(), task, "답글 " + count);
            insertReplies(task, parent, count, count == 500 ? 7 : 1);
            totals.put(parent, count);
        }

        ApiResponse page = world.viewer1().browser().get(commentsPath(task) + "?size=100").expectStatus(200);

        assertThat(page.<Integer>json("$.totalElements")).as("최상위 수").isEqualTo(totals.size());
        List<Map<String, Object>> threads = page.json("$.items");
        assertThat(threads).extracting(thread -> thread.get("id")).containsExactlyElementsOf(totals.keySet());
        SoftAssertions softly = new SoftAssertions();
        for (Map<String, Object> thread : threads) {
            String parent = (String) thread.get("id");
            int total = totals.get(parent);
            List<String> expected = repliesInDbOrder(parent).subList(0, Math.min(total, preview));
            softly.assertThat(thread.get("replyCount")).as("%d 개 스레드 — 전체 수", total).isEqualTo(total);
            softly.assertThat(CommentApi.replyIds(thread)).as("%d 개 스레드 — 앞쪽 %d 건, 작성순", total, preview)
                    .containsExactlyElementsOf(expected);
        }
        softly.assertAll();
        assertThat(page.body()).as("보조 평면 문자 본문 그대로").contains("😀 하나뿐인 답글");
    }

    /**
     * 같은 {@code createdAt} 의 대댓글은 {@code id} 순(D-048 A-22) — 목록의 미리보기와 대댓글 목록이 같은 순서를 쓴다(미리보기 = 대댓글 목록의
     * 첫 페이지 앞부분). 최신순 목록({@code createdAt,desc})도 대댓글은 작성순 그대로다.
     */
    @Test
    @Tag("D-080")
    void repliesWrittenAtTheSameInstantAreOrderedByIdEverywhere() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "같은 시각");
        String parent = createComment(world.pmember1(), task, "부모");
        Instant at = createdAt(parent).plusSeconds(1);
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            rows.add(new Object[] {UUID.randomUUID(), UUID.fromString(task), UUID.fromString(parent),
                    world.pmember1().id(), "동시 " + i, null, null, 0, JdbcValues.utc(at), JdbcValues.utc(at)});
        }
        batchInsert(rows);
        List<String> dbOrder = repliesInDbOrder(parent);

        for (String sort : List.of("", "&sort=createdAt,desc")) {
            Map<String, Object> thread = world.viewer1().browser().get(commentsPath(task) + "?size=100" + sort)
                    .expectStatus(200).<List<Map<String, Object>>>json("$.items").getFirst();
            assertThat(CommentApi.replyIds(thread)).as("미리보기 %s", sort).containsExactlyElementsOf(
                    dbOrder.subList(0, preview));
        }
        assertThat(CommentApi.allReplies(world.viewer1(), parent)).extracting(item -> item.get("id"))
                .as("대댓글 목록").containsExactlyElementsOf(dbOrder);
    }

    /**
     * 삭제 자리 표시는 미리보기·대댓글 목록에서 자리를 지킨다({@code body=null}·{@code attachments=[]}·작성자 남음). 첨부는 응답에 실린
     * 살아 있는 댓글에만 붙는다 — 미리보기 밖 답글의 첨부는 목록에 없고 대댓글 목록에서 온다. 삭제된 <b>최상위</b> 댓글도 대댓글 목록이
     * 대댓글을 그대로 준다.
     */
    @Test
    @Tag("D-080")
    @Tag("D-046")
    void placeholdersKeepTheirPlaceAndAttachmentsFollowTheLoadedReplies() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "자리 표시와 첨부");
        String parent = createComment(world.pmember1(), task, "부모");
        for (int i = 0; i < preview + 3; i++) {
            reply(world.viewer1(), task, parent, "답글 " + i);
        }
        List<String> replies = repliesInDbOrder(parent);
        String firstFile = AttachmentApi.uploadToComment(world.viewer1(), replies.get(0), "첫 답글.txt",
                Samples.text("a"));
        String lateFile = AttachmentApi.uploadToComment(world.viewer1(), replies.get(preview + 1), "늦은 답글.txt",
                Samples.text("b"));
        AttachmentApi.uploadToComment(world.viewer1(), replies.get(1), "지울 답글.txt", Samples.text("c"));
        CommentApi.delete(world.manager1(), replies.get(1), 0).expectStatus(204);

        Map<String, Object> thread = CommentApi.threads(world.viewer1(), task).getFirst();
        assertThat(thread).containsEntry("replyCount", preview + 3);
        List<Map<String, Object>> shown = replies(thread);
        assertThat(shown).extracting(item -> item.get("id")).containsExactlyElementsOf(replies.subList(0, preview));
        assertThat(attachmentIds(shown.get(0))).containsExactly(firstFile);
        assertThat(shown.get(1)).containsEntry("deleted", true).containsEntry("body", null)
                .containsEntry("attachments", List.of());
        assertThat(((Map<?, ?>) shown.get(1).get("author")).get("id")).isEqualTo(world.viewer1().id().toString());
        assertThat(CommentApi.threads(world.viewer1(), task).toString()).as("미리보기 밖 답글의 첨부는 목록에 없다")
                .doesNotContain(lateFile);

        List<Map<String, Object>> all = CommentApi.allReplies(world.viewer1(), parent);
        assertThat(all).extracting(item -> item.get("id")).containsExactlyElementsOf(replies);
        assertThat(attachmentIds(all.get(preview + 1))).containsExactly(lateFile);
        assertThat(all.get(1)).containsEntry("deleted", true).containsEntry("attachments", List.of());

        CommentApi.delete(world.pmember1(), parent, 0).expectStatus(204);
        assertThat(CommentApi.threads(world.viewer1(), task).getFirst()).containsEntry("deleted", true)
                .containsEntry("replyCount", preview + 3);
        assertThat(CommentApi.allReplies(world.viewer1(), parent)).as("삭제된 최상위 댓글의 대댓글도")
                .extracting(item -> item.get("id")).containsExactlyElementsOf(replies);
    }

    // ── listCommentReplies: 페이지·파라미터 ───────────────────────────────────────────────

    /**
     * 페이지: 기본 {@code size=20}, {@code totalElements} = 대댓글 수, 마지막 페이지 뒤는 빈 {@code items}, 정렬은 작성순 고정
     * ({@code sort} 파라미터는 없다 — 보내도 무시). {@code page}·{@code size} 형식·범위 위반은 400(위치 = 파라미터 이름). 대댓글의 ID 를 주면 빈
     * 페이지({@code totalElements} 0).
     */
    @Test
    @Tag("D-080")
    @Tag("FR-201")
    void listCommentRepliesPagesTheWholeThreadInWritingOrder() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "대댓글 페이지");
        String parent = createComment(world.pmember1(), task, "부모");
        insertReplies(task, parent, 12, 2);
        List<String> dbOrder = repliesInDbOrder(parent);
        Client viewer = world.viewer1().browser();

        ApiResponse first = viewer.get(repliesPath(parent)).expectStatus(200);
        assertThat(first.<Integer>json("$.size")).isEqualTo(20);
        assertThat(first.<Integer>json("$.page")).isZero();
        assertThat(first.<Integer>json("$.totalElements")).isEqualTo(12);
        assertThat(first.<Integer>json("$.totalPages")).isEqualTo(1);
        assertThat(first.<List<String>>json("$.items[*].id")).containsExactlyElementsOf(dbOrder);
        assertThat(first.<List<String>>json("$.items[*].parentCommentId")).containsOnly(parent);

        List<String> paged = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            ApiResponse response = viewer.get(repliesPath(parent) + "?size=5&page=" + page).expectStatus(200);
            assertThat(response.<Integer>json("$.totalPages")).isEqualTo(3);
            paged.addAll(response.<List<String>>json("$.items[*].id"));
        }
        assertThat(paged).containsExactlyElementsOf(dbOrder);
        ApiResponse beyond = viewer.get(repliesPath(parent) + "?size=5&page=3").expectStatus(200);
        assertThat(beyond.<List<Object>>json("$.items")).isEmpty();
        assertThat(beyond.<Integer>json("$.totalElements")).isEqualTo(12);
        assertThat(viewer.get(repliesPath(parent) + "?sort=createdAt,desc").expectStatus(200)
                .<List<String>>json("$.items[*].id")).as("정렬은 고정").containsExactlyElementsOf(dbOrder);

        Map<String, String> badQueries = Map.of(
                "?size=101", "size:OUT_OF_RANGE",
                "?size=0", "size:OUT_OF_RANGE",
                "?page=-1", "page:OUT_OF_RANGE",
                "?page=x", "page:INVALID_FORMAT",
                "?size=1.5", "size:INVALID_FORMAT");
        badQueries.forEach((query, expected) -> {
            ApiResponse rejected = viewer.get(repliesPath(parent) + query);
            rejected.expectProblem(400, "VALIDATION_FAILED");
            assertThat(fieldErrors(rejected)).as(query).containsExactly(expected);
        });

        String aReply = dbOrder.getFirst();
        ApiResponse ofReply = viewer.get(repliesPath(aReply)).expectStatus(200);
        assertThat(ofReply.<List<Object>>json("$.items")).as("대댓글에는 대댓글이 없다").isEmpty();
        assertThat(ofReply.<Integer>json("$.totalElements")).isZero();
        assertThat(ofReply.<Integer>json("$.totalPages")).isZero();
    }

    // ── listCommentReplies: 권한 ──────────────────────────────────────────────────────

    /**
     * 권한은 {@code listComments} 와 같다: 프로젝트를 읽는 사람(VIEWER·MEMBER·MANAGER·암묵적 MANAGER)은 같은 페이지, 익명 401, 다른
     * 워크스페이스·같은 워크스페이스의 비구성원·프로젝트에서 제거된 사람·다른 워크스페이스의 댓글 ID 는 무작위 UUID 와 필드 단위로 같은 404
     * ({@code Comment was not found.} — D-077 경로마다 한 문장, 본문 카나리 없음). 판정 순서: 쿼리 400 이 리소스 404 보다 먼저(읽을 수 없는
     * 댓글·무작위 ID 에 같은 400 — 존재 오라클 없음), 경로가 UUID 가 아니면 404 가 쿼리 400 보다 먼저.
     */
    @Test
    @Tag("D-080")
    @Tag("M-20")
    void listCommentRepliesAnswersEveryReaderAndHidesTheThreadFromEveryoneElse() {
        String task = TaskApi.createTask(world.manager1(), world.p1(), "대댓글 권한");
        String parent = createComment(world.pmember1(), task, "secret-부모");
        reply(world.viewer1(), task, parent, "secret-답글 1");
        reply(world.manager1(), task, parent, "secret-답글 2");
        RegisteredUser leaver = api.register("cpreview-leaver", "ko", "cpreview 떠난 사람");
        ProjectWorld.addWorkspaceMember(world.owner1(), world.w1(), leaver, "MEMBER");
        ProjectWorld.addProjectMember(world.manager1(), world.p1(), leaver, "MEMBER");
        reply(leaver, task, parent, "secret-떠나기 전 답글");
        world.manager1().browser().delete("/api/v1/projects/" + world.p1() + "/members/" + leaver.id())
                .expectStatus(204);
        String foreignTask = TaskApi.createTask(world.outsider(),
                ProjectWorld.createProject(world.outsider(), world.w2(), "cpreview 외부 프로젝트"), "외부 Task");
        String foreign = createComment(world.outsider(), foreignTask, "secret-외부 댓글");
        reply(world.outsider(), foreignTask, foreign, "secret-외부 답글");

        Object expectedItems = world.viewer1().browser().get(repliesPath(parent)).expectStatus(200).json("$.items");
        SoftAssertions softly = new SoftAssertions();
        for (RegisteredUser reader : List.of(world.viewer1(), world.pmember1(), world.manager1(), world.admin1(),
                world.owner1())) {
            ApiResponse response = reader.browser().get(repliesPath(parent));
            softly.assertThat(response.status()).as(reader.displayName()).isEqualTo(200);
            softly.assertThat(response.<Object>json("$.items")).as("%s — 같은 페이지", reader.displayName())
                    .isEqualTo(expectedItems);
        }
        softly.assertThat(api.anonymous().get(repliesPath(parent)).code()).isEqualTo("AUTHENTICATION_REQUIRED");

        Map<String, Map<String, Object>> hidden = new LinkedHashMap<>();
        hidden.put("다른 워크스페이스 사람", world.outsider().browser().get(repliesPath(parent))
                .problemWithoutTraceAndInstance());
        hidden.put("같은 워크스페이스 비구성원", world.wsmember2().browser().get(repliesPath(parent))
                .problemWithoutTraceAndInstance());
        hidden.put("제거된 구성원", leaver.browser().get(repliesPath(parent)).problemWithoutTraceAndInstance());
        hidden.put("다른 워크스페이스의 댓글 ID", world.viewer1().browser().get(repliesPath(foreign))
                .problemWithoutTraceAndInstance());
        Map<String, Object> random = world.viewer1().browser().get(repliesPath(UUID.randomUUID().toString()))
                .expectProblem(404, "RESOURCE_NOT_FOUND").problemWithoutTraceAndInstance();
        softly.assertThat(random).containsEntry("detail", "Comment was not found.");
        hidden.forEach((who, problem) -> softly.assertThat(problem).as("%s — 무작위 UUID 와 같은 404", who)
                .isEqualTo(random));
        for (RegisteredUser stranger : List.of(world.outsider(), world.wsmember2(), leaver)) {
            softly.assertThat(stranger.browser().get(repliesPath(parent)).body()).doesNotContain("secret-");
        }

        Map<String, Object> badSize = world.outsider().browser().get(repliesPath(UUID.randomUUID().toString())
                + "?size=0").expectProblem(400, "VALIDATION_FAILED").problemWithoutTraceAndInstance();
        softly.assertThat(world.outsider().browser().get(repliesPath(parent) + "?size=0")
                .problemWithoutTraceAndInstance()).as("쿼리 400 이 리소스 판정보다 먼저").isEqualTo(badSize);
        softly.assertThat(world.viewer1().browser().get("/api/v1/comments/not-a-uuid/replies?size=0").code())
                .as("경로 형식 404 가 쿼리보다 먼저").isEqualTo("RESOURCE_NOT_FOUND");
        softly.assertAll();
    }

    /** 보관된 Task·보관된 프로젝트의 댓글도 대댓글 목록을 읽을 수 있다(D-018 — 읽기 허용), 목록의 미리보기·전체 수도 그대로. */
    @Test
    @Tag("D-080")
    @Tag("TS-12")
    void archivedTasksAndProjectsStillListTheirReplies() {
        String project = ProjectWorld.createProject(world.manager1(), world.w1(), "cpreview 보관 프로젝트");
        ProjectWorld.addProjectMember(world.manager1(), project, world.viewer1(), "VIEWER");
        String archivedTask = TaskApi.createTask(world.manager1(), project, "보관될 Task");
        String inArchivedTask = createComment(world.manager1(), archivedTask, "보관 Task 의 부모");
        insertReplies(archivedTask, inArchivedTask, preview + 2, 0);
        String otherTask = TaskApi.createTask(world.manager1(), project, "프로젝트와 함께 보관될 Task");
        String inArchivedProject = createComment(world.manager1(), otherTask, "보관 프로젝트의 부모");
        insertReplies(otherTask, inArchivedProject, 3, 1);
        TaskApi.archive(world.manager1(), archivedTask).expectStatus(200);
        assertThat(CommentApi.allReplies(world.viewer1(), inArchivedTask)).hasSize(preview + 2);
        world.manager1().browser().post("/api/v1/projects/" + project + "/archive",
                Map.of("version", ProjectWorld.projectVersion(world.manager1(), project))).expectStatus(200);

        assertThat(CommentApi.allReplies(world.viewer1(), inArchivedTask)).extracting(item -> item.get("id"))
                .containsExactlyElementsOf(repliesInDbOrder(inArchivedTask));
        assertThat(CommentApi.allReplies(world.viewer1(), inArchivedProject)).extracting(item -> item.get("id"))
                .containsExactlyElementsOf(repliesInDbOrder(inArchivedProject));
        Map<String, Object> thread = CommentApi.threads(world.viewer1(), archivedTask).getFirst();
        assertThat(thread).containsEntry("replyCount", preview + 2);
        assertThat(CommentApi.replyIds(thread)).hasSize(preview);
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    /**
     * 부모 아래 대댓글 {@code count} 개를 SQL 로 넣는다(앞쪽 {@code deleted} 개는 삭제 자리 표시 — 본문 NULL·삭제자·삭제 시각). 시각은 부모
     * 작성 시각 뒤로 1µs 씩, ID 는 앱의 UUIDv7 — 앱이 만들 수 있는 값만(DI-4).
     */
    private void insertReplies(String task, String parentId, int count, int deleted) {
        Instant base = createdAt(parentId);
        UUID author = world.pmember1().id();
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Instant at = base.plusNanos((i + 1) * 1_000L);
            boolean gone = i < deleted;
            rows.add(new Object[] {idGenerator.newId(), UUID.fromString(task), UUID.fromString(parentId), author,
                    gone ? null : "픽스처 답글 " + i, gone ? JdbcValues.utc(at) : null, gone ? author : null,
                    gone ? 1 : 0, JdbcValues.utc(at), JdbcValues.utc(at)});
        }
        batchInsert(rows);
    }

    private void batchInsert(List<Object[]> rows) {
        jdbcTemplate.batchUpdate("""
                INSERT INTO task_comments (id, task_id, parent_comment_id, author_id, body, deleted_at, deleted_by,
                                           version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, rows);
    }

    private Instant createdAt(String commentId) {
        return jdbc.sql("SELECT created_at FROM task_comments WHERE id = :id").param("id", UUID.fromString(commentId))
                .query((rs, n) -> JdbcValues.getInstant(rs, "created_at")).single();
    }

    /** 정답 순서 — DB 가 정한 작성순({@code created_at} → {@code id}). */
    private List<String> repliesInDbOrder(String parentId) {
        return jdbc.sql("""
                SELECT CAST(id AS CHAR) FROM task_comments WHERE parent_comment_id = :p ORDER BY created_at, id
                """).param("p", UUID.fromString(parentId)).query(String.class).list();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> replies(Map<String, Object> thread) {
        return (List<Map<String, Object>>) thread.get("replies");
    }

    @SuppressWarnings("unchecked")
    private static List<Object> attachmentIds(Map<String, Object> comment) {
        return ((List<Map<String, Object>>) comment.get("attachments")).stream().map(item -> item.get("id")).toList();
    }

    private static List<String> fieldErrors(ApiResponse response) {
        List<String> fields = response.json("$.fieldErrors[*].field");
        List<String> codes = response.json("$.fieldErrors[*].code");
        List<String> pairs = new ArrayList<>();
        for (int i = 0; i < fields.size(); i++) {
            pairs.add(fields.get(i) + ":" + codes.get(i));
        }
        return pairs;
    }
}
