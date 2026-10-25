package com.taskflow.identity.application.port;

import java.util.UUID;

/**
 * 서버 세션 저장소(Spring Session JDBC 의 {@code SPRING_SESSION}) 정리 포트 (D-012, ADR-005 §3.1).
 *
 * <p>세션의 {@code PRINCIPAL_NAME} 은 사용자 ID 문자열이다(D-044). 삭제는 <b>호출자 트랜잭션 안에서</b> 한다 — 비밀번호
 * 변경·재설정과 세션 무효화가 함께 커밋·롤백되도록(Spring Session 저장소 API 는 자체 {@code REQUIRES_NEW} 트랜잭션을 쓰므로
 * 쓰지 않는다). 세션 속성 행은 FK {@code ON DELETE CASCADE} 로 함께 지워진다.
 */
public interface SessionStore {

    /** 그 사용자의 모든 세션을 지운다. 지운 세션 수. */
    int deleteAllSessions(UUID userId);

    /** 그 사용자의 세션 중 {@code keepSessionId} 를 뺀 나머지를 지운다. 지운 세션 수. */
    int deleteOtherSessions(UUID userId, String keepSessionId);
}
