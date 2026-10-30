package com.taskflow.task.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;

/**
 * task 의 도메인 예외 — 오류 코드는 계약 {@code ErrorCode} 표, {@code detail} 은 고정 문장이다(요청 값·내부 정보를 넣지 않는다).
 * 404 는 "Task 가 없음"과 "소속 프로젝트를 읽을 수 없음"을 같은 본문으로 답한다(존재를 숨김 — D-010, 존재 오라클 없음).
 */
final class TaskErrors {

    private TaskErrors() {
    }

    static DomainException notFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Task was not found.");
    }

    static DomainException archived() {
        return new DomainException(ErrorCode.TASK_ARCHIVED, ErrorCode.TASK_ARCHIVED.defaultDetail());
    }

    static DomainException versionConflict(long currentVersion) {
        return DomainException.versionConflict("The task was modified by another request.", currentVersion);
    }

    static DomainException invalidParent() {
        return new DomainException(ErrorCode.INVALID_PARENT_TASK, ErrorCode.INVALID_PARENT_TASK.defaultDetail());
    }

    static DomainException parentArchived() {
        return new DomainException(ErrorCode.PARENT_ARCHIVED, ErrorCode.PARENT_ARCHIVED.defaultDetail());
    }

    static DomainException subtaskLimitExceeded() {
        return new DomainException(ErrorCode.LIMIT_EXCEEDED, "The parent task already has the maximum number of subtasks.");
    }

    static DomainException assigneeNotAllowed() {
        return new DomainException(ErrorCode.ASSIGNEE_NOT_ALLOWED, ErrorCode.ASSIGNEE_NOT_ALLOWED.defaultDetail());
    }

    static DomainException participantNotAllowed() {
        return new DomainException(ErrorCode.PARTICIPANT_NOT_ALLOWED, ErrorCode.PARTICIPANT_NOT_ALLOWED.defaultDetail());
    }
}
