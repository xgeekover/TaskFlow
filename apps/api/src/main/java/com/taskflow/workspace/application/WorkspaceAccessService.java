package com.taskflow.workspace.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceMembership;
import com.taskflow.workspace.application.port.WorkspaceMemberRepository;
import com.taskflow.workspace.domain.WorkspaceMember;
import com.taskflow.workspace.domain.WorkspaceRole;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 워크스페이스 접근 판정 — workspace 의 <b>공개 application API</b> (D-013·D-029, overview §10). 모든 워크스페이스 유스케이스와
 * 다음 단계 모듈(project 의 암묵적 MANAGER 판정·범위 파라미터, dashboard)이 이것으로 권한을 검사한다 — 규칙을 다시 쓰지 않는다
 * (overview §3.4 R2).
 *
 * <ul>
 *   <li>구성원이 아니면 <b>404 {@code RESOURCE_NOT_FOUND}</b> — 존재하지 않는 워크스페이스와 같은 응답(존재를 숨김, D-010).</li>
 *   <li>구성원이지만 역할이 모자라면 <b>403 {@code ACCESS_DENIED}</b>.</li>
 * </ul>
 * 결과를 세션에 캐시하지 않는다 — 역할이 바뀌면 같은 세션의 다음 요청부터 새 권한이 적용된다(테스트 전략 §6.1 규칙 5).
 */
@Service
public class WorkspaceAccessService {

    private final WorkspaceMemberRepository members;

    public WorkspaceAccessService(WorkspaceMemberRepository members) {
        this.members = members;
    }

    /** @throws DomainException 404 — 구성원이 아니거나 워크스페이스가 없을 때 */
    @Transactional(readOnly = true)
    public WorkspaceMembership requireMember(UUID userId, UUID workspaceId) {
        return membership(userId, workspaceId).orElseThrow(WorkspaceAccessService::notFound);
    }

    /**
     * @throws DomainException 404 — 구성원이 아닐 때, 403 — 역할이 {@code minimum} 보다 낮을 때
     */
    @Transactional(readOnly = true)
    public WorkspaceMembership requireRole(UUID userId, UUID workspaceId, WorkspaceRole minimum) {
        WorkspaceMembership membership = requireMember(userId, workspaceId);
        if (!membership.role().isAtLeast(minimum)) {
            throw new DomainException(ErrorCode.ACCESS_DENIED, ErrorCode.ACCESS_DENIED.defaultDetail());
        }
        return membership;
    }

    /** 구성원이면 그 멤버십(판정 없이 조회만). */
    @Transactional(readOnly = true)
    public Optional<WorkspaceMembership> membership(UUID userId, UUID workspaceId) {
        return members.find(workspaceId, userId).map(WorkspaceAccessService::toMembership);
    }

    /** 그 사용자가 구성원인 워크스페이스 ID 전부 — 목록·집계 SQL 을 먼저 제한할 때(D-013, overview §3.4 R2). */
    @Transactional(readOnly = true)
    public Set<UUID> accessibleWorkspaceIds(UUID userId) {
        return members.workspaceIdsOf(userId);
    }

    static WorkspaceMembership toMembership(WorkspaceMember member) {
        return new WorkspaceMembership(member.workspaceId(), member.workspaceType(), member.userId(), member.role(),
                member.version());
    }

    static DomainException notFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Workspace was not found.");
    }
}
