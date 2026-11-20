package com.taskflow.collaboration.application;

import com.taskflow.attachment.application.AttachmentService;
import com.taskflow.attachment.application.AttachmentViews.AttachmentView;
import com.taskflow.attachment.application.CommentAttachmentTarget;
import com.taskflow.attachment.application.UploadedFile;
import com.taskflow.collaboration.application.port.CommentRepository;
import com.taskflow.collaboration.application.port.CommentRepository.CommentLocation;
import com.taskflow.collaboration.domain.Comment;
import com.taskflow.collaboration.domain.CommentPolicies;
import com.taskflow.shared.domain.DomainException;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 댓글 첨부 업로드 (계약 {@code uploadCommentAttachment} — collaboration 이 처리한다: overview §3.3·T8, D-073·D-076). 파일 판정·저장·잠금
 * 순서·개수 상한·활동 이력·실패 정리는 attachment 의 {@link AttachmentService#storeForComment} 가 하고, 댓글 판정(존재·읽기·작성자·삭제)은
 * 여기의 {@link CommentAttachmentTarget} 구현이 한다(attachment 는 댓글을 모른다 — AR-07 단방향).
 *
 * <p><b>트랜잭션 밖에서만</b> 부른다 — 파일 I/O 동안 DB 커넥션을 쥐지 않게(D-073), 그래서 이 클래스에는 {@code @Transactional} 이 없다
 * ({@code storeForComment} 는 트랜잭션 안에서 부르면 {@code IllegalStateException}).
 *
 * <h2>판정 순서 (D-076 — 계약 README §2.2, 정본은 {@link AttachmentService} 의 "업로드 판정 순서")</h2>
 * 400(파일 파트 — presentation) → 올리기 한도가 이미 찼으면 429 {@code RATE_LIMITED}(세지 않는 이른 판정 — attachment, D-093) →
 * 413·400·415(첨부 본문 — attachment) → 404·403({@link UploadTarget#resolveTaskId} — 잠그지 않음: 댓글이 없거나 읽을 수 없으면
 * 임의 UUID 와 같은 404, 작성자가 아니면 403 — MANAGER 도, VIEWER 작성자는 허용) → 파일 이동 → 트랜잭션 {409 {@code PROJECT_ARCHIVED} →
 * Task 행 {@code FOR UPDATE} + 409 {@code TASK_ARCHIVED}(attachment) → 댓글 행 {@code FOR UPDATE} + 409 {@code COMMENT_DELETED}
 * ({@link UploadTarget#lockForUpload}) → 422 댓글 10 → 422 Task 100 → 422 워크스페이스 첨부 용량 → 429 {@code RATE_LIMITED}(올리기 한도
 * {@code attachment-upload:user} 를 세는 마지막 판정 — Task 첨부와 함께) → INSERT + {@code ATTACHMENT_ADDED}}.
 *
 * <h2>잠금</h2>
 * Task 행은 attachment 가 <b>배타</b>로 먼저 잡고, 여기서는 그다음 댓글 행만 잠근다(tasks → task_comments — ADR-011 §3.4). Task 행을 다시
 * 잠그지 않는다 — 댓글 쓰기용 공유 잠금({@code TaskComments})을 여기서 또 잡을 이유가 없고, 잠금 순서를 둘로 만들지 않는다. 댓글 행 잠금은
 * 댓글 첨부 10 의 개수 판정과 댓글 삭제(→ 첨부 연쇄)를 직렬화한다(댓글 삭제는 Task 행 공유 → 댓글 행 순서라 같은 Task 에서 업로드와
 * 순서가 같다 — 교착 없음).
 */
@Service
public class CommentAttachmentService {

    private final AttachmentService attachments;
    private final CommentRepository comments;
    private final CommentReader reader;

    CommentAttachmentService(AttachmentService attachments, CommentRepository comments, CommentReader reader) {
        this.attachments = attachments;
        this.comments = comments;
        this.reader = reader;
    }

    /**
     * 댓글에 파일 첨부 — 그 댓글의 작성자만(VIEWER 작성자 포함 — D-044).
     *
     * @return 계약 {@code Attachment}({@code commentId} 가 채워진다) — 201 본문
     */
    public AttachmentView upload(UUID actorId, UUID commentId, UploadedFile file) {
        return attachments.storeForComment(actorId, file, new UploadTarget(actorId, commentId));
    }

    /**
     * 업로드 한 번의 댓글 판정 — {@link #resolveTaskId} 가 찾은 Task 를 {@link #lockForUpload} 가 쓴다(요청마다 새로 만든다).
     */
    private final class UploadTarget implements CommentAttachmentTarget {

        private final UUID actorId;
        private final UUID commentId;
        private UUID taskId;

        private UploadTarget(UUID actorId, UUID commentId) {
            this.actorId = Objects.requireNonNull(actorId, "actorId");
            this.commentId = Objects.requireNonNull(commentId, "commentId");
        }

        @Override
        public UUID commentId() {
            return commentId;
        }

        /**
         * 잠그지 않는 판정(트랜잭션 밖 — attachment 가 파일을 옮기기 전): 404(댓글 없음·그 Task 의 프로젝트를 읽을 수 없음 — 임의 UUID 와 같은
         * 본문) → 403(작성자가 아님 — 어떤 행도 잠그기 전, D-066). 삭제·보관 여부는 여기서 보지 않는다(잠근 뒤 409 — 작성자가 아닌 사람에게는
         * 403 이 먼저).
         */
        @Override
        public UUID resolveTaskId() {
            CommentLocation location = reader.locateComment(actorId, commentId).location();
            if (!CommentPolicies.canAttach(location.authorId(), actorId)) {
                throw CommentErrors.accessDenied();
            }
            taskId = location.taskId();
            return taskId;
        }

        /**
         * 업로드 트랜잭션 안, attachment 가 프로젝트 행 공유 잠금·Task 행 배타 잠금·보관 판정을 끝낸 <b>뒤</b> — 댓글 행 {@code FOR UPDATE}
         * → 삭제됐으면 409 {@code COMMENT_DELETED}(잠근 값으로 — 댓글 삭제와 직렬화). Task 행은 잠그지 않는다(이미 배타로 잡혀 있다).
         */
        @Override
        public void lockForUpload() {
            if (taskId == null || !TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new IllegalStateException("lockForUpload 는 resolveTaskId 뒤, 업로드 트랜잭션 안에서만 불린다");
            }
            Comment current = comments.lockById(taskId, commentId).orElseThrow(CommentErrors::notFound);
            CommentPolicies.requireNotDeleted(current);
        }

        @Override
        public DomainException notFound() {
            return CommentErrors.notFound();
        }
    }
}
