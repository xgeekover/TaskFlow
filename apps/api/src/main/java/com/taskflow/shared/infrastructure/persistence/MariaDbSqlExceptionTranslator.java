package com.taskflow.shared.infrastructure.persistence;

import java.sql.SQLException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.support.SQLExceptionSubclassTranslator;

/**
 * JDBC 예외 번역기 — Spring 기본 번역({@link SQLExceptionSubclassTranslator}: JDBC 4 예외 하위 타입 + SQLState)에
 * MariaDB 오류 1020 처리를 더한다 (D-042 방어).
 *
 * <p>MariaDB 12.3 의 REPEATABLE READ + {@code innodb_snapshot_isolation=ON}(기본값)에서는 "읽은 뒤 버전 조건 UPDATE"
 * 가 동시 수정 시 0행이 아니라 {@code ERROR 1020 (HY000) Record has changed since last read} 로 실패한다(실측). 앱 연결은
 * READ COMMITTED 로 고정했으므로 정상 흐름에서는 나오지 않지만, 혹시 나오면 SQLState 가 일반 오류(HY000)라 기본 번역은
 * {@code UncategorizedSQLException} → 500 이 된다. 이것을 {@link OptimisticLockingFailureException} 으로 바꿔
 * presentation 이 409 {@code VERSION_CONFLICT} 로 알리게 한다(계약: 동시 수정 경쟁은 DB 오류가 아니라 항상 409).
 * 그 밖의 오류는 기본 번역 그대로다(교착 1213 은 ADR-011 대로 500).
 *
 * <p>Boot 의 {@code JdbcTemplate} 자동 구성이 유일한 {@code SQLExceptionTranslator} 빈을 적용하므로 {@code JdbcClient}
 * (같은 {@code JdbcTemplate} 위에서 동작)도 이 번역을 쓴다 — {@link PersistenceConfiguration}.
 */
public class MariaDbSqlExceptionTranslator extends SQLExceptionSubclassTranslator {

    /** MariaDB {@code ER_CHECKREAD}: Record has changed since last read in table. */
    static final int RECORD_CHANGED_SINCE_LAST_READ = 1020;

    @Override
    protected DataAccessException doTranslate(String task, String sql, SQLException ex) {
        if (isRecordChangedSinceLastRead(ex)) {
            return new OptimisticLockingFailureException(buildMessage(task, sql, ex), ex);
        }
        return super.doTranslate(task, sql, ex);
    }

    /** 예외 자신이나 원인 사슬·다음 예외(배치) 중에 1020 이 있는가. 순환 사슬에 대비해 깊이를 제한한다. */
    static boolean isRecordChangedSinceLastRead(SQLException ex) {
        Throwable current = ex;
        for (int depth = 0; current != null && depth < MAX_CHAIN_DEPTH; depth++) {
            if (current instanceof SQLException sqlException) {
                if (sqlException.getErrorCode() == RECORD_CHANGED_SINCE_LAST_READ) {
                    return true;
                }
                SQLException nextException = sqlException.getNextException();
                if (nextException != null && nextException.getErrorCode() == RECORD_CHANGED_SINCE_LAST_READ) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }

    private static final int MAX_CHAIN_DEPTH = 16;
}
