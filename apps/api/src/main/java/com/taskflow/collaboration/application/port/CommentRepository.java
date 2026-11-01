package com.taskflow.collaboration.application.port;

import com.taskflow.collaboration.domain.Comment;
import com.taskflow.shared.domain.SortDirection;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * {@code task_comments} 영속성 포트 (스키마 명세 §2.32, V8 — 이 테이블의 유일한 쓰기 경로, overview §3.4 W1). 잠금은 호출자 트랜잭션이
 * 끝날 때까지 남는다 — 순서 projects → tasks → task_comments(ADR-011 §3.4). 댓글 행을 잠그는 문장은 기본 키로 그 행만 읽는다(§3.4 ④).
 * 작성자 표시 이름은 {@code users} 를, 댓글의 프로젝트는 {@code tasks} 를 읽기 전용으로 조인한다(R1 — 하위 모듈 테이블, identity 에
 * 묶음 조회 API 가 없다 — D-074 와 같은 방식).
 */
public interface CommentRepository {

    void insert(Comment comment);

    /** 댓글의 위치(Task·프로젝트·작성자) — 잠그지 않는다(셋 다 불변). 없으면 비어 있다. */
    Optional<CommentLocation> locate(UUID commentId);

    /** 잠그지 않는 읽기(Task 무관 — 부모 후보의 소속을 잠그기 전에 판정할 때). 없으면 비어 있다. */
    Optional<Comment> findById(UUID commentId);

    /** 그 Task 의 댓글 행을 {@code FOR UPDATE} 로 잠그고 읽는다(삭제 여부 무관). 없거나 다른 Task 면 비어 있다. */
    Optional<Comment> lockById(UUID taskId, UUID commentId);

    /** 그 최상위 댓글의 대댓글 수 — <b>삭제된 것 포함</b>(D-049). 호출자가 부모 행을 잠근 뒤 센다. */
    int countReplies(UUID taskId, UUID parentCommentId);

    /**
     * 본문 수정 — {@code body}·{@code edited_at}·{@code updated_at} 을 {@code edited} 의 값으로, {@code version} 을 1 올린다.
     * {@code WHERE id = ? AND task_id = ? AND version = ? AND deleted_at IS NULL}(D-009). 0행이면 false.
     */
    boolean updateBody(Comment edited, long expectedVersion);

    /**
     * 소프트 삭제 — <b>{@code body = NULL}</b>(D-046), {@code deleted_at}·{@code deleted_by}·{@code updated_at} 을 {@code deleted} 의 값으로,
     * {@code version} 을 1 올린다. 조건은 {@link #updateBody} 와 같다. 0행이면 false.
     */
    boolean softDelete(Comment deleted, long expectedVersion);

    /** 그 Task 의 최상위 댓글 수(삭제된 것 포함 — 목록의 {@code totalElements}). */
    long countTopLevel(UUID taskId);

    /** 그 Task 의 최상위 댓글 한 페이지(삭제된 것 포함) — {@code created_at} → {@code id}, 둘 다 {@code direction}(D-048 A-22). */
    List<CommentRow> pageTopLevel(UUID taskId, int page, int size, SortDirection direction);

    /**
     * 그 Task 의 최상위 댓글들의 대댓글 전부(삭제된 것 포함) — 부모마다 {@code created_at} 오름차순 → {@code id}. 한 문장(부모 수와 무관 —
     * N+1 없음). 부모가 비면 문장 없이 빈 목록.
     */
    List<CommentRow> repliesOf(UUID taskId, Collection<UUID> parentCommentIds);

    /** 댓글 하나의 응답 재료(작성자 표시 이름 포함). 없으면 비어 있다. */
    Optional<CommentRow> findRow(UUID commentId);

    /** 댓글이 어디에 달렸는가 — {@code projectId} 는 그 Task 의 프로젝트(Task 는 프로젝트를 옮기지 않는다). */
    record CommentLocation(UUID commentId, UUID taskId, UUID projectId, UUID authorId) {

        public CommentLocation {
            Objects.requireNonNull(commentId, "commentId");
            Objects.requireNonNull(taskId, "taskId");
            Objects.requireNonNull(projectId, "projectId");
            Objects.requireNonNull(authorId, "authorId");
        }
    }

    /** 댓글 + 작성자 표시 이름(계약 {@code Comment.author} = {@code UserSummary}). 본문은 {@link Comment#toString()} 이 가린다. */
    record CommentRow(Comment comment, String authorDisplayName) {

        public CommentRow {
            Objects.requireNonNull(comment, "comment");
            Objects.requireNonNull(authorDisplayName, "authorDisplayName");
        }
    }
}
