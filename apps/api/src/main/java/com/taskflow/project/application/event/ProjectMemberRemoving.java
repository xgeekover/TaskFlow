package com.taskflow.project.application.event;

import java.util.Objects;
import java.util.UUID;

/**
 * 프로젝트 구성원이 곧 제거된다 — 프로젝트 행을 {@code FOR UPDATE} 로 잠그고 소유자 보호 검사(소유자면 422
 * {@code PROJECT_OWNER_NOT_MANAGER} — D-019b)를 통과한 뒤, {@code project_members} DELETE <b>직전에</b> 같은 트랜잭션에서
 * 발행된다(overview §4.3 T3, E4 — 제거형 사실은 쓰기 전에).
 *
 * <p>발행 지점 두 곳:
 * <ul>
 *   <li>{@code removeProjectMember}(MANAGER 의 제거 또는 본인 탈퇴) — 보관된 프로젝트에서는 409 {@code PROJECT_ARCHIVED} 로 먼저
 *       거부된다.</li>
 *   <li>워크스페이스 구성원 제거 연쇄({@code WorkspaceMemberRemoving}) — 그 워크스페이스에서 그 사람이 구성원인 프로젝트마다(프로젝트
 *       {@code id} 오름차순 = 잠금 순서), <b>보관된 프로젝트 포함</b>.</li>
 * </ul>
 *
 * <p>구독(P3-T02 — task): <b>보관된 Task 포함</b>(D-041 P-03) ① 그 사람의 담당 해제 ② 참여 행 삭제 ③ (Phase 4) USER 필드 값
 * 삭제({@code CustomFieldValueService.clearUserValues}) — 바뀐 Task 마다 {@code version} 증가 + 활동 이력
 * {@code cause = MEMBER_REMOVED}·{@code actor = actorId}. 복합 FK({@code tasks(project_id, assignee_id)}·
 * {@code task_participants(project_id, user_id)} → {@code project_members}) 때문에 멤버십 삭제보다 먼저여야 한다. 리스너가 없거나
 * 정리를 빠뜨리면 멤버십 DELETE 가 FK 위반(1451)으로 실패해 원 요청 전체가 롤백된다(DB 가 최후 방어선). 리스너는
 * {@code @EventListener} + {@code @Transactional(propagation = MANDATORY)}(AR-11).
 *
 * @param actorId 제거한 사람(본인 탈퇴면 {@code userId} 와 같다) — 연쇄 변경의 활동 이력 {@code actor}
 */
public record ProjectMemberRemoving(UUID projectId, UUID userId, UUID actorId) {

    public ProjectMemberRemoving {
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(actorId, "actorId");
    }
}
