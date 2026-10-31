package com.taskflow.workflow.application.port;

import com.taskflow.workflow.domain.WorkflowTransition;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** {@code workflow_transitions} 영속성 포트 (스키마 명세 §2.15 — version 없음, 교체는 {@code project_settings.version}). */
public interface WorkflowTransitionRepository {

    /** 그 프로젝트의 허용 전환 — {@code fromStatusId} → {@code toStatusId} 순(기본 키 순서). */
    List<WorkflowTransition> list(UUID projectId);

    /** 그 전환이 등록돼 있는가. */
    boolean exists(UUID projectId, WorkflowTransition transition);

    void insert(UUID projectId, Collection<WorkflowTransition> transitions, Instant createdAt);

    void delete(UUID projectId, Collection<WorkflowTransition> transitions);

    /** 그 상태가 출발·도착 어느 쪽이든 들어간 전환을 지운다(상태 보관 — 계약 {@code archiveWorkflowStatus}). 지운 행 수. */
    int deleteInvolving(UUID projectId, UUID statusId);
}
