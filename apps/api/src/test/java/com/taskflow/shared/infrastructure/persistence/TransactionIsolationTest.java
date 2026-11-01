package com.taskflow.shared.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.MariaDbTestContainer;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.mariadb.MariaDBContainer;

/**
 * D-042: 앱 연결의 격리 수준은 READ COMMITTED 이고 서버 설정(cnf)에 기대지 않는다. 그리고 그것이 왜 필요한지 —
 * REPEATABLE READ 에서는 "읽은 뒤 버전 조건 UPDATE" 가 MariaDB 오류 1020 이 된다 — 를 실제 서버에서 재현하고, 그 오류가
 * 낙관적 잠금 실패로 번역되는지(→ 409, ProblemResponseTest) 확인한다.
 */
class TransactionIsolationTest extends IntegrationTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    DataSource dataSource;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Test
    void poolIsConfiguredForReadCommittedAndHandsOutReadCommittedSessions() {
        HikariDataSource pool = hikari();
        assertThat(pool.getTransactionIsolation()).isEqualTo("TRANSACTION_READ_COMMITTED");

        // 세션 값(@@transaction_isolation) — 자동 커밋 조회와 트랜잭션 안 조회 모두
        assertThat(sessionIsolation()).isEqualTo("READ-COMMITTED");
        String inTransaction = new TransactionTemplate(transactionManager).execute(status -> sessionIsolation());
        assertThat(inTransaction).isEqualTo("READ-COMMITTED");
    }

    @Test
    void newPhysicalConnectionsAreReadCommittedEvenWhenTheServerDefaultIsRepeatableRead() throws SQLException {
        MariaDBContainer container = MariaDbTestContainer.started();
        HikariDataSource pool = hikari();
        String appUrl = pool.getJdbcUrl();
        // 격리 옵션을 뺀 대조군 URL — LOCAL INFILE 끔(D-078 P6-S-03)만 남긴다(격리 수준과 무관)
        String urlWithoutOptions = appUrl.substring(0, appUrl.indexOf('?')) + "?"
                + MariaDbTestContainer.DRIVER_SAFETY_OPTIONS;

        try (Connection root = DriverManager.getConnection(rootUrl(container), "root", container.getPassword())) {
            String originalGlobal = scalar(root, "SELECT @@global.transaction_isolation");
            Set<String> existingSessions = appUserSessions(root, pool.getUsername());
            execute(root, "SET GLOBAL transaction_isolation = 'REPEATABLE-READ'");
            try {
                // 대조군: 격리 옵션 없이 연결하면 서버 기본값(REPEATABLE-READ)을 그대로 받는다.
                try (Connection plain = DriverManager.getConnection(urlWithoutOptions, pool.getUsername(),
                        pool.getPassword())) {
                    assertThat(scalar(plain, "SELECT @@session.transaction_isolation")).isEqualTo("REPEATABLE-READ");
                }
                // 앱 풀의 기존 연결을 버리게 하고 새 물리 연결을 받는다 — 서버 기본값과 무관하게 READ-COMMITTED.
                pool.getHikariPoolMXBean().softEvictConnections();
                try (Connection fresh = pool.getConnection()) {
                    assertThat(existingSessions).as("새 물리 연결이어야 한다")
                            .doesNotContain(scalar(fresh, "SELECT CONNECTION_ID()"));
                    assertThat(scalar(fresh, "SELECT @@session.transaction_isolation")).isEqualTo("READ-COMMITTED");
                }
            } finally {
                execute(root, "SET GLOBAL transaction_isolation = '" + originalGlobal + "'");
            }
        }
    }

    @Test
    void autoConfiguredJdbcAccessTranslatesMariaDbError1020ToOptimisticLockingFailure() {
        assertThat(jdbcTemplate.getExceptionTranslator()).isInstanceOf(MariaDbSqlExceptionTranslator.class);

        // 실제 서버가 낸 1020 이 드라이버·JdbcClient 를 거쳐 번역된다.
        assertThatThrownBy(() -> jdbc.sql("SIGNAL SQLSTATE 'HY000' SET MYSQL_ERRNO = 1020, "
                        + "MESSAGE_TEXT = 'Record has changed since last read in table ''probe'''").update())
                .isInstanceOf(OptimisticLockingFailureException.class)
                .rootCause().isInstanceOfSatisfying(SQLException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(1020));
    }

    @Test
    void underReadCommittedAStaleVersionUpdateMatchesNoRowAndTheRereadSeesTheCurrentVersion() {
        withProbeTable(table -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            long read = version(table);
            bumpVersionInAnotherSession(table);

            int updated = jdbc.sql("UPDATE " + table + " SET version = version + 1 WHERE id = 1 AND version = :version")
                    .param("version", read)
                    .update();

            assertThat(updated).isZero();
            // 재조회가 다른 세션이 커밋한 최신 version 을 본다 → 409 의 currentVersion 이 실제 값이 된다(ADR-011 §3.3).
            assertThat(version(table)).isEqualTo(read + 1);
        }));
    }

    @Test
    void underRepeatableReadTheSameRaceIsMariaDbError1020WhichIsTranslated() {
        withProbeTable(table -> {
            assertThat(jdbc.sql("SELECT @@innodb_snapshot_isolation").query(Integer.class).single())
                    .as("MariaDB 12.3 기본값 innodb_snapshot_isolation=ON 이 이 재현의 전제다").isEqualTo(1);
            TransactionTemplate repeatableRead = new TransactionTemplate(transactionManager);
            repeatableRead.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);

            assertThatThrownBy(() -> repeatableRead.executeWithoutResult(status -> {
                long read = version(table); // 스냅샷이 여기서 만들어진다
                bumpVersionInAnotherSession(table);
                jdbc.sql("UPDATE " + table + " SET version = version + 1 WHERE id = 1 AND version = :version")
                        .param("version", read)
                        .update();
            }))
                    .isInstanceOf(OptimisticLockingFailureException.class)
                    .rootCause().isInstanceOfSatisfying(SQLException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(1020));
        });
        // 트랜잭션이 끝나면 연결은 풀의 기본 격리 수준으로 돌아간다.
        assertThat(sessionIsolation()).isEqualTo("READ-COMMITTED");
    }

    // ── 도우미 ──────────────────────────────────────────────────────────────────

    private HikariDataSource hikari() {
        try {
            return dataSource.unwrap(HikariDataSource.class);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private String sessionIsolation() {
        return jdbc.sql("SELECT @@session.transaction_isolation").query(String.class).single();
    }

    private long version(String table) {
        return jdbc.sql("SELECT version FROM " + table + " WHERE id = 1").query(Long.class).single();
    }

    /** 다른 연결(자동 커밋)에서 같은 행의 version 을 올리고 커밋한다 — 동시 수정의 "다른 사용자". */
    private void bumpVersionInAnotherSession(String table) {
        try (Connection other = dataSource.getConnection(); Statement statement = other.createStatement()) {
            other.setAutoCommit(true);
            assertThat(statement.executeUpdate("UPDATE " + table + " SET version = version + 1 WHERE id = 1")).isOne();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 두 세션이 같은 행을 봐야 하므로 임시 테이블(세션 전용)이 아닌 실제 테이블을 만들고 끝나면 지운다. 테스트는 순차 실행이고
     * 스키마 스냅샷 테스트와 겹치지 않는다.
     */
    private void withProbeTable(Consumer<String> body) {
        String table = "isolation_probe_" + Long.toHexString(System.nanoTime());
        jdbc.sql("CREATE TABLE " + table + " (id INT NOT NULL PRIMARY KEY, version BIGINT NOT NULL) ENGINE=InnoDB").update();
        try {
            jdbc.sql("INSERT INTO " + table + " (id, version) VALUES (1, 0)").update();
            body.accept(table);
        } finally {
            jdbc.sql("DROP TABLE IF EXISTS " + table).update();
        }
    }

    private static String rootUrl(MariaDBContainer container) {
        return MariaDbTestContainer.serverUrl(); // container 의 서버 — LOCAL INFILE 끔(D-078 P6-S-03)
    }

    private static Set<String> appUserSessions(Connection root, String user) throws SQLException {
        Set<String> ids = new HashSet<>();
        try (Statement statement = root.createStatement();
                ResultSet rs = statement.executeQuery(
                        "SELECT ID FROM information_schema.PROCESSLIST WHERE USER = '" + user + "'")) {
            while (rs.next()) {
                ids.add(rs.getString(1));
            }
        }
        return ids;
    }

    private static String scalar(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
