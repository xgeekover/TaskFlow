package com.taskflow.project.application.port;

import com.taskflow.project.application.ProjectViews.ProjectMemberView;
import com.taskflow.project.domain.ProjectMember;
import com.taskflow.project.domain.ProjectRole;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** {@code project_members} 영속성 포트. */
public interface ProjectMemberRepository {

    /** @throws com.taskflow.shared.domain.DomainException 409 {@code MEMBER_ALREADY_EXISTS} — 기본 키 위반(경쟁) */
    void insert(ProjectMember member);

    Optional<ProjectMember> find(UUID projectId, UUID userId);

    int count(UUID projectId);

    /** {@code userIds} 중 이 프로젝트의 명시적 구성원인 사람(역할 무관). */
    Set<UUID> memberIdsAmong(UUID projectId, Collection<UUID> userIds);

    /** 역할을 {@code version} 조건으로 바꾸고 version 을 1 올린다. 0행이면 false. */
    boolean updateRole(UUID projectId, UUID userId, ProjectRole role, long expectedVersion, Instant updatedAt);

    /** 지웠으면 true. 담당·참여 행이 남아 있으면 FK 가 막는다(최후 방어선 — 정리는 {@code ProjectMemberRemoving} 구독자). */
    boolean delete(UUID projectId, UUID userId);

    /** 그 워크스페이스에서 그 사람이 명시적 구성원인 프로젝트(보관 포함) — 프로젝트 {@code id} 오름차순(= 잠금 순서). */
    List<UUID> projectIdsOf(UUID workspaceId, UUID userId);

    Optional<ProjectMemberView> findView(UUID projectId, UUID userId);

    /** 표시 이름 오름차순 → 사용자 {@code id}(계약 {@code listProjectMembers}). */
    List<ProjectMemberView> list(UUID projectId);
}
