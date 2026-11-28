package com.taskflow.attachment.application;

import com.taskflow.attachment.application.port.FileStorage;
import com.taskflow.attachment.application.port.FileStorage.StagedFile;
import com.taskflow.attachment.domain.AttachmentFileNames;
import com.taskflow.attachment.domain.FileKind;
import com.taskflow.attachment.domain.FileKindDetector;
import com.taskflow.attachment.domain.FileTypePolicy;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 파일 단계 공통 — Task·댓글 첨부({@link AttachmentService})와 위키 파일({@link WikiFileService})이 <b>같은 코드로</b> 지나는 본문 판정·실패 정리·
 * 커밋 뒤 삭제(ADR-008 §3.3·D-073·D-078, ADR-013 §3.8 "파일 규칙은 모두 attachment 에 남는다"). 빈이 아니다 — 각 서비스가 자기 저장소·설정으로
 * 만든다. 파일 내용·파일명은 로그에 남기지 않는다(ID·키만 — ADR-008 §6).
 */
final class AttachmentFiles {

    private static final Logger log = LoggerFactory.getLogger(AttachmentFiles.class);

    private final FileStorage storage;
    private final long maxFileSizeBytes;
    private final FileTypePolicy typePolicy;

    AttachmentFiles(FileStorage storage, AttachmentSettings settings) {
        this.storage = Objects.requireNonNull(storage, "storage");
        this.maxFileSizeBytes = settings.maxFileSizeBytes();
        this.typePolicy = new FileTypePolicy(settings.deniedExtensions());
    }

    /** 본문 판정(413·400·415)을 통과한 임시 파일 — 닫으면(옮기지 않았으면) 지운다. */
    record Prepared(StagedFile staged, String fileName, String contentType) implements AutoCloseable {

        @Override
        public void close() {
            staged.close();
        }
    }

    /** 지울 파일 — 파일 ID 와 저장 키만 들고 간다(파일명은 콜백·로그 어디에도 없다 — ADR-008 §6). */
    record StoredFileRef(UUID fileId, String storageKey) {
    }

    /**
     * 본문 판정 — 크기 413 → 빈 파일 400 → 파일명 400 → (임시 파일로 복사) → 실제 길이 재확인 413·400 → 형식 이중 검사 415. 통과하면
     * 임시 파일을 돌려준다(호출자가 닫는다). 실패하면 임시 파일을 지우고 던진다.
     */
    Prepared prepare(UploadedFile file) {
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

    /** 임시 파일을 서버가 만든 키로 옮긴다(트랜잭션 밖 — 같은 파일 시스템의 rename). 메타데이터 행은 아직 없다. */
    void commit(Prepared prepared, String storageKey) {
        try {
            storage.commit(prepared.staged(), storageKey);
        } catch (IOException e) {
            throw new UncheckedIOException("업로드 파일을 저장 위치로 옮기지 못했다", e); // 메타데이터 행은 없다
        }
    }

    /** 업로드 트랜잭션이 실패했다 — 옮긴 파일을 지운다(지우지 못하면 키만 남기고 원래 실패를 그대로 던지게 둔다). */
    void discard(String storageKey, UUID fileId) {
        try {
            storage.delete(storageKey);
        } catch (IOException | RuntimeException e) {
            log.error("Failed to remove the stored file {} (key {}) after a failed upload", fileId, storageKey, e);
        }
    }

    /**
     * 업로드는 트랜잭션 밖에서만 — 바깥 트랜잭션 안에서 부르면 큰 파일 동안 커넥션을 쥐고(overview §7.1), 바깥이 나중에 롤백해도 옮긴 파일을
     * 지울 수 없다(실패 정리는 자기 트랜잭션의 실패만 안다 — D-073). 그런 호출은 설계 결함이라 바로 실패시킨다.
     */
    static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("첨부 업로드는 트랜잭션 밖에서 부른다(파일 I/O — D-073)");
        }
    }

    /**
     * 이 트랜잭션이 소프트 삭제·삭제한 행들의 파일을 <b>커밋된 뒤</b> 지우도록 지금 트랜잭션에 완료 콜백을 건다(D-078). 트랜잭션 동기화가 없으면
     * 지우지 않고 실패한다 — 바로 지우면 뒤의 롤백이 파일을 되살릴 수 없다.
     */
    void deleteAfterCommit(List<StoredFileRef> files) {
        if (files.isEmpty()) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("지운 파일은 그 삭제 트랜잭션이 커밋된 뒤에만 지운다 — 트랜잭션 동기화가 없다");
        }
        TransactionSynchronizationManager.registerSynchronization(new DeleteFilesAfterCommit(files));
    }

    /**
     * 커밋 뒤 파일 삭제 — {@code afterCommit} 은 커밋이 성공했을 때만 불린다(롤백·결과 불명이면 불리지 않는다). 여기서 나는 예외는 잡는다:
     * Spring 은 {@code afterCommit} 의 예외를 호출자에게 그대로 던지므로(트랜잭션은 이미 커밋됐는데 응답이 500 이 된다) 파일 삭제 실패가
     * 응답을 바꾸지 않게 하고, 한 파일의 실패가 나머지 파일을 막지 않게 한다. DB 는 쓰지 않는다. 남은 파일은 고아 정리(P8-T22)가 맡는다.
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
                    log.warn("Failed to remove the stored file {} (key {}) after commit — it stays until the orphan"
                            + " cleanup (P2)", file.fileId(), file.storageKey(), e);
                }
            }
        }
    }
}
