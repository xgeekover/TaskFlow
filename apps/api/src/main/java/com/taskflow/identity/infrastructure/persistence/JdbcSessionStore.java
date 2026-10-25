package com.taskflow.identity.infrastructure.persistence;

import com.taskflow.identity.application.port.SessionStore;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Spring Session JDBC 테이블({@code SPRING_SESSION} — V1 의 공식 DDL, 대문자 이름 그대로 — 스키마 명세 §2.3)에서 사용자의 세션을
 * 지운다. {@code PRINCIPAL_NAME} = 사용자 ID 문자열(D-044 — {@code AuthenticatedUser.getName()}). 호출자 트랜잭션 안에서 실행되고
 * 속성 행은 FK CASCADE 로 함께 지워진다.
 */
@Repository
public class JdbcSessionStore implements SessionStore {

    private final JdbcClient jdbc;

    public JdbcSessionStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public int deleteAllSessions(UUID userId) {
        return jdbc.sql("DELETE FROM SPRING_SESSION WHERE PRINCIPAL_NAME = :principal")
                .param("principal", userId.toString())
                .update();
    }

    @Override
    public int deleteOtherSessions(UUID userId, String keepSessionId) {
        return jdbc.sql("DELETE FROM SPRING_SESSION WHERE PRINCIPAL_NAME = :principal AND SESSION_ID <> :keep")
                .param("principal", userId.toString())
                .param("keep", keepSessionId)
                .update();
    }
}
