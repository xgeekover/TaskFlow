package com.taskflow.attachment.presentation.rest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.taskflow.attachment.application.AttachmentViews.AttachmentLimitsView;
import com.taskflow.attachment.application.AttachmentViews.AttachmentView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** attachment 응답 표현 — 계약 스키마의 필드는 항상 존재한다(값이 없으면 null — D-028). 저장 키·경로·SHA-256 은 없다(TS-10). */
final class AttachmentResponses {

    private AttachmentResponses() {
    }

    /** 계약 {@code UserSummary} — 이메일 없음. */
    @JsonPropertyOrder({"id", "displayName"})
    record UserSummaryResponse(UUID id, String displayName) {
    }

    /** 계약 {@code Attachment}. */
    @JsonPropertyOrder({"id", "taskId", "commentId", "fileName", "contentType", "sizeBytes", "previewable", "uploadedBy",
            "createdAt"})
    record AttachmentResponse(UUID id, UUID taskId, UUID commentId, String fileName, String contentType,
            long sizeBytes, boolean previewable, UserSummaryResponse uploadedBy, Instant createdAt) {

        static AttachmentResponse from(AttachmentView view) {
            return new AttachmentResponse(view.id(), view.taskId(), view.commentId(), view.fileName(),
                    view.contentType(), view.sizeBytes(), view.previewable(),
                    new UserSummaryResponse(view.uploadedBy().id(), view.uploadedBy().displayName()), view.createdAt());
        }
    }

    /** 계약 {@code AttachmentLimits} — 유효 첨부 한도(D-148). */
    @JsonPropertyOrder({"maxFileSizeBytes", "quotaBytes", "usedBytes", "serverMaxFileSizeBytes", "serverQuotaBytes"})
    record AttachmentLimitsResponse(long maxFileSizeBytes, long quotaBytes, long usedBytes, long serverMaxFileSizeBytes,
            long serverQuotaBytes) {

        static AttachmentLimitsResponse from(AttachmentLimitsView view) {
            return new AttachmentLimitsResponse(view.maxFileSizeBytes(), view.quotaBytes(), view.usedBytes(),
                    view.serverMaxFileSizeBytes(), view.serverQuotaBytes());
        }
    }

    /** 계약 {@code AttachmentList} — 페이지 없이 {@code items}(Task 첨부 100 — 댓글 첨부 포함). */
    record AttachmentListResponse(List<AttachmentResponse> items) {

        static AttachmentListResponse from(List<AttachmentView> views) {
            return new AttachmentListResponse(views.stream().map(AttachmentResponse::from).toList());
        }
    }
}
