package com.taskflow.project.application.port;

import com.taskflow.project.application.ProjectViews.ProjectPageQuery;
import com.taskflow.project.domain.Project;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.shared.application.PageResult;
import com.taskflow.workspace.domain.WorkspaceRole;
import com.taskflow.workspace.domain.WorkspaceType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

/** {@code projects}·{@code project_settings} 영속성 포트. */
public interface ProjectRepository {

    /** 프로젝트 행 + 프로젝트 설정 행({@code enforce_transitions = false} — D-015, 1:1)을 함께 넣는다. */
    void insertWithSettings(Project project);

    Optional<Project> findById(UUID id);

    OptionalLong findVersion(UUID id);

    /** {@code SELECT … FOR UPDATE} — 소유자 불변식·구성원 상한·보관을 판정하기 전에(ADR-011 §3.4). 행이 없으면 false. */
    boolean lockForUpdate(UUID id);

    /** {@code SELECT … LOCK IN SHARE MODE} — 하위 쓰기가 보관과 직렬화되게(D-052 문법). 행이 없으면 false. */
    boolean lockForShare(UUID id);

    /** 이름·설명·팀·상태·일정·소유자를 {@code version} 조건으로 바꾸고 version 을 1 올린다. 0행이면 false. */
    boolean update(Project changed, long expectedVersion, Instant updatedAt);

    /** {@code archived_at} 을 {@code version} 조건으로 바꾸고(null = 복원) version 을 1 올린다. 0행이면 false. */
    boolean updateArchivedAt(UUID id, Instant archivedAt, long expectedVersion, Instant updatedAt);

    /** 접근 판정 재료 — 프로젝트가 없으면 비어 있다. 사용자가 워크스페이스 구성원이 아니면 {@code workspaceRole} 이 null. */
    Optional<AccessRow> findAccess(UUID projectId, UUID userId);

    /**
     * 접근 가능한 프로젝트 ID(보관 포함) — 명시적 구성원이거나 소속 워크스페이스의 OWNER·ADMIN(D-013, 규칙은
     * {@code ProjectPolicies.effectiveRole} 과 같다).
     */
    Set<UUID> accessibleIds(UUID userId);

    /**
     * 접근 가능한 프로젝트(보관 포함)의 범위 재료 — {@link #accessibleIds} 와 <b>같은 조건</b>(같은 SQL 조각)에 소속 워크스페이스·보관 시각을
     * 함께 읽는다(P7-T01 — 대시보드의 범위 파라미터·보관 제외, D-081).
     */
    List<ScopeRow> accessibleScope(UUID userId);

    /** 표현 재료 — 접근할 수 없으면 비어 있다. */
    Optional<ProjectRow> findRow(UUID projectId, UUID viewerId);

    /** 접근 가능한 프로젝트 페이지 — 접근 제한은 SQL 의 WHERE 로 먼저 건다(D-013, overview §3.4 R2). */
    PageResult<ProjectRow> page(UUID viewerId, ProjectPageQuery query);

    /** 그 워크스페이스에서 그 사람이 소유한 프로젝트(보관 포함) — {@code id} 오름차순. */
    List<UUID> idsOwnedBy(UUID workspaceId, UUID userId);

    /**
     * 시스템 관리 목록(D-147) — 모든 워크스페이스(개인 포함)의 모든 프로젝트(보관 포함), 요청자와 무관. 접근 제한이 없으므로 호출자가 먼저
     * 시스템 관리자인지 확인한다({@code AdminProjectQueryService}). 순서 고정: 워크스페이스 이름 → 워크스페이스 ID → 프로젝트 이름 → 프로젝트 ID.
     */
    PageResult<AdminProjectRow> adminPage(int page, int size);

    /** {@link #adminPage} 의 한 행을 프로젝트 하나로(D-148 — 관리자의 파일 상한 변경 응답). 프로젝트가 없으면 비어 있다. */
    Optional<AdminProjectRow> adminRow(UUID projectId);

    /**
     * 첨부 한도 재료(D-148) — 프로젝트의 {@code version}·설정한 파일 상한과 소속 워크스페이스의 설정값(하위 모듈 테이블 읽기 — ADR-001
     * §3.4). 잠금은 하지 않는다 — 판정에 쓰는 호출자가 먼저 잠근다. 프로젝트가 없으면 비어 있다.
     */
    Optional<AttachmentLimitRow> findAttachmentLimitRow(UUID projectId);

    /** 그 워크스페이스의 프로젝트(보관 포함)에 설정한 파일 상한 중 가장 큰 값 — 하나도 없으면 비어 있다(D-148, Q1-A). */
    OptionalLong maxAttachmentMaxFileSizeInWorkspace(UUID workspaceId);

    /** 파일 상한(null = 지움)을 {@code version} 조건으로 바꾸고 version 을 1 올린다. 0행이면 false(D-148). */
    boolean updateAttachmentMaxFileSize(UUID id, Long attachmentMaxFileSizeBytes, long expectedVersion,
            Instant updatedAt);

    /** 접근 판정 재료. */
    record AccessRow(UUID projectId, UUID workspaceId, WorkspaceType workspaceType, String name, UUID ownerId,
            Instant archivedAt, WorkspaceRole workspaceRole, ProjectRole explicitRole) {
    }

    /** {@link #accessibleScope} 한 행 — {@code archivedAt} 은 보관되지 않았으면 null. */
    record ScopeRow(UUID projectId, UUID workspaceId, Instant archivedAt) {
    }

    /** {@link #adminPage} 한 행 — 계약 {@code AdminProjectSummary} 재료(소유자는 표시 이름만, 이메일 없음). */
    record AdminProjectRow(UUID projectId, String name, Instant archivedAt, UUID workspaceId, String workspaceName,
            WorkspaceType workspaceType, UUID ownerId, String ownerDisplayName, long version,
            Long projectAttachmentMaxFileSizeBytes, Long workspaceAttachmentMaxFileSizeBytes) {
    }

    /** {@link #findAttachmentLimitRow} 한 행 — 설정값은 null 이면 상위 값을 따른다. */
    record AttachmentLimitRow(UUID projectId, UUID workspaceId, long version, Long projectMaxFileSizeBytes,
            Long workspaceMaxFileSizeBytes, Long workspaceQuotaBytes) {
    }

    /** 계약 {@code Project} 표현 재료 — 요청자의 워크스페이스 역할·명시적 역할로 {@code myRole} 을 정한다. */
    record ProjectRow(Project project, String workspaceName, WorkspaceType workspaceType, String teamName,
            String ownerDisplayName, int memberCount, WorkspaceRole viewerWorkspaceRole,
            ProjectRole viewerExplicitRole) {
    }
}
