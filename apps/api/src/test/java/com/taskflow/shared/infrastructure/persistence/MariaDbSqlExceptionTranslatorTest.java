package com.taskflow.shared.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.BatchUpdateException;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.SQLTransactionRollbackException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.support.SQLExceptionSubclassTranslator;

/** D-042 방어 번역: MariaDB 1020 만 낙관적 잠금 실패로, 나머지는 Spring 기본 번역과 같게. */
class MariaDbSqlExceptionTranslatorTest {

    private static final String SQL = "UPDATE tasks SET title = ?, version = version + 1 WHERE id = ? AND version = ?";

    private final MariaDbSqlExceptionTranslator translator = new MariaDbSqlExceptionTranslator();
    private final SQLExceptionSubclassTranslator springDefault = new SQLExceptionSubclassTranslator();

    @Test
    void recordChangedSinceLastReadBecomesOptimisticLockingFailure() {
        SQLException error = recordChanged();

        DataAccessException translated = translator.translate("update", SQL, error);

        assertThat(translated).isInstanceOf(OptimisticLockingFailureException.class).hasCause(error);
        // 기본 번역은 SQLState HY000 을 분류하지 못한다(null → JdbcTemplate 이 UncategorizedSQLException 으로 감싼다 → 500).
        assertThat(classOf(springDefault.translate("update", SQL, error)))
                .isNotEqualTo(OptimisticLockingFailureException.class);
    }

    @Test
    void recordChangedIsFoundInTheCauseChainAndInBatchNextExceptions() {
        SQLException wrapped = new SQLException("wrapper", "HY000", 0, recordChanged());
        BatchUpdateException batch = new BatchUpdateException("batch failed", "HY000", 0, new int[0]);
        batch.setNextException(recordChanged());

        assertThat(translator.translate("update", SQL, wrapped)).isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(translator.translate("batch", SQL, batch)).isInstanceOf(OptimisticLockingFailureException.class);
    }

    @Test
    void otherErrorsAreTranslatedExactlyLikeTheSpringDefault() {
        List<SQLException> others = List.of(
                new SQLIntegrityConstraintViolationException("Duplicate entry 'a' for key 'uq_users__email'", "23000", 1062),
                new SQLTransactionRollbackException("Deadlock found when trying to get lock", "40001", 1213),
                new SQLException("Lock wait timeout exceeded", "HY000", 1205),
                new SQLException("Some other server error", "HY000", 1105));

        for (SQLException other : others) {
            Class<?> ours = classOf(translator.translate("update", SQL, other));
            Class<?> theirs = classOf(springDefault.translate("update", SQL, other));
            assertThat(ours).as("오류 %d", other.getErrorCode())
                    .isNotEqualTo(OptimisticLockingFailureException.class)
                    .isEqualTo(theirs);
        }
    }

    /** 번역 결과의 클래스 — 분류하지 못하면 번역기는 null 을 돌려준다(호출자가 UncategorizedSQLException 으로 감싼다). */
    private static Class<?> classOf(DataAccessException translated) {
        return translated == null ? null : translated.getClass();
    }

    private static SQLException recordChanged() {
        return new SQLException("Record has changed since last read in table 'tasks'; try restarting transaction",
                "HY000", MariaDbSqlExceptionTranslator.RECORD_CHANGED_SINCE_LAST_READ);
    }
}
