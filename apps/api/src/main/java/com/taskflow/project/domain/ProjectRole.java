package com.taskflow.project.domain;

/**
 * 프로젝트 역할 (D-013, 계약 {@code ProjectRole}). 순서 VIEWER < MEMBER < MANAGER.
 *
 * <ul>
 *   <li>{@code MANAGER} — 설정·구성원·워크플로·사용자 정의 필드·보관 관리(+ MEMBER 의 모든 것)</li>
 *   <li>{@code MEMBER} — Task 생성·수정·보관/복원, 댓글</li>
 *   <li>{@code VIEWER} — 읽기 + 댓글</li>
 * </ul>
 * 유효 역할(명시적 역할 또는 워크스페이스 OWNER·ADMIN 의 암묵적 MANAGER)은 {@link ProjectPolicies#effectiveRole} 이 정한다.
 */
public enum ProjectRole {
    MANAGER(3),
    MEMBER(2),
    VIEWER(1);

    private final int rank;

    ProjectRole(int rank) {
        this.rank = rank;
    }

    /** 이 역할이 {@code minimum} 이상인가. */
    public boolean isAtLeast(ProjectRole minimum) {
        return rank >= minimum.rank;
    }

    /** 주 담당자가 될 수 있는 <b>명시적</b> 역할인가 — MANAGER·MEMBER 만(D-020, VIEWER 불가). */
    public boolean canBeAssignee() {
        return this != VIEWER;
    }
}
