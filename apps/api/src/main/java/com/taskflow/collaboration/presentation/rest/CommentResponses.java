package com.taskflow.collaboration.presentation.rest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.taskflow.attachment.application.AttachmentViews.AttachmentView;
import com.taskflow.collaboration.application.CommentViews.CommentThreadView;
import com.taskflow.collaboration.application.CommentViews.CommentView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * collaboration 응답 본문 — 계약 {@code Comment}·{@code CommentThread}·{@code Attachment} 와 필드명·nullable 이 같다(필드는 항상 존재, 값이
 * 없으면 null — D-028). 본문을 담는 응답은 {@code toString()} 에 본문을 싣지 않는다(D-046 — DEBUG 로그의 "Writing […]" 등으로 새지 않게).
 * 첨부 표현은 collaboration 자체 DTO 다(다른 모듈의 presentation 을 쓰지 않는다 — AR-06; 값은 attachment 의 application 결과
 * {@link AttachmentView} 를 그대로 옮긴다).
 */
final class CommentResponses {

    private CommentResponses() {
    }

    /** 계약 {@code UserSummary}. */
    @JsonPropertyOrder({"id", "displayName"})
    record UserSummaryResponse(UUID id, String displayName) {
    }

    /** 계약 {@code Attachment} — 저장 키·경로·SHA-256 은 없다(TS-10). 댓글 첨부면 {@code commentId} 가 그 댓글이다. */
    @JsonPropertyOrder({"id", "taskId", "commentId", "fileName", "contentType", "sizeBytes", "previewable", "uploadedBy",
            "createdAt"})
    record CommentAttachmentResponse(UUID id, UUID taskId, UUID commentId, String fileName, String contentType,
            long sizeBytes, boolean previewable, UserSummaryResponse uploadedBy, Instant createdAt) {

        static CommentAttachmentResponse from(AttachmentView view) {
            return new CommentAttachmentResponse(view.id(), view.taskId(), view.commentId(), view.fileName(),
                    view.contentType(), view.sizeBytes(), view.previewable(),
                    new UserSummaryResponse(view.uploadedBy().id(), view.uploadedBy().displayName()), view.createdAt());
        }
    }

    /** 계약 {@code Comment} — {@code attachments}: 이 댓글의 삭제되지 않은 첨부({@code createdAt} → {@code id}), 삭제된 댓글이면 빈 배열. */
    @JsonPropertyOrder({"id", "taskId", "parentCommentId", "author", "body", "deleted", "deletedAt", "editedAt",
            "attachments", "version", "createdAt", "updatedAt"})
    record CommentResponse(UUID id, UUID taskId, UUID parentCommentId, UserSummaryResponse author, String body,
            boolean deleted, Instant deletedAt, Instant editedAt, List<CommentAttachmentResponse> attachments,
            long version, Instant createdAt, Instant updatedAt) {

        static CommentResponse from(CommentView view) {
            return new CommentResponse(view.id(), view.taskId(), view.parentCommentId(),
                    new UserSummaryResponse(view.author().id(), view.author().displayName()), view.body(),
                    view.deleted(), view.deletedAt(), view.editedAt(),
                    view.attachments().stream().map(CommentAttachmentResponse::from).toList(), view.version(),
                    view.createdAt(), view.updatedAt());
        }

        @Override
        public String toString() {
            return "CommentResponse[id=" + id + ", taskId=" + taskId + ", body=" + CommentRequests.describe(body)
                    + ", deleted=" + deleted + ", attachments=" + attachments.size() + ", version=" + version + "]";
        }
    }

    /**
     * 계약 {@code CommentThread} = {@code Comment} + {@code replies}(대댓글의 앞쪽 일부 — {@code createdAt} 오름차순 → {@code id}, 응답 상한
     * D-080) + {@code replyCount}(대댓글 전체 수 — 더 많으면 나머지는 {@code listCommentReplies}).
     */
    @JsonPropertyOrder({"id", "taskId", "parentCommentId", "author", "body", "deleted", "deletedAt", "editedAt",
            "attachments", "version", "createdAt", "updatedAt", "replies", "replyCount"})
    record CommentThreadResponse(UUID id, UUID taskId, UUID parentCommentId, UserSummaryResponse author, String body,
            boolean deleted, Instant deletedAt, Instant editedAt, List<CommentAttachmentResponse> attachments,
            long version, Instant createdAt, Instant updatedAt, List<CommentResponse> replies, int replyCount) {

        static CommentThreadResponse from(CommentThreadView thread) {
            CommentResponse top = CommentResponse.from(thread.comment());
            return new CommentThreadResponse(top.id(), top.taskId(), top.parentCommentId(), top.author(), top.body(),
                    top.deleted(), top.deletedAt(), top.editedAt(), top.attachments(), top.version(), top.createdAt(),
                    top.updatedAt(), thread.replies().stream().map(CommentResponse::from).toList(), thread.replyCount());
        }

        @Override
        public String toString() {
            return "CommentThreadResponse[id=" + id + ", taskId=" + taskId + ", body=" + CommentRequests.describe(body)
                    + ", deleted=" + deleted + ", attachments=" + attachments.size() + ", version=" + version
                    + ", replies=" + replies.size() + ", replyCount=" + replyCount + "]";
        }
    }
}
