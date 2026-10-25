package com.taskflow.identity.application.event;

import java.util.Objects;
import java.util.UUID;

/**
 * 회원가입으로 사용자가 생겼다 — {@code users} INSERT 직후, <b>가입 트랜잭션 안에서</b> 발행된다(overview §4.3·§4.4, E4).
 *
 * <p>구독: {@code workspace} → PERSONAL 워크스페이스 + OWNER 멤버십을 만들고 {@code WorkspaceCreated} 를 발행한다(그 연쇄에
 * Phase 3 의 {@code project} 가 기본 프로젝트로 이어 붙는다). 리스너는 동기·같은 트랜잭션({@code MANDATORY}, AR-11)이라
 * 연쇄의 어느 단계가 실패해도 가입 전체가 롤백된다. 내용은 발행 모듈의 사실(사용자 ID)만 — 나머지는 리스너가
 * {@code UserQueryService} 로 조회한다(같은 트랜잭션이라 미커밋 행도 보인다, E6).
 */
public record UserRegistered(UUID userId) {

    public UserRegistered {
        Objects.requireNonNull(userId, "userId");
    }
}
