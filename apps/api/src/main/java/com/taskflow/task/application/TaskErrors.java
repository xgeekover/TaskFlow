package com.taskflow.task.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import java.util.List;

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

    /**
     * {@code moveTask} 의 {@code afterTaskId} 가 대상 부모의 보관되지 않은 자식이 아니다 — 없는·다른 프로젝트 ID(소속 사전 판정, 무작위
     * UUID 와 같은 본문)·다른 부모의 자식·보관됨·옮기는 Task 자신(D-131 — README §17.3 E-3). 위치 {@code afterTaskId}.
     */
    static DomainException invalidAfterTask() {
        return new DomainException(ErrorCode.INVALID_PARENT_TASK, ErrorCode.INVALID_PARENT_TASK.defaultDetail(),
                List.of(new FieldViolation("afterTaskId", FieldErrorCode.INVALID_VALUE,
                        "afterTaskId must be an active child of the target parent.")));
    }

    static DomainException parentArchived() {
        return new DomainException(ErrorCode.PARENT_ARCHIVED, ErrorCode.PARENT_ARCHIVED.defaultDetail());
    }

    static DomainException subtaskLimitExceeded() {
        return new DomainException(ErrorCode.LIMIT_EXCEEDED, "The parent task already has the maximum number of subtasks.");
    }

    /** 새 뿌리의 보관되지 않은 자손 1,999(D-128 — {@code TaskPolicies.MAX_ACTIVE_DESCENDANTS})를 넘는 생성·부모 변경. */
    static DomainException descendantLimitExceeded() {
        return new DomainException(ErrorCode.LIMIT_EXCEEDED,
                "The task tree already has the maximum number of active descendants.");
    }

    /**
     * 요약 Task(보관되지 않은 자식이 있음)에 {@code startDate}·{@code dueDate} 를 보낸 수정·일정 변경 — 요약 날짜는 자식에서 파생되는 읽기
     * 전용 값이다(D-129·D-131). 필드가 본문에 있으면 값이 지금과 같아도 거부한다.
     */
    static DomainException scheduleDerived() {
        return new DomainException(ErrorCode.SCHEDULE_DERIVED, ErrorCode.SCHEDULE_DERIVED.defaultDetail());
    }

    static DomainException assigneeNotAllowed() {
        return new DomainException(ErrorCode.ASSIGNEE_NOT_ALLOWED, ErrorCode.ASSIGNEE_NOT_ALLOWED.defaultDetail());
    }

    static DomainException participantNotAllowed() {
        return new DomainException(ErrorCode.PARTICIPANT_NOT_ALLOWED, ErrorCode.PARTICIPANT_NOT_ALLOWED.defaultDetail());
    }

    /** 의존성의 선행 Task 가 이 프로젝트에 없다 — 없는 ID 와 다른 프로젝트·워크스페이스의 Task 를 같은 본문으로(존재 은닉, AC-108). */
    static DomainException notInProject() {
        return new DomainException(ErrorCode.TASK_NOT_IN_PROJECT, ErrorCode.TASK_NOT_IN_PROJECT.defaultDetail());
    }

    /** 같은 쌍 — 저장소의 UNIQUE 최후 방어선과 같은 본문. */
    static DomainException dependencyAlreadyExists() {
        return new DomainException(ErrorCode.DEPENDENCY_ALREADY_EXISTS, ErrorCode.DEPENDENCY_ALREADY_EXISTS.defaultDetail());
    }

    /** 자기 참조·순환(자기 참조는 요청만으로 판정되지만 422 — 승인된 예외 E-3, D-049). */
    static DomainException dependencyCycle() {
        return new DomainException(ErrorCode.DEPENDENCY_CYCLE, ErrorCode.DEPENDENCY_CYCLE.defaultDetail());
    }

    static DomainException dependencyLimitExceeded() {
        return new DomainException(ErrorCode.LIMIT_EXCEEDED, "The task already has the maximum number of dependencies.");
    }

    /** 의존성이 없거나 경로 Task 의 것이 아니다 — 다른 Task·다른 프로젝트의 의존성 ID 도 없는 ID 와 같은 본문(IDOR 은닉). */
    static DomainException dependencyNotFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Task dependency was not found.");
    }
}
