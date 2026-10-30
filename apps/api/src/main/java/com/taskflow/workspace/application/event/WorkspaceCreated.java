package com.taskflow.workspace.application.event;

import com.taskflow.workspace.domain.WorkspaceType;
import java.util.Objects;
import java.util.UUID;

/**
 * 워크스페이스가 생겼다 — {@code workspaces}·OWNER 멤버십 INSERT 직후, 생성 트랜잭션 안에서 발행된다(overview §4.3, E4).
 *
 * <p>구독: {@code project}({@code DefaultProjectInitializer}) → {@code type = PERSONAL} 이면 기본 프로젝트("내 할 일"/"My Tasks"
 * — 소유자의 {@code users.locale})를 만들고 소유자를 명시적 MANAGER 로 둔 뒤 {@code ProjectCreated} 를 발행한다(→ workflow 기본
 * 상태 4종, D-053 가입 연쇄 완성). 리스너는 {@code @EventListener} + {@code @Transactional(propagation = MANDATORY)} 로 가입·생성
 * 트랜잭션에 합류한다(AR-11) — 실패하면 가입(또는 워크스페이스 생성) 전체가 롤백된다.
 */
public record WorkspaceCreated(UUID workspaceId, WorkspaceType type, UUID ownerId) {

    public WorkspaceCreated {
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(ownerId, "ownerId");
    }
}
