package com.taskflow.attachment.presentation.rest;

import com.taskflow.attachment.application.AttachmentViews.AttachmentContent;
import com.taskflow.shared.presentation.web.FileContentResponses;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * 미리보기·다운로드 응답 (D-025, ADR-008 §3.5, 계약 {@code previewAttachment}·{@code downloadAttachment} 의 응답 헤더). 헤더 규칙은 위키 파일과
 * 함께 쓰는 {@link FileContentResponses} 한 곳에 있다(카드 W7 — ADR-013 §3.8) — 이 클래스는 첨부의 {@link AttachmentContent} 를 넘길 뿐이다.
 */
final class AttachmentContentResponses {

    static final String NOSNIFF = FileContentResponses.NOSNIFF;
    static final String SANDBOX_POLICY = FileContentResponses.SANDBOX_POLICY;
    static final String NO_STORE = FileContentResponses.NO_STORE;

    private AttachmentContentResponses() {
    }

    static ResponseEntity<InputStreamResource> inline(AttachmentContent content) {
        return FileContentResponses.inline(content.fileName(), content.contentType(), content.sizeBytes(), content.content());
    }

    static ResponseEntity<InputStreamResource> attachment(AttachmentContent content) {
        return FileContentResponses.attachment(content.fileName(), content.contentType(), content.sizeBytes(),
                content.content());
    }

    /** {@code <disposition>; filename*=UTF-8''<RFC 5987 퍼센트 인코딩>}. */
    static String contentDisposition(String disposition, String fileName) {
        return FileContentResponses.contentDisposition(disposition, fileName);
    }

    /** RFC 5987 {@code value-chars}. */
    static String encodeRfc5987(String value) {
        return FileContentResponses.encodeRfc5987(value);
    }

    /** 저장한 형식 — 텍스트는 {@code ; charset=utf-8}. */
    static MediaType mediaType(String contentType) {
        return FileContentResponses.mediaType(contentType);
    }
}
