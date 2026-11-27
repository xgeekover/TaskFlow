package com.taskflow.wiki.domain;

import com.taskflow.shared.domain.FieldErrorCode;
import java.util.UUID;

/**
 * 본문 값 하나(속성·링크 주소·이미지 주소)의 판정 결과 — {@code violation} 이 null 이면 받는다. 받은 값이 위키 파일 경로
 * ({@code /api/v1/wiki/files/{id}/download|preview})면 {@code fileId} 에 그 ID 가 있다(ADR-013 §3.7 — 파일 참조 판정에 모은다).
 *
 * @param violation 거부 사유(400 {@code VALIDATION_FAILED} 의 필드 코드) 또는 null
 * @param fileId    받은 위키 파일 참조의 ID 또는 null
 */
public record WikiValueCheck(FieldErrorCode violation, UUID fileId) {

    /** 받는다 — 파일 참조 아님. */
    public static final WikiValueCheck ACCEPTED = new WikiValueCheck(null, null);

    public WikiValueCheck {
        if (violation != null && fileId != null) {
            throw new IllegalArgumentException("a rejected value carries no file id");
        }
    }

    public static WikiValueCheck rejected(FieldErrorCode violation) {
        return new WikiValueCheck(violation, null);
    }

    public static WikiValueCheck fileReference(UUID fileId) {
        return new WikiValueCheck(null, fileId);
    }

    public boolean accepted() {
        return violation == null;
    }
}
