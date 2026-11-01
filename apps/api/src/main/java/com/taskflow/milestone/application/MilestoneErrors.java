package com.taskflow.milestone.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;

/**
 * milestone 의 도메인 예외 — 오류 코드는 계약 {@code ErrorCode} 표, {@code detail} 은 고정 문장이다(요청 값·이름·내부 정보를 넣지
 * 않는다). 경로에 프로젝트가 없는 {@code /milestones/{milestoneId}…} 의 404 는 "마일스톤이 없음"·"마일스톤의 프로젝트를 읽을 수 없음"·
 * "UUID 형식이 아님"을 같은 본문으로 답한다(존재를 숨김 — D-010, 형식 오류의 404 는 공통 처리기).
 */
final class MilestoneErrors {

    private MilestoneErrors() {
    }

    static DomainException notFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Milestone was not found.");
    }

    /** 해제할 연결이 없음 — 그 Task 가 이 마일스톤에 연결돼 있지 않다(Task 가 없음·다른 프로젝트·다른 마일스톤을 구분하지 않는다). */
    static DomainException linkNotFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "The task is not linked to the milestone.");
    }

    /** 409 — 보관된 마일스톤 자신의 수정·새 연결(원칙 ③ — D-048 A-16). 해제는 허용한다. */
    static DomainException archived() {
        return new DomainException(ErrorCode.MILESTONE_ARCHIVED, ErrorCode.MILESTONE_ARCHIVED.defaultDetail());
    }

    static DomainException versionConflict(long currentVersion) {
        return DomainException.versionConflict("The milestone was modified by another request.", currentVersion);
    }

    /** 409 — 그 Task 가 다른 마일스톤에 이미 연결됨(Task 당 1개 — D-023, 자동으로 옮기지 않는다 — D-047). */
    static DomainException taskAlreadyInMilestone() {
        return new DomainException(ErrorCode.TASK_ALREADY_IN_MILESTONE,
                ErrorCode.TASK_ALREADY_IN_MILESTONE.defaultDetail());
    }
}
