package com.taskflow.collaboration.domain;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.Texts;
import java.util.UUID;

/**
 * 댓글 규칙 (D-013·D-024·D-049, 계약 {@code createComment}·{@code updateComment}·{@code deleteComment}, FR-202~FR-205) — 순수 Java(D-029).
 * 집합 규칙(대댓글 500)은 호출자가 부모 댓글 행을 배타 잠금한 뒤 잠근 값으로 판정한다(ADR-011 §3.4 — 경쟁해도 상한을 넘지 않는다,
 * README §4.1). 요청만으로 판정되는 본문 형식(1~10,000자·공백뿐 금지)은 presentation 의 400 이 먼저다 — 여기 {@link #isValidBody} 는
 * 엔터티 불변식(DB CHECK 와 같은 식)이다.
 */
public final class CommentPolicies {

    /** 본문 길이 상한 — 코드 포인트(계약 {@code maxLength: 10000} = JSON Schema 문자 수, DB {@code CHAR_LENGTH(body) ≤ 10000}). */
    public static final int MAX_BODY_LENGTH = 10_000;

    /** 최상위 댓글당 대댓글 — <b>삭제된 대댓글 포함</b>(자리 표시로 {@code replies} 에 남으므로 — D-049, README §4.1). */
    public static final int MAX_REPLIES_PER_THREAD = 500;

    private CommentPolicies() {
    }

    /**
     * 새로 쓰는 본문으로 쓸 수 있는가(작성·수정 — 계약 {@code pattern: '\S'}·{@code maxLength}) — null 아님, 공백 코드 포인트뿐이 아님
     * ({@link Texts#isBlank}), 10,000 코드 포인트 이하.
     */
    public static boolean isValidBody(String body) {
        return isStorableBody(body) && !Texts.isBlank(body);
    }

    /**
     * 저장된 삭제되지 않은 댓글의 본문으로 있을 수 있는가 — DB CHECK {@code ck_task_comments__body_matches_deleted} 와 같은 식(null 아님,
     * 1~10,000 코드 포인트 — {@code CHAR_LENGTH}). DB 가 받아 준 행은 읽기에서 거부하지 않는다.
     */
    public static boolean isStorableBody(String body) {
        if (body == null) {
            return false;
        }
        int length = body.codePointCount(0, body.length());
        return length >= 1 && length <= MAX_BODY_LENGTH;
    }

    /**
     * 답글의 부모 판정(FR-203) — <b>같은 Task 의 최상위 댓글</b>이어야 한다: 없음·다른 Task·대댓글이면 422 {@code INVALID_PARENT_COMMENT}
     * (셋을 구분하지 않는다 — 다른 Task 댓글의 존재·삭제 여부를 드러내지 않게). 삭제 여부는 여기서 보지 않는다 — 참조 판정이 상태
     * 판정({@code COMMENT_DELETED})보다 먼저다(D-065 원칙).
     *
     * @param parent 부모로 지정된 댓글(잠그지 않고 읽은 값 — 없으면 null). Task·부모는 바뀌지 않으므로 잠근 뒤에도 같다.
     */
    public static void requireValidParent(Comment parent, UUID taskId) {
        if (parent == null || !parent.taskId().equals(taskId) || parent.isReply()) {
            throw new DomainException(ErrorCode.INVALID_PARENT_COMMENT, ErrorCode.INVALID_PARENT_COMMENT.defaultDetail());
        }
    }

    /** 삭제된 댓글에는 답글·수정·첨부를 할 수 없다 — 409 {@code COMMENT_DELETED}(FR-203·FR-205). */
    public static void requireNotDeleted(Comment comment) {
        if (comment.deleted()) {
            throw new DomainException(ErrorCode.COMMENT_DELETED, ErrorCode.COMMENT_DELETED.defaultDetail());
        }
    }

    /**
     * 답글을 하나 더 달 수 있는가(D-049).
     *
     * @param replyCount 그 최상위 댓글의 지금 대댓글 수 — 삭제된 것 포함, 부모 행을 잠근 뒤 센 값
     * @throws DomainException 422 {@code LIMIT_EXCEEDED} — 이미 {@value #MAX_REPLIES_PER_THREAD}개일 때
     */
    public static void requireRoomForReply(int replyCount) {
        if (replyCount >= MAX_REPLIES_PER_THREAD) {
            throw new DomainException(ErrorCode.LIMIT_EXCEEDED,
                    "The comment already has the maximum number of replies.");
        }
    }

    /**
     * 수정 권한 — <b>작성자만</b>(D-013, FR-204). 프로젝트 MANAGER 도 남의 댓글은 고칠 수 없다(M-23). 작성자는 바뀌지 않으므로 잠그기 전에
     * 판정해도 최종 판정이다.
     *
     * @param authorId 그 댓글의 작성자
     */
    public static boolean canEdit(UUID authorId, UUID actorId) {
        return authorId.equals(actorId);
    }

    /**
     * 댓글 첨부 업로드 권한 — <b>그 댓글의 작성자만</b>(D-044: 댓글 작성의 일부 — VIEWER 작성자도 된다, 프로젝트 MANAGER 도 남의 댓글에는
     * 403 — M-30·M-31). 작성자는 바뀌지 않으므로 잠그기 전에 판정해도 최종 판정이다.
     *
     * @param authorId 그 댓글의 작성자
     */
    public static boolean canAttach(UUID authorId, UUID actorId) {
        return authorId.equals(actorId);
    }

    /**
     * 삭제 권한 — 작성자 또는 프로젝트 MANAGER(D-013, FR-205).
     *
     * @param authorId 그 댓글의 작성자
     * @param manager  행위자의 유효 역할이 MANAGER 인가(워크스페이스 OWNER·ADMIN 의 암묵적 MANAGER 포함)
     */
    public static boolean canDelete(UUID authorId, UUID actorId, boolean manager) {
        return manager || authorId.equals(actorId);
    }

    /** 로그·{@code toString} 용 본문 묘사 — 내용 없이 길이만(D-046: 본문은 어떤 로그에도 남기지 않는다). */
    public static String describeBody(String body) {
        return body == null ? "null" : "<" + body.codePointCount(0, body.length()) + " code points>";
    }
}
