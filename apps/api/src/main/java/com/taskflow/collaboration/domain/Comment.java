package com.taskflow.collaboration.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Task 의 댓글 또는 한 단계 대댓글 (D-024, 스키마 명세 §2.32 {@code task_comments}).
 *
 * <p>불변식(생성자 = DB CHECK 와 같은 식 — 저장된 행은 언제나 읽힌다):
 * <ul>
 *   <li>삭제되지 않은 댓글의 본문은 1~{@value CommentPolicies#MAX_BODY_LENGTH} 코드 포인트, <b>삭제된 댓글의 본문은 null</b>(D-046·D-048
 *       A-01 — {@code ck_task_comments__body_matches_deleted}). 삭제는 본문을 지운다 — 사용자가 지운 내용이 DB 에 남지 않게. "공백뿐 금지"는
 *       DB CHECK 에 없는 쓰기 규칙이라 새 본문을 만드는 {@link #write}·{@link #edit} 이 본다({@link CommentPolicies#isValidBody}).</li>
 *   <li>{@code deletedAt}·{@code deletedBy} 는 함께 있거나 함께 없다({@code ck_task_comments__deleted_pair}).</li>
 *   <li>자기 자신을 부모로 두지 않는다({@code ck_task_comments__not_own_parent}). 부모가 같은 Task 의 최상위 댓글인지는 만들 때
 *       {@link CommentPolicies#requireValidParent} 가 본다(부모는 바뀌지 않는다).</li>
 * </ul>
 * {@link #toString()} 은 본문을 싣지 않는다 — 로그·예외 메시지로 본문이 새지 않게(D-046, FR-205 "어떤 로그·이력에도").
 */
public record Comment(UUID id, UUID taskId, UUID parentCommentId, UUID authorId, String body, Instant editedAt,
        Instant deletedAt, UUID deletedBy, long version, Instant createdAt, Instant updatedAt) {

    public Comment {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(authorId, "authorId");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (id.equals(parentCommentId)) {
            throw new IllegalArgumentException("댓글은 자기 자신의 답글이 될 수 없다 (ck_task_comments__not_own_parent)");
        }
        if ((deletedAt == null) != (deletedBy == null)) {
            throw new IllegalArgumentException("삭제 시각과 삭제자는 함께 설정한다 (ck_task_comments__deleted_pair)");
        }
        if (deletedAt != null && body != null) {
            throw new IllegalArgumentException("삭제된 댓글은 본문이 없다 (ck_task_comments__body_matches_deleted)");
        }
        if (deletedAt == null && !CommentPolicies.isStorableBody(body)) {
            throw new IllegalArgumentException("삭제되지 않은 댓글의 본문은 1~" + CommentPolicies.MAX_BODY_LENGTH
                    + "자다 (ck_task_comments__body_matches_deleted)");
        }
        if (version < 0) {
            throw new IllegalArgumentException("version ≥ 0: " + version);
        }
    }

    /**
     * 새 댓글 — {@code version 0}, 수정·삭제 안 됨. 작성자는 요청 사용자다(FR-202 — 클라이언트가 정하지 않는다). 본문은 받은 그대로 저장한다
     * (AC-203 "저장된 본문은 원문 그대로" — 계약에 앞뒤 공백 제거 규칙이 없다).
     *
     * @param parentCommentId 대댓글이면 부모(같은 Task 의 최상위 댓글 — 호출자가 판정했다), 최상위 댓글이면 null
     */
    public static Comment write(UUID id, UUID taskId, UUID parentCommentId, UUID authorId, String body, Instant now) {
        requireWritableBody(body);
        return new Comment(id, taskId, parentCommentId, authorId, body, null, null, null, 0, now, now);
    }

    public boolean deleted() {
        return deletedAt != null;
    }

    /** 대댓글인가(부모가 있다). 대댓글은 부모가 될 수 없다(한 단계 — D-024). */
    public boolean isReply() {
        return parentCommentId != null;
    }

    public boolean writtenBy(UUID userId) {
        return authorId.equals(userId);
    }

    /** 본문 수정 — {@code editedAt} 을 남긴다(FR-204). 삭제된 댓글은 고칠 수 없다(호출자가 409 {@code COMMENT_DELETED} 로 먼저 거른다). */
    public Comment edit(String newBody, Instant at) {
        Objects.requireNonNull(at, "at");
        if (deleted()) {
            throw new IllegalStateException("삭제된 댓글은 수정하지 않는다: " + id);
        }
        requireWritableBody(newBody);
        return new Comment(id, taskId, parentCommentId, authorId, newBody, at, null, null, version, createdAt, at);
    }

    /** 새로 쓰는 본문 — 공백뿐이 아닌 1~10,000 코드 포인트(presentation 의 400 이 먼저 거른다 — 여기는 엔터티의 마지막 확인). */
    private static void requireWritableBody(String body) {
        if (!CommentPolicies.isValidBody(body)) {
            throw new IllegalArgumentException("댓글 본문은 공백뿐이 아닌 1~" + CommentPolicies.MAX_BODY_LENGTH + "자다");
        }
    }

    /** 소프트 삭제 — 본문을 <b>지우고</b>(null) 삭제 시각·삭제자를 남긴다. 행은 남아 대댓글 구조를 지킨다(D-024·D-046). */
    public Comment delete(UUID actorId, Instant at) {
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(at, "at");
        if (deleted()) {
            throw new IllegalStateException("이미 삭제된 댓글이다: " + id);
        }
        return new Comment(id, taskId, parentCommentId, authorId, null, editedAt, at, actorId, version, createdAt, at);
    }

    /** 수정 요청의 본문이 지금과 같은가 — 같으면 수정이 아니다({@code version}·{@code editedAt} 유지, D-055 관례). */
    public boolean hasBody(String candidate) {
        return body != null && body.equals(candidate);
    }

    @Override
    public String toString() {
        return "Comment[id=" + id + ", taskId=" + taskId + ", parentCommentId=" + parentCommentId + ", authorId="
                + authorId + ", body=" + CommentPolicies.describeBody(body) + ", editedAt=" + editedAt + ", deletedAt="
                + deletedAt + ", deletedBy=" + deletedBy + ", version=" + version + ", createdAt=" + createdAt
                + ", updatedAt=" + updatedAt + "]";
    }
}
