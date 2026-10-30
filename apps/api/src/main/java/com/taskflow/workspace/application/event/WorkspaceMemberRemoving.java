package com.taskflow.workspace.application.event;

import java.util.Objects;
import java.util.UUID;

/**
 * 워크스페이스 구성원이 곧 제거된다(구성원 제거 또는 본인 탈퇴) — 워크스페이스 행을 {@code FOR UPDATE} 로 잠그고 마지막 OWNER
 * 검사를 통과한 뒤, {@code workspace_members} DELETE <b>직전에</b> 같은 트랜잭션에서 발행된다(overview §4.3·§4.4 T4, E4 —
 * 제거형 사실은 쓰기 전에: 리스너가 복합 FK 로 묶인 행을 먼저 정리하고, 불변식을 깨면 예외로 거부한다).
 *
 * <p>구독(서로 독립 — 순서에 기대지 않는다):
 * <ul>
 *   <li>{@code project} — 그 워크스페이스의 모든 프로젝트(보관된 프로젝트 포함)에서 프로젝트 구성원 제거 절차를 밟는다(프로젝트마다
 *       {@code ProjectMemberRemoving} 연쇄 → task 의 담당 해제·참여 삭제). 그 사람이 어떤 프로젝트의 소유자면 422
 *       {@code PROJECT_OWNER_NOT_MANAGER} 로 거부한다(D-019b) — 원 요청 전체가 롤백된다(E5).</li>
 *   <li>{@code team} — 그 워크스페이스의 팀 멤버십을 지운다({@code fk_team_members__workspace_members}).</li>
 * </ul>
 * 리스너는 {@code @EventListener} + {@code @Transactional(propagation = MANDATORY)} 로 합류한다(AR-11).
 *
 * @param actorId 제거한 사람(본인 탈퇴면 {@code userId} 와 같다) — 연쇄 변경의 활동 이력 {@code actor}
 */
public record WorkspaceMemberRemoving(UUID workspaceId, UUID userId, UUID actorId) {

    public WorkspaceMemberRemoving {
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(actorId, "actorId");
    }
}
