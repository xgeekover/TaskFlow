package com.taskflow.attachment.application;

import java.io.InputStream;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * attachment 의 application 결과 표현 — 다른 모듈(collaboration 의 {@code Comment.attachments})도 이것을 받는다. {@link AttachmentView}
 * 는 계약 {@code Attachment} 와 필드가 1:1 이다(이름·nullable 그대로 — 응답 DTO 로 옮기기만 하면 된다). 저장 키·경로·SHA-256 은 담지
 * 않는다(응답에 나가지 않는다 — TS-10).
 */
public final class AttachmentViews {

    private AttachmentViews() {
    }

    /**
     * 계약 {@code Attachment}.
     *
     * @param commentId   댓글 첨부면 그 댓글, Task 첨부면 null
     * @param previewable 래스터 이미지(PNG·JPEG·GIF·WebP)면 true
     */
    public record AttachmentView(UUID id, UUID taskId, UUID commentId, String fileName, String contentType,
            long sizeBytes, boolean previewable, UploaderView uploadedBy, Instant createdAt) {

        public AttachmentView {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(taskId, "taskId");
            Objects.requireNonNull(fileName, "fileName");
            Objects.requireNonNull(contentType, "contentType");
            Objects.requireNonNull(uploadedBy, "uploadedBy");
            Objects.requireNonNull(createdAt, "createdAt");
        }
    }

    /** 계약 {@code UserSummary} — 이메일은 넣지 않는다. */
    public record UploaderView(UUID id, String displayName) {

        public UploaderView {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(displayName, "displayName");
        }
    }

    /**
     * 계약 {@code AttachmentLimits} — 유효 첨부 한도(D-148, 바이트).
     *
     * @param maxFileSizeBytes       유효 파일 하나의 상한(프로젝트 조회는 Task·댓글 첨부 값, 워크스페이스 조회는 위키 파일 값)
     * @param quotaBytes             유효 워크스페이스 첨부 용량
     * @param usedBytes              그 워크스페이스의 삭제되지 않은 Task·댓글 첨부와 위키 파일 바이트 합(보관된 프로젝트 포함)
     * @param serverMaxFileSizeBytes 서버의 파일 상한
     * @param serverQuotaBytes       서버의 워크스페이스 첨부 용량
     */
    public record AttachmentLimitsView(long maxFileSizeBytes, long quotaBytes, long usedBytes, long serverMaxFileSizeBytes,
            long serverQuotaBytes) {
    }

    /**
     * 미리보기·다운로드할 바이트 — 권한 판정을 통과한 뒤에만 열린다. 스트림은 받는 쪽(presentation 의 응답 쓰기)이 닫는다.
     *
     * @param contentType 저장한 판별 형식(매개변수 없음)
     * @param sizeBytes   저장소의 실제 크기(메타데이터와 같음을 확인했다)
     */
    public record AttachmentContent(UUID attachmentId, String fileName, String contentType, long sizeBytes,
            InputStream content) {

        public AttachmentContent {
            Objects.requireNonNull(attachmentId, "attachmentId");
            Objects.requireNonNull(fileName, "fileName");
            Objects.requireNonNull(contentType, "contentType");
            Objects.requireNonNull(content, "content");
        }
    }
}
