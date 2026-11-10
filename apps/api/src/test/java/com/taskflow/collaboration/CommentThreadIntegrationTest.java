package com.taskflow.collaboration;

import static com.taskflow.support.api.CommentApi.commentPath;
import static com.taskflow.support.api.CommentApi.commentsPath;
import static com.taskflow.support.api.CommentApi.createComment;
import static com.taskflow.support.api.CommentApi.reply;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.CommentApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 댓글·대댓글의 작성자·부모 관계·수정·삭제 (TS-11, TS-09 댓글, AC-201~AC-208, FR-201~FR-205, D-024·D-046·D-048 A-01·A-17) — 실제 API 로,
 * 응답은 {@code Client} 가 계약으로 검증한다(게이트 ③·P-20). 접근 권한 매트릭스·IDOR 는 {@code CommentAccessIntegrationTest}, 보관은
 * {@code CommentArchivedTaskIntegrationTest}, 상한·잠금은 {@code CommentReplyLimitIntegrationTest}·{@code CommentLockIntegrationTest}.
 *
 * <p>픽스처(클래스당 한 번): ProjectWorld — P1 에 manager1=MANAGER(소유자), pmember1=MEMBER, viewer1=VIEWER, admin1 = 워크스페이스 ADMIN
 * (암묵적 MANAGER). 테스트마다 새 Task 를 만든다(서로 섞이지 않는다).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CommentThreadIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "cthread");
    }

    // ── 작성자 = 세션 사용자 ───────────────────────────────────────────────────────────

    /** AC-201: 작성자는 서버가 세션 사용자로 정한다 — 작성자·서버 소유 필드를 보내면 400 UNKNOWN_FIELD, 댓글 없음. */
    @Test
    @Tag("AC-201")
    void theAuthorIsTheSessionUserAndClientsCannotChooseIt() {
        String task = task("작성자");
        RegisteredUser member = world.pmember1();

        ApiResponse created = CommentApi.create(member, task, "확인했습니다").expectStatus(201);

        Map<String, Object> comment = created.jsonMap();
        assertThat(comment).containsEntry("taskId", task).containsEntry("parentCommentId", null)
                .containsEntry("body", "확인했습니다").containsEntry("deleted", false).containsEntry("deletedAt", null)
                .containsEntry("editedAt", null).containsEntry("attachments", List.of()).containsEntry("version", 0);
        assertThat(comment.get("author")).isEqualTo(user(member));
        assertThat(comment.get("createdAt")).isEqualTo(comment.get("updatedAt"));
        Map<String, Object> listed = CommentApi.find(world.viewer1(), task, (String) comment.get("id"));
        assertThat(listed).containsEntry("author", user(member)).containsEntry("createdAt", comment.get("createdAt"))
                .containsEntry("replies", List.of());

        for (String forged : List.of("authorId", "author", "id", "taskId", "deleted", "deletedAt", "editedAt",
                "version", "createdAt", "attachments")) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("body", "위조");
            body.put(forged, forged.equals("deleted") ? Boolean.TRUE : world.manager1().id().toString());
            ApiResponse rejected = member.browser().post(commentsPath(task), body);
            rejected.expectProblem(400, "VALIDATION_FAILED");
            assertThat(fieldErrors(rejected)).as(forged).containsExactly(forged + ":UNKNOWN_FIELD");
        }
        assertThat(commentCount(task)).as("거부된 요청은 댓글을 만들지 않는다").isEqualTo(1);
        assertThat(jdbc.sql("SELECT author_id FROM task_comments WHERE task_id = :t").param("t", UUID.fromString(task))
                .query((rs, n) -> JdbcValues.getUuid(rs, "author_id")).single()).isEqualTo(member.id());
    }

    // ── 부모 관계 ─────────────────────────────────────────────────────────────────────

    /**
     * AC-202: 답글의 부모는 같은 Task 의 최상위 댓글 — 답글에 답글·다른 Task 의 댓글·없는 댓글·다른 Task 의 <b>삭제된</b> 댓글은 모두 같은
     * 422 {@code INVALID_PARENT_COMMENT}(problem 필드 단위로 같다 — 다른 Task 댓글의 존재·삭제 여부를 드러내지 않는다). DB 도 다른 Task 의
     * 댓글을 부모로 하는 행을 복합 FK 로 거부한다.
     */
    @Test
    @Tag("AC-202")
    void aReplyHangsOnlyUnderATopLevelCommentOfTheSameTask() {
        String t1 = task("T1");
        String t2 = task("T2");
        String c1 = createComment(world.pmember1(), t1, "C1");
        String cx = createComment(world.pmember1(), t2, "Cx");
        String deletedElsewhere = createComment(world.pmember1(), t2, "삭제될 남의 Task 댓글");
        CommentApi.delete(world.pmember1(), deletedElsewhere, 0).expectStatus(204);

        ApiResponse r1 = CommentApi.createReply(world.manager1(), t1, c1, "R1").expectStatus(201);
        assertThat(r1.<String>json("$.parentCommentId")).isEqualTo(c1);
        assertThat(r1.jsonMap().get("author")).as("작성자는 답글을 단 사람(부모 작성자 아님)").isEqualTo(user(world.manager1()));
        String r1Id = r1.json("$.id");

        ApiResponse missing = CommentApi.createReply(world.manager1(), t1, UUID.randomUUID().toString(), "없는 부모")
                .expectProblem(422, "INVALID_PARENT_COMMENT");
        Map<String, Object> expected = missing.problemWithoutTraceAndInstance();
        for (Map.Entry<String, RegisteredUser> attempt : Map.of(r1Id, world.viewer1(), cx, world.manager1(),
                deletedElsewhere, world.manager1(), t1, world.manager1()).entrySet()) {
            ApiResponse rejected = CommentApi.createReply(attempt.getValue(), t1, attempt.getKey(), "잘못된 부모");
            rejected.expectProblem(422, "INVALID_PARENT_COMMENT");
            assertThat(rejected.problemWithoutTraceAndInstance()).as("부모 %s — 없는 부모와 같은 problem", attempt.getKey())
                    .isEqualTo(expected);
        }
        assertThat(commentCount(t1)).as("C1·R1 만").isEqualTo(2);

        List<Map<String, Object>> threads = CommentApi.threads(world.viewer1(), t1);
        assertThat(threads).extracting(thread -> thread.get("id")).containsExactly(c1);
        assertThat(CommentApi.replyIds(threads.getFirst())).containsExactly(r1Id);

        Instant now = Instant.now();
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO task_comments (id, task_id, parent_comment_id, author_id, body, created_at, updated_at)
                VALUES (:id, :task, :parent, :author, '다른 Task 부모', :now, :now)
                """).param("id", UUID.randomUUID()).param("task", UUID.fromString(t1))
                .param("parent", UUID.fromString(cx)).param("author", world.pmember1().id())
                .param("now", JdbcValues.utc(now)).update())
                .as("복합 FK (task_id, parent_comment_id) → task_comments(task_id, id)")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_task_comments__task_comments__parent");
    }

    // ── 본문 ─────────────────────────────────────────────────────────────────────

    /**
     * AC-204: 빈 문자열·공백뿐(유니코드 공백 포함)·10,001자 → 400 {@code VALIDATION_FAILED}(field {@code body}), 정확히 10,000자 → 201 —
     * 길이는 코드 포인트(보조 평면 문자 10,000개 = UTF-16 20,000 단위도 201, DB {@code CHAR_LENGTH} = 10,000). 수정도 같은 규칙.
     */
    @Test
    @Tag("AC-204")
    void bodyLengthAndBlanknessAreCheckedInCodePoints() {
        String task = task("본문 경계");
        RegisteredUser member = world.pmember1();
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("", "body:REQUIRED");
        cases.put("   ", "body:REQUIRED");
        cases.put("　 \t\n", "body:REQUIRED");
        cases.put("a".repeat(10_001), "body:TOO_LONG");
        cases.put("😀".repeat(10_001), "body:TOO_LONG");
        for (Map.Entry<String, String> entry : cases.entrySet()) {
            ApiResponse rejected = CommentApi.create(member, task, entry.getKey());
            rejected.expectProblem(400, "VALIDATION_FAILED");
            assertThat(fieldErrors(rejected)).as("%d자", entry.getKey().length()).containsExactly(entry.getValue());
        }
        Map<String, Object> nullBody = new LinkedHashMap<>();
        nullBody.put("body", null);
        assertThat(fieldErrors(member.browser().post(commentsPath(task), nullBody).expectStatus(400)))
                .containsExactly("body:REQUIRED");
        assertThat(fieldErrors(member.browser().post(commentsPath(task), Map.of()).expectStatus(400)))
                .containsExactly("body:REQUIRED");
        assertThat(fieldErrors(member.browser().post(commentsPath(task), Map.of("body", 42)).expectStatus(400)))
                .containsExactly("body:INVALID_FORMAT");
        assertThat(fieldErrors(member.browser().post(commentsPath(task),
                Map.of("body", "x", "parentCommentId", "not-a-uuid")).expectStatus(400)))
                .containsExactly("parentCommentId:INVALID_FORMAT");
        assertThat(commentCount(task)).isZero();

        String exact = createComment(member, task, "a".repeat(10_000));
        String emoji = createComment(member, task, "😀".repeat(10_000));
        assertThat(charLength(exact)).isEqualTo(10_000);
        assertThat(charLength(emoji)).as("보조 평면 문자 10,000개").isEqualTo(10_000);

        ApiResponse tooLongEdit = CommentApi.update(member, exact, 0, "b".repeat(10_001));
        tooLongEdit.expectProblem(400, "VALIDATION_FAILED");
        assertThat(fieldErrors(tooLongEdit)).containsExactly("body:TOO_LONG");
        assertThat(fieldErrors(CommentApi.update(member, exact, 0, " ").expectStatus(400)))
                .containsExactly("body:REQUIRED");
        assertThat(CommentApi.version(member, task, exact)).as("거부된 수정은 아무것도 바꾸지 않는다").isZero();
    }

    /** AC-203: 본문은 일반 텍스트 원문 그대로 저장·반환한다(HTML 을 바꾸거나 지우지 않는다 — 렌더링은 프런트의 텍스트 출력, NFR-014). */
    @Test
    @Tag("AC-203")
    void theBodyIsStoredAndReturnedVerbatim() {
        String task = task("원문");
        String raw = "  <script>alert(1)</script><img src=x onerror=alert(2)>\n둘째 줄 &amp; \"따옴표\"  ";

        ApiResponse created = CommentApi.create(world.viewer1(), task, raw).expectStatus(201);

        assertThat(created.<String>json("$.body")).isEqualTo(raw);
        assertThat(jdbc.sql("SELECT body FROM task_comments WHERE id = :id")
                .param("id", UUID.fromString(created.json("$.id"))).query(String.class).single()).isEqualTo(raw);
        assertThat(CommentApi.find(world.manager1(), task, created.json("$.id"))).containsEntry("body", raw);
    }

    // ── 목록 ─────────────────────────────────────────────────────────────────────

    /**
     * 목록 = 최상위 댓글 페이지(기본 작성순 → {@code id}) + 대댓글 전부(항상 작성순), {@code totalElements} = 최상위 수. {@code createdAt,desc}
     * 는 최상위만 뒤집는다. 같은 시각이면 같은 방향의 {@code id}(D-048 A-22). 정렬·페이지 파라미터 위반은 400.
     */
    @Test
    @Tag("FR-201")
    void threadsArePagedByTopLevelCommentAndRepliesFollowInWritingOrder() {
        String task = task("목록");
        String a = createComment(world.pmember1(), task, "A");
        String a1 = reply(world.viewer1(), task, a, "a1");
        String b = createComment(world.viewer1(), task, "B");
        String a2 = reply(world.manager1(), task, a, "a2");
        String c = createComment(world.manager1(), task, "C");
        String c1 = reply(world.pmember1(), task, c, "c1");

        ApiResponse page = world.viewer1().browser().get(commentsPath(task)).expectStatus(200);
        assertThat(page.<List<String>>json("$.items[*].id")).containsExactly(a, b, c);
        assertThat(page.<Integer>json("$.totalElements")).as("최상위 수").isEqualTo(3);
        assertThat(page.<Integer>json("$.totalPages")).isEqualTo(1);
        assertThat(page.<Integer>json("$.size")).isEqualTo(20);
        assertThat(page.<List<String>>json("$.items[0].replies[*].id")).containsExactly(a1, a2);
        assertThat(page.<List<String>>json("$.items[1].replies[*].id")).isEmpty();
        assertThat(page.<List<String>>json("$.items[2].replies[*].id")).containsExactly(c1);
        assertThat(page.<List<String>>json("$.items[0].replies[*].parentCommentId")).containsOnly(a);

        ApiResponse newest = world.viewer1().browser().get(commentsPath(task) + "?sort=createdAt,desc")
                .expectStatus(200);
        assertThat(newest.<List<String>>json("$.items[*].id")).containsExactly(c, b, a);
        assertThat(newest.<List<String>>json("$.items[2].replies[*].id")).as("대댓글은 항상 작성순").containsExactly(a1, a2);
        for (String asc : List.of("?sort=createdAt", "?sort=createdAt,asc")) {
            assertThat(world.viewer1().browser().get(commentsPath(task) + asc).expectStatus(200)
                    .<List<String>>json("$.items[*].id")).containsExactly(a, b, c);
        }

        ApiResponse second = world.viewer1().browser().get(commentsPath(task) + "?page=1&size=2").expectStatus(200);
        assertThat(second.<List<String>>json("$.items[*].id")).containsExactly(c);
        assertThat(second.<Integer>json("$.totalElements")).isEqualTo(3);
        assertThat(second.<Integer>json("$.totalPages")).isEqualTo(2);
        ApiResponse beyond = world.viewer1().browser().get(commentsPath(task) + "?page=5&size=2").expectStatus(200);
        assertThat(beyond.<List<String>>json("$.items")).isEmpty();
        assertThat(beyond.<Integer>json("$.totalElements")).isEqualTo(3);

        Map<String, String> badQueries = Map.of(
                "?sort=id", "sort:INVALID_VALUE",
                "?sort=createdAt,up", "sort:INVALID_VALUE",
                "?sort=createdAt&sort=createdAt", "sort:TOO_LONG",
                "?size=101", "size:OUT_OF_RANGE",
                "?size=0", "size:OUT_OF_RANGE",
                "?page=-1", "page:OUT_OF_RANGE",
                "?page=x", "page:INVALID_FORMAT");
        badQueries.forEach((query, expected) -> {
            ApiResponse rejected = world.viewer1().browser().get(commentsPath(task) + query);
            rejected.expectProblem(400, "VALIDATION_FAILED");
            assertThat(fieldErrors(rejected)).as(query).containsExactly(expected);
        });
    }

    /** 같은 {@code created_at} 의 최상위 댓글은 같은 방향의 {@code id} 로 끊는다(마지막 키 {@code id} — D-048 A-22, README §4). */
    @Test
    void sameTimestampTiesBreakByIdInTheSortDirection() {
        String task = task("동률");
        UUID low = UUID.fromString("0192f1a0-0000-7000-8000-000000000001");
        UUID high = UUID.fromString("0192f1a0-0000-7000-8000-000000000002");
        LocalDateTime same = LocalDateTime.of(2026, 10, 25, 3, 0);
        for (UUID id : List.of(high, low)) {
            jdbc.sql("""
                    INSERT INTO task_comments (id, task_id, author_id, body, created_at, updated_at)
                    VALUES (:id, :task, :author, '동률', :at, :at)
                    """).param("id", id).param("task", UUID.fromString(task)).param("author", world.pmember1().id())
                    .param("at", same).update();
        }

        assertThat(world.viewer1().browser().get(commentsPath(task)).expectStatus(200)
                .<List<String>>json("$.items[*].id")).containsExactly(low.toString(), high.toString());
        assertThat(world.viewer1().browser().get(commentsPath(task) + "?sort=createdAt,desc").expectStatus(200)
                .<List<String>>json("$.items[*].id")).containsExactly(high.toString(), low.toString());
    }

    // ── 수정 ─────────────────────────────────────────────────────────────────────

    /**
     * AC-205 + TS-09: 작성자만 수정(MANAGER·암묵적 MANAGER 도 남의 댓글은 403), 수정하면 {@code editedAt}·{@code version}+1, 오래된
     * {@code version} 은 409 {@code VERSION_CONFLICT}(+ {@code currentVersion}, 저장값 그대로), 같은 본문은 변경 없음(D-055).
     */
    @Test
    @Tag("AC-205")
    @Tag("TS-09")
    @Tag("AC-346")
    void onlyTheAuthorEditsAndStaleVersionsConflict() {
        String task = task("수정");
        String c1 = createComment(world.pmember1(), task, "원래 본문");

        for (RegisteredUser other : List.of(world.manager1(), world.admin1(), world.owner1(), world.viewer1())) {
            CommentApi.update(other, c1, 0, "남이 고침").expectProblem(403, "ACCESS_DENIED");
        }

        ApiResponse edited = CommentApi.update(world.pmember1(), c1, 0, "수정함").expectStatus(200);
        assertThat(edited.jsonMap()).containsEntry("body", "수정함").containsEntry("version", 1)
                .containsEntry("deleted", false).containsEntry("attachments", List.of());
        String editedAt = edited.json("$.editedAt");
        assertThat(editedAt).isNotNull().isEqualTo(edited.json("$.updatedAt"));
        assertThat(Instant.parse(editedAt)).isAfterOrEqualTo(Instant.parse(edited.json("$.createdAt")));

        ApiResponse stale = CommentApi.update(world.pmember1(), c1, 0, "오래된 판으로");
        stale.expectProblem(409, "VERSION_CONFLICT");
        assertThat(stale.<Integer>json("$.currentVersion")).isEqualTo(1);
        assertThat(CommentApi.find(world.viewer1(), task, c1)).containsEntry("body", "수정함").containsEntry("version", 1);

        ApiResponse same = CommentApi.update(world.pmember1(), c1, 1, "수정함").expectStatus(200);
        assertThat(same.jsonMap()).as("같은 본문 — version·editedAt 유지").containsEntry("version", 1)
                .containsEntry("editedAt", editedAt);

        Map<String, Object> missingVersion = Map.of("body", "x");
        assertThat(fieldErrors(world.pmember1().browser().patch(commentPath(c1), missingVersion).expectStatus(400)))
                .containsExactly("version:REQUIRED");
        assertThat(fieldErrors(world.pmember1().browser().patch(commentPath(c1), Map.of("version", "1", "body", "x"))
                .expectStatus(400))).containsExactly("version:INVALID_FORMAT");
        assertThat(fieldErrors(world.pmember1().browser().patch(commentPath(c1), Map.of("version", -1, "body", "x"))
                .expectStatus(400))).containsExactly("version:OUT_OF_RANGE");
        assertThat(fieldErrors(world.pmember1().browser().patch(commentPath(c1), Map.of("version", 1))
                .expectStatus(400))).containsExactly("body:REQUIRED");
        assertThat(fieldErrors(world.pmember1().browser().patch(commentPath(c1),
                Map.of("version", 1, "body", "x", "parentCommentId", c1)).expectStatus(400)))
                .containsExactly("parentCommentId:UNKNOWN_FIELD");
        assertThat(CommentApi.version(world.pmember1(), task, c1)).isEqualTo(1);
    }

    // ── 삭제 ─────────────────────────────────────────────────────────────────────

    /**
     * AC-206: 작성자 삭제 204 → 목록에 자리 표시({@code deleted=true}·{@code body=null}·{@code attachments=[]}), 답글은 그대로 그 아래, DB 의
     * 본문 NULL·삭제자·삭제 시각, {@code version}+1. 남의 댓글을 VIEWER·MEMBER 가 지우면 403.
     */
    @Test
    @Tag("AC-206")
    @Tag("D-046")
    void deletingLeavesAPlaceholderWithTheBodyErasedAndRepliesKept() {
        String task = task("삭제");
        String secret = "비밀 메모 " + UUID.randomUUID();
        String c1 = createComment(world.pmember1(), task, secret);
        String r1 = reply(world.manager1(), task, c1, "R1 그대로");

        CommentApi.delete(world.viewer1(), r1, 0).expectProblem(403, "ACCESS_DENIED");
        CommentApi.delete(world.viewer1(), c1, 0).expectProblem(403, "ACCESS_DENIED");

        ApiResponse deleted = CommentApi.delete(world.pmember1(), c1, 0).expectStatus(204);
        assertThat(deleted.body()).isEmpty();

        Map<String, Object> thread = CommentApi.threads(world.viewer1(), task).getFirst();
        assertThat(thread).containsEntry("id", c1).containsEntry("deleted", true).containsEntry("body", null)
                .containsEntry("attachments", List.of()).containsEntry("version", 1)
                .containsEntry("author", user(world.pmember1()));
        assertThat(thread.get("deletedAt")).isNotNull().isEqualTo(thread.get("updatedAt"));
        assertThat(CommentApi.replyIds(thread)).as("답글은 유지").containsExactly(r1);
        assertThat(CommentApi.find(world.viewer1(), task, r1)).containsEntry("body", "R1 그대로")
                .containsEntry("deleted", false);

        Map<String, Object> row = jdbc.sql("SELECT body, deleted_at, deleted_by FROM task_comments WHERE id = :id")
                .param("id", UUID.fromString(c1))
                .query((rs, n) -> {
                    Map<String, Object> values = new LinkedHashMap<>();
                    values.put("body", rs.getString("body"));
                    values.put("deletedAt", JdbcValues.getInstant(rs, "deleted_at"));
                    values.put("deletedBy", JdbcValues.getUuid(rs, "deleted_by"));
                    return values;
                }).single();
        assertThat(row.get("body")).as("DB 에서도 본문이 지워졌다").isNull();
        assertThat(row.get("deletedAt")).isNotNull();
        assertThat(row.get("deletedBy")).isEqualTo(world.pmember1().id());
        assertThat(jdbc.sql("SELECT COUNT(*) FROM task_comments WHERE body LIKE :secret")
                .param("secret", "%" + secret + "%").query(Long.class).single()).isZero();
    }

    /**
     * AC-207: 삭제된 댓글의 수정·답글 → 409 {@code COMMENT_DELETED}, 다시 삭제 → {@code version} 과 무관하게 204(멱등 — 아무것도 바뀌지
     * 않고 감사도 한 번뿐, D-048 A-17).
     */
    @Test
    @Tag("AC-207")
    void aDeletedCommentRejectsEditsAndRepliesButDeletesIdempotently() {
        String task = task("삭제된 댓글");
        String c1 = createComment(world.pmember1(), task, "곧 지움");
        CommentApi.delete(world.pmember1(), c1, 0).expectStatus(204);
        Map<String, Object> before = CommentApi.find(world.viewer1(), task, c1);

        CommentApi.update(world.pmember1(), c1, 1, "되살리기").expectProblem(409, "COMMENT_DELETED");
        // 삭제 판정이 version 판정보다 먼저 — 오래된 판으로 보내도 COMMENT_DELETED
        CommentApi.update(world.pmember1(), c1, 0, "오래된 판으로 되살리기").expectProblem(409, "COMMENT_DELETED");
        CommentApi.createReply(world.viewer1(), task, c1, "삭제된 부모에 답글").expectProblem(409, "COMMENT_DELETED");
        CommentApi.delete(world.pmember1(), c1, 1).expectStatus(204);
        CommentApi.delete(world.pmember1(), c1, 0).expectStatus(204); // 오래된 version 이어도 204
        CommentApi.delete(world.manager1(), c1, 99).expectStatus(204); // MANAGER 도, 아무 version 이어도

        assertThat(CommentApi.find(world.viewer1(), task, c1)).as("변화 없음").isEqualTo(before);
        assertThat(commentCount(task)).as("답글이 만들어지지 않았다").isEqualTo(1);
        assertThat(auditCount(c1)).as("감사는 첫 삭제 한 번").isEqualTo(1);
    }

    /** AC-208: MANAGER(명시적·암묵적)는 남의 댓글을 지운다, MEMBER 는 MANAGER 의 댓글을 못 지운다. 감사 {@code COMMENT_DELETED} 의 내용. */
    @Test
    @Tag("AC-208")
    void managersDeleteOthersCommentsAndTheDeletionIsAudited() {
        String task = task("MANAGER 삭제");
        String c2 = createComment(world.pmember1(), task, "pmember1 의 댓글");
        String managers = createComment(world.manager1(), task, "manager1 의 댓글");
        String forAdmin = createComment(world.viewer1(), task, "viewer1 의 댓글");

        CommentApi.delete(world.pmember1(), managers, 0).expectProblem(403, "ACCESS_DENIED");
        CommentApi.delete(world.manager1(), c2, 0).expectStatus(204);
        CommentApi.delete(world.admin1(), forAdmin, 0).expectStatus(204); // 워크스페이스 ADMIN = 암묵적 MANAGER

        Map<String, Object> audit = jdbc.sql("""
                SELECT event_type, actor_id, workspace_id, project_id, target_type, target_id,
                       JSON_VALUE(details, '$.taskId') AS task_id, JSON_VALUE(details, '$.traceId') AS trace_id,
                       JSON_LENGTH(details) AS detail_count
                  FROM audit_logs WHERE target_id = :id
                """).param("id", UUID.fromString(c2))
                .query((rs, n) -> {
                    Map<String, Object> values = new LinkedHashMap<>();
                    values.put("eventType", rs.getString("event_type"));
                    values.put("actorId", JdbcValues.getUuid(rs, "actor_id"));
                    values.put("workspaceId", JdbcValues.getUuid(rs, "workspace_id"));
                    values.put("projectId", JdbcValues.getUuid(rs, "project_id"));
                    values.put("targetType", rs.getString("target_type"));
                    values.put("taskId", rs.getString("task_id"));
                    values.put("traceId", rs.getString("trace_id"));
                    values.put("detailCount", rs.getInt("detail_count"));
                    return values;
                }).single();
        assertThat(audit).containsEntry("eventType", "COMMENT_DELETED").containsEntry("actorId", world.manager1().id())
                .containsEntry("workspaceId", world.w1Id()).containsEntry("projectId", world.p1Id())
                .containsEntry("targetType", "COMMENT").containsEntry("taskId", task)
                .containsEntry("detailCount", 2);
        assertThat(audit.get("traceId")).isNotNull();
        assertThat(auditCount(forAdmin)).isEqualTo(1);
        assertThat(auditCount(managers)).isZero();
    }

    /**
     * TS-09(삭제는 쿼리): {@code version} 이 없거나·비었거나·형식이 틀리거나·음수면 400(리소스 판정보다 먼저 — 없는 댓글이어도 400), 오래된
     * {@code version} 은 409 {@code VERSION_CONFLICT}(+ {@code currentVersion}) 이고 아무것도 지우지 않는다.
     */
    @Test
    @Tag("TS-09")
    @Tag("AC-346")
    void deleteTakesTheVersionFromTheQuery() {
        String task = task("삭제 version");
        String c1 = createComment(world.pmember1(), task, "version 시험");
        CommentApi.update(world.pmember1(), c1, 0, "한 번 고침").expectStatus(200);
        RegisteredUser author = world.pmember1();

        Map<String, String> badQueries = new LinkedHashMap<>();
        badQueries.put("", "version:REQUIRED");
        badQueries.put("?version=", "version:REQUIRED");
        badQueries.put("?version=abc", "version:INVALID_FORMAT");
        badQueries.put("?version=1.0", "version:INVALID_FORMAT");
        badQueries.put("?version=-1", "version:OUT_OF_RANGE");
        for (String target : List.of(c1, UUID.randomUUID().toString())) {
            badQueries.forEach((query, expected) -> {
                ApiResponse rejected = author.browser().delete(commentPath(target) + query);
                rejected.expectProblem(400, "VALIDATION_FAILED");
                assertThat(fieldErrors(rejected)).as("%s%s", target, query).containsExactly(expected);
            });
        }

        ApiResponse stale = CommentApi.delete(author, c1, 0);
        stale.expectProblem(409, "VERSION_CONFLICT");
        assertThat(stale.<Integer>json("$.currentVersion")).isEqualTo(1);
        assertThat(CommentApi.find(world.viewer1(), task, c1)).containsEntry("deleted", false)
                .containsEntry("body", "한 번 고침");
        assertThat(auditCount(c1)).isZero();

        CommentApi.delete(author, UUID.randomUUID().toString(), 0).expectProblem(404, "RESOURCE_NOT_FOUND");
        author.browser().delete(commentPath("not-a-uuid") + "?version=0").expectProblem(404, "RESOURCE_NOT_FOUND");
        CommentApi.delete(author, c1, 1).expectStatus(204);
    }

    // ── 픽스처 ─────────────────────────────────────────────────────────────────────

    private String task(String title) {
        return TaskApi.createTask(world.manager1(), world.p1(), title);
    }

    private static Map<String, Object> user(RegisteredUser user) {
        return Map.of("id", user.id().toString(), "displayName", user.displayName());
    }

    /** problem 의 {@code fieldErrors} 를 "field:code" 로. */
    static List<String> fieldErrors(ApiResponse response) {
        List<String> fields = response.json("$.fieldErrors[*].field");
        List<String> codes = response.json("$.fieldErrors[*].code");
        List<String> pairs = new ArrayList<>();
        for (int i = 0; i < fields.size(); i++) {
            pairs.add(fields.get(i) + ":" + codes.get(i));
        }
        return pairs;
    }

    private long commentCount(String taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM task_comments WHERE task_id = :t").param("t", UUID.fromString(taskId))
                .query(Long.class).single();
    }

    private int charLength(String commentId) {
        return jdbc.sql("SELECT CHAR_LENGTH(body) FROM task_comments WHERE id = :id")
                .param("id", UUID.fromString(commentId)).query(Integer.class).single();
    }

    private long auditCount(String commentId) {
        return jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE event_type = 'COMMENT_DELETED' AND target_id = :id")
                .param("id", UUID.fromString(commentId)).query(Long.class).single();
    }
}
