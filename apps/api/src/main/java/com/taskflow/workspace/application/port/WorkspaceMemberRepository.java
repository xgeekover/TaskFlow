package com.taskflow.workspace.application.port;

import com.taskflow.shared.application.PageResult;
import com.taskflow.workspace.application.WorkspaceViews.MemberPageQuery;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceMemberView;
import com.taskflow.workspace.domain.WorkspaceMember;
import com.taskflow.workspace.domain.WorkspaceRole;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** {@code workspace_members} 영속성 포트. */
public interface WorkspaceMemberRepository {

    /** @throws com.taskflow.shared.domain.DomainException 409 {@code MEMBER_ALREADY_EXISTS} — 기본 키 위반(경쟁) */
    void insert(WorkspaceMember member);

    Optional<WorkspaceMember> find(UUID workspaceId, UUID userId);

    int countMembers(UUID workspaceId);

    int countOwners(UUID workspaceId);

    /** 그 사용자가 속한 워크스페이스 수(PERSONAL 포함). */
    int countWorkspacesOf(UUID userId);

    Set<UUID> workspaceIdsOf(UUID userId);

    /** 역할을 {@code version} 조건으로 바꾸고 version 을 1 올린다. 0행이면 false. */
    boolean updateRole(UUID workspaceId, UUID userId, WorkspaceRole role, long expectedVersion, Instant updatedAt);

    /** 멤버십을 지운다. 지웠으면 true. 참조하는 행(프로젝트·팀 구성원, 프로젝트 소유자)이 남아 있으면 FK 가 막는다(최후 방어선). */
    boolean delete(UUID workspaceId, UUID userId);

    /** 구성원 표현(이메일·표시 이름 포함 — 하위 모듈 identity 의 {@code users} 를 읽기 전용으로 조인, overview §3.4 R1). */
    Optional<WorkspaceMemberView> findView(UUID workspaceId, UUID userId);

    PageResult<WorkspaceMemberView> page(UUID workspaceId, MemberPageQuery query);
}
