package com.taskflow.project.domain;

/**
 * 프로젝트 진행 상태 (D-040, 계약 {@code ProjectStatus}). 표시·필터용이며 보관({@code archivedAt})·읽기 전용 여부와 별개다.
 * 정렬 순서는 선언 순서다(계약 — {@code sort=status}).
 */
public enum ProjectStatus {
    PLANNED,
    ACTIVE,
    ON_HOLD,
    COMPLETED,
    CANCELLED;

    /** 생성 요청에서 생략하면(계약 {@code CreateProjectRequest.status}). */
    public static final ProjectStatus DEFAULT = ACTIVE;
}
