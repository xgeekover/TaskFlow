package com.taskflow.project.application.event;

import java.util.Objects;
import java.util.UUID;

/**
 * 프로젝트가 생겼다 — {@code projects}·{@code project_members}(생성자 = 소유자 + 명시적 MANAGER)·{@code project_settings} INSERT
 * <b>직후</b>, 생성 트랜잭션 안에서 발행된다(overview §4.3, E4 — 생성형 사실은 쓰기 후: 리스너가 새 행을 FK 로 참조할 수 있게).
 * 일반 생성({@code createProject})과 가입 연쇄의 기본 프로젝트(D-053) 모두 같은 지점에서 발행한다.
 *
 * <p>구독: {@code workflow}({@code DefaultStatusSeeder}) → 기본 상태 4종 시드(D-015). 리스너는 {@code @EventListener} +
 * {@code @Transactional(propagation = MANDATORY)} 로 합류한다(AR-11) — 실패하면 프로젝트 생성(가입이면 가입 전체)이 롤백된다.
 *
 * @param creatorId 만든 사람(= 소유자)
 */
public record ProjectCreated(UUID projectId, UUID workspaceId, UUID creatorId) {

    public ProjectCreated {
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(creatorId, "creatorId");
    }
}
