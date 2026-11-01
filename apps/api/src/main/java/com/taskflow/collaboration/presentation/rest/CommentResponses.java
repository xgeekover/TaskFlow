package com.taskflow.collaboration.presentation.rest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.taskflow.collaboration.application.CommentViews.CommentThreadView;
import com.taskflow.collaboration.application.CommentViews.CommentView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * collaboration 응답 본문 — 계약 {@code Comment}·{@code CommentThread} 와 필드명·nullable 이 같다(필드는 항상 존재, 값이 없으면 null —
 * D-028). 본문을 담는 응답은 {@code toString()} 에 본문을 싣지 않는다(D-046 — DEBUG 로그의 "Writing […]" 등으로 새지 않게).
 *
 * <p>{@code attachments}: 계약 {@code Comment.attachments}(이 댓글의 삭제되지 않은 첨부 — 삭제된 댓글이면 빈 배열). 첨부 연결은 P6-T02
 * 2단계(attachment 모듈의 {@code listByComments} 묶음 조회)에서 채운다 — 지금은 항상 빈 배열이다.
 */
final class CommentResponses {

    private CommentResponses() {
    }

    /** 계약 {@code UserSummary}. */
    @JsonPropertyOrder({"id", "displayName"})
    record UserSummaryResponse(UUID id, String displayName) {
    }

    /** 계약 {@code Comment}. */
    @JsonPropertyOrder({"id", "taskId", "parentCommentId", "author", "body", "deleted", "deletedAt", "editedAt",
            "attachments", "version", "createdAt", "updatedAt"})
    record CommentResponse(UUID id, UUID taskId, UUID parentCommentId, UserSummaryResponse author, String body,
            boolean deleted, Instant deletedAt, Instant editedAt, List<Object> attachments, long version,
            Instant createdAt, Instant updatedAt) {

        static CommentResponse from(CommentView view) {
            return new CommentResponse(view.id(), view.taskId(), view.parentCommentId(),
                    new UserSummaryResponse(view.author().id(), view.author().displayName()), view.body(),
                    view.deleted(), view.deletedAt(), view.editedAt(), List.of(), view.version(), view.createdAt(),
                    view.updatedAt());
        }

        @Override
        public String toString() {
            return "CommentResponse[id=" + id + ", taskId=" + taskId + ", body=" + CommentRequests.describe(body)
                    + ", deleted=" + deleted + ", version=" + version + "]";
        }
    }

    /** 계약 {@code CommentThread} = {@code Comment} + {@code replies}(대댓글 전부 — {@code createdAt} 오름차순 → {@code id}). */
    @JsonPropertyOrder({"id", "taskId", "parentCommentId", "author", "body", "deleted", "deletedAt", "editedAt",
            "attachments", "version", "createdAt", "updatedAt", "replies"})
    record CommentThreadResponse(UUID id, UUID taskId, UUID parentCommentId, UserSummaryResponse author, String body,
            boolean deleted, Instant deletedAt, Instant editedAt, List<Object> attachments, long version,
            Instant createdAt, Instant updatedAt, List<CommentResponse> replies) {

        static CommentThreadResponse from(CommentThreadView thread) {
            CommentResponse top = CommentResponse.from(thread.comment());
            return new CommentThreadResponse(top.id(), top.taskId(), top.parentCommentId(), top.author(), top.body(),
                    top.deleted(), top.deletedAt(), top.editedAt(), top.attachments(), top.version(), top.createdAt(),
                    top.updatedAt(), thread.replies().stream().map(CommentResponse::from).toList());
        }

        @Override
        public String toString() {
            return "CommentThreadResponse[id=" + id + ", taskId=" + taskId + ", body=" + CommentRequests.describe(body)
                    + ", deleted=" + deleted + ", version=" + version + ", replies=" + replies.size() + "]";
        }
    }
}
