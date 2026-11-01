package com.taskflow.attachment.application.port;

import com.taskflow.attachment.domain.ByteSource;
import java.io.IOException;
import java.io.InputStream;

/**
 * 첨부 바이너리 저장소 — 파일 경계 포트(D-025·D-029, ADR-008 §3.1). 개발·MVP 는 로컬 파일 시스템 어댑터
 * ({@code attachment.infrastructure.storage.LocalFileStorage}, 루트 {@code TASKFLOW_STORAGE_DIR} — 웹 루트 밖). 키는 서버가 만든
 * {@code StorageKeys} 형식뿐이고 사용자 파일명은 경로에 쓰지 않는다.
 *
 * <p>업로드 순서(D-073 — 파일 I/O 는 DB 트랜잭션 밖): {@link #stage}(저장소 안 임시 파일에 복사 + SHA-256) → 형식 판별(임시 파일을
 * 위치 지정으로 읽는다) → {@link #commit}(같은 파일 시스템 안 원자적 이동) → 메타데이터 트랜잭션. 트랜잭션이 실패하면 호출자가
 * {@link #delete} 로 옮긴 파일을 지우고, 어느 경우든 {@link StagedFile#close} 가 남은 임시 파일을 지운다.
 *
 * <p>삭제(D-078): 첨부의 소프트 삭제가 <b>커밋된 뒤</b> 호출자가 {@link #delete} 로 그 파일을 지운다(롤백되면 부르지 않는다).
 */
public interface FileStorage {

    /**
     * 내용을 저장소의 임시 영역에 복사한다 — 파일 전체를 메모리에 올리지 않는다(스트리밍, NFR-125). 최대 {@code maxBytes + 1} 바이트까지만
     * 읽는다: 더 길면 {@link StagedFile#size()} 가 {@code maxBytes + 1} 이고(나머지는 읽지 않는다) 호출자가 413 으로 거부한다.
     */
    StagedFile stage(InputStream content, long maxBytes) throws IOException;

    /** 임시 파일을 {@code storageKey} 위치로 원자적으로 옮긴다. 키 위치에 이미 파일이 있으면 실패한다(덮어쓰지 않는다). */
    void commit(StagedFile staged, String storageKey) throws IOException;

    /** 키의 파일을 지운다 — 없으면 아무것도 하지 않는다(같은 키로 두 번 불러도 된다). */
    void delete(String storageKey) throws IOException;

    /** 키의 파일을 읽는다(호출자가 스트림을 닫는다). 없으면 {@link java.nio.file.NoSuchFileException}. */
    StoredFile open(String storageKey) throws IOException;

    /**
     * 저장소 안의 임시 파일 — 크기·SHA-256 을 알고, 형식 판별이 위치를 지정해 읽는다. {@link #close()} 는 아직 옮기지 않았으면 지운다
     * (옮긴 뒤에는 아무것도 하지 않는다 — try-with-resources 로 항상 닫는다).
     */
    interface StagedFile extends ByteSource, AutoCloseable {

        /** 내용의 SHA-256(32바이트) — 길이가 상한을 넘었으면 읽은 앞부분의 값이라 쓰지 않는다. */
        byte[] sha256();

        @Override
        void close();
    }

    /** 저장된 파일 읽기 — 실제 크기와 스트림. */
    record StoredFile(InputStream content, long size) {
    }
}
