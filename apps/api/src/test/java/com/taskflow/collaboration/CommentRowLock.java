package com.taskflow.collaboration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import javax.sql.DataSource;

/**
 * 결정적 잠금 테스트의 "앞쪽 트랜잭션"(milestone 의 {@code RowLockBlocker} 와 같은 방식 — D-059: 타이밍 운에 기대지 않는다) — 별도 연결이
 * 행 잠금을 쥔 채 요청을 보내고, 요청이 그 잠금을 기다리는지({@code support.LockWaits})를 본 뒤에 놓는다. 닫으면 롤백한다.
 *
 * <p>⚠ 가드(요청의 {@code FOR UPDATE})가 있는지를 볼 때는 <b>공유</b> 잠금으로 쥔다 — 요청의 FK 검사(공유)는 공유 잠금을 기다리지 않으므로
 * 가드를 빼면 대기가 보이지 않아 실패한다(배타로 쥐면 FK 검사도 기다려 가드를 빼도 대기가 보일 수 있다 — D-062 실측).
 */
final class CommentRowLock implements AutoCloseable {

    static final String COMMENT_SHARE = "SELECT id FROM task_comments WHERE id = ? LOCK IN SHARE MODE";
    static final String COMMENT_EXCLUSIVE = "SELECT id FROM task_comments WHERE id = ? FOR UPDATE";
    static final String TASK_EXCLUSIVE = "SELECT id FROM tasks WHERE id = ? FOR UPDATE";

    private final Connection connection;

    private CommentRowLock(Connection connection) {
        this.connection = connection;
    }

    /** {@code sql}(잠금 SELECT 한 문장, 인자 하나)로 행을 잠근 트랜잭션을 연다 — 잠근 행이 없으면 실패. */
    static CommentRowLock lock(DataSource dataSource, String sql, String id) throws SQLException {
        Connection connection = dataSource.getConnection();
        connection.setAutoCommit(false);
        CommentRowLock lock = new CommentRowLock(connection);
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, id);
            try (ResultSet resultSet = statement.executeQuery()) {
                assertThat(resultSet.next()).as("잠근 행: %s", sql).isTrue();
            }
        } catch (SQLException | RuntimeException e) {
            lock.close();
            throw e;
        }
        return lock;
    }

    /** 같은 트랜잭션에서 쓰기 한 문장(인자는 문자열로 바인딩 — UUID·시각 문자열). */
    void execute(String sql, String... parameters) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setString(i + 1, parameters[i]);
            }
            assertThat(statement.executeUpdate()).as("바뀐 행: %s", sql).isEqualTo(1);
        }
    }

    /** 커밋하고 잠금을 놓는다. */
    void release() throws SQLException {
        connection.commit();
    }

    @Override
    public void close() throws SQLException {
        try {
            connection.rollback();
        } finally {
            connection.close();
        }
    }
}
