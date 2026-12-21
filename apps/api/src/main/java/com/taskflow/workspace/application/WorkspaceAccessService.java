package com.taskflow.workspace.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceAttachmentSettings;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceMembership;
import com.taskflow.workspace.application.port.WorkspaceMemberRepository;
import com.taskflow.workspace.application.port.WorkspaceRepository;
import com.taskflow.workspace.domain.WorkspaceMember;
import com.taskflow.workspace.domain.WorkspaceRole;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 워크스페이스 접근 판정 — workspace 의 <b>공개 application API</b> (D-013·D-029, overview §10). 모든 워크스페이스 유스케이스와
 * 다음 단계 모듈(project 의 암묵적 MANAGER 판정·범위 파라미터, team, dashboard)이 이것으로 권한을 검사한다 — 규칙을 다시 쓰지
 * 않는다(overview §3.4 R2).
 *
 * <ul>
 *   <li>구성원이 아니면 <b>404 {@code RESOURCE_NOT_FOUND}</b> — 존재하지 않는 워크스페이스와 같은 응답(존재를 숨김, D-010).</li>
 *   <li>구성원이지만 역할이 모자라면 <b>403 {@code ACCESS_DENIED}</b>.</li>
 * </ul>
 * 결과를 세션에 캐시하지 않는다 — 역할이 바뀌면 같은 세션의 다음 요청부터 새 권한이 적용된다(테스트 전략 §6.1 규칙 5).
 *
 * <p>워크스페이스 행 잠금({@link #lockForUpdate}·{@link #lockForShare})도 여기서 연다 — 다른 모듈이 워크스페이스 단위 불변식에
 * 참여할 때 workspace 의 포트를 직접 쓰지 않게(AR-06). 잠금 순서는 workspaces 가 맨 앞이다(ADR-011 §3.4).
 */
@Service
public class WorkspaceAccessService {

    private final WorkspaceMemberRepository members;
    private final WorkspaceRepository workspaces;

    public WorkspaceAccessService(WorkspaceMemberRepository members, WorkspaceRepository workspaces) {
        this.members = members;
        this.workspaces = workspaces;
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

    /**
     * 워크스페이스 행 배타 잠금({@code SELECT … FOR UPDATE}) — 워크스페이스 단위 개수 상한(팀 200 등)을 세기 전에(ADR-011 §3.4
     * 세부 표). 호출자 트랜잭션 안에서만 — 잠금은 그 트랜잭션이 끝날 때 풀린다. 접근 판정은 하지 않으므로 먼저 {@link #requireRole} 로
     * 판정하고, 잠근 뒤 다시 판정한다(그 사이 역할이 바뀌었을 수 있다).
     *
     * @throws DomainException 404 — 워크스페이스가 없을 때
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForUpdate(UUID workspaceId) {
        if (!workspaces.lockById(workspaceId)) {
            throw notFound();
        }
    }

    /**
     * 워크스페이스 행 공유 잠금({@code LOCK IN SHARE MODE}) — 워크스페이스 구성원을 FK 로 참조하는 행(프로젝트·프로젝트 구성원·팀
     * 구성원)을 만들기 전에 잡는다. 구성원 제거(워크스페이스 행 배타 잠금)와 직렬화되어, 제거가 끝난 사람을 가리키는 행이 새로 생겨
     * 제거의 마지막 단계가 FK 위반(500)으로 끝나는 경쟁이 없어진다. 공유 잠금끼리는 막지 않는다. 호출자 트랜잭션 안에서만.
     *
     * @throws DomainException 404 — 워크스페이스가 없을 때
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForShare(UUID workspaceId) {
        if (!workspaces.lockForShareById(workspaceId)) {
            throw notFound();
        }
    }

    /**
     * 워크스페이스에 설정한 첨부 한도(D-148, null = 서버 값) — project 가 프로젝트 파일 상한의 상위 값과 첨부 한도 조회에 쓴다. 접근 판정은
     * 하지 않는다(호출자가 먼저 판정한다). 호출자가 워크스페이스 행을 잠근 뒤 부르면 잠근 시점의 값이다.
     *
     * @throws DomainException 404 — 워크스페이스가 없을 때
     */
    @Transactional(readOnly = true)
    public WorkspaceAttachmentSettings attachmentLimitSettings(UUID workspaceId) {
        return workspaces.findAttachmentSettings(workspaceId).orElseThrow(WorkspaceAccessService::notFound);
    }

    static WorkspaceMembership toMembership(WorkspaceMember member) {
        return new WorkspaceMembership(member.workspaceId(), member.workspaceType(), member.userId(), member.role(),
                member.version());
    }

    static DomainException notFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Workspace was not found.");
    }
}
