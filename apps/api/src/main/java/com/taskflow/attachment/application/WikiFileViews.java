package com.taskflow.attachment.application;

import com.taskflow.attachment.application.AttachmentViews.UploaderView;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 위키 파일의 application 결과 표현 — wiki 가 받는다(ADR-013 §3.8). 저장 키·경로·SHA-256 은 담지 않는다(응답에 나가지 않는다). 바이트는
 * {@link AttachmentViews.AttachmentContent} 로 연다(같은 응답 헤더 — ADR-008 §3.5).
 */
public final class WikiFileViews {

    private WikiFileViews() {
    }

    /**
     * 계약 {@code WikiFile} — 필드가 1:1 이다.
     *
     * @param previewable 래스터 이미지(PNG·JPEG·GIF·WebP)면 true
     */
    public record WikiFileView(UUID id, UUID pageId, String fileName, String contentType, long sizeBytes,
            boolean previewable, UploaderView uploadedBy, Instant createdAt) {

        public WikiFileView {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(pageId, "pageId");
            Objects.requireNonNull(fileName, "fileName");
            Objects.requireNonNull(contentType, "contentType");
            Objects.requireNonNull(uploadedBy, "uploadedBy");
            Objects.requireNonNull(createdAt, "createdAt");
        }

        @Override
        public String toString() {
            return "WikiFileView[id=" + id + ", pageId=" + pageId + ", sizeBytes=" + sizeBytes + "]";
        }
    }

    /**
     * 살아 있는(소프트 삭제되지 않은) 위키 파일의 자리 — wiki 가 파일 경로({@code /wiki/files/{fileId}…})의 권한(구성원·살아 있는 페이지·올린 사람)을
     * 판정할 때 쓴다.
     */
    public record WikiFileLocation(UUID fileId, UUID workspaceId, UUID pageId, UUID uploadedBy) {

        public WikiFileLocation {
            Objects.requireNonNull(fileId, "fileId");
            Objects.requireNonNull(workspaceId, "workspaceId");
            Objects.requireNonNull(pageId, "pageId");
            Objects.requireNonNull(uploadedBy, "uploadedBy");
        }
    }
}
