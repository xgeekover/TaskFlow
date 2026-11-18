package com.taskflow.attachment.application.port;

import com.taskflow.attachment.domain.Attachment;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * {@code attachments} 영속성 포트 (스키마 명세 §2.33). 첨부는 불변이고 소프트 삭제만 한다. "활성" = {@code deleted_at IS NULL} — 삭제된
 * 첨부는 목록·미리보기·다운로드·재삭제 어디에도 없다(없는 것과 같다 — D-048 A-17).
 */
public interface AttachmentRepository {

    void insert(Attachment attachment);

    /** 삭제되지 않은 첨부 하나(잠그지 않음). 없거나 삭제됐으면 비어 있다. */
    Optional<Attachment> findActive(UUID attachmentId);

    /** 그 Task 의 삭제되지 않은 첨부 전부(댓글 첨부 포함) — {@code createdAt} 내림차순 → {@code id} 내림차순(계약 {@code listTaskAttachments}). */
    List<Attachment> listActiveByTask(UUID taskId);

    /**
     * 그 Task 의 삭제되지 않은 <b>댓글</b> 첨부 전부 — {@code createdAt} 오름차순 → {@code id} 오름차순(계약 {@code Comment.attachments}).
     * Task 첨부 100(댓글 첨부 포함 — D-048 A-23)이 이 결과의 크기를 묶는다.
     */
    List<Attachment> listActiveCommentAttachments(UUID taskId);

    /** 그 Task 의 삭제되지 않은 첨부 수(댓글 첨부 포함). */
    int countActiveByTask(UUID taskId);

    /** 그 댓글의 삭제되지 않은 첨부 수. */
    int countActiveByComment(UUID taskId, UUID commentId);

    /**
     * 그 워크스페이스의 모든 프로젝트(<b>보관된 프로젝트·Task 포함</b>)의 삭제되지 않은 첨부({@code deleted_at IS NULL}, 댓글 첨부 포함)
     * 바이트 합 — 없으면 0. 잠그지 않는 읽기다: 경쟁에 안전하려면 그 워크스페이스 행을 잠근 뒤에 부른다
     * ({@code ProjectAccessService#lockWorkspaceForUpdate} — READ COMMITTED 라 잠금 뒤 문장은 먼저 커밋된 업로드를 본다, ADR-011 §3.3).
     */
    long sumActiveSizeByWorkspace(UUID workspaceId);

    /** 소프트 삭제 — 아직 삭제되지 않은 경우에만({@code deleted_at IS NULL} 조건). 바뀌었으면 true. */
    boolean softDelete(UUID attachmentId, UUID deletedBy, Instant deletedAt);

    /**
     * 그 댓글의 삭제되지 않은 첨부를 소프트 삭제하고, 지운 첨부를 돌려준다({@code createdAt} → {@code id} 순). 지울 행을 먼저
     * {@code FOR UPDATE} 로 잠그고 읽는다 — 동시 단건 삭제와 겹쳐도 한 첨부가 두 번 지워지지 않는다.
     */
    List<Attachment> softDeleteByComment(UUID taskId, UUID commentId, UUID deletedBy, Instant deletedAt);
}
