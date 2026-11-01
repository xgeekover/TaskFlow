package com.taskflow.attachment.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 첨부 메타데이터 한 행 (D-025, 스키마 명세 §2.33) — 바이너리는 {@code storageKey} 로 저장소에 따로 있다. 불변이고 소프트 삭제만 한다
 * ({@code version} 없음 — ADR-011 §3.1).
 *
 * <p>불변식(DB CHECK 와 같다 — 앱이 먼저 지킨다): {@code sizeBytes ≥ 1}(빈 파일 거부 — D-048 A-20), {@code deletedAt}·{@code deletedBy}
 * 는 함께, 저장 키는 {@link StorageKeys} 형식, {@code sha256} 은 32바이트. {@code commentId} 가 있으면 같은 Task 의 댓글이다(복합 FK —
 * D-025).
 *
 * @param fileName    정규화한 표시·다운로드 이름({@link AttachmentFileNames}) — 저장 키와 무관
 * @param contentType 바이트로 판별한 MIME(소문자·매개변수 없음 — {@link FileTypePolicy})
 * @param sha256      내용의 SHA-256(32바이트) — 무결성 확인·향후 중복 판별용, 응답에 나가지 않는다
 */
public record Attachment(UUID id, UUID taskId, UUID commentId, UUID uploadedBy, String fileName, String storageKey,
        String contentType, long sizeBytes, byte[] sha256, Instant deletedAt, UUID deletedBy, Instant createdAt) {

    public Attachment {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(uploadedBy, "uploadedBy");
        Objects.requireNonNull(fileName, "fileName");
        Objects.requireNonNull(contentType, "contentType");
        Objects.requireNonNull(createdAt, "createdAt");
        if (fileName.isBlank()) {
            throw new IllegalArgumentException("fileName 은 비어 있지 않다 (ck_attachments__file_name_not_blank)");
        }
        if (!StorageKeys.isValid(storageKey)) {
            throw new IllegalArgumentException("저장 키 형식 (ck_attachments__storage_key_format)");
        }
        if (sizeBytes < 1) {
            throw new IllegalArgumentException("sizeBytes ≥ 1 (ck_attachments__size_positive)");
        }
        if (sha256 == null || sha256.length != 32) {
            throw new IllegalArgumentException("sha256 은 32바이트");
        }
        if ((deletedAt == null) != (deletedBy == null)) {
            throw new IllegalArgumentException("deletedAt·deletedBy 는 함께 (ck_attachments__deleted_pair)");
        }
        sha256 = sha256.clone();
    }

    @Override
    public byte[] sha256() {
        return sha256.clone();
    }

    public boolean deleted() {
        return deletedAt != null;
    }

    /** 래스터 이미지라 미리보기(인라인)할 수 있는가 — 계약 {@code Attachment.previewable}. */
    public boolean previewable() {
        return FileKind.isPreviewable(contentType);
    }
}
