package com.taskflow.collaboration.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;

/**
 * collaboration 의 도메인 예외 — 오류 코드는 계약 {@code ErrorCode} 표, {@code detail} 은 고정 문장이다(요청 값·본문·내부 정보를 넣지
 * 않는다). 404 는 존재를 숨긴다(D-010): {@code /tasks/{taskId}/comments} 는 "Task 없음"·"Task 의 프로젝트를 읽을 수 없음"을,
 * 경로에 프로젝트가 없는 {@code /comments/{commentId}} 는 "댓글 없음"·"댓글의 프로젝트를 읽을 수 없음"을 같은 본문으로 답한다(UUID 형식이
 * 아닌 경로의 404 는 공통 처리기 — 같은 problem).
 */
final class CommentErrors {

    private CommentErrors() {
    }

    /** {@code /tasks/{taskId}/comments} — task 모듈의 {@code /tasks/{taskId}} 404 와 같은 문장. */
    static DomainException taskNotFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Task was not found.");
    }

    /** {@code /comments/{commentId}} — 없음과 읽을 수 없음을 구분하지 않는다. */
    static DomainException notFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Comment was not found.");
    }

    /** 403 — 읽을 수 있지만 이 댓글을 고치거나(작성자만) 지울(작성자 또는 MANAGER) 권한이 없다(D-013). */
    static DomainException accessDenied() {
        return new DomainException(ErrorCode.ACCESS_DENIED, ErrorCode.ACCESS_DENIED.defaultDetail());
    }

    /** 409 — 보관된 Task 의 댓글 쓰기(D-018, FR-206). */
    static DomainException taskArchived() {
        return new DomainException(ErrorCode.TASK_ARCHIVED, ErrorCode.TASK_ARCHIVED.defaultDetail());
    }

    static DomainException versionConflict(long currentVersion) {
        return DomainException.versionConflict("The comment was modified by another request.", currentVersion);
    }
}
