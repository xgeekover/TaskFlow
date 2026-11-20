package com.taskflow.attachment.application;

import com.taskflow.attachment.application.AttachmentReader.Located;
import com.taskflow.attachment.application.AttachmentViews.AttachmentView;
import com.taskflow.attachment.application.port.AttachmentRepository;
import com.taskflow.attachment.application.port.FileStorage;
import com.taskflow.attachment.application.port.FileStorage.StagedFile;
import com.taskflow.attachment.domain.Attachment;
import com.taskflow.attachment.domain.AttachmentFileNames;
import com.taskflow.attachment.domain.AttachmentPolicies;
import com.taskflow.attachment.domain.FileKind;
import com.taskflow.attachment.domain.FileKindDetector;
import com.taskflow.attachment.domain.FileTypePolicy;
import com.taskflow.attachment.domain.StorageKeys;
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
import com.taskflow.task.application.TaskAttachments;
import com.taskflow.task.application.TaskAttachments.LockedTask;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 첨부 업로드·삭제 (계약 {@code uploadTaskAttachment}·{@code deleteAttachment}) + collaboration 이 쓰는 공개 API
 * ({@link #storeForComment}·{@link #softDeleteByComment} — {@code uploadCommentAttachment}·댓글 삭제 연쇄, D-073·ADR-008 §3.8).
 *
 * <h2>업로드 판정 순서 (계약 README §2.2·ADR-008 §3.3)</h2>
 * (presentation: 파일 파트 400) → (올리기 한도가 이미 찼으면 이 서비스의 맨 먼저 429 {@code RATE_LIMITED} — 세지 않는 이른 판정
 * {@code TaskAttachments#checkUploadLimit}, 애플리케이션이 파일을 임시 저장·해시·판별하기 전이다 — 서블릿 컨테이너는 multipart 본문을 이미
 * 읽었다, D-052) → 크기 413 → 빈 파일 400 {@code REQUIRED} → 정규화 후 빈 파일명 400 {@code INVALID_VALUE} → 형식 이중
 * 검사 415 {@code FILE_TYPE_NOT_ALLOWED} → 리소스 404 → 역할 403(Task 첨부 MEMBER 이상 / 댓글 첨부는 그 작성자 — D-044) → 409
 * {@code PROJECT_ARCHIVED} → 409 {@code TASK_ARCHIVED} → (댓글) 409 {@code COMMENT_DELETED} → 422 {@code LIMIT_EXCEEDED}(댓글 10 →
 * Task 100, 둘 다 삭제되지 않은 것만, Task 100 은 댓글 첨부 포함 → 워크스페이스 첨부 용량 — 아래) → 429 {@code RATE_LIMITED}(올리기 한도 {@code attachment-upload:user} —
 * 마지막, 두 업로드가 함께, D-093). 본문 판정(400·413·415)이 리소스 판정보다 먼저다 — 요청만으로 정해지므로
 * 무엇도 드러내지 않는다.
 *
 * <h2>처리 단계 (D-073 — ADR-008 §3.3 의 Proposed 확정)</h2>
 * <ol>
 *   <li>(트랜잭션 밖, 세지 않음) 올리기 한도의 이른 판정 — 지금 창이 이미 찼으면 429, 아무 일도 하지 않는다(파일을 읽지도 임시 파일을
 *       만들지도 않는다 — P8-T02 리뷰 R2). 세는 것은 5 의 마지막 판정이다</li>
 *   <li>(트랜잭션 밖) 저장소 안 임시 파일로 스트리밍 복사 + SHA-256 → 그 임시 파일을 바이트로 판별(머리·ZIP 중앙 디렉터리·텍스트 전체)</li>
 *   <li>(트랜잭션 밖, 잠그지 않음) 404 → 403 — 권한 없는 요청은 행 잠금을 잡지 않는다(D-066). 실패하면 임시 파일만 지운다</li>
 *   <li>(트랜잭션 밖) 서버가 만든 키({@code <aa>/<bb>/<id>})로 원자적 이동(같은 파일 시스템의 rename)</li>
 *   <li>(트랜잭션) 워크스페이스 행 {@code FOR UPDATE}(용량의 직렬화 — 아래) → 프로젝트 행 공유 잠금({@code requireWritable} — 404·403
 *       재판정·409) → Task 행 {@code FOR UPDATE}(409) → (댓글 행 {@code FOR UPDATE} — 409) → 개수 상한 422 → 워크스페이스 첨부 용량
 *       422 → 올리기 한도 429({@code TaskAttachments#acquireUploadPermit}) → 메타데이터 INSERT
 *       + 활동 이력 {@code ATTACHMENT_ADDED}</li>
 *   <li>5 가 실패하면(4xx·DB 오류·커밋 실패) 옮긴 파일을 지운다. 임시 파일은 어느 경우든 지운다(try-with-resources).</li>
 * </ol>
 * 파일 I/O 가 트랜잭션 밖이라 큰 파일 동안 DB 커넥션을 쥐지 않는다(overview §7.1). 4 와 5 사이에 프로세스가 죽으면 메타데이터 없는
 * 파일이 남는다(데이터는 깨지지 않고 디스크만 쓴다 — 정리는 P2, D-025). 반대(메타데이터만 있고 파일 없음)는 이 순서에서 생기지 않는다.
 * 파일 내용·파일명은 로그에 남기지 않는다(ID·키만 — ADR-008 §6).
 *
 * <h2>워크스페이스 첨부 용량 (D-092, P8-T02 F3)</h2>
 * 그 워크스페이스의 모든 프로젝트(보관 포함)의 삭제되지 않은 첨부 바이트 합 + 이 파일 ≤ {@link AttachmentSettings#workspaceQuotaBytes}
 * (기본 2 GiB, 정확히 상한은 허용) — 넘으면 422 {@code LIMIT_EXCEEDED}, 옮긴 파일은 다른 거절과 같이 지운다. 판정은 개수 상한 다음, 올리기
 * 한도 <b>앞</b>이라 용량으로 거절된 업로드는 한도를 쓰지 않는다. 합은 매번 세는 쿼리다(사용량 표 없음 — 계획·시간 실측은
 * {@code JdbcAttachmentRepository#sumActiveSizeByWorkspace}).
 * <ul>
 *   <li><b>직렬화</b>: Task 행 잠금은 Task 사이를 직렬화하지 않으므로(두 Task 에 동시에 올리면 둘 다 "아직 괜찮다"를 본다) 업로드
 *       트랜잭션은 <b>맨 먼저</b> 그 워크스페이스 행을 {@code FOR UPDATE} 로 잠근다({@link ProjectAccessService#lockWorkspaceForUpdate} —
 *       attachment 는 workspace 를 쓸 수 없어(ADR-001 §3.3) project → workspace 의 공개 API 로 잠근다).
 *       합을 늘리는 쓰기는 업로드 INSERT 뿐이고(삭제는 줄이기만 한다, 첨부·Task·프로젝트는 워크스페이스를 옮기지 않는다) 업로드는 모두 이
 *       잠금을 지나므로, 잠금 뒤의 합(READ COMMITTED — 먼저 커밋된 업로드를 본다)에 이 파일을 더한 값이 커밋 시점에도 맞다.</li>
 *   <li><b>잠금 순서</b>(ADR-011 §3.4 "workspaces → users → projects → … → tasks → task_comments"): 업로드는 workspaces(배타) →
 *       projects(공유) → tasks(배타) → task_comments(배타) — 그 순서 그대로다(INSERT 의 FK 검사가 그 뒤에 users 행을 공유 잠금하는 것은
 *       이 변경 전부터의 일이다). 워크스페이스 행을 잠그는 다른 경로 — 구성원 추가·역할 변경·제거({@code WorkspaceMemberService}, 제거는
 *       그 뒤 프로젝트·Task 행 연쇄), 팀 생성({@code lockForUpdate}), 프로젝트 생성·프로젝트 구성원 추가·팀 구성원 추가({@code lockForShare}),
 *       워크스페이스 수정(UPDATE) — 도 모두 워크스페이스 행을 그 트랜잭션의 <b>첫</b> 행 잠금으로 잡고, FK 검사로 워크스페이스 행을 공유
 *       잠금하는 INSERT(projects·teams·workspace_members)도 그 경로들이 명시 잠금 뒤에 한다. 업로드는 워크스페이스 행을 기다리는 동안 아무
 *       행도 쥐지 않으므로 그 대기는 순환의 일부가 될 수 없고, 쥔 뒤에 기다리는 행(projects·tasks·task_comments·users)을 쥔 채 이
 *       워크스페이스 행을 기다리는 경로가 없다 — 교착이 없다. 반대로 Task 행을 쥔 뒤 워크스페이스 행을 잠그면 구성원 제거(워크스페이스 →
 *       … → 배정된 Task 행)와 서로 기다린다 — 그래서 첫 잠금이다.</li>
 *   <li>비용: 같은 워크스페이스의 업로드 트랜잭션(파일 I/O 는 트랜잭션 밖 — 짧다)끼리, 그리고 위의 워크스페이스 경로와 직렬화된다. 권한
 *       없는 요청은 트랜잭션 밖의 404 → 403 판정에서 멈춰 이 잠금을 잡지 않는다(D-066).</li>
 * </ul>
 *
 * <h2>삭제의 파일 (D-078 P6-S-01)</h2>
 * 삭제({@link #delete})·댓글 삭제 연쇄({@link #softDeleteByComment})는 메타데이터를 소프트 삭제하고, 그 트랜잭션이 <b>커밋된 뒤</b> 파일을
 * 지운다({@link DeleteFilesAfterCommit} — 지금 트랜잭션의 완료 콜백). 삭제된 첨부는 어디에도 나오지 않으므로(D-048 A-17) 잃을 것이 없고,
 * 파일이 남으면 "올리기 → 지우기" 반복으로 개수 상한(삭제되지 않은 것만 센다)을 넘어 디스크를 채울 수 있다. 롤백되면 지우지 않는다 —
 * 메타데이터가 되살아났으니 파일도 남아야 한다(먼저 지우면 "메타데이터만 있고 파일 없음"이 생긴다). 지우기가 실패하면 응답은 그대로이고
 * (이미 커밋됐다) 첨부 ID·저장 키만 로그에 남긴다 — 그 파일과, 커밋 뒤 지우기 전에 프로세스가 죽어 남은 파일은 고아 정리(P2)가 맡는다.
 */
@Service
public class AttachmentService {

    private static final Logger log = LoggerFactory.getLogger(AttachmentService.class);

    private final AttachmentRepository attachments;
    private final FileStorage storage;
    private final AttachmentReader reader;
    private final TaskAttachments tasks;
    private final ProjectAccessService projectAccess;
    private final AuditLogService audit;
    private final TransactionTemplate transactions;
    private final IdGenerator idGenerator;
    private final Clock clock;
    private final long maxFileSizeBytes;
    private final long workspaceQuotaBytes;
    private final FileTypePolicy typePolicy;

    AttachmentService(AttachmentRepository attachments, FileStorage storage, AttachmentReader reader,
            TaskAttachments tasks, ProjectAccessService projectAccess, AuditLogService audit,
            TransactionTemplate transactions, IdGenerator idGenerator, Clock clock, AttachmentSettings settings) {
        this.attachments = attachments;
        this.storage = storage;
        this.reader = reader;
        this.tasks = tasks;
        this.projectAccess = projectAccess;
        this.audit = audit;
        this.transactions = transactions;
        this.idGenerator = idGenerator;
        this.clock = clock;
        this.maxFileSizeBytes = settings.maxFileSizeBytes();
        this.workspaceQuotaBytes = settings.workspaceQuotaBytes();
        this.typePolicy = new FileTypePolicy(settings.deniedExtensions());
    }

    // ── Task 첨부 ─────────────────────────────────────────────────────────────────

    /** Task 에 파일 첨부 — MEMBER 이상(D-044). 트랜잭션 밖에서 부른다(파일 I/O — 클래스 설명 "처리 단계"). */
    public AttachmentView uploadToTask(UUID actorId, UUID taskId, UploadedFile file) {
        requireNoTransaction();
        tasks.checkUploadLimit(actorId); // 한도가 이미 찼으면 파일을 임시 저장·해시·판별하기 전에 429(세지 않는다 — multipart 본문은 컨테이너가 이미 읽었다, D-052)
        try (Prepared prepared = prepare(file)) {
            ProjectAccess access = reader.locateTask(actorId, taskId);
            if (!access.isAtLeast(ProjectRole.MEMBER)) {
                throw AttachmentErrors.accessDenied(); // VIEWER — 잠그기 전에
            }
            return store(actorId, prepared, new Target(access.projectId(), taskId, null, ProjectRole.MEMBER,
                    AttachmentErrors::taskNotFound));
        }
    }

    // ── 댓글 첨부 (collaboration 공개 API) ──────────────────────────────────────────────

    /**
     * 댓글에 파일 첨부 — collaboration 이 {@code POST /comments/{commentId}/attachments} 를 처리하며 <b>트랜잭션 밖에서</b> 부른다(파일
     * I/O 는 트랜잭션 밖 — D-073, 트랜잭션 안에서 부르면 {@link IllegalStateException}). 파일 판정·저장·잠금·개수 상한(댓글 10·Task 100)·
     * 활동 이력·실패 정리는 여기서, 댓글 판정(404·403·409
     * {@code COMMENT_DELETED})은 {@code target} 이 한다 — 호출 순서는 {@link CommentAttachmentTarget} 설명. 작성자만 올릴 수 있다(VIEWER
     * 작성자 포함 — D-044): 프로젝트 쓰기 판정의 최소 역할은 VIEWER 이고, 작성자 판정은 {@code target} 의 몫이다.
     *
     * @return 계약 {@code Attachment}({@code commentId} 가 채워진다) — 201 본문
     */
    public AttachmentView storeForComment(UUID actorId, UploadedFile file, CommentAttachmentTarget target) {
        requireNoTransaction();
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(target.commentId(), "target.commentId");
        tasks.checkUploadLimit(actorId); // 한도가 이미 찼으면 파일을 임시 저장·해시·판별하기 전에 429(세지 않는다 — multipart 본문은 컨테이너가 이미 읽었다, D-052)
        try (Prepared prepared = prepare(file)) {
            UUID taskId = Objects.requireNonNull(target.resolveTaskId(), "target.resolveTaskId");
            UUID projectId = tasks.projectIdOf(taskId).orElseThrow(target::notFound);
            return store(actorId, prepared, new Target(projectId, taskId, target, ProjectRole.VIEWER, target::notFound));
        }
    }

    /**
     * 댓글 삭제에 따른 연쇄 — 그 댓글의 삭제되지 않은 첨부를 모두 소프트 삭제한다(D-046 — 본문을 지운 댓글의 파일이 계속 내려받아지면 삭제
     * 의도와 어긋난다, ADR-008 §3.8). 첨부마다 활동 이력 {@code ATTACHMENT_DELETED}(원인 {@code USER}, 행위자 = 댓글을 지운 사람). 감사
     * 로그는 남기지 않는다 — 감사 이벤트 {@code ATTACHMENT_DELETED} 는 {@code deleteAttachment} 의 것이고(스키마 명세 §2.5), 이 연쇄는
     * 호출자의 {@code COMMENT_DELETED} 가 기록한다.
     *
     * <p>호출자(collaboration)의 트랜잭션 안에서만({@code MANDATORY}) — 댓글 삭제와 함께 커밋·롤백된다. 지운 첨부의 파일은 <b>그 바깥
     * 트랜잭션이 커밋된 뒤</b> 지운다(D-078 — 클래스 설명 "삭제의 파일"): 이 연쇄 뒤에 호출자의 다음 단계(감사 등)가 실패해 롤백되면 파일은
     * 남는다. 권한(작성자 또는 MANAGER)·보관(409)·댓글 판정은 호출자가 끝냈다. <b>잠금 순서</b>: 호출자는 Task 행을 잠근다면 댓글 행보다
     * 먼저 잠근다(tasks → task_comments — ADR-011 §3.4). 이 메서드가 쓰는 활동 이력 INSERT 의 FK 검사가 Task 행을 공유 잠금하므로, 댓글
     * 행을 먼저 쥐고 Task 행을 기다리면 같은 Task 의 댓글 첨부 업로드(Task 행 → 댓글 행)와 교착한다.
     *
     * @return 이번에 지운 첨부 ID({@code createdAt} → {@code id} 순) — 없으면 빈 목록
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<UUID> softDeleteByComment(UUID actorId, UUID taskId, UUID commentId) {
        Objects.requireNonNull(commentId, "commentId");
        UUID projectId = tasks.projectIdOf(taskId).orElseThrow(AttachmentErrors::taskNotFound);
        Instant now = clock.instant();
        List<Attachment> deleted = attachments.softDeleteByComment(taskId, commentId, actorId, now);
        deleteFilesAfterCommit(deleted);
        for (Attachment attachment : deleted) {
            tasks.recordAttachmentDeleted(projectId, taskId, attachment.id(), attachment.fileName(), actorId, now);
        }
        return deleted.stream().map(Attachment::id).toList();
    }

    // ── 삭제 ─────────────────────────────────────────────────────────────────────

    /**
     * 첨부 삭제(메타데이터는 소프트 삭제, 파일은 커밋 뒤 삭제 — D-078, 클래스 설명 "삭제의 파일") — 업로더 또는 MANAGER(D-044). 판정 순서:
     * 404(없음·<b>이미 삭제됨</b>·읽을 수 없음 — D-048 A-17, 댓글 재삭제 204 와의 의도된 차이) → 403(업로더가 아니고 MANAGER 도 아님 — 잠그기
     * 전) → 프로젝트 공유 잠금 + 재판정 + 409 {@code PROJECT_ARCHIVED} → Task 행 {@code FOR UPDATE} + 409 {@code TASK_ARCHIVED} → 소프트
     * 삭제(그 사이 지워졌으면 404) → 활동 이력 {@code ATTACHMENT_DELETED} → 감사 로그 {@code ATTACHMENT_DELETED}(D-027 — 같은 트랜잭션) →
     * (커밋 뒤) 파일 삭제. 소프트 삭제 뒤의 단계가 실패해 롤백되면 파일은 남는다.
     */
    @Transactional
    public void delete(UUID actorId, UUID attachmentId, RequestOrigin origin) {
        Located located = reader.locate(actorId, attachmentId);
        Attachment attachment = located.attachment();
        boolean uploader = attachment.uploadedBy().equals(actorId);
        if (!uploader && !located.access().isAtLeast(ProjectRole.MANAGER)) {
            throw AttachmentErrors.accessDenied();
        }
        UUID projectId = located.access().projectId();
        UUID taskId = attachment.taskId();
        ProjectAccess project = requireWritable(actorId, projectId, uploader ? ProjectRole.VIEWER : ProjectRole.MANAGER,
                AttachmentErrors::attachmentNotFound);
        lockTask(projectId, taskId, AttachmentErrors::attachmentNotFound);
        Instant now = clock.instant();
        if (!attachments.softDelete(attachmentId, actorId, now)) {
            throw AttachmentErrors.attachmentNotFound(); // 잠금을 기다리는 사이 다른 요청이 지웠다
        }
        deleteFilesAfterCommit(List.of(attachment)); // 이 트랜잭션이 지운 행만 — 다른 요청이 먼저 지웠으면 위에서 404
        tasks.recordAttachmentDeleted(projectId, taskId, attachmentId, attachment.fileName(), actorId, now);
        AuditEntry entry = AuditEntry.of(AuditEventType.ATTACHMENT_DELETED, actorId)
                .inWorkspace(project.workspaceId())
                .inProject(projectId)
                .target(AuditTargetType.ATTACHMENT, attachmentId)
                .with("taskId", taskId.toString());
        if (attachment.commentId() != null) {
            entry = entry.with("commentId", attachment.commentId().toString());
        }
        audit.record(entry, origin);
    }

    // ── 업로드 공통 ─────────────────────────────────────────────────────────────────

    /**
     * 업로드 대상 — 프로젝트·Task·(댓글 판정 — Task 첨부면 null)·프로젝트 쓰기의 최소 역할·그 경로의 404 본문.
     */
    private record Target(UUID projectId, UUID taskId, CommentAttachmentTarget comment, ProjectRole minimumRole,
            Supplier<DomainException> notFound) {

        UUID commentId() {
            return comment == null ? null : comment.commentId();
        }
    }

    /** 본문 판정(413·400·415)을 통과한 임시 파일 — 닫으면(옮기지 않았으면) 지운다. */
    private record Prepared(StagedFile staged, String fileName, String contentType) implements AutoCloseable {

        @Override
        public void close() {
            staged.close();
        }
    }

    /**
     * 본문 판정 — 크기 413 → 빈 파일 400 → 파일명 400 → (임시 파일로 복사) → 실제 길이 재확인 413·400 → 형식 이중 검사 415. 통과하면
     * 임시 파일을 돌려준다(호출자가 닫는다). 실패하면 임시 파일을 지우고 던진다.
     */
    private Prepared prepare(UploadedFile file) {
        Objects.requireNonNull(file, "file");
        if (file.size() > maxFileSizeBytes) {
            throw AttachmentErrors.tooLarge(); // 컨테이너가 먼저 막는다(multipart 설정) — 방어
        }
        if (file.size() == 0) {
            throw AttachmentErrors.emptyFile();
        }
        String fileName = AttachmentFileNames.normalize(file.submittedFileName());
        if (fileName.isEmpty()) {
            throw AttachmentErrors.emptyFileName();
        }
        StagedFile staged = stage(file);
        try {
            if (staged.size() > maxFileSizeBytes) {
                throw AttachmentErrors.tooLarge();
            }
            if (staged.size() == 0) {
                throw AttachmentErrors.emptyFile();
            }
            FileKind detected = FileKindDetector.detect(staged).orElse(null);
            String contentType = typePolicy.contentTypeOf(detected, fileName)
                    .orElseThrow(AttachmentErrors::fileTypeNotAllowed);
            return new Prepared(staged, fileName, contentType);
        } catch (IOException e) {
            staged.close();
            throw new UncheckedIOException("업로드 임시 파일을 읽지 못했다", e);
        } catch (RuntimeException | Error e) {
            staged.close();
            throw e;
        }
    }

    private StagedFile stage(UploadedFile file) {
        try (InputStream content = file.content().getInputStream()) {
            return storage.stage(content, maxFileSizeBytes);
        } catch (IOException e) {
            throw new UncheckedIOException("업로드를 임시 파일로 받지 못했다", e);
        }
    }

    /**
     * 옮기고(트랜잭션 밖) → 트랜잭션에서 재판정·잠금·상한·INSERT·이력 → 실패하면 옮긴 파일을 지운다. 판정 순서는 클래스 설명과 같다.
     */
    private AttachmentView store(UUID actorId, Prepared prepared, Target target) {
        UUID attachmentId = idGenerator.newId();
        String storageKey = StorageKeys.forAttachment(attachmentId);
        try {
            storage.commit(prepared.staged(), storageKey);
        } catch (IOException e) {
            throw new UncheckedIOException("업로드 파일을 저장 위치로 옮기지 못했다", e); // 메타데이터 행은 없다
        }
        try {
            AttachmentView view = transactions.execute(status -> {
                // 워크스페이스 행 — 이 트랜잭션의 첫 행 잠금(용량의 직렬화, 클래스 설명 "워크스페이스 첨부 용량")
                UUID workspaceId = lockWorkspace(target.projectId(), target.notFound());
                requireWritable(actorId, target.projectId(), target.minimumRole(), target.notFound());
                LockedTask task = lockTask(target.projectId(), target.taskId(), target.notFound());
                if (target.comment() != null) {
                    target.comment().lockForUpload(); // 댓글 행 — Task 행 다음(ADR-011 §3.4)
                }
                return insert(actorId, workspaceId, task, attachmentId, storageKey, target.commentId(), prepared);
            });
            return Objects.requireNonNull(view, "업로드 결과");
        } catch (RuntimeException | Error failure) {
            discardStored(storageKey, attachmentId);
            throw failure;
        }
    }

    private AttachmentView insert(UUID actorId, UUID workspaceId, LockedTask task, UUID attachmentId, String storageKey,
            UUID commentId, Prepared prepared) {
        if (commentId != null
                && attachments.countActiveByComment(task.taskId(), commentId) >= AttachmentPolicies.MAX_PER_COMMENT) {
            throw AttachmentErrors.commentLimitExceeded();
        }
        if (attachments.countActiveByTask(task.taskId()) >= AttachmentPolicies.MAX_PER_TASK) {
            throw AttachmentErrors.taskLimitExceeded();
        }
        // 워크스페이스 첨부 용량(D-092) — 워크스페이스 행을 잠근 뒤의 합이라 경쟁에 안전하다. 올리기 한도보다 먼저: 용량으로 거절된 업로드는
        // 한도를 쓰지 않는다. 뺄셈으로 비교한다(합 + 크기의 넘침 없음 — 설정이 줄어 합이 이미 용량을 넘었으면 음수라 거절).
        long used = attachments.sumActiveSizeByWorkspace(workspaceId);
        if (prepared.staged().size() > workspaceQuotaBytes - used) {
            throw AttachmentErrors.workspaceQuotaExceeded();
        }
        // 올리기 한도 — 판정 순서의 마지막(D-093): 위의 404·403·409·422 로 거절된 업로드는 세지 않는다. 429 면 이 트랜잭션이 롤백되고
        // 옮긴 파일은 store 의 실패 정리가 지운다. 센 뒤 INSERT·이력·커밋이 실패하면 되돌린다. attachment 는 identity 를 쓸 수 없어(AR-07)
        // task 의 공개 API 로 센다.
        tasks.acquireUploadPermit(actorId);
        Instant now = clock.instant();
        StagedFile staged = prepared.staged();
        Attachment attachment = new Attachment(attachmentId, task.taskId(), commentId, actorId, prepared.fileName(),
                storageKey, prepared.contentType(), staged.size(), staged.sha256(), null, null, now);
        attachments.insert(attachment);
        tasks.recordAttachmentAdded(task, attachmentId, prepared.fileName(), actorId, now);
        return reader.view(attachment);
    }

    /** 프로젝트 쓰기 판정 — 읽기를 잃었으면(404) 그 경로 리소스의 404 본문으로 바꾼다(경로마다 한 본문 — {@link AttachmentErrors}). */
    private ProjectAccess requireWritable(UUID actorId, UUID projectId, ProjectRole minimum,
            Supplier<DomainException> notFound) {
        try {
            return projectAccess.requireWritable(actorId, projectId, minimum);
        } catch (DomainException e) {
            throw e.errorCode() == ErrorCode.RESOURCE_NOT_FOUND ? notFound.get() : e;
        }
    }

    /** 워크스페이스 행 {@code FOR UPDATE}(project 의 공개 API) — 프로젝트가 없으면 그 경로 리소스의 404 본문으로 바꾼다. */
    private UUID lockWorkspace(UUID projectId, Supplier<DomainException> notFound) {
        try {
            return projectAccess.lockWorkspaceForUpdate(projectId);
        } catch (DomainException e) {
            throw e.errorCode() == ErrorCode.RESOURCE_NOT_FOUND ? notFound.get() : e;
        }
    }

    private LockedTask lockTask(UUID projectId, UUID taskId, Supplier<DomainException> notFound) {
        try {
            return tasks.lockForAttachmentWrite(projectId, taskId);
        } catch (DomainException e) {
            throw e.errorCode() == ErrorCode.RESOURCE_NOT_FOUND ? notFound.get() : e;
        }
    }

    /**
     * 업로드는 트랜잭션 밖에서만 — 바깥 트랜잭션 안에서 부르면 큰 파일 동안 커넥션을 쥐고(overview §7.1), 바깥이 나중에 롤백해도 옮긴 파일을
     * 지울 수 없다(이 서비스의 실패 정리는 자기 트랜잭션의 실패만 안다 — D-073). 그런 호출은 설계 결함이라 바로 실패시킨다.
     */
    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("첨부 업로드는 트랜잭션 밖에서 부른다(파일 I/O — D-073)");
        }
    }

    /** 트랜잭션이 실패했다 — 옮긴 파일을 지운다(지우지 못하면 키만 남기고 원래 실패를 그대로 던진다). */
    private void discardStored(String storageKey, UUID attachmentId) {
        try {
            storage.delete(storageKey);
        } catch (IOException | RuntimeException e) {
            log.error("Failed to remove the stored file of attachment {} (key {}) after a failed upload", attachmentId,
                    storageKey, e);
        }
    }

    // ── 삭제의 파일 (커밋 뒤 — D-078) ─────────────────────────────────────────────────────

    /**
     * 이 트랜잭션이 소프트 삭제한 첨부들의 파일을 <b>커밋된 뒤</b> 지우도록 지금 트랜잭션에 완료 콜백을 건다(클래스 설명 "삭제의 파일").
     * 트랜잭션 동기화가 없으면(트랜잭션 밖에서 불렸으면) 지우지 않고 실패한다 — 바로 지우면 뒤의 롤백이 파일을 되살릴 수 없다(설계 결함은
     * 바로 드러낸다, {@link #requireNoTransaction} 과 같은 이유).
     */
    private void deleteFilesAfterCommit(List<Attachment> deleted) {
        if (deleted.isEmpty()) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("지운 첨부의 파일은 그 소프트 삭제 트랜잭션이 커밋된 뒤에만 지운다 — 트랜잭션 동기화가 없다");
        }
        TransactionSynchronizationManager.registerSynchronization(new DeleteFilesAfterCommit(
                deleted.stream().map(attachment -> new StoredFileRef(attachment.id(), attachment.storageKey())).toList()));
    }

    /** 지울 파일 — 첨부 ID 와 저장 키만 들고 간다(파일명은 콜백·로그 어디에도 없다 — ADR-008 §6). */
    private record StoredFileRef(UUID attachmentId, String storageKey) {
    }

    /**
     * 커밋 뒤 파일 삭제 — {@code afterCommit} 은 커밋이 성공했을 때만 불린다(롤백·결과 불명이면 불리지 않는다). 여기서 나는 예외는 잡는다:
     * Spring 은 {@code afterCommit} 의 예외를 호출자에게 그대로 던지므로(트랜잭션은 이미 커밋됐는데 응답이 500 이 된다) 파일 삭제 실패가
     * 응답을 바꾸지 않게 하고, 한 파일의 실패가 나머지 파일을 막지 않게 한다. DB 는 쓰지 않는다.
     */
    private final class DeleteFilesAfterCommit implements TransactionSynchronization {

        private final List<StoredFileRef> files;

        private DeleteFilesAfterCommit(List<StoredFileRef> files) {
            this.files = List.copyOf(files);
        }

        @Override
        public void afterCommit() {
            for (StoredFileRef file : files) {
                try {
                    storage.delete(file.storageKey());
                } catch (IOException | RuntimeException e) {
                    log.warn("Failed to remove the stored file of deleted attachment {} (key {}) after commit — it stays"
                            + " until the orphan cleanup (P2)", file.attachmentId(), file.storageKey(), e);
                }
            }
        }
    }
}
