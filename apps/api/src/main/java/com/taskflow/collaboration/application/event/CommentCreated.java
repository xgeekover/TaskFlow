package com.taskflow.collaboration.application.event;

import java.util.Objects;
import java.util.UUID;

/**
 * 댓글(또는 대댓글)이 만들어졌다 — {@code task_comments} INSERT <b>직후</b> 같은 트랜잭션에서 발행된다(overview §4.3 이벤트 표,
 * D-026 — 원 변경과 알림이 함께 커밋·롤백). Phase 6 계획(D-073)에서 Queen 이 발행자(collaboration — P6-T02)와 구독자
 * (notification — P6-T03)를 병렬로 만들 수 있게 먼저 둔 계약이다. 필드를 바꾸면 두 쪽을 함께 고친다.
 *
 * <p>구독(notification): {@code parentCommentId} 가 있으면 부모 댓글 작성자에게 {@code COMMENT_REPLIED}, 그리고 Task 의 담당자·참여자에게
 * {@code TASK_COMMENTED} — 행위자 본인과 이번 사건으로 {@code COMMENT_REPLIED} 를 받는 사람은 {@code TASK_COMMENTED} 에서 뺀다(한 사건에
 * 수신자당 알림 하나 — ADR-012 §3.3). 리스너는 {@code @EventListener} + {@code @Transactional(propagation = MANDATORY)}(AR-11) — "수신자
 * 없음"·"자기 자신" 같은 정상 상황에서는 예외를 던지지 않는다(예외는 댓글 작성 전체를 롤백한다).
 *
 * @param commentId       새 댓글
 * @param taskId          댓글이 달린 Task
 * @param projectId       그 Task 의 프로젝트
 * @param authorId        작성자 = 요청 사용자(행위자)
 * @param parentCommentId 대댓글이면 부모(같은 Task 의 최상위 댓글 — 발행자가 판정했다), 최상위 댓글이면 null
 * @param parentAuthorId  대댓글이면 부모 댓글의 작성자, 최상위 댓글이면 null
 */
public record CommentCreated(UUID commentId, UUID taskId, UUID projectId, UUID authorId, UUID parentCommentId,
        UUID parentAuthorId) {

    public CommentCreated {
        Objects.requireNonNull(commentId, "commentId");
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(authorId, "authorId");
        if ((parentCommentId == null) != (parentAuthorId == null)) {
            throw new IllegalArgumentException("대댓글이면 부모 댓글과 그 작성자가 둘 다 있어야 한다");
        }
    }
}
