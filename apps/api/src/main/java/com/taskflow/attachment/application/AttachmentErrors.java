package com.taskflow.attachment.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import java.util.List;

/**
 * attachment 의 도메인 예외 — 코드는 계약 {@code ErrorCode} 표, {@code detail} 은 고정 문장(요청 값·파일명·내부 정보를 넣지 않는다).
 * 404 는 경로 리소스마다 한 본문이다: 첨부 ID 경로({@code /attachments/{id}…})는 "없음·삭제됨·읽을 수 없음"이 같은 본문, Task ID 경로
 * ({@code /tasks/{id}/attachments})는 "없음·읽을 수 없음"이 같은 본문(존재·삭제 여부를 숨김 — D-010, TS-10).
 */
final class AttachmentErrors {

    private AttachmentErrors() {
    }

    /** 첨부가 없음·삭제됨·소속 프로젝트를 읽을 수 없음 — 셋이 같은 본문. */
    static DomainException attachmentNotFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Attachment was not found.");
    }

    /** Task 가 없음·소속 프로젝트를 읽을 수 없음 — 같은 본문(task 의 다른 오퍼레이션과 같은 문장). */
    static DomainException taskNotFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Task was not found.");
    }

    static DomainException accessDenied() {
        return new DomainException(ErrorCode.ACCESS_DENIED, ErrorCode.ACCESS_DENIED.defaultDetail());
    }

    /** 0바이트 파일 — 400 ({@code file}, {@code REQUIRED}), D-048 A-20. */
    static DomainException emptyFile() {
        return validation(FieldErrorCode.REQUIRED, "The file must not be empty.");
    }

    /** 정규화 후 빈 파일명 — 400 ({@code file}, {@code INVALID_VALUE}). */
    static DomainException emptyFileName() {
        return validation(FieldErrorCode.INVALID_VALUE, "The file name is empty after normalization.");
    }

    /** 파일 상한 초과 — 413(컨테이너가 먼저 막지만 실제로 읽은 길이로 다시 본다). */
    static DomainException tooLarge() {
        return new DomainException(ErrorCode.PAYLOAD_TOO_LARGE, ErrorCode.PAYLOAD_TOO_LARGE.defaultDetail());
    }

    /** 형식 이중 검사 위반 — 415(어느 검사에 걸렸는지 알리지 않는다). */
    static DomainException fileTypeNotAllowed() {
        return new DomainException(ErrorCode.FILE_TYPE_NOT_ALLOWED, ErrorCode.FILE_TYPE_NOT_ALLOWED.defaultDetail());
    }

    static DomainException previewNotSupported() {
        return new DomainException(ErrorCode.PREVIEW_NOT_SUPPORTED, ErrorCode.PREVIEW_NOT_SUPPORTED.defaultDetail());
    }

    static DomainException taskLimitExceeded() {
        return new DomainException(ErrorCode.LIMIT_EXCEEDED, "The task already has the maximum number of attachments.");
    }

    /** 워크스페이스 첨부 용량 초과(D-092 — 삭제되지 않은 첨부 바이트 합 + 이 파일 > 설정 용량). 합계·용량 값은 알리지 않는다. */
    static DomainException workspaceQuotaExceeded() {
        return new DomainException(ErrorCode.LIMIT_EXCEEDED,
                "The workspace has reached its attachment storage limit.");
    }

    /** 위키 파일이 없음·삭제됨·읽을 수 없음(비구성원·휴지통 페이지) — 같은 본문(파일 경로 {@code /wiki/files/{id}…}). */
    static DomainException wikiFileNotFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Wiki file was not found.");
    }

    /** 페이지의 살아 있는 위키 파일 100(FR-355). */
    static DomainException wikiPageLimitExceeded() {
        return new DomainException(ErrorCode.LIMIT_EXCEEDED, "The wiki page already has the maximum number of files.");
    }

    static DomainException commentLimitExceeded() {
        return new DomainException(ErrorCode.LIMIT_EXCEEDED, "The comment already has the maximum number of attachments.");
    }

    private static DomainException validation(FieldErrorCode code, String message) {
        return new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(),
                List.of(new FieldViolation(AttachmentUploadForm.FILE_PART, code, message)));
    }
}
