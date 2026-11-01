package com.taskflow.milestone.domain;

/**
 * 마일스톤 상태 (D-023, 계약 {@code MilestoneStatus}) — DB {@code ck_milestones__status} 의 허용 코드와 같다
 * ({@code ContractEnumAlignmentTest}). 새 마일스톤은 항상 {@link #OPEN} 으로 시작하고(D-048 A-18), 연결된 Task 가 끝나지 않았어도
 * {@link #COMPLETED} 로 바꿀 수 있다(FR-122).
 */
public enum MilestoneStatus {
    OPEN,
    COMPLETED
}
