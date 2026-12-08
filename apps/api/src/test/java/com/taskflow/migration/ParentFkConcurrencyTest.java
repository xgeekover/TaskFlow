package com.taskflow.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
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

/**
 * 부모 FK 가드(INV-14 — V11 뒤: 같은 프로젝트 + 자기 자신 금지, D-019·D-128)가 동시 요청 경쟁에서도 깨지지 않음을 READ COMMITTED(D-042)에서
 * 확인한다. 가드는 {@code V11__task_hierarchy_multi_level.sql} 이 다시 만든 복합 FK {@code fk_tasks__tasks__parent}
 * ({@code (project_id, parent_task_id) → tasks(project_id, id)} — 같은 프로젝트 무결성은 복합 FK 로 DB 가 강제한다, D-019)와
 * {@code ck_tasks__not_own_parent} 다. 옛 이름 {@code DepthGuardConcurrencyTest} — 깊이 가드가 V11 에서 사라져 WBS-15 에서 이름을 바꿨다
 * (WBS-02 리뷰 R5). V11 전에는 이 클래스가 깊이 1 경쟁("A 아래 자식 추가" ↔ "A 를 하위로 변경")을 DB 가 막는 것을 봤다 — V11 이 깊이 장치
 * (depth·parent_depth·복합 FK)를 지워 깊이·순환은 잠금 아래 앱 불변식이 됐다(D-133, 지금은 {@code TaskService} 의 깊이 1 규칙). 남은 DB
 * 가드는 부모 FK {@code (project_id, parent_task_id) → tasks(project_id, id)} 와 {@code ck_tasks__not_own_parent} 다: 커밋 전 부모를
 * 가리키는 자식은 그 부모의 결말을 기다리고(롤백되면 고아 없이 1452), 커밋 전 자식이 있는 부모는 다른 프로젝트로 옮길 수 없다(1451).
 * 뒤쪽 세션이 실제로 잠금 대기(LOCK WAIT)에 들어간 것을 root 관찰 연결로 확인한 뒤 앞쪽을 끝낸다 — 타이밍 운으로 통과하지
 * 않게({@link LockWaits} — 관찰 간격이 InnoDB 캐시의 100ms 최소 유휴 시간보다 길어야 하는 이유도 거기 있다).
 *
 * <p>여러 연결이 서로의 변경을 봐야 하므로 이 테스트만 실제로 커밋하고, 끝나면 만든 행을 모두 지운다. 경쟁 연결의 잠금 대기 상한(세션
 * 20초)도 풀에 돌려주기 전에 서버 기본값으로 되돌린다({@link #readCommitted()} — WBS-15 리뷰 L3).
 */
class ParentFkConcurrencyTest extends IntegrationTest {

    private static final String TS = Fixture.TS;
    private static final String INSERT_TASK = "INSERT INTO tasks (id, project_id, parent_task_id, status_id, status_category, title, position, wbs_position, created_by, created_at, updated_at) "
            + "VALUES (?, ?, ?, ?, 'NOT_STARTED', 'task', 1, 65536, ?, ?, ?)";
    private static final String MOVE_TO_PROJECT = "UPDATE tasks SET project_id = ?, status_id = ?, version = version + 1 WHERE id = ?";

    @Autowired
    DataSource dataSource;

    private UUID owner;
    private UUID workspace;
    private UUID project;
    private UUID status;
    private UUID otherProject;
    private UUID otherStatus;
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
            otherProject = fx.project(workspace, owner);
            otherStatus = fx.status(otherProject, "NOT_STARTED", true, 0);
        }
    }

    @AfterEach
    void deleteCommittedWorld() throws SQLException {
        executor.shutdownNow();
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(true);
            Fixture fx = new Fixture(c);
            for (UUID p : new UUID[] {project, otherProject}) {
                fx.exec("DELETE FROM tasks WHERE project_id = ? AND parent_task_id IS NOT NULL", p);
                fx.exec("DELETE FROM tasks WHERE project_id = ?", p);
                fx.exec("DELETE FROM workflow_statuses WHERE project_id = ?", p);
                fx.exec("DELETE FROM project_settings WHERE project_id = ?", p);
                fx.exec("DELETE FROM project_members WHERE project_id = ?", p);
                fx.exec("DELETE FROM projects WHERE id = ?", p);
            }
            fx.exec("DELETE FROM workspace_members WHERE workspace_id = ?", workspace);
            fx.exec("DELETE FROM workspaces WHERE id = ?", workspace);
            fx.exec("DELETE FROM users WHERE id = ?", owner);
        }
    }

    @Test
    @DisplayName("INV-14: 커밋 전 부모를 가리키는 자식 INSERT 는 잠금 대기 후, 부모가 롤백되면 1452 — 고아 하위 Task 없음")
    void childOfARolledBackParentIsRejected() throws Exception {
        UUID parent = UUID.randomUUID();
        UUID child = UUID.randomUUID();

        try (Connection first = readCommitted(); Connection second = readCommitted()) {
            new Fixture(first).exec(INSERT_TASK, parent, project, null, status, owner, TS, TS);

            Future<SQLException> insertChild = executor.submit(() -> attempt(second, INSERT_TASK, child, project, parent, status, owner, TS, TS));
            LockWaits.awaitAtLeast(1, "자식을 넣는 세션이 FK 검사에서 커밋 안 된 부모 행을 기다려야 한다");
            first.rollback();

            SQLException error = insertChild.get(30, TimeUnit.SECONDS);
            assertThat((Throwable) error).as("롤백된 부모 아래 자식은 실패해야 한다").isNotNull();
            assertThat(error.getErrorCode()).isEqualTo(ConstraintTestSupport.NO_REFERENCED_ROW);
            assertThat(error.getMessage()).contains("fk_tasks__tasks__parent");
        }
        assertThat(rows(parent)).isZero();
        assertThat(rows(child)).isZero();
    }

    @Test
    @DisplayName("INV-14: 'A 아래 자식 추가'가 먼저면, 동시에 'A 를 다른 프로젝트로'는 잠금 대기 후 1451 — 부모·자식은 같은 프로젝트")
    void childInsertWinsOverMovingTheParentToAnotherProject() throws Exception {
        UUID a = committedTopLevelTask();
        UUID child = UUID.randomUUID();

        try (Connection first = readCommitted(); Connection second = readCommitted()) {
            new Fixture(first).exec(INSERT_TASK, child, project, a, status, owner, TS, TS);

            Future<SQLException> move = executor.submit(() -> attempt(second, MOVE_TO_PROJECT, otherProject, otherStatus, a));
            LockWaits.awaitAtLeast(1, "A 를 옮기는 세션이 FK 검사에서 커밋 안 된 자식 행을 기다려야 한다");
            first.commit();

            SQLException error = move.get(30, TimeUnit.SECONDS);
            assertThat((Throwable) error).as("자식이 있는 A 를 다른 프로젝트로 옮기는 세션은 실패해야 한다").isNotNull();
            assertThat(error.getErrorCode()).isEqualTo(ConstraintTestSupport.ROW_IS_REFERENCED);
            assertThat(error.getMessage()).contains("fk_tasks__tasks__parent");
        }
        assertThat(projectOf(a)).isEqualTo(project);
        assertThat(projectOf(child)).isEqualTo(project);
    }

    @Test
    @DisplayName("INV-14: 'A 를 다른 프로젝트로'가 먼저면, 동시에 '(원래 프로젝트의) A 아래 자식 추가'는 잠금 대기 후 1452")
    void movingTheParentToAnotherProjectWinsOverChildInsert() throws Exception {
        UUID a = committedTopLevelTask();
        UUID child = UUID.randomUUID();

        try (Connection first = readCommitted(); Connection second = readCommitted()) {
            new Fixture(first).exec(MOVE_TO_PROJECT, otherProject, otherStatus, a);

            Future<SQLException> insertChild = executor.submit(() -> attempt(second, INSERT_TASK, child, project, a, status, owner, TS, TS));
            LockWaits.awaitAtLeast(1, "A 아래 자식을 넣는 세션이 FK 검사에서 옮겨지는 중인 A 를 기다려야 한다");
            first.commit();

            SQLException error = insertChild.get(30, TimeUnit.SECONDS);
            assertThat((Throwable) error).as("다른 프로젝트로 간 A 를 원래 프로젝트에서 부모로 쓰는 세션은 실패해야 한다").isNotNull();
            assertThat(error.getErrorCode()).isEqualTo(ConstraintTestSupport.NO_REFERENCED_ROW);
            assertThat(error.getMessage()).contains("fk_tasks__tasks__parent");
        }
        assertThat(projectOf(a)).isEqualTo(otherProject);
        assertThat(rows(child)).isZero();
    }

    @Test
    @DisplayName("INV-14: 자기 자신을 부모로 두는 INSERT·UPDATE 는 커밋된 행에서도 4025 (ck_tasks__not_own_parent)")
    void selfReferenceIsRejected() throws Exception {
        UUID a = committedTopLevelTask();
        UUID self = UUID.randomUUID();
        try (Connection c = readCommitted()) {
            SQLException insert = attempt(c, INSERT_TASK, self, project, self, status, owner, TS, TS);
            assertThat((Throwable) insert).isNotNull();
            assertThat(insert.getErrorCode()).isEqualTo(ConstraintTestSupport.CHECK_CONSTRAINT_FAILED);
            assertThat(insert.getMessage()).contains("ck_tasks__not_own_parent");
            SQLException update = attempt(c, "UPDATE tasks SET parent_task_id = id WHERE id = ?", a);
            assertThat((Throwable) update).isNotNull();
            assertThat(update.getErrorCode()).isEqualTo(ConstraintTestSupport.CHECK_CONSTRAINT_FAILED);
            assertThat(update.getMessage()).contains("ck_tasks__not_own_parent");
        }
        assertThat(rows(self)).isZero();
    }

    private UUID committedTopLevelTask() throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(true);
            return new Fixture(c).task(project, status, "NOT_STARTED", owner);
        }
    }

    /**
     * D-042: 앱 연결의 격리 수준은 READ COMMITTED. 서버 기본값에 기대지 않고 명시한다. 잠금 대기 상한은 이 연결에서만 20초로 줄인다 — 엉킨
     * 경쟁이 서버 기본(50초)까지 끌지 않게. 연결은 앱 풀(Hikari)의 것이고, 풀은 돌려받은 연결의 자동 커밋·격리 수준은 되돌리지만 세션 변수는
     * 되돌리지 않는다: 그대로 두면 같은 물리 연결을 다음에 빌리는 테스트·요청이 20초를 물려받는다({@link LockWaits#assertLockWaitTimeoutOutlasts}
     * 가 연결 하나만 보는 이유). 그래서 돌려주는 연결의 {@code close()} 는 먼저 {@code SET SESSION innodb_lock_wait_timeout = DEFAULT}
     * (전역 값)로 되돌리고, finally 에서 풀에 돌려준다(WBS-15 리뷰 L3).
     */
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
        return restoringLockWaitTimeoutOnClose(c);
    }

    /** {@code close()} 만 가로채는 연결 — 세션의 잠금 대기 상한을 되돌린 뒤 풀에 돌려준다. 다른 호출은 그대로 넘긴다. */
    private static Connection restoringLockWaitTimeoutOnClose(Connection pooled) {
        InvocationHandler handler = (proxy, method, args) -> {
            if (method.getName().equals("close") && !pooled.isClosed()) {
                try (Statement s = pooled.createStatement()) {
                    s.execute("SET SESSION innodb_lock_wait_timeout = DEFAULT");
                } finally {
                    pooled.close();
                }
                return null;
            }
            try {
                return method.invoke(pooled, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        };
        return (Connection) Proxy.newProxyInstance(ParentFkConcurrencyTest.class.getClassLoader(),
                new Class<?>[] {Connection.class}, handler);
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

    private long rows(UUID task) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            return new Fixture(c).count("SELECT COUNT(*) FROM tasks WHERE id = ?", task);
        }
    }

    private UUID projectOf(UUID task) throws SQLException {
        try (Connection c = dataSource.getConnection();
             PreparedStatement s = c.prepareStatement("SELECT project_id FROM tasks WHERE id = ?")) {
            s.setString(1, task.toString());
            try (ResultSet rs = s.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return UUID.fromString(rs.getString(1));
            }
        }
    }
}
