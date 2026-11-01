package com.taskflow.attachment.application;

import com.taskflow.shared.domain.DomainException;
import java.util.UUID;

/**
 * 댓글 첨부 업로드에서 <b>댓글 판정</b>을 맡는 쪽 — collaboration 이 구현해 {@link AttachmentService#storeForComment} 에 넘긴다(AR-07:
 * collaboration → attachment 단방향, attachment 는 댓글을 모른다 — overview T8, ADR-008 §3.8). attachment 는 파일 판정·저장·잠금 순서·
 * 개수 상한·활동 이력·실패 정리를 맡고, 댓글의 존재·작성자·삭제 여부는 이 메서드들이 알려 준다.
 *
 * <p>호출 시점(계약 {@code uploadCommentAttachment} 의 판정 순서 그대로 — README §2.2):
 * <ol>
 *   <li>본문 판정(400·413·415 — attachment) 뒤, 트랜잭션 <b>밖에서</b> {@link #resolveTaskId()} 한 번 — 잠그지 않는다(404 → 403).</li>
 *   <li>트랜잭션 안: 프로젝트 행 공유 잠금 + 읽기 재판정 + 409 {@code PROJECT_ARCHIVED} → Task 행 {@code FOR UPDATE} + 409
 *       {@code TASK_ARCHIVED}(attachment) → {@link #lockForUpload()} 한 번 → 422 개수 상한(댓글 10 → Task 100) → INSERT·활동
 *       이력 {@code ATTACHMENT_ADDED}(attachment).</li>
 * </ol>
 * 메서드가 던진 예외({@code DomainException} → problem)는 그대로 응답이 된다. 1 과 2 사이에 저장 위치로 옮긴 파일은 실패하면 attachment
 * 가 지운다.
 */
public interface CommentAttachmentTarget {

    /** 첨부를 받을 댓글 — 경로의 {@code commentId}. 첨부 행의 {@code comment_id} 가 된다. */
    UUID commentId();

    /**
     * 잠그지 않는 판정 — 댓글이 없거나 그 Task(의 프로젝트)를 요청자가 읽을 수 없으면 404 {@code RESOURCE_NOT_FOUND}(같은 본문,
     * {@link #notFound()}), 요청자가 그 댓글의 작성자가 아니면 403 {@code ACCESS_DENIED}(VIEWER 작성자도 허용 — D-044)를 던진다. 403 은
     * 어떤 행도 잠그기 <b>전에</b> 판정된다(D-066 — 권한 없는 요청이 잠금을 잡지 않게).
     *
     * @return 그 댓글이 달린 Task — 첨부의 {@code task_id}. 같은 Task 보장은 DB 복합 FK {@code (task_id, comment_id)} 가 최후 방어선이다
     */
    UUID resolveTaskId();

    /**
     * 업로드 트랜잭션 안에서 Task 행을 잠근 <b>뒤</b> 불린다(잠금 순서 tasks → task_comments — ADR-011 §3.4) — 댓글 행을
     * {@code FOR UPDATE} 로 잠그고 다시 판정한다: 삭제됐으면 409 {@code COMMENT_DELETED}. 댓글 행 잠금은 댓글 첨부 10 의 개수 판정과 댓글
     * 삭제(→ 그 댓글 첨부 소프트 삭제)를 직렬화한다.
     */
    void lockForUpload();

    /**
     * 이 경로({@code /comments/{commentId}/…})의 404 — {@link #resolveTaskId()} 가 던지는 것과 같은 본문. 판정 사이에 요청자가 읽기
     * 권한을 잃는 경쟁에서 attachment 가 쓴다(경로마다 404 본문 하나 — 존재 은닉).
     */
    DomainException notFound();
}
