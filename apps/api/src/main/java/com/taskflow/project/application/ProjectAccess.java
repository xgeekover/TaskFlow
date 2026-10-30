package com.taskflow.project.application;

import com.taskflow.project.domain.ProjectRole;
import com.taskflow.workspace.domain.WorkspaceType;
import java.util.Objects;
import java.util.UUID;

/**
 * 프로젝트 접근 판정 결과 — {@link ProjectAccessService} 가 돌려준다(project 공개 API, task 모듈 등이 쓴다).
 *
 * @param role         요청한 사용자의 <b>유효</b> 역할 — 명시적 역할 또는 워크스페이스 OWNER·ADMIN 의 암묵적 MANAGER(D-013).
 *                     권한 판정에 쓴다.
 * @param explicitRole 명시적 프로젝트 역할(구성원 행이 없으면 null) — 담당자·참여자 자격은 이것으로 본다(D-019·D-020: 암묵적
 *                     MANAGER 는 담당자가 될 수 없다).
 * @param archived     프로젝트가 보관됐는가 — 보관된 프로젝트는 읽기 전용(하위 쓰기 409 {@code PROJECT_ARCHIVED}, D-018)
 */
public record ProjectAccess(UUID projectId, UUID workspaceId, WorkspaceType workspaceType, String projectName,
        UUID ownerId, ProjectRole role, ProjectRole explicitRole, boolean archived) {

    public ProjectAccess {
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(workspaceType, "workspaceType");
        Objects.requireNonNull(projectName, "projectName");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(role, "role");
    }

    /** 유효 역할이 {@code minimum} 이상인가. */
    public boolean isAtLeast(ProjectRole minimum) {
        return role.isAtLeast(minimum);
    }

    /** PERSONAL 워크스페이스의 프로젝트인가 — 구성원은 소유자 1인뿐이다(FR-031). */
    public boolean personal() {
        return workspaceType == WorkspaceType.PERSONAL;
    }
}
