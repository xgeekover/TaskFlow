package com.taskflow.customfield.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import java.util.List;

/**
 * customfield 의 도메인 예외 — 코드는 계약 {@code ErrorCode} 표, {@code detail} 은 고정 문장이다(요청 값·다른 프로젝트 필드의
 * 키·이름을 넣지 않는다). 404 는 "없음"과 "소속 프로젝트를 읽을 수 없음"을 같은 본문으로 답한다(존재 은닉 — D-010).
 */
final class CustomFieldErrors {

    private CustomFieldErrors() {
    }

    static DomainException fieldNotFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Custom field was not found.");
    }

    static DomainException optionNotFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Custom field option was not found.");
    }

    /** 409 — 보관된 필드 자신 또는 그것이 담은 옵션의 수정(D-049, 원칙 ③). */
    static DomainException fieldArchived() {
        return new DomainException(ErrorCode.CUSTOM_FIELD_ARCHIVED, ErrorCode.CUSTOM_FIELD_ARCHIVED.defaultDetail());
    }

    static DomainException keyDuplicate() {
        return new DomainException(ErrorCode.CUSTOM_FIELD_KEY_DUPLICATE,
                ErrorCode.CUSTOM_FIELD_KEY_DUPLICATE.defaultDetail(),
                List.of(new FieldViolation("fieldKey", FieldErrorCode.DUPLICATE,
                        "The field key is already used in this project (including archived fields).")));
    }

    static DomainException fieldLimitExceeded() {
        return new DomainException(ErrorCode.LIMIT_EXCEEDED,
                "The project already has the maximum number of active custom fields.");
    }

    static DomainException optionLimitExceeded() {
        return new DomainException(ErrorCode.LIMIT_EXCEEDED,
                "The custom field already has the maximum number of active options.");
    }

    /** 422 — 저장된(불변) 유형과 맞지 않는 설정·옵션 조작(D-048 A-16 ②). */
    static DomainException typeMismatch(List<FieldViolation> violations) {
        return new DomainException(ErrorCode.CUSTOM_FIELD_TYPE_MISMATCH,
                ErrorCode.CUSTOM_FIELD_TYPE_MISMATCH.defaultDetail(), violations);
    }

    static DomainException fieldVersionConflict(long currentVersion) {
        return DomainException.versionConflict("The custom field was modified by another request.", currentVersion);
    }

    static DomainException optionVersionConflict(long currentVersion) {
        return DomainException.versionConflict("The custom field option was modified by another request.",
                currentVersion);
    }

    /** 400 — 요청 본문 안의 조합 오류(필드 생성의 유형·설정·옵션 — D-048 A-16 ①). */
    static DomainException invalidRequest(List<FieldViolation> violations) {
        return new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(),
                violations);
    }
}
