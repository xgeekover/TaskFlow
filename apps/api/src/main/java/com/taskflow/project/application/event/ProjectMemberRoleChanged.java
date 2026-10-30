package com.taskflow.project.application.event;

import com.taskflow.project.domain.ProjectRole;
import java.util.Objects;
import java.util.UUID;

/**
 * 프로젝트 구성원의 역할이 바뀌었다 — 프로젝트 행 잠금 → 소유자 강등 거부(422 {@code PROJECT_OWNER_NOT_MANAGER}) 뒤,
 * {@code project_members} UPDATE <b>직후</b> 같은 트랜잭션에서 발행된다(overview §4.3 T6, E4). 역할이 실제로 바뀐 경우에만 발행한다
 * (같은 역할로의 요청은 변경 없음 — D-053).
 *
 * <p>구독(P3-T02 — task): {@code newRole == VIEWER} 이면 그 사람이 담당자인 Task(<b>보관된 Task 포함</b>)의 담당을 해제하고 활동
 * 이력 {@code field = ASSIGNEE}·{@code cause = ROLE_CHANGED}·{@code actor = actorId} 를 남기며 {@code version} 을 올린다(D-044 —
 * VIEWER 는 담당자가 될 수 없다, D-020). 다른 전환(MEMBER↔MANAGER, VIEWER→그 밖)은 아무것도 하지 않는다. 리스너는
 * {@code @EventListener} + {@code @Transactional(propagation = MANDATORY)}(AR-11) — 실패하면 역할 변경이 롤백된다.
 *
 * @param actorId 역할을 바꾼 사람(MANAGER — 암묵적 MANAGER 포함)
 */
public record ProjectMemberRoleChanged(UUID projectId, UUID userId, ProjectRole oldRole, ProjectRole newRole,
        UUID actorId) {

    public ProjectMemberRoleChanged {
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(oldRole, "oldRole");
        Objects.requireNonNull(newRole, "newRole");
        Objects.requireNonNull(actorId, "actorId");
        if (oldRole == newRole) {
            throw new IllegalArgumentException("역할이 바뀌지 않았으면 발행하지 않는다: " + newRole);
        }
    }
}
