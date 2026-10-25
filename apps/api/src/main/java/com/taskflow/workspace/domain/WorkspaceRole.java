package com.taskflow.workspace.domain;

/**
 * 워크스페이스 역할 (D-013, 계약 {@code WorkspaceRole}). 순서 MEMBER < ADMIN < OWNER. {@code OWNER}·{@code ADMIN} 은 그
 * 워크스페이스 모든 프로젝트에서 암묵적 MANAGER 다(Phase 3 의 프로젝트 접근 판정이 쓴다).
 */
public enum WorkspaceRole {
    OWNER(3),
    ADMIN(2),
    MEMBER(1);

    private final int rank;

    WorkspaceRole(int rank) {
        this.rank = rank;
    }

    /** 이 역할이 {@code minimum} 이상인가. */
    public boolean isAtLeast(WorkspaceRole minimum) {
        return rank >= minimum.rank;
    }
}
