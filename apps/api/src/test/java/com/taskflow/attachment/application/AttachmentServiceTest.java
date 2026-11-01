package com.taskflow.attachment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.taskflow.attachment.application.AttachmentViews.AttachmentView;
import com.taskflow.attachment.application.AttachmentViews.UploaderView;
import com.taskflow.attachment.application.port.AttachmentRepository;
import com.taskflow.attachment.application.port.FileStorage;
import com.taskflow.attachment.domain.Attachment;
import com.taskflow.attachment.domain.ByteSource;
import com.taskflow.project.application.ProjectAccess;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.shared.application.AuditLogService;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.task.application.TaskAttachments;
import com.taskflow.task.application.TaskAttachments.LockedTask;
import com.taskflow.workspace.domain.WorkspaceType;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 업로드 처리 단계의 경계 (D-073 — ADR-008 §3.3 확정): 파일 I/O(임시 복사·이동·정리)는 DB 트랜잭션 <b>밖</b>, 메타데이터·이력은 트랜잭션
 * <b>안</b>. 파일 단계가 실패하면 행이 없고(트랜잭션을 열지도 않는다), 트랜잭션이 실패하면 옮긴 파일을 지운다(롤백 뒤). 임시 파일은 어느
 * 경우든 닫힌다. 외부 경계(저장소·트랜잭션 관리자)는 기록하는 가짜, 다른 모듈의 API 는 Mockito.
 */
class AttachmentServiceTest {

    private static final UUID ACTOR = UUID.fromString("0192f1a0-0000-7000-8000-00000000a001");
    private static final UUID PROJECT = UUID.fromString("0192f1a0-0000-7000-8000-00000000b001");
    private static final UUID TASK = UUID.fromString("0192f1a0-0000-7000-8000-00000000c001");
    private static final UUID ATTACHMENT = UUID.fromString("0192f1a0-0000-7000-8000-00000000d0e1");

    private final RecordingTransactions transactionManager = new RecordingTransactions();
    private final RecordingStorage storage = new RecordingStorage();
    private final AttachmentRepository repository = mock(AttachmentRepository.class);
    private final AttachmentReader reader = mock(AttachmentReader.class);
    private final TaskAttachments tasks = mock(TaskAttachments.class);
    private final ProjectAccessService projectAccess = mock(ProjectAccessService.class);
    private AttachmentService service;

    @BeforeEach
    void setUp() {
        service = new AttachmentService(repository, storage, reader, tasks, projectAccess, mock(AuditLogService.class),
                new TransactionTemplate(transactionManager), () -> ATTACHMENT,
                Clock.fixed(Instant.parse("2026-10-25T03:00:00Z"), ZoneOffset.UTC), AttachmentSettings.defaults());
        when(reader.locateTask(ACTOR, TASK)).thenReturn(access(ProjectRole.MEMBER));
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
                "stage(tx=false)", "commit(tx=false)", "begin", "requireWritable(tx=true)", "insert(tx=true)",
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
        public void delete(String storageKey) {
            transactionManager.events.add("delete(tx=" + transactionManager.active + ")");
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
