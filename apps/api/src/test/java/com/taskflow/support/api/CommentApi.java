package com.taskflow.support.api;

import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 댓글 오퍼레이션을 <b>실제 API 로</b> 부르는 테스트 단계(P6-T02) — 응답은 {@link Client} 가 계약으로 검증한다. 성공을 기대하는 단계만
 * 상태를 단언하고({@link #createComment}·{@link #reply}·{@link #threads}), 오류를 보려는 테스트는 단언하지 않는 단계({@link #create}·
 * {@link #update}·{@link #delete})나 {@code browser()} 로 직접 부른다. 댓글 하나를 읽는 오퍼레이션은 계약에 없으므로 현재 값은 목록에서
 * 찾는다({@link #find} — 목록의 {@code replies} 가 앞쪽 일부뿐이면 대댓글 목록 {@link #allReplies}에서, D-080).
 */
public final class CommentApi {

    private CommentApi() {
    }

    public static String commentsPath(String taskId) {
        return TaskApi.taskPath(taskId) + "/comments";
    }

    public static String commentPath(String commentId) {
        return "/api/v1/comments/" + commentId;
    }

    /** {@code DELETE /comments/{id}?version=} — {@code version} 은 쿼리(README §5). */
    public static String deletePath(String commentId, Object version) {
        return commentPath(commentId) + "?version=" + version;
    }

    /** {@code GET /comments/{id}/replies} — 대댓글 페이지(D-080 {@code listCommentReplies}). */
    public static String repliesPath(String commentId) {
        return commentPath(commentId) + "/replies";
    }

    // ── 작성 ─────────────────────────────────────────────────────────────────────

    /** 최상위 댓글 작성(응답은 단언하지 않는다). */
    public static ApiResponse create(RegisteredUser actor, String taskId, String body) {
        return actor.browser().post(commentsPath(taskId), Map.of("body", body));
    }

    /** 답글 작성(응답은 단언하지 않는다). */
    public static ApiResponse createReply(RegisteredUser actor, String taskId, String parentCommentId, String body) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("body", body);
        request.put("parentCommentId", parentCommentId);
        return actor.browser().post(commentsPath(taskId), request);
    }

    /** 최상위 댓글을 만들고 ID 를 돌려준다(201 단언). */
    public static String createComment(RegisteredUser actor, String taskId, String body) {
        return create(actor, taskId, body).expectStatus(201).json("$.id");
    }

    /** 답글을 만들고 ID 를 돌려준다(201 단언). */
    public static String reply(RegisteredUser actor, String taskId, String parentCommentId, String body) {
        return createReply(actor, taskId, parentCommentId, body).expectStatus(201).json("$.id");
    }

    // ── 수정·삭제 (응답은 단언하지 않는다) ──────────────────────────────────────────────

    public static ApiResponse update(RegisteredUser actor, String commentId, long version, String body) {
        return actor.browser().patch(commentPath(commentId), Map.of("version", version, "body", body));
    }

    public static ApiResponse delete(RegisteredUser actor, String commentId, long version) {
        return actor.browser().delete(deletePath(commentId, version));
    }

    // ── 조회 ─────────────────────────────────────────────────────────────────────

    /** 그 Task 의 스레드 첫 페이지(최대 100 — 200 단언). */
    public static List<Map<String, Object>> threads(RegisteredUser viewer, String taskId) {
        return viewer.browser().get(commentsPath(taskId) + "?size=100").expectStatus(200).json("$.items");
    }

    /** 그 Task 의 스레드 전부(모든 페이지 — 200 단언). */
    public static List<Map<String, Object>> allThreads(RegisteredUser viewer, String taskId) {
        List<Map<String, Object>> all = new ArrayList<>();
        for (int page = 0; ; page++) {
            ApiResponse response = viewer.browser().get(commentsPath(taskId) + "?size=100&page=" + page)
                    .expectStatus(200);
            List<Map<String, Object>> items = response.json("$.items");
            all.addAll(items);
            int totalPages = response.json("$.totalPages");
            if (page + 1 >= totalPages) {
                return all;
            }
        }
    }

    /** 스레드 하나의 대댓글 전부 — {@code listCommentReplies} 의 모든 페이지(100건씩, 200 단언). */
    public static List<Map<String, Object>> allReplies(RegisteredUser viewer, String commentId) {
        List<Map<String, Object>> all = new ArrayList<>();
        for (int page = 0; ; page++) {
            ApiResponse response = viewer.browser().get(repliesPath(commentId) + "?size=100&page=" + page)
                    .expectStatus(200);
            List<Map<String, Object>> items = response.json("$.items");
            all.addAll(items);
            int totalPages = response.json("$.totalPages");
            if (page + 1 >= totalPages) {
                return all;
            }
        }
    }

    /**
     * 댓글 하나의 현재 표현(최상위 또는 답글 — 목록 전부에서 찾는다). 목록의 {@code replies} 는 앞쪽 일부뿐이라(D-080) 잘린 스레드의
     * 나머지 답글은 {@code listCommentReplies} 로 찾는다.
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> find(RegisteredUser viewer, String taskId, String commentId) {
        for (Map<String, Object> thread : allThreads(viewer, taskId)) {
            if (commentId.equals(thread.get("id"))) {
                return thread;
            }
            List<Map<String, Object>> preview = (List<Map<String, Object>>) thread.get("replies");
            for (Map<String, Object> reply : preview) {
                if (commentId.equals(reply.get("id"))) {
                    return reply;
                }
            }
            if (((Number) thread.get("replyCount")).intValue() > preview.size()) {
                for (Map<String, Object> reply : allReplies(viewer, (String) thread.get("id"))) {
                    if (commentId.equals(reply.get("id"))) {
                        return reply;
                    }
                }
            }
        }
        throw new AssertionError("Task 에 없는 댓글: " + commentId);
    }

    /** 댓글의 현재 {@code version}. */
    public static long version(RegisteredUser viewer, String taskId, String commentId) {
        return ((Number) find(viewer, taskId, commentId).get("version")).longValue();
    }

    /** 스레드의 답글 ID(목록 순서). */
    @SuppressWarnings("unchecked")
    public static List<String> replyIds(Map<String, Object> thread) {
        return ((List<Map<String, Object>>) thread.get("replies")).stream().map(reply -> (String) reply.get("id"))
                .toList();
    }
}
