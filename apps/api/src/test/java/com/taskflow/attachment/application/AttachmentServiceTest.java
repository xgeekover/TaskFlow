package com.taskflow.attachment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskflow.attachment.application.AttachmentViews.AttachmentView;
import com.taskflow.attachment.application.AttachmentViews.UploaderView;
import com.taskflow.attachment.application.port.AttachmentRepository;
import com.taskflow.attachment.application.port.FileStorage;
import com.taskflow.attachment.domain.Attachment;
import com.taskflow.attachment.domain.ByteSource;
import com.taskflow.attachment.domain.StorageKeys;
import com.taskflow.project.application.ProjectAccess;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.project.application.ProjectAttachmentSettings;
import com.taskflow.project.application.ProjectAttachmentSettings.AttachmentLimitSettings;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.shared.application.AuditLogService;
import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.domain.AttachmentCeilings;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.RateLimitExceededException;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.task.application.TaskAttachments;
import com.taskflow.task.application.TaskAttachments.LockedTask;
import com.taskflow.workspace.domain.WorkspaceType;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.InputStreamSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 업로드 처리 단계의 경계 (D-073 — ADR-008 §3.3 확정): 파일 I/O(임시 복사·이동·정리)는 DB 트랜잭션 <b>밖</b>, 메타데이터·이력은 트랜잭션
 * <b>안</b>. 파일 단계가 실패하면 행이 없고(트랜잭션을 열지도 않는다), 트랜잭션이 실패하면 옮긴 파일을 지운다(롤백 뒤). 임시 파일은 어느
 * 경우든 닫힌다. 삭제(첨부 삭제·댓글 삭제 연쇄)의 파일은 소프트 삭제 트랜잭션이 <b>커밋된 뒤에만</b> 지운다(D-078 P6-S-01): 롤백되면
 * 남고, 지우기가 실패해도 삭제는 성공한 채 로그(첨부 ID·키 — 파일명 없음)만 남는다. 외부 경계(저장소·트랜잭션 관리자)는 기록하는 가짜, 다른
 * 모듈의 API 는 Mockito.
 */
@ExtendWith(OutputCaptureExtension.class)
class AttachmentServiceTest {

    private static final UUID ACTOR = UUID.fromString("0192f1a0-0000-7000-8000-00000000a001");
    private static final UUID PROJECT = UUID.fromString("0192f1a0-0000-7000-8000-00000000b001");
    private static final UUID TASK = UUID.fromString("0192f1a0-0000-7000-8000-00000000c001");
    private static final UUID ATTACHMENT = UUID.fromString("0192f1a0-0000-7000-8000-00000000d0e1");
    private static final UUID COMMENT = UUID.fromString("0192f1a0-0000-7000-8000-00000000f001");
    private static final UUID WORKSPACE = UUID.fromString("0192f1a0-0000-7000-8000-00000000e001");
    private static final UUID SECOND = UUID.fromString("0192f1a0-0000-7000-8000-00000000d0e2");
    /** 로그 카나리 — 파일명은 어떤 로그에도 남지 않는다(ADR-008 §6). */
    private static final String FILE_NAME = "canary-비밀 보고서.pdf";

    private final RecordingTransactions transactionManager = new RecordingTransactions();
    private final RecordingStorage storage = new RecordingStorage();
    private final AttachmentRepository repository = mock(AttachmentRepository.class);
    private final AttachmentReader reader = mock(AttachmentReader.class);
    private final TaskAttachments tasks = mock(TaskAttachments.class);
    private final ProjectAccessService projectAccess = mock(ProjectAccessService.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final ProjectAttachmentSettings limitSettings = mock(ProjectAttachmentSettings.class);
    private AttachmentService service;

    @BeforeEach
    void setUp() {
        service = new AttachmentService(repository, storage, reader, tasks, projectAccess, audit,
                new TransactionTemplate(transactionManager), () -> ATTACHMENT,
                Clock.fixed(Instant.parse("2026-10-25T03:00:00Z"), ZoneOffset.UTC), AttachmentSettings.defaults(),
                limitSettings, serverCeilings());
        when(limitSettings.forProject(PROJECT)).thenReturn(new AttachmentLimitSettings(WORKSPACE, null, null, null));
        when(reader.locateTask(ACTOR, TASK)).thenReturn(access(ProjectRole.MEMBER));
        doAnswer(invocation -> {
            transactionManager.events.add("checkUploadLimit(tx=" + transactionManager.active + ")");
            return null;
        }).when(tasks).checkUploadLimit(ACTOR);
        when(projectAccess.lockWorkspaceForUpdate(PROJECT)).thenAnswer(invocation -> {
            transactionManager.events.add("lockWorkspace(tx=" + transactionManager.active + ")");
            return WORKSPACE;
        });
        when(projectAccess.requireWritable(ACTOR, PROJECT, ProjectRole.MEMBER)).thenAnswer(invocation -> {
            transactionManager.events.add("requireWritable(tx=" + transactionManager.active + ")");
            return access(ProjectRole.MEMBER);
        });
        LockedTask locked = mock(LockedTask.class);
        when(locked.taskId()).thenReturn(TASK);
        when(locked.projectId()).thenReturn(PROJECT);
        when(tasks.lockForAttachmentWrite(PROJECT, TASK)).thenReturn(locked);
        when(reader.view(any(Attachment.class))).thenAnswer(invocation -> view(invocation.getArgument(0)));
        doAnswer(invocation -> {
            transactionManager.events.add("insert(tx=" + transactionManager.active + ")");
            return null;
        }).when(repository).insert(any(Attachment.class));
    }

    @Test
    void fileWorkHappensOutsideTheTransactionAndMetadataInside() {
        AttachmentView view = service.uploadToTask(ACTOR, TASK, upload("사진.png", Samples.png()));

        assertThat(view.id()).isEqualTo(ATTACHMENT);
        assertThat(transactionManager.events).containsExactly(
                "checkUploadLimit(tx=false)", "stage(tx=false)", "commit(tx=false)", "begin", "lockWorkspace(tx=true)",
                "requireWritable(tx=true)",
                "insert(tx=true)",
                "commit-tx");
        assertThat(storage.staged.closed).isTrue();
        assertThat(storage.deleted).isEmpty();
    }

    @Test
    void whenTheFileCannotBeMovedNoTransactionStartsAndNoRowIsWritten() {
        storage.failCommit = true;

        assertThatThrownBy(() -> service.uploadToTask(ACTOR, TASK, upload("사진.png", Samples.png())))
                .isInstanceOf(UncheckedIOException.class);

        verify(repository, never()).insert(any());
        assertThat(transactionManager.events).doesNotContain("begin");
        assertThat(storage.staged.closed).as("옮기지 못한 임시 파일은 지운다").isTrue();
    }

    @Test
    void whenTheTransactionFailsTheMovedFileIsDeletedAfterRollback() {
        doAnswer(invocation -> {
            throw new IllegalStateException("DB 실패");
        }).when(repository).insert(any(Attachment.class));

        assertThatThrownBy(() -> service.uploadToTask(ACTOR, TASK, upload("사진.png", Samples.png())))
                .isInstanceOf(IllegalStateException.class);

        assertThat(storage.deleted).containsExactly(storage.committedKey);
        assertThat(transactionManager.events).containsSubsequence("begin", "rollback", "delete(tx=false)");
        assertThat(storage.staged.closed).isTrue();
    }

    @Test
    void limitRejectionInsideTheTransactionAlsoRemovesTheMovedFile() {
        when(repository.countActiveByTask(TASK)).thenReturn(100);

        assertThatThrownBy(() -> service.uploadToTask(ACTOR, TASK, upload("사진.png", Samples.png())))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.LIMIT_EXCEEDED));

        verify(repository, never()).insert(any());
        assertThat(storage.deleted).containsExactly(storage.committedKey);
    }

    /**
     * 워크스페이스 첨부 용량(D-092): 정확히 용량이면 통과 — 판정 순서는 워크스페이스 행 잠금(첫 잠금) → 프로젝트 공유 잠금 → Task 행 →
     * 개수 상한 → 용량(잠근 워크스페이스의 합) → 올리기 한도 → INSERT.
     */
    @Test
    void workspaceQuotaIsJudgedUnderTheWorkspaceLockAfterTheCountCapsAndBeforeTheUploadPermit() {
        byte[] png = Samples.png();
        service = serviceWithWorkspaceQuota(1_000);
        when(repository.sumActiveSizeByWorkspace(WORKSPACE)).thenReturn(1_000L - png.length);

        assertThat(service.uploadToTask(ACTOR, TASK, upload("사진.png", png)).id()).isEqualTo(ATTACHMENT);

        InOrder order = inOrder(repository, projectAccess, tasks, limitSettings);
        order.verify(tasks).checkUploadLimit(ACTOR);
        order.verify(projectAccess).lockWorkspaceForUpdate(PROJECT);
        order.verify(projectAccess).requireWritable(ACTOR, PROJECT, ProjectRole.MEMBER);
        order.verify(tasks).lockForAttachmentWrite(PROJECT, TASK);
        order.verify(limitSettings).forProject(PROJECT);
        order.verify(repository).countActiveByTask(TASK);
        order.verify(repository).sumActiveSizeByWorkspace(WORKSPACE);
        order.verify(tasks).acquireUploadPermit(ACTOR);
        order.verify(repository).insert(any(Attachment.class));
    }

    /** 한 바이트라도 넘으면 422 {@code LIMIT_EXCEEDED} — INSERT 없음, 올리기 한도를 쓰지 않음, 옮긴 파일은 지운다. */
    @Test
    void oneByteOverTheWorkspaceQuotaIsRefusedWithoutUsingTheUploadPermit() {
        byte[] png = Samples.png();
        service = serviceWithWorkspaceQuota(1_000);
        when(repository.sumActiveSizeByWorkspace(WORKSPACE)).thenReturn(1_000L - png.length + 1);

        assertThatThrownBy(() -> service.uploadToTask(ACTOR, TASK, upload("사진.png", png)))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.LIMIT_EXCEEDED));

        verify(repository, times(1)).sumActiveSizeByWorkspace(WORKSPACE);
        verify(tasks, never()).acquireUploadPermit(any());
        verify(repository, never()).insert(any());
        assertThat(storage.deleted).containsExactly(storage.committedKey);
    }

    /**
     * 프로젝트가 그 사이 없어졌으면(project 의 공개 API 가 워크스페이스를 잠글 수 없어 404) 그 경로의 404 본문 — 다른 행은 잠그지 않는다.
     */
    @Test
    void whenTheWorkspaceCannotBeLockedTheUploadIsNotFound() {
        when(projectAccess.lockWorkspaceForUpdate(PROJECT))
                .thenThrow(new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Project was not found."));

        assertThatThrownBy(() -> service.uploadToTask(ACTOR, TASK, upload("사진.png", Samples.png())))
                .isInstanceOfSatisfying(DomainException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
                    assertThat(e.getMessage()).isEqualTo(AttachmentErrors.taskNotFound().getMessage());
                });

        verify(projectAccess, never()).requireWritable(any(), any(), any());
        verify(tasks, never()).lockForAttachmentWrite(any(), any());
        assertThat(storage.deleted).containsExactly(storage.committedKey);
    }

    /**
     * 올리기 한도가 이미 찼으면(세지 않는 이른 판정 — 리뷰 R2) 파일을 <b>읽지도</b> 임시 파일을 만들지도 않고 429 — 404·403 판정,
     * 워크스페이스 잠금, 트랜잭션, 세는 판정까지 아무것도 하지 않는다. Task 첨부와 댓글 첨부(댓글 판정도 하지 않는다) 둘 다.
     */
    @Test
    void anUploadOverTheLimitIsRefusedBeforeTheFileIsReadOrStaged() {
        doThrow(new RateLimitExceededException(42)).when(tasks).checkUploadLimit(ACTOR);
        AtomicInteger opened = new AtomicInteger();
        byte[] png = Samples.png();
        InputStreamSource content = () -> {
            opened.incrementAndGet();
            return new ByteArrayInputStream(png);
        };
        CommentAttachmentTarget target = mock(CommentAttachmentTarget.class);
        when(target.commentId()).thenReturn(COMMENT);

        assertThatThrownBy(() -> service.uploadToTask(ACTOR, TASK, new UploadedFile("사진.png", png.length, content)))
                .isInstanceOf(RateLimitExceededException.class);
        assertThatThrownBy(() -> service.storeForComment(ACTOR, new UploadedFile("사진.png", png.length, content),
                target)).isInstanceOf(RateLimitExceededException.class);

        assertThat(opened).as("파일 내용을 열지 않는다").hasValue(0);
        assertThat(transactionManager.events).as("임시 파일도 트랜잭션도 없다").isEmpty();
        verify(tasks, times(2)).checkUploadLimit(ACTOR);
        assertThat(storage.staged).isNull();
        assertThat(storage.committedKey).isNull();
        verify(target, never()).resolveTaskId();
        verify(tasks, never()).acquireUploadPermit(any());
        verifyNoInteractions(reader, repository, projectAccess, limitSettings);
    }

    /** 서버 값은 기본(20MB·2 GiB) — 워크스페이스 설정값 W_q 로 낮춘 유효 용량(D-148). */
    private AttachmentService serviceWithWorkspaceQuota(long quotaBytes) {
        when(limitSettings.forProject(PROJECT)).thenReturn(new AttachmentLimitSettings(WORKSPACE, null, quotaBytes, null));
        return service;
    }

    private static AttachmentCeilings serverCeilings() {
        AttachmentSettings defaults = AttachmentSettings.defaults();
        return new AttachmentCeilings(defaults.maxFileSizeBytes(), defaults.workspaceQuotaBytes());
    }

    /**
     * 유효 파일 상한(D-148) — 잠금·재판정 <b>뒤</b>, 개수 상한·용량·올리기 한도 <b>앞</b>. 정확히 상한(프로젝트 값 = 파일 크기)은 통과한다.
     */
    @Test
    void theEffectiveFileLimitIsJudgedAfterTheLocksAndBeforeTheCountsTheQuotaAndThePermit() {
        byte[] png = Samples.png();
        when(limitSettings.forProject(PROJECT))
                .thenReturn(new AttachmentLimitSettings(WORKSPACE, null, null, (long) png.length));

        assertThat(service.uploadToTask(ACTOR, TASK, upload("사진.png", png)).id()).isEqualTo(ATTACHMENT);

        InOrder order = inOrder(repository, projectAccess, tasks, limitSettings);
        order.verify(projectAccess).lockWorkspaceForUpdate(PROJECT);
        order.verify(projectAccess).requireWritable(ACTOR, PROJECT, ProjectRole.MEMBER);
        order.verify(tasks).lockForAttachmentWrite(PROJECT, TASK);
        order.verify(limitSettings).forProject(PROJECT);
        order.verify(repository).countActiveByTask(TASK);
        order.verify(repository).sumActiveSizeByWorkspace(WORKSPACE);
        order.verify(tasks).acquireUploadPermit(ACTOR);
        order.verify(repository).insert(any(Attachment.class));
    }

    /**
     * 한 바이트라도 유효 파일 상한을 넘으면 413 {@code PAYLOAD_TOO_LARGE} — 개수·용량을 세지 않고 올리기 한도를 쓰지 않으며(AC10) INSERT 없이
     * 옮긴 파일을 지운다. 워크스페이스 값이 프로젝트 값보다 작으면 워크스페이스 값이, 둘 다 서버 값보다 크면 서버 값이 걸린다(안전망).
     */
    @Test
    void oneByteOverTheEffectiveFileLimitIs413WithoutCountingOrUsingTheUploadPermit() {
        byte[] png = Samples.png();
        long size = png.length;
        for (AttachmentLimitSettings limits : List.of(
                new AttachmentLimitSettings(WORKSPACE, null, null, size - 1),
                new AttachmentLimitSettings(WORKSPACE, size - 1, null, size + 100))) {
            when(limitSettings.forProject(PROJECT)).thenReturn(limits);

            assertThatThrownBy(() -> service.uploadToTask(ACTOR, TASK, upload("사진.png", png)))
                    .isInstanceOfSatisfying(DomainException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PAYLOAD_TOO_LARGE));
        }

        verify(repository, never()).countActiveByTask(any());
        verify(repository, never()).sumActiveSizeByWorkspace(any());
        verify(tasks, never()).acquireUploadPermit(any());
        verify(repository, never()).insert(any());
        assertThat(storage.deleted).as("두 번 모두 옮긴 파일을 지운다").hasSize(2);
    }

    /** 저장된 값이 서버 값보다 커도(운영자가 서버 값을 나중에 낮춤) 서버 값으로 깎는다 — 용량도 마찬가지(F5 안전망). */
    @Test
    void storedValuesAboveTheServerValuesAreClampedToTheServerValues() {
        AttachmentCeilings tiny = new AttachmentCeilings(Samples.png().length - 1, 2L * 1024 * 1024 * 1024);
        service = new AttachmentService(repository, storage, reader, tasks, projectAccess, audit,
                new TransactionTemplate(transactionManager), () -> ATTACHMENT,
                Clock.fixed(Instant.parse("2026-10-25T03:00:00Z"), ZoneOffset.UTC), AttachmentSettings.defaults(),
                limitSettings, tiny);
        when(limitSettings.forProject(PROJECT))
                .thenReturn(new AttachmentLimitSettings(WORKSPACE, 1_048_576L * 40, null, 1_048_576L * 30));

        assertThatThrownBy(() -> service.uploadToTask(ACTOR, TASK, upload("사진.png", Samples.png())))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PAYLOAD_TOO_LARGE));
        verify(tasks, never()).acquireUploadPermit(any());
    }

    @Test
    void accessRejectionsBeforeTheMoveOnlyDiscardTheTemporaryFile() {
        when(reader.locateTask(ACTOR, TASK)).thenReturn(access(ProjectRole.VIEWER));

        assertThatThrownBy(() -> service.uploadToTask(ACTOR, TASK, upload("사진.png", Samples.png())))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED));

        assertThat(storage.committedKey).as("VIEWER 의 요청은 저장 위치로 옮기지도 않는다").isNull();
        assertThat(transactionManager.events).doesNotContain("begin");
        assertThat(storage.staged.closed).isTrue();
    }

    @Test
    void bodyRejectionsComeBeforeAnyResourceCheck() {
        assertThatThrownBy(() -> service.uploadToTask(ACTOR, TASK, upload("tool.exe", Samples.png())))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.FILE_TYPE_NOT_ALLOWED));
        assertThatThrownBy(() -> service.uploadToTask(ACTOR, TASK, upload("empty.png", new byte[0])))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> service.uploadToTask(ACTOR, TASK, upload("‮​", Samples.png())))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));

        verify(reader, never()).locateTask(any(), any());
        assertThat(transactionManager.events).doesNotContain("begin");
        assertThat(storage.staged.closed).isTrue();
    }

    @Test
    void contentLongerThanItsDeclaredSizeIsStillCutAtTheLimit() {
        byte[] content = Samples.png();
        UploadedFile lying = new UploadedFile("사진.png", 1, new ByteArrayResource(content) {
            @Override
            public InputStream getInputStream() {
                return new InputStream() { // 끝없이 준다 — 선언한 크기를 믿지 않는다
                    private int index;

                    @Override
                    public int read() {
                        return index < content.length ? content[index++] & 0xFF : 'x';
                    }
                };
            }
        });

        assertThatThrownBy(() -> service.uploadToTask(ACTOR, TASK, lying))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PAYLOAD_TOO_LARGE));
        assertThat(storage.staged.size()).isEqualTo(AttachmentSettings.DEFAULT_MAX_FILE_SIZE_BYTES + 1);
        verify(tasks, never()).lockForAttachmentWrite(any(), any());
    }

    // ── 삭제의 파일 — 커밋 뒤에만 (D-078 P6-S-01) ────────────────────────────────────────

    @Test
    void theDeletedAttachmentsFileIsRemovedOnlyAfterTheCommit() {
        Attachment attachment = stubDeletion();

        transactions().executeWithoutResult(status -> service.delete(ACTOR, ATTACHMENT, RequestOrigin.none()));

        assertThat(storage.deleted).containsExactly(attachment.storageKey());
        assertThat(transactionManager.events).as("트랜잭션 안에서는 지우지 않는다")
                .containsSubsequence("begin", "commit-tx", "delete(tx=false)").doesNotContain("delete(tx=true)");
    }

    /** 소프트 삭제 뒤의 단계(감사)가 실패해 롤백되면 메타데이터가 되살아나므로 파일도 남는다 — 콜백이 걸린 뒤의 롤백이다. */
    @Test
    void aRollbackAfterTheSoftDeleteKeepsTheFile() {
        stubDeletion();
        doThrow(new IllegalStateException("감사 실패")).when(audit).record(any(), any());

        assertThatThrownBy(() -> transactions().executeWithoutResult(
                status -> service.delete(ACTOR, ATTACHMENT, RequestOrigin.none())))
                .isInstanceOf(IllegalStateException.class).hasMessage("감사 실패");

        verify(repository).softDelete(eq(ATTACHMENT), eq(ACTOR), any());
        assertThat(storage.deleted).isEmpty();
        assertThat(transactionManager.events).contains("rollback").doesNotContain("commit-tx");
    }

    /** 커밋 뒤 지우기가 실패해도 삭제는 성공이다(이미 커밋됐다 — 예외를 던지지 않는다). 로그에는 첨부 ID·키만, 파일명은 없다. */
    @Test
    void aFailingFileRemovalAfterTheCommitIsOnlyLogged(CapturedOutput output) {
        Attachment attachment = stubDeletion();
        storage.failingDeletes.add(attachment.storageKey());

        transactions().executeWithoutResult(status -> service.delete(ACTOR, ATTACHMENT, RequestOrigin.none()));

        assertThat(transactionManager.events).containsSubsequence("commit-tx", "delete(tx=false)");
        assertThat(output.getAll()).contains(ATTACHMENT.toString()).contains(attachment.storageKey())
                .doesNotContain(FILE_NAME).doesNotContain("canary");
    }

    /** 댓글 삭제 연쇄 — 지운 첨부 모두의 파일을 <b>바깥(호출자) 트랜잭션</b>이 커밋된 뒤 지운다(호출자의 다음 단계가 끝난 뒤). */
    @Test
    void theCommentCascadeRemovesEveryFileAfterTheCallersCommit() {
        List<Attachment> deleted = stubCascade();

        transactions().executeWithoutResult(status -> {
            service.softDeleteByComment(ACTOR, TASK, COMMENT);
            transactionManager.events.add("caller-continues"); // 댓글 삭제의 다음 단계(감사)
        });

        assertThat(storage.deleted).containsExactly(deleted.get(0).storageKey(), deleted.get(1).storageKey());
        assertThat(transactionManager.events)
                .containsSubsequence("begin", "caller-continues", "commit-tx", "delete(tx=false)", "delete(tx=false)")
                .doesNotContain("delete(tx=true)");
    }

    /** 연쇄 뒤 단계(호출자의 감사 기록 등)가 실패하면 댓글·첨부 삭제가 함께 롤백되고 파일은 하나도 지우지 않는다. */
    @Test
    void whenTheCallerRollsBackAfterTheCascadeNoFileIsRemoved() {
        stubCascade();

        assertThatThrownBy(() -> transactions().executeWithoutResult(status -> {
            service.softDeleteByComment(ACTOR, TASK, COMMENT);
            throw new IllegalStateException("감사 실패");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(storage.deleted).isEmpty();
        assertThat(transactionManager.events).contains("rollback").doesNotContain("commit-tx");
    }

    /** 한 파일의 실패가 나머지를 막지 않는다. */
    @Test
    void oneFileThatCannotBeRemovedDoesNotStopTheOthers(CapturedOutput output) {
        List<Attachment> deleted = stubCascade();
        storage.failingDeletes.add(deleted.get(0).storageKey());

        transactions().executeWithoutResult(status -> service.softDeleteByComment(ACTOR, TASK, COMMENT));

        assertThat(storage.deleted).containsExactly(deleted.get(1).storageKey());
        assertThat(output.getAll()).contains(deleted.get(0).id().toString()).doesNotContain(FILE_NAME);
    }

    /** 트랜잭션 밖에서 불리면(설계 결함) 파일을 먼저 지우지 않고 실패한다 — 바로 지우면 뒤의 롤백이 파일을 되살릴 수 없다. */
    @Test
    void outsideATransactionFilesAreNeverRemovedEarly() {
        stubCascade();

        assertThatThrownBy(() -> service.softDeleteByComment(ACTOR, TASK, COMMENT))
                .isInstanceOf(IllegalStateException.class);

        assertThat(storage.deleted).isEmpty();
    }

    /** 단건 삭제의 준비 — 업로더 본인(프로젝트 쓰기 최소 VIEWER)이 지운다. */
    private Attachment stubDeletion() {
        Attachment attachment = attachment(ATTACHMENT, null);
        when(reader.locate(ACTOR, ATTACHMENT)).thenReturn(new AttachmentReader.Located(attachment,
                access(ProjectRole.MEMBER)));
        when(projectAccess.requireWritable(ACTOR, PROJECT, ProjectRole.VIEWER)).thenReturn(access(ProjectRole.MEMBER));
        when(repository.softDelete(eq(ATTACHMENT), eq(ACTOR), any())).thenAnswer(invocation -> {
            transactionManager.events.add("softDelete(tx=" + transactionManager.active + ")");
            return true;
        });
        return attachment;
    }

    /** 댓글 연쇄의 준비 — 그 댓글의 첨부 둘이 지워진다. */
    private List<Attachment> stubCascade() {
        List<Attachment> deleted = List.of(attachment(ATTACHMENT, COMMENT), attachment(SECOND, COMMENT));
        when(tasks.projectIdOf(TASK)).thenReturn(Optional.of(PROJECT));
        when(repository.softDeleteByComment(eq(TASK), eq(COMMENT), eq(ACTOR), any())).thenReturn(deleted);
        return deleted;
    }

    private static Attachment attachment(UUID id, UUID commentId) {
        return new Attachment(id, TASK, commentId, ACTOR, FILE_NAME, StorageKeys.forAttachment(id), "application/pdf", 3,
                new byte[32], null, null, Instant.parse("2026-10-25T02:00:00Z"));
    }

    private TransactionTemplate transactions() {
        return new TransactionTemplate(transactionManager);
    }

    // ── 가짜 경계 ─────────────────────────────────────────────────────────────────

    private static UploadedFile upload(String name, byte[] content) {
        return new UploadedFile(name, content.length, new ByteArrayResource(content));
    }

    private static ProjectAccess access(ProjectRole role) {
        return new ProjectAccess(PROJECT, UUID.fromString("0192f1a0-0000-7000-8000-00000000e001"), WorkspaceType.TEAM,
                "프로젝트", ACTOR, role, role, false);
    }

    private static AttachmentView view(Attachment attachment) {
        return new AttachmentView(attachment.id(), attachment.taskId(), attachment.commentId(), attachment.fileName(),
                attachment.contentType(), attachment.sizeBytes(), attachment.previewable(),
                new UploaderView(attachment.uploadedBy(), "업로더"), attachment.createdAt());
    }

    /** 트랜잭션 시작·끝을 기록한다 — 저장소 호출이 트랜잭션 안인지 밖인지 보려고. */
    private static final class RecordingTransactions extends AbstractPlatformTransactionManager {

        final List<String> events = new ArrayList<>();
        boolean active;

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            active = true;
            events.add("begin");
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            active = false;
            events.add("commit-tx");
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            active = false;
            events.add("rollback");
        }
    }

    /** 메모리 저장소 — 호출 시점의 트랜잭션 여부를 기록한다. */
    private final class RecordingStorage implements FileStorage {

        MemoryStaged staged;
        String committedKey;
        final List<String> deleted = new ArrayList<>();
        /** 지우려 하면 실패하는 키(디스크 오류 흉내 — 기록은 남기고 {@link IOException}). */
        final Set<String> failingDeletes = new HashSet<>();
        boolean failCommit;

        @Override
        public StagedFile stage(InputStream content, long maxBytes) throws IOException {
            transactionManager.events.add("stage(tx=" + transactionManager.active + ")");
            byte[] bytes = content.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, maxBytes + 1));
            staged = new MemoryStaged(bytes);
            return staged;
        }

        @Override
        public void commit(StagedFile file, String storageKey) throws IOException {
            transactionManager.events.add("commit(tx=" + transactionManager.active + ")");
            if (failCommit) {
                throw new IOException("디스크 가득");
            }
            committedKey = storageKey;
            ((MemoryStaged) file).moved = true;
        }

        @Override
        public void delete(String storageKey) throws IOException {
            transactionManager.events.add("delete(tx=" + transactionManager.active + ")");
            if (failingDeletes.contains(storageKey)) {
                throw new IOException("지울 수 없다: " + storageKey);
            }
            deleted.add(storageKey);
        }

        @Override
        public StoredFile open(String storageKey) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class MemoryStaged implements FileStorage.StagedFile {

        private final byte[] bytes;
        private final ByteSource source;
        boolean moved;
        boolean closed;

        MemoryStaged(byte[] bytes) {
            this.bytes = bytes;
            this.source = ByteSource.of(bytes);
        }

        @Override
        public long size() {
            return bytes.length;
        }

        @Override
        public int read(long position, byte[] buffer, int offset, int length) throws IOException {
            return source.read(position, buffer, offset, length);
        }

        @Override
        public byte[] sha256() {
            return new byte[32];
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
