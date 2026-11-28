package com.taskflow.attachment.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 위키 파일 메타데이터 — {@code wiki_files} 한 행(스키마 명세 §2.36, ADR-013 §3.8 — D-125). 열 규칙은 {@link Attachment} 와 같다(저장 키는
 * 서버 생성 {@link StorageKeys#forAttachment}, 형식은 바이트 판별, 파일명은 정규화된 값). attachment 는 {@code pageId} 가 무엇인지 모른다 — 같은
 * 워크스페이스의 페이지라는 것은 DB 복합 FK {@code (workspace_id, page_id)} 가 강제한다.
 */
public record WikiFile(UUID id, UUID workspaceId, UUID pageId, UUID uploadedBy, String fileName, String storageKey,
        String contentType, long sizeBytes, byte[] sha256, Instant deletedAt, UUID deletedBy, Instant createdAt) {

    public WikiFile {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(pageId, "pageId");
        Objects.requireNonNull(uploadedBy, "uploadedBy");
        Objects.requireNonNull(fileName, "fileName");
        Objects.requireNonNull(storageKey, "storageKey");
        Objects.requireNonNull(contentType, "contentType");
        Objects.requireNonNull(sha256, "sha256");
        Objects.requireNonNull(createdAt, "createdAt");
        if (sizeBytes < 1) {
            throw new IllegalArgumentException("위키 파일 크기는 1바이트 이상: " + sizeBytes);
        }
        if ((deletedAt == null) != (deletedBy == null)) {
            throw new IllegalArgumentException("deletedAt 과 deletedBy 는 함께 있거나 함께 없다");
        }
    }

    /** 래스터 이미지라 미리보기(인라인)할 수 있는가 — 계약 {@code WikiFile.previewable}. */
    public boolean previewable() {
        return FileKind.isPreviewable(contentType);
    }

    /** 파일명·해시는 싣지 않는다(로그로 새지 않게 — ADR-008 §6). */
    @Override
    public String toString() {
        return "WikiFile[id=" + id + ", workspaceId=" + workspaceId + ", pageId=" + pageId + ", sizeBytes=" + sizeBytes
                + ", deleted=" + (deletedAt != null) + "]";
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof WikiFile file && id.equals(file.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }
}
