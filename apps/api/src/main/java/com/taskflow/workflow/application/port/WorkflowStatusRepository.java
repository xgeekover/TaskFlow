package com.taskflow.workflow.application.port;

import com.taskflow.workflow.domain.WorkflowStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * {@code workflow_statuses} 영속성 포트. 잠금은 호출자 트랜잭션이 끝날 때까지 남는다 — 잠금 순서 projects → 상태 행 → Task 행
 * (ADR-011 §3.4). 상태 행을 잠그는 문장은 그 행만 읽는 계획이어야 한다(기본 키·유일 키 단건 — §3.4 ④, D-059).
 */
public interface WorkflowStatusRepository {

    void insert(WorkflowStatus status);

    /** 활성 먼저 → {@code position} → {@code id}(계약 {@code listWorkflowStatuses}). {@code includeArchived} 가 false 면 활성만. */
    List<WorkflowStatus> list(UUID projectId, boolean includeArchived);

    /** 그 상태의 프로젝트 — 잠그지 않는다({@code project_id} 는 불변). 없으면 비어 있다. */
    Optional<UUID> findProjectId(UUID statusId);

    /** 그 프로젝트의 상태 행을 {@code FOR UPDATE} 로 잠그고 읽는다(보관 여부 무관). 없거나 다른 프로젝트면 비어 있다. */
    Optional<WorkflowStatus> lockById(UUID projectId, UUID statusId);

    /**
     * 그 프로젝트의 <b>활성</b> 상태 하나를 공유 잠금({@code LOCK IN SHARE MODE})으로 읽는다 — 상태를 지정하는 쓰기가 상태 보관과
     * 직렬화되게(D-048 A-07, ADR-011 §3.4). 없거나 다른 프로젝트거나 보관됐으면 비어 있다.
     *
     * <p>⚠ 기본 키로 그 행을 잠근 <b>뒤에</b> 프로젝트로 거른다 — 다른 프로젝트·워크스페이스의 ID 를 넘기면 그 행의 배타 잠금을 기다린다.
     * 요청이 준 ID 는 {@link #findProjectId}(잠그지 않음)로 이 프로젝트의 상태임을 먼저 확인한 뒤에만 부른다(D-071 —
     * {@code WorkflowQueryService.requireActiveStatus}).
     */
    Optional<WorkflowStatus> findActiveForShare(UUID projectId, UUID statusId);

    /**
     * 그 프로젝트의 기본 상태(활성) <b>한 행만</b> 공유 잠금으로 읽는다(D-059 — 프로젝트의 상태 행을 모두 잠그며 훑지 않는다: 다른 상태
     * 행의 배타 잠금(상태 수정·보관)을 기다리지 않게). 없으면 비어 있다.
     */
    Optional<WorkflowStatus> findDefaultForShare(UUID projectId);

    /**
     * 이름·색·위치·기본 여부·보관 시각을 {@code status} 의 값으로 바꾸고 {@code version} 을 1 올린다 — {@code WHERE id = ? AND
     * version = ?}(D-009). 0행이면 false. 카테고리는 바꾸지 않는다(D-015a).
     */
    boolean update(WorkflowStatus status, long expectedVersion, Instant updatedAt);

    /**
     * 위치만 다시 매긴다 — {@code version}·{@code updated_at} 은 그대로(형제의 위치는 version 보호 대상이 아니다 — 계약 README §5).
     *
     * @param positions 상태 ID → 새 {@code position}
     */
    void updatePositions(UUID projectId, Map<UUID, Integer> positions);
}
