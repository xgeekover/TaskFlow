package com.taskflow.workspace.application.port;

import com.taskflow.workspace.application.WorkspaceViews.WorkspaceAttachmentSettings;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceView;
import com.taskflow.workspace.domain.Workspace;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/** {@code workspaces} 영속성 포트. */
public interface WorkspaceRepository {

    void insert(Workspace workspace);

    Optional<Workspace> findById(UUID id);

    /** {@code SELECT … FOR UPDATE} — 집합 불변식(마지막 OWNER)·구성원 상한을 세기 전에(ADR-011 §3.4). 행이 없으면 false. */
    boolean lockById(UUID id);

    /**
     * {@code SELECT … LOCK IN SHARE MODE} — 워크스페이스 구성원을 FK 로 참조하는 행을 만들기 전에(구성원 제거의 배타 잠금과 직렬화).
     * MariaDB 12.3 은 {@code FOR SHARE} 를 문법 오류로 거부한다(D-052). 행이 없으면 false.
     */
    boolean lockForShareById(UUID id);

    /** 이름·설명·첨부 한도(D-148)를 {@code version} 조건으로 바꾸고 version 을 1 올린다. 0행이면 false. */
    boolean update(UUID id, String name, String description, Long attachmentMaxFileSizeBytes, Long attachmentQuotaBytes,
            long expectedVersion, Instant updatedAt);

    OptionalLong findVersion(UUID id);

    /** 설정한 첨부 한도(D-148) — 워크스페이스가 없으면 비어 있다. */
    Optional<WorkspaceAttachmentSettings> findAttachmentSettings(UUID id);

    /** 그 사용자가 구성원인 워크스페이스 전부 — PERSONAL 먼저 → 이름 → {@code id}(계약 {@code listWorkspaces}). */
    List<WorkspaceView> findAllForMember(UUID userId);

    /** 그 사용자가 구성원일 때만 워크스페이스 표현. */
    Optional<WorkspaceView> findForMember(UUID workspaceId, UUID userId);

    /** 그 사용자의 PERSONAL 워크스페이스(생성 컬럼 {@code personal_owner_id} 의 유니크로 최대 1개). */
    Optional<UUID> findPersonalWorkspaceId(UUID userId);
}
