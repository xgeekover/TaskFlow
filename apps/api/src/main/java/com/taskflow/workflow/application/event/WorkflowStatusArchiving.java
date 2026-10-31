package com.taskflow.workflow.application.event;

import java.util.Objects;
import java.util.UUID;

/**
 * 워크플로 상태가 곧 보관된다 — 프로젝트 행 → 그 상태 행을 {@code FOR UPDATE} 로 잠그고(D-048 A-07, ADR-011 §3.4) 검증
 * ({@code LAST_ACTIVE_STATUS} → {@code INVALID_DEFAULT_STATUS} → 대체 상태 {@code INVALID_STATUS} → 대체 상태 없음
 * {@code STATUS_REPLACEMENT_REQUIRED})을 통과한 뒤, 상태 보관 UPDATE <b>직전에</b> 같은 트랜잭션에서 발행된다(overview §4.3, E4 —
 * 보관형 사실은 쓰기 전에: 구독자가 아직 활성인 대체 상태로 Task 를 옮길 수 있게).
 *
 * <p>구독(P4-T01 — task {@code TaskStatusArchivingHandler}): 그 상태의 <b>보관되지 않은</b> Task 를 대체 상태로 옮긴다 — 전환 규칙을
 * 적용하지 않고, Task 마다 {@code version} 증가·{@code completedAt} 재계산·열 끝 위치·활동 이력 {@code UPDATED}/{@code STATUS}
 * ({@code cause = STATUS_ARCHIVED}, {@code actor = actorId}). 보관된 Task 는 원래 상태를 그대로 가리키고 복원 때 기본 상태로 옮겨진다
 * (D-046). 리스너는 {@code @EventListener} + {@code @Transactional(propagation = MANDATORY)}(AR-11) — 예외는 보관 전체를
 * 롤백한다(E5).
 *
 * @param replacementStatusId 대체 상태(같은 프로젝트의 다른 활성 상태 — 발행자가 판정했다). 보관되지 않은 Task 가 없으면 null 일 수 있다
 * @param actorId             보관을 요청한 사람 — 연쇄 변경의 활동 이력 {@code actor}
 */
public record WorkflowStatusArchiving(UUID projectId, UUID statusId, UUID replacementStatusId, UUID actorId) {

    public WorkflowStatusArchiving {
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(statusId, "statusId");
        Objects.requireNonNull(actorId, "actorId");
        if (statusId.equals(replacementStatusId)) {
            throw new IllegalArgumentException("대체 상태는 다른 상태여야 한다: " + statusId);
        }
    }
}
