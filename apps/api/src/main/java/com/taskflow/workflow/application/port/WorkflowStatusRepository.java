package com.taskflow.workflow.application.port;

import com.taskflow.workflow.domain.WorkflowStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** {@code workflow_statuses} 영속성 포트. */
public interface WorkflowStatusRepository {

    void insert(WorkflowStatus status);

    /** 활성 먼저 → {@code position} → {@code id}(계약 {@code listWorkflowStatuses}). {@code includeArchived} 가 false 면 활성만. */
    List<WorkflowStatus> list(UUID projectId, boolean includeArchived);

    /**
     * 그 프로젝트의 <b>활성</b> 상태 하나를 공유 잠금({@code LOCK IN SHARE MODE})으로 읽는다 — 상태를 지정하는 쓰기가 상태 보관과
     * 직렬화되게(D-048 A-07, ADR-011 §3.4). 없거나 다른 프로젝트거나 보관됐으면 비어 있다.
     */
    Optional<WorkflowStatus> findActiveForShare(UUID projectId, UUID statusId);

    /** 그 프로젝트의 기본 상태(활성)를 공유 잠금으로 읽는다. */
    Optional<WorkflowStatus> findDefaultForShare(UUID projectId);
}
