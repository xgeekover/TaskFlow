package com.taskflow.collaboration.application;

import com.taskflow.collaboration.application.port.CommentRepository.CommentRow;
import com.taskflow.collaboration.domain.Comment;
import com.taskflow.collaboration.domain.CommentPolicies;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * collaboration 의 입력·출력 표현(계약 {@code CreateCommentRequest}·{@code UpdateCommentRequest}·{@code Comment}·{@code CommentThread}).
 * 본문을 담는 record 는 {@code toString()} 에 본문을 싣지 않는다(D-046 — 어떤 로그에도 남기지 않는다).
 */
public final class CommentViews {

    private CommentViews() {
    }

    /** 작성 요청 — 형식 검사(400)는 끝났다. {@code parentCommentId} 가 null 이면 최상위 댓글. */
    public record NewComment(String body, UUID parentCommentId) {

        public NewComment {
            Objects.requireNonNull(body, "body");
        }

        @Override
        public String toString() {
            return "NewComment[body=" + CommentPolicies.describeBody(body) + ", parentCommentId=" + parentCommentId
                    + "]";
        }
    }

    /** 수정 요청 — {@code version} 필수(D-009). */
    public record CommentChange(long version, String body) {

        public CommentChange {
            Objects.requireNonNull(body, "body");
        }

        @Override
        public String toString() {
            return "CommentChange[version=" + version + ", body=" + CommentPolicies.describeBody(body) + "]";
        }
    }

    /** 계약 {@code UserSummary} — 작성자. */
    public record AuthorView(UUID id, String displayName) {

        public AuthorView {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(displayName, "displayName");
        }
    }

    /**
     * 계약 {@code Comment} — 삭제된 댓글은 자리 표시({@code deleted=true}, {@code body=null} — D-024). 첨부는 P6-T02 2단계에서 붙는다
     * (지금 응답의 {@code attachments} 는 항상 빈 배열).
     */
    public record CommentView(UUID id, UUID taskId, UUID parentCommentId, AuthorView author, String body,
            boolean deleted, Instant deletedAt, Instant editedAt, long version, Instant createdAt, Instant updatedAt) {

        public CommentView {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(taskId, "taskId");
            Objects.requireNonNull(author, "author");
            if (deleted != (deletedAt != null)) {
                throw new IllegalArgumentException("deleted 는 deletedAt != null 과 같다");
            }
            if (deleted && body != null) {
                throw new IllegalArgumentException("삭제된 댓글의 본문은 내보내지 않는다");
            }
        }

        /** 저장된 행 → 표현. 삭제된 댓글의 본문은 어떤 경우에도 null 로 내보낸다(DB CHECK 가 이미 보장 — 이중 방어). */
        static CommentView of(CommentRow row) {
            Comment comment = row.comment();
            boolean deleted = comment.deleted();
            return new CommentView(comment.id(), comment.taskId(), comment.parentCommentId(),
                    new AuthorView(comment.authorId(), row.authorDisplayName()), deleted ? null : comment.body(),
                    deleted, comment.deletedAt(), comment.editedAt(), comment.version(), comment.createdAt(),
                    comment.updatedAt());
        }

        @Override
        public String toString() {
            return "CommentView[id=" + id + ", taskId=" + taskId + ", parentCommentId=" + parentCommentId
                    + ", author=" + author + ", body=" + CommentPolicies.describeBody(body) + ", deleted=" + deleted
                    + ", version=" + version + "]";
        }
    }

    /** 계약 {@code CommentThread} — 최상위 댓글 + 대댓글 전부(삭제된 것 포함, {@code createdAt} 오름차순 → {@code id}, 최대 500). */
    public record CommentThreadView(CommentView comment, List<CommentView> replies) {

        public CommentThreadView {
            Objects.requireNonNull(comment, "comment");
            replies = List.copyOf(replies);
        }
    }
}
