package com.taskflow.workflow.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;

/**
 * workflow 의 도메인 예외 — 오류 코드는 계약 {@code ErrorCode} 표, {@code detail} 은 고정 문장이다(요청 값·내부 정보를 넣지 않는다).
 * 경로에 프로젝트가 없는 {@code /workflow-statuses/{statusId}} 의 404 는 "상태가 없음"과 "상태의 프로젝트를 읽을 수 없음"을 같은 본문으로
 * 답한다(존재를 숨김 — D-010).
 */
final class WorkflowErrors {

    private WorkflowErrors() {
    }

    static DomainException statusNotFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Workflow status was not found.");
    }

    static DomainException statusArchived() {
        return new DomainException(ErrorCode.STATUS_ARCHIVED, ErrorCode.STATUS_ARCHIVED.defaultDetail());
    }

    static DomainException statusVersionConflict(long currentVersion) {
        return DomainException.versionConflict("The workflow status was modified by another request.", currentVersion);
    }

    static DomainException transitionsVersionConflict(long currentVersion) {
        return DomainException.versionConflict("The workflow transitions were modified by another request.",
                currentVersion);
    }

    static DomainException projectArchived() {
        return new DomainException(ErrorCode.PROJECT_ARCHIVED, ErrorCode.PROJECT_ARCHIVED.defaultDetail());
    }

    /** 없음·다른 프로젝트·보관됨을 구분하지 않는다(D-015·D-019, 원칙 ④ — 존재를 드러내지 않는다). */
    static DomainException invalidStatus() {
        return new DomainException(ErrorCode.INVALID_STATUS, ErrorCode.INVALID_STATUS.defaultDetail());
    }

    static DomainException replacementRequired() {
        return new DomainException(ErrorCode.STATUS_REPLACEMENT_REQUIRED,
                ErrorCode.STATUS_REPLACEMENT_REQUIRED.defaultDetail());
    }

    static DomainException transitionNotAllowed() {
        return new DomainException(ErrorCode.TRANSITION_NOT_ALLOWED, ErrorCode.TRANSITION_NOT_ALLOWED.defaultDetail());
    }
}
