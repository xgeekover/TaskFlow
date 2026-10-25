package com.taskflow.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.MariaDbTestContainer;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.mariadb.MariaDBContainer;

/**
 * 깊이 1 가드(D-017, D-041 P-01)가 동시 요청 경쟁에서도 깨지지 않음을 READ COMMITTED(D-042)에서 확인한다.
 * 두 세션이 서로 반대 방향의 변경("A 아래 자식 추가" ↔ "A 를 하위로 변경")을 동시에 시도하면 FK 검사 잠금 때문에
 * 뒤쪽이 앞쪽 커밋을 기다렸다가 FK 오류로 실패해야 한다. 뒤쪽 세션이 실제로 잠금 대기(LOCK WAIT)에 들어간 것을
 * root 관찰 연결로 확인한 뒤 앞쪽을 커밋한다 — 타이밍 운으로 통과하지 않게.
 *
 * <p>여러 연결이 서로의 변경을 봐야 하므로 이 테스트만 실제로 커밋하고, 끝나면 만든 행을 모두 지운다.
 */
class DepthGuardConcurrencyTest extends IntegrationTest {

    private static final String TS = Fixture.TS;
    private static final String INSERT_CHILD = "INSERT INTO tasks (id, project_id, parent_task_id, depth, status_id, status_category, title, position, created_by, created_at, updated_at) "
            + "VALUES (?, ?, ?, 1, ?, 'NOT_STARTED', 'child', 1, ?, ?, ?)";
    private static final String MAKE_SUBTASK = "UPDATE tasks SET parent_task_id = ?, depth = 1, version = version + 1 WHERE id = ?";

    @Autowired
    DataSource dataSource;

    private UUID owner;
    private UUID workspace;
    private UUID project;
    private UUID status;
    private ExecutorService executor;

    @BeforeEach
    void createCommittedWorld() throws SQLException {
        executor = Executors.newSingleThreadExecutor();
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(true);
            Fixture fx = new Fixture(c);
            owner = fx.user();
            workspace = fx.teamWorkspace(owner);
            project = fx.project(workspace, owner);
            status = fx.status(project, "NOT_STARTED", true, 0);
        }
    }

    @AfterEach
    void deleteCommittedWorld() throws SQLException {
        executor.shutdownNow();
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(true);
            Fixture fx = new Fixture(c);
            fx.exec("DELETE FROM tasks WHERE project_id = ? AND parent_task_id IS NOT NULL", project);
            fx.exec("DELETE FROM tasks WHERE project_id = ?", project);
            fx.exec("DELETE FROM workflow_statuses WHERE project_id = ?", project);
            fx.exec("DELETE FROM project_settings WHERE project_id = ?", project);
            fx.exec("DELETE FROM project_members WHERE project_id = ?", project);
            fx.exec("DELETE FROM projects WHERE id = ?", project);
            fx.exec("DELETE FROM workspace_members WHERE workspace_id = ?", workspace);
            fx.exec("DELETE FROM workspaces WHERE id = ?", workspace);
            fx.exec("DELETE FROM users WHERE id = ?", owner);
        }
    }

    @Test
    @DisplayName("INV-14: 'A 아래 자식 추가'가 먼저면, 동시에 'A 를 하위로 변경'은 잠금 대기 후 1451 로 실패")
    void childInsertWinsOverReparenting() throws Exception {
        UUID a = committedTopLevelTask();
        UUID b = committedTopLevelTask();
        UUID child = UUID.randomUUID();

        try (Connection first = readCommitted(); Connection second = readCommitted()) {
            new Fixture(first).exec(INSERT_CHILD, child, project, a, status, owner, TS, TS);

            Future<SQLException> reparent = executor.submit(() -> attempt(second, MAKE_SUBTASK, b, a));
            awaitLockWait();
            first.commit();

            SQLException error = reparent.get(30, TimeUnit.SECONDS);
            assertThat((Throwable) error).as("A 를 하위로 바꾸는 세션은 실패해야 한다").isNotNull();
            assertThat(error.getErrorCode()).isEqualTo(ConstraintTestSupport.ROW_IS_REFERENCED);
            assertThat(error.getMessage()).contains("fk_tasks__tasks__parent");
        }
        assertDepth(a, 0);
        assertDepth(child, 1);
    }

    @Test
    @DisplayName("INV-14: 'A 를 하위로 변경'이 먼저면, 동시에 'A 아래 자식 추가'는 잠금 대기 후 1452 로 실패")
    void reparentingWinsOverChildInsert() throws Exception {
        UUID a = committedTopLevelTask();
        UUID b = committedTopLevelTask();
        UUID child = UUID.randomUUID();

        try (Connection first = readCommitted(); Connection second = readCommitted()) {
            new Fixture(first).exec(MAKE_SUBTASK, b, a);

            Future<SQLException> insertChild = executor.submit(() -> attempt(second, INSERT_CHILD, child, project, a, status, owner, TS, TS));
            awaitLockWait();
            first.commit();

            SQLException error = insertChild.get(30, TimeUnit.SECONDS);
            assertThat((Throwable) error).as("하위가 된 A 아래 자식을 넣는 세션은 실패해야 한다").isNotNull();
            assertThat(error.getErrorCode()).isEqualTo(ConstraintTestSupport.NO_REFERENCED_ROW);
            assertThat(error.getMessage()).contains("fk_tasks__tasks__parent");
        }
        assertDepth(a, 1);
    }

    private UUID committedTopLevelTask() throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(true);
            return new Fixture(c).task(project, status, "NOT_STARTED", owner);
        }
    }

    /** D-042: 앱 연결의 격리 수준은 READ COMMITTED. 서버 기본값에 기대지 않고 명시한다. */
    private Connection readCommitted() throws SQLException {
        Connection c = dataSource.getConnection();
        c.setAutoCommit(false);
        c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT @@transaction_isolation")) {
            rs.next();
            assertThat(rs.getString(1)).isEqualTo("READ-COMMITTED");
        }
        try (Statement s = c.createStatement()) {
            s.execute("SET SESSION innodb_lock_wait_timeout = 20");
        }
        return c;
    }

    /** 문장을 실행하고 커밋한다. 실패하면 롤백하고 그 예외를 돌려준다. */
    private static SQLException attempt(Connection connection, String sql, Object... args) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            Fixture.bind(statement, args);
            statement.executeUpdate();
            connection.commit();
            return null;
        } catch (SQLException e) {
            connection.rollback();
            return e;
        }
    }

    /** 다른 세션이 잠금을 기다리는 상태(LOCK WAIT)에 들어갈 때까지 root 로 관찰한다. */
    private static void awaitLockWait() throws Exception {
        MariaDBContainer container = MariaDbTestContainer.started();
        String url = "jdbc:mariadb://" + container.getHost() + ":" + container.getMappedPort(MariaDbTestContainer.PORT) + "/";
        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        try (Connection root = DriverManager.getConnection(url, "root", container.getPassword());
             PreparedStatement waiting = root.prepareStatement("SELECT COUNT(*) FROM information_schema.INNODB_TRX WHERE trx_state = 'LOCK WAIT'")) {
            while (Instant.now().isBefore(deadline)) {
                try (ResultSet rs = waiting.executeQuery()) {
                    rs.next();
                    if (rs.getLong(1) > 0) {
                        return;
                    }
                }
                Thread.sleep(50);
            }
        }
        throw new AssertionError("뒤쪽 세션이 잠금 대기에 들어가지 않았다 — FK 검사가 잠금을 잡지 않았거나 이미 끝났다");
    }

    private void assertDepth(UUID task, int expected) throws SQLException {
        try (Connection c = dataSource.getConnection();
             PreparedStatement s = c.prepareStatement("SELECT depth FROM tasks WHERE id = ?")) {
            s.setString(1, task.toString());
            try (ResultSet rs = s.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isEqualTo(expected);
            }
        }
    }
}
