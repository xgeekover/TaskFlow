package com.taskflow.collaboration.application;

import com.taskflow.attachment.application.AttachmentService;
import com.taskflow.collaboration.application.CommentReader.LocatedComment;
import com.taskflow.collaboration.application.CommentViews.CommentChange;
import com.taskflow.collaboration.application.CommentViews.CommentView;
import com.taskflow.collaboration.application.CommentViews.NewComment;
import com.taskflow.collaboration.application.event.CommentCreated;
import com.taskflow.collaboration.application.port.CommentRepository;
import com.taskflow.collaboration.application.port.CommentRepository.CommentLocation;
import com.taskflow.collaboration.domain.Comment;
import com.taskflow.collaboration.domain.CommentPolicies;
import com.taskflow.identity.application.RateLimitKey;
import com.taskflow.identity.application.RateLimiter;
import com.taskflow.project.application.ProjectAccess;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.shared.application.AuditEntry;
import com.taskflow.shared.application.AuditLogService;
import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.domain.AuditEventType;
import com.taskflow.shared.domain.AuditTargetType;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.task.application.TaskComments;
import java.time.Clock;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 댓글 작성·수정·삭제 (계약 {@code createComment}·{@code updateComment}·{@code deleteComment}, D-013·D-018·D-024·D-046·D-048 A-01·A-17·
 * D-049, FR-202~FR-206). 댓글은 Task 활동 이력이 아니다 — 삭제만 감사 이벤트 {@code COMMENT_DELETED}(본문 없이, D-051)로 남긴다.
 * 본문은 어떤 로그·이력·감사 기록에도 넣지 않는다(D-046).
 *
 * <h2>판정 순서 (README §2.2 — 요청 형식 400 은 presentation 이 먼저)</h2>
 * <ul>
 *   <li>작성: 404(Task 없음·읽을 수 없음 — 같은 본문) → (403 없음 — VIEWER 도 쓴다, D-013) → 409 {@code PROJECT_ARCHIVED} → 409
 *       {@code TASK_ARCHIVED} → (답글) 422 {@code INVALID_PARENT_COMMENT}(없음·다른 Task·대댓글 — 같은 본문) → 409 {@code COMMENT_DELETED}
 *       → 422 {@code LIMIT_EXCEEDED}(대댓글 500, 삭제 포함) → 429 {@code RATE_LIMITED}(쓰기 한도
 *       {@code comment-create:user} — 마지막, D-093). 부모의 참조 판정(422)이 부모의 삭제 판정(409)보다 먼저다 — 다른 Task 댓글의
 *       삭제 여부가 드러나지 않게(D-065 원칙).</li>
 *   <li>수정: 404(댓글 없음·읽을 수 없음) → 403(작성자만 — MANAGER 도) → 409 {@code PROJECT_ARCHIVED} → 409 {@code TASK_ARCHIVED} → 409
 *       {@code COMMENT_DELETED} → 409 {@code VERSION_CONFLICT}. 같은 본문이면 변경 없음({@code version}·{@code editedAt} 유지 — D-055).</li>
 *   <li>삭제: 404 → 403(작성자 또는 유효 MANAGER) → 409 {@code PROJECT_ARCHIVED} → 409 {@code TASK_ARCHIVED} → 이미 삭제됐으면 204
 *       ({@code version} 과 무관 — 멱등, D-048 A-17, 감사 없음) → 409 {@code VERSION_CONFLICT} → 소프트 삭제 + 그 댓글의 첨부 소프트
 *       삭제(attachment 의 {@code softDeleteByComment} — 같은 트랜잭션, 첨부마다 활동 이력 {@code ATTACHMENT_DELETED}) → 감사
 *       {@code COMMENT_DELETED} 한 건.</li>
 * </ul>
 * 댓글 첨부 업로드({@code uploadCommentAttachment})는 파일 I/O 때문에 트랜잭션 밖에서 도는 {@link CommentAttachmentService} 가 맡는다.
 *
 * <h2>잠금 (ADR-011 §3.4 — projects → tasks → task_comments)</h2>
 * 프로젝트 행 공유 잠금({@code requireWritable} — 프로젝트 보관·구성원 제거·역할 변경과 직렬화) → Task 행 공유 잠금(task 의 공개 API
 * {@link TaskComments#lockForCommentWrite} — Task 보관·복원·수정·첨부 쓰기의 {@code FOR UPDATE} 와 직렬화, 보관 판정은 잠근 값으로) →
 * 댓글 행 {@code FOR UPDATE}(답글은 <b>부모</b> 행 — 대댓글 500 상한과 부모 삭제를 직렬화, 수정·삭제는 <b>그</b> 댓글 행) → (삭제) 첨부 행
 * ({@code softDeleteByComment} — Task 행을 다시 잠그지 않는다: 공유 → 배타 승격은 같은 Task 의 동시 삭제끼리 교착한다). 남의 행은 소속을 확인하기 전에 잠그지 않는다: 부모 후보는 잠그지 않는 읽기로 "같은 Task 의
 * 최상위 댓글"임을 먼저 판정하고 확인된 행만 잠근다(D-069 P5-S-02·D-071 — 다른 Task·워크스페이스 댓글의 행 잠금을 기다리는 오라클
 * 없음). 결정(보관·삭제·version·개수)은 잠근 <b>뒤</b> 읽은 값으로 한다(READ COMMITTED — D-042).
 *
 * <h2>이벤트</h2>
 * 댓글 INSERT 직후 같은 트랜잭션에서 {@link CommentCreated} 를 발행한다(overview §4.3, D-026·D-073 — notification 이 알림을 만든다).
 * 리스너의 예외는 이 작성 전체를 롤백한다(E5) — 댓글과 알림이 함께 커밋·롤백된다.
 */
@Service
public class CommentService {

    private final CommentRepository comments;
    private final TaskComments tasks;
    private final CommentReader reader;
    private final ProjectAccessService projectAccess;
    private final AttachmentService attachments;
    private final AuditLogService audit;
    private final ApplicationEventPublisher events;
    private final IdGenerator idGenerator;
    private final Clock clock;
    private final RateLimiter rateLimiter;

    CommentService(CommentRepository comments, TaskComments tasks, CommentReader reader,
            ProjectAccessService projectAccess, AttachmentService attachments, AuditLogService audit,
            ApplicationEventPublisher events, IdGenerator idGenerator, Clock clock, RateLimiter rateLimiter) {
        this.comments = comments;
        this.tasks = tasks;
        this.reader = reader;
        this.projectAccess = projectAccess;
        this.attachments = attachments;
        this.audit = audit;
        this.events = events;
        this.idGenerator = idGenerator;
        this.clock = clock;
        this.rateLimiter = rateLimiter;
    }

    // ── 작성 ─────────────────────────────────────────────────────────────────────

    /**
     * 댓글·대댓글 작성 — 프로젝트를 읽을 수 있는 누구나(VIEWER 포함 — D-013, FR-202). 작성자는 요청 사용자다(본문의 작성자 필드는
     * presentation 이 400 으로 거부한다 — {@code UNKNOWN_FIELD}). 응답은 만든 댓글(첨부 없음).
     */
    @Transactional
    public CommentView create(UUID actorId, UUID taskId, NewComment draft) {
        // 한도가 이미 찼으면 아무 일도 하기 전에 429(세지 않는다 — RateLimiter#check). 세는 것은 아래 마지막 판정이다.
        rateLimiter.check(RateLimitKey.COMMENT_CREATE_USER, actorId.toString());
        UUID projectId = reader.locateTask(actorId, taskId);
        projectAccess.requireWritable(actorId, projectId, ProjectRole.VIEWER);
        lockWritableTask(projectId, taskId, CommentErrors::taskNotFound);
        Comment parent = draft.parentCommentId() == null ? null : lockParentForReply(taskId, draft.parentCommentId());
        // 쓰기 한도 — 판정 순서의 마지막(D-093): 위 404·409·422 로 거절된 요청은 세지 않고, 이 뒤의 실패(INSERT·이벤트 리스너 예외)로
        // 롤백되면 되돌린다. 429 면 아무것도 쓰지 않는다.
        rateLimiter.acquireForWrite(RateLimitKey.COMMENT_CREATE_USER, actorId.toString());
        Comment comment = Comment.write(idGenerator.newId(), taskId, draft.parentCommentId(), actorId, draft.body(),
                clock.instant());
        comments.insert(comment);
        events.publishEvent(new CommentCreated(comment.id(), taskId, projectId, actorId,
                parent == null ? null : parent.id(), parent == null ? null : parent.authorId()));
        return reader.view(comment.id());
    }

    /**
     * 답글의 부모 — 판정 순서: 같은 Task 의 최상위 댓글이 아니면 422(잠그기 <b>전</b>, 잠그지 않는 읽기로 — 남의 행을 잠그지 않는다) →
     * 부모 행 {@code FOR UPDATE} → 삭제됐으면 409 {@code COMMENT_DELETED} → 대댓글이 이미 500개(삭제 포함)면 422 {@code LIMIT_EXCEEDED}.
     * 부모의 Task·부모 여부는 바뀌지 않으므로 사전 판정이 곧 최종 판정이고, 삭제·개수는 잠근 뒤의 값으로 본다 — 같은 부모에 동시에 다는
     * 답글·부모 삭제가 이 잠금에서 직렬화된다.
     */
    private Comment lockParentForReply(UUID taskId, UUID parentId) {
        CommentPolicies.requireValidParent(comments.findById(parentId).orElse(null), taskId);
        Comment parent = comments.lockById(taskId, parentId).orElse(null);
        CommentPolicies.requireValidParent(parent, taskId); // 방어 — 댓글은 지워지지도 옮겨지지도 않는다
        CommentPolicies.requireNotDeleted(parent);
        CommentPolicies.requireRoomForReply(comments.countReplies(taskId, parentId));
        return parent;
    }

    // ── 수정 ─────────────────────────────────────────────────────────────────────

    /** 본문 수정 — 작성자만(MANAGER 도 남의 댓글은 403 — D-013, M-23), {@code version} 필수. 수정하면 {@code editedAt} 이 남는다. */
    @Transactional
    public CommentView edit(UUID actorId, UUID commentId, CommentChange change) {
        CommentLocation location = reader.locateComment(actorId, commentId).location();
        if (!CommentPolicies.canEdit(location.authorId(), actorId)) {
            throw CommentErrors.accessDenied();
        }
        projectAccess.requireWritable(actorId, location.projectId(), ProjectRole.VIEWER);
        lockWritableTask(location.projectId(), location.taskId(), CommentErrors::notFound);
        Comment current = comments.lockById(location.taskId(), commentId).orElseThrow(CommentErrors::notFound);
        CommentPolicies.requireNotDeleted(current);
        requireVersion(current, change.version());
        if (current.hasBody(change.body())) {
            return reader.view(commentId); // 같은 본문 — version·editedAt 유지(D-055)
        }
        Comment edited = current.edit(change.body(), clock.instant());
        if (!comments.updateBody(edited, current.version())) {
            throw conflictAfterLock(location);
        }
        return reader.view(commentId);
    }

    // ── 삭제 ─────────────────────────────────────────────────────────────────────

    /**
     * 소프트 삭제 — 작성자 또는 프로젝트 MANAGER(유효 역할 — 워크스페이스 OWNER·ADMIN 포함), {@code version} 필수(쿼리). 본문을 DB 에서
     * 지운다({@code body = NULL} — D-046·D-048 A-01). 행은 남아 대댓글이 유지된다. 그 댓글의 삭제되지 않은 첨부도 같은 트랜잭션에서 소프트
     * 삭제한다(D-046·ADR-008 §3.8 — 연쇄가 실패하면 댓글 삭제도 롤백된다). 그 첨부들의 파일은 이 트랜잭션이 <b>커밋된 뒤</b> attachment 가
     * 지운다(D-078 — 연쇄 뒤의 감사 기록이 실패해 롤백되면 파일은 남는다). 이미 삭제됐으면 변경 없이 끝난다(204 멱등 — 감사 없음). 감사
     * {@code COMMENT_DELETED}(대상 = 댓글, {@code details.taskId}, 본문 없음 — 스키마 명세 §2.5) 한 건이 첨부 연쇄까지 덮는다(첨부마다의
     * 감사는 없다 — 활동 이력 {@code ATTACHMENT_DELETED} 만).
     */
    @Transactional
    public void delete(UUID actorId, UUID commentId, long version, RequestOrigin origin) {
        LocatedComment located = reader.locateComment(actorId, commentId);
        CommentLocation location = located.location();
        requireDeletable(location, actorId, located.access());
        ProjectAccess project = projectAccess.requireWritable(actorId, location.projectId(), ProjectRole.VIEWER);
        requireDeletable(location, actorId, project); // 잠근 뒤의 역할로 다시 — 그사이 강등됐을 수 있다
        lockWritableTask(location.projectId(), location.taskId(), CommentErrors::notFound);
        Comment current = comments.lockById(location.taskId(), commentId).orElseThrow(CommentErrors::notFound);
        if (current.deleted()) {
            return; // 이미 삭제 — version 과 무관하게 204(D-048 A-17)
        }
        requireVersion(current, version);
        Comment deleted = current.delete(actorId, clock.instant());
        if (!comments.softDelete(deleted, current.version())) {
            throw conflictAfterLock(location);
        }
        attachments.softDeleteByComment(actorId, location.taskId(), commentId);
        audit.record(AuditEntry.of(AuditEventType.COMMENT_DELETED, actorId)
                .inWorkspace(project.workspaceId())
                .inProject(project.projectId())
                .target(AuditTargetType.COMMENT, commentId)
                .with("taskId", location.taskId().toString()), origin);
    }

    // ── 판정·잠금 ──────────────────────────────────────────────────────────────────

    private static void requireDeletable(CommentLocation location, UUID actorId, ProjectAccess access) {
        if (!CommentPolicies.canDelete(location.authorId(), actorId, access.isAtLeast(ProjectRole.MANAGER))) {
            throw CommentErrors.accessDenied();
        }
    }

    /**
     * 댓글이 달린 Task 행을 공유 잠금하고 보관이면 409 {@code TASK_ARCHIVED}(D-018, FR-206 — task 의 공개 API). 호출자가 프로젝트 행 공유
     * 잠금을 먼저 쥐었다(ADR-011 순서). Task 는 지워지지 않으므로 404 는 방어용이고, 그 경로의 404 본문으로 바꾼다(경로마다 한 본문 —
     * 존재 은닉).
     */
    private void lockWritableTask(UUID projectId, UUID taskId, Supplier<DomainException> notFound) {
        try {
            tasks.lockForCommentWrite(projectId, taskId);
        } catch (DomainException e) {
            throw e.errorCode() == ErrorCode.RESOURCE_NOT_FOUND ? notFound.get() : e;
        }
    }

    private static void requireVersion(Comment comment, long version) {
        if (comment.version() != version) {
            throw CommentErrors.versionConflict(comment.version());
        }
    }

    /**
     * 잠금을 쥔 뒤의 조건 UPDATE 가 0행 — 댓글 행 배타 잠금을 쥐고 있으므로 정상 경로에서는 오지 않는다(방어). 최신 값으로 409
     * {@code VERSION_CONFLICT}(조용히 덮어쓰지 않는다 — D-009).
     */
    private RuntimeException conflictAfterLock(CommentLocation location) {
        return comments.lockById(location.taskId(), location.commentId())
                .<RuntimeException>map(latest -> CommentErrors.versionConflict(latest.version()))
                .orElseGet(CommentErrors::notFound);
    }
}
