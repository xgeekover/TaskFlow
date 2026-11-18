package com.taskflow.project.application;

import com.taskflow.project.application.port.ProjectMemberRepository;
import com.taskflow.project.application.port.ProjectRepository;
import com.taskflow.project.application.port.ProjectRepository.AccessRow;
import com.taskflow.project.domain.Project;
import com.taskflow.project.domain.ProjectMember;
import com.taskflow.project.domain.ProjectPolicies;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.workspace.application.WorkspaceAccessService;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 프로젝트 접근 판정 일원화 — project 의 <b>공개 application API</b> (D-013·D-029, overview §10). project 자신과 상위 모듈(task·
 * workflow·customfield·milestone·…)이 이것으로 권한을 검사한다 — 유효 역할 규칙을 다시 쓰지 않는다(overview §3.4 R2).
 *
 * <ul>
 *   <li>유효 역할 = 명시적 {@code project_members} 역할, 또는 워크스페이스 {@code OWNER}·{@code ADMIN} 이면 암묵적 {@code MANAGER}
 *       ({@link ProjectPolicies#effectiveRole}). 워크스페이스 MEMBER 라도 프로젝트 비구성원이면 읽을 수 없다.</li>
 *   <li>읽을 수 없으면 <b>404 {@code RESOURCE_NOT_FOUND}</b>(없는 프로젝트와 같은 응답 — 존재를 숨김, D-010), 역할이 모자라면
 *       <b>403 {@code ACCESS_DENIED}</b>, 보관된 프로젝트의 하위 쓰기는 <b>409 {@code PROJECT_ARCHIVED}</b>(D-018).</li>
 *   <li>결과를 캐시하지 않는다 — 역할이 바뀌면 다음 판정부터 반영된다.</li>
 *   <li>참여자 등록·팀 소속은 권한을 주지 않는다(D-013·D-020) — 이 서비스는 {@code task_participants}·{@code team_members} 를 보지
 *       않는다.</li>
 * </ul>
 */
@Service
public class ProjectAccessService {

    private final ProjectRepository projects;
    private final ProjectMemberRepository members;
    private final WorkspaceAccessService workspaceAccess;

    public ProjectAccessService(ProjectRepository projects, ProjectMemberRepository members,
            WorkspaceAccessService workspaceAccess) {
        this.projects = projects;
        this.members = members;
        this.workspaceAccess = workspaceAccess;
    }

    /** 읽을 수 있으면 그 판정(판정 없이 조회만 — 읽을 수 없거나 프로젝트가 없으면 비어 있다). */
    @Transactional(readOnly = true)
    public Optional<ProjectAccess> access(UUID userId, UUID projectId) {
        return projects.findAccess(projectId, userId).flatMap(ProjectAccessService::toAccess);
    }

    /** @throws DomainException 404 — 프로젝트가 없거나 읽을 수 없을 때 */
    @Transactional(readOnly = true)
    public ProjectAccess requireRead(UUID userId, UUID projectId) {
        return access(userId, projectId).orElseThrow(ProjectAccessService::notFound);
    }

    /**
     * @throws DomainException 404 — 읽을 수 없을 때, 403 — 유효 역할이 {@code minimum} 보다 낮을 때
     */
    @Transactional(readOnly = true)
    public ProjectAccess requireRole(UUID userId, UUID projectId, ProjectRole minimum) {
        ProjectAccess access = requireRead(userId, projectId);
        if (!access.isAtLeast(minimum)) {
            throw new DomainException(ErrorCode.ACCESS_DENIED, ErrorCode.ACCESS_DENIED.defaultDetail());
        }
        return access;
    }

    /**
     * 프로젝트 <b>하위 리소스</b>(Task·댓글·첨부 등)의 쓰기 판정 — 404 → 403 → 프로젝트 행 <b>공유 잠금</b>({@code LOCK IN SHARE MODE})
     * → 다시 판정(그 사이 바뀌었을 수 있다) → 보관이면 409 {@code PROJECT_ARCHIVED}. 공유 잠금은 호출자 트랜잭션이 끝날 때까지 남아
     * 프로젝트 보관·구성원 제거·역할 변경(프로젝트 행 배타 잠금)과 직렬화된다 — 보관된 프로젝트에 쓰기가 커밋되거나, 제거되는 구성원에게
     * 새 담당이 생기는 경쟁이 없다. 공유 잠금끼리는 막지 않는다.
     *
     * <p>⚠ 같은 트랜잭션에서 프로젝트 행 <b>배타</b> 잠금이 필요하면(예: 의존성 순환 검사 — D-022) 이 메서드보다 먼저
     * {@link #lockForUpdate} 를 부른다 — 공유 잠금을 쥔 두 트랜잭션이 각자 배타 잠금으로 올리면 교착된다(MariaDB 1213).
     * 잠금 순서는 workspaces → users → projects → 프로젝트 안의 설정 행 → tasks(ADR-011 §3.4).
     *
     * @throws DomainException 404 · 403 · 409 {@code PROJECT_ARCHIVED}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ProjectAccess requireWritable(UUID userId, UUID projectId, ProjectRole minimum) {
        requireRole(userId, projectId, minimum);
        if (!projects.lockForShare(projectId)) {
            throw notFound();
        }
        ProjectAccess access = requireRole(userId, projectId, minimum);
        if (access.archived()) {
            throw archived();
        }
        return access;
    }

    /**
     * 프로젝트 행 배타 잠금({@code SELECT … FOR UPDATE}) — 프로젝트 단위 집합 불변식(소유자는 명시적 MANAGER, 구성원 1,000, 상태 기본
     * 1개, 의존성 순환 금지 …)을 판정하기 전에(ADR-011 §3.4). 호출자 트랜잭션 안에서만. 접근 판정은 하지 않으므로 먼저
     * {@link #requireRole} 로 판정하고, 잠근 뒤 다시 판정한다.
     *
     * @throws DomainException 404 — 프로젝트가 없을 때
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForUpdate(UUID projectId) {
        if (!projects.lockForUpdate(projectId)) {
            throw notFound();
        }
    }

    /**
     * 그 프로젝트가 속한 <b>워크스페이스 행</b> 배타 잠금 — 워크스페이스 단위 집합 불변식(첨부 용량 — D-092, P8-T02)을 판정하는 상위 모듈
     * (attachment)이 그 트랜잭션의 <b>첫</b> 행 잠금으로 부른다. 상위 모듈은 workspace 를 직접 쓸 수 없으므로(ADR-001 §3.3) 이 공개 API 가
     * project → workspace 의 허용된 길로 {@link WorkspaceAccessService#lockForUpdate} 를 부른다 — 워크스페이스 행 잠금은 workspace 가 연다.
     * 프로젝트의 {@code workspace_id} 는 잠그지 않고 읽는다(어떤 SQL 도 {@code projects.workspace_id} 를 바꾸지 않는다 — 프로젝트는
     * 워크스페이스를 옮기지 않는다). 프로젝트 행은 잠그지 않는다 — 그 행의 공유 잠금은 다음 단계 {@link #requireWritable} 의 몫이고, 잠금
     * 순서는 workspaces → users → projects → … → tasks(ADR-011 §3.4) 그대로다. 접근 판정은 하지 않는다(호출자가 트랜잭션 밖에서 먼저
     * 판정하고, 잠근 뒤 {@link #requireWritable} 로 다시 판정한다). 호출자 트랜잭션 안에서만.
     *
     * @return 잠근 워크스페이스 ID
     * @throws DomainException 404 — 프로젝트가 없을 때
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID lockWorkspaceForUpdate(UUID projectId) {
        UUID workspaceId = projects.findById(projectId).map(Project::workspaceId)
                .orElseThrow(ProjectAccessService::notFound);
        workspaceAccess.lockForUpdate(workspaceId);
        return workspaceId;
    }

    /**
     * 그 사용자가 읽을 수 있는 프로젝트 ID 전부(보관된 프로젝트 포함) — 목록·집계 SQL 을 {@code WHERE project_id IN (…)} 로 먼저
     * 제한할 때(D-013, overview §3.4 R2). 보관 제외는 호출자가 한다.
     */
    @Transactional(readOnly = true)
    public Set<UUID> accessibleProjectIds(UUID userId) {
        return projects.accessibleIds(userId);
    }

    /** 명시적 프로젝트 역할(구성원 행이 없으면 비어 있다 — 워크스페이스 OWNER·ADMIN 의 암묵적 MANAGER 는 여기 나오지 않는다). */
    @Transactional(readOnly = true)
    public Optional<ProjectRole> explicitRole(UUID projectId, UUID userId) {
        return members.find(projectId, userId).map(ProjectMember::role);
    }

    /**
     * 주 담당자가 될 수 있는가 — 이 프로젝트의 <b>명시적</b> {@code MANAGER}·{@code MEMBER} 구성원(D-020). 비구성원·VIEWER·암묵적
     * MANAGER(구성원 행 없음)는 false → 호출자가 422 {@code ASSIGNEE_NOT_ALLOWED}.
     */
    @Transactional(readOnly = true)
    public boolean isAssignable(UUID projectId, UUID userId) {
        return explicitRole(projectId, userId).map(ProjectRole::canBeAssignee).orElse(false);
    }

    /**
     * {@code userIds} 중 이 프로젝트의 명시적 구성원인 사람(역할 무관) — 참여자 자격(D-020: 참여자는 프로젝트 구성원이어야 하고 역할은
     * 보지 않는다. 참여자 등록은 권한을 주지 않는다). 빠진 사람이 있으면 호출자가 422 {@code PARTICIPANT_NOT_ALLOWED}.
     */
    @Transactional(readOnly = true)
    public Set<UUID> explicitMemberIds(UUID projectId, Collection<UUID> userIds) {
        if (userIds.isEmpty()) {
            return Set.of();
        }
        return members.memberIdsAmong(projectId, userIds);
    }

    static Optional<ProjectAccess> toAccess(AccessRow row) {
        return ProjectPolicies.effectiveRole(row.workspaceRole(), row.explicitRole())
                .map(role -> new ProjectAccess(row.projectId(), row.workspaceId(), row.workspaceType(), row.name(),
                        row.ownerId(), role, row.explicitRole(), row.archivedAt() != null));
    }

    static DomainException notFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Project was not found.");
    }

    static DomainException archived() {
        return new DomainException(ErrorCode.PROJECT_ARCHIVED, ErrorCode.PROJECT_ARCHIVED.defaultDetail());
    }
}
