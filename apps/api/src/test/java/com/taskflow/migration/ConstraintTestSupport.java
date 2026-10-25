package com.taskflow.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.taskflow.support.IntegrationTest;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * DB 제약 테스트 베이스 — 마이그레이션이 적용된 실제 MariaDB(싱글턴 컨테이너, D-030)에서 테스트마다 연결 하나를 열어
 * 트랜잭션 안에서 실행하고 **항상 롤백**한다. 같은 DB 를 쓰는 다른 통합 테스트에 데이터를 남기지 않는다.
 *
 * <p>MariaDB 는 FK·CHECK·UNIQUE 위반 시 그 문장만 되돌리고 트랜잭션은 계속 쓸 수 있어서, 한 테스트 안에서
 * "올바른 행은 통과 → 잘못된 행은 기대한 오류 코드로 거부"를 이어서 확인한다. 오류 코드(1048·1062·1451·1452·4025…)와 함께
 * 거부한 제약 이름까지 확인한다 — 다른 제약이 우연히 막아 통과하는 거짓 녹색을 막기 위해서다.
 */
abstract class ConstraintTestSupport extends IntegrationTest {

    static final int DUPLICATE_KEY = 1062;
    static final int ROW_IS_REFERENCED = 1451;
    static final int NO_REFERENCED_ROW = 1452;
    static final int CHECK_CONSTRAINT_FAILED = 4025;
    static final int OUT_OF_RANGE = 1264;
    static final int DATA_TOO_LONG = 1406;
    /** NOT NULL 컬럼에 명시적 NULL (strict 모드 — 기본값이 있어도 NULL 을 대신 넣지 않는다). */
    static final int COLUMN_CANNOT_BE_NULL = 1048;

    @Autowired
    DataSource dataSource;

    Connection connection;
    Fixture fx;

    @BeforeEach
    void openTransaction() throws SQLException {
        connection = dataSource.getConnection();
        connection.setAutoCommit(false);
        fx = new Fixture(connection);
    }

    @AfterEach
    void rollbackTransaction() throws SQLException {
        try {
            connection.rollback();
        } finally {
            connection.close();
        }
    }

    /** 성공해야 하는 문장. 영향받은 행 수를 돌려준다. */
    int ok(String sql, Object... args) {
        int[] updated = new int[1];
        assertThatCode(() -> updated[0] = fx.exec(sql, args)).as("성공해야 함: %s", sql).doesNotThrowAnyException();
        return updated[0];
    }

    /**
     * 실패해야 하는 문장 — MariaDB 오류 코드와, {@code constraint} 가 null 이 아니면 그 제약(또는 키) 이름이 메시지에 있어야 한다.
     */
    void rejects(int errorCode, String constraint, String sql, Object... args) {
        SQLException error = catchThrowableOfType(SQLException.class, () -> fx.exec(sql, args));
        assertThat((Throwable) error).as("거부돼야 함(%d %s): %s", errorCode, constraint, sql).isNotNull();
        assertThat(error.getErrorCode()).as("오류 코드 — %s", error.getMessage()).isEqualTo(errorCode);
        if (constraint != null) {
            assertThat(error.getMessage()).as("거부한 제약").contains(constraint);
        }
    }

    long count(String sql, Object... args) throws SQLException {
        return fx.count(sql, args);
    }

    /**
     * 프로젝트 하나를 중심으로 한 공통 세계: TEAM 워크스페이스(owner=OWNER, member·workspaceOnly=MEMBER),
     * 프로젝트 P(owner=MANAGER, member=MEMBER) 와 상태 4종, 같은 워크스페이스의 다른 프로젝트 Q 와 그 기본 상태.
     * {@code outsider} 는 어느 워크스페이스에도 속하지 않는다.
     */
    World world() throws SQLException {
        UUID owner = fx.user();
        UUID member = fx.user();
        UUID workspaceOnly = fx.user();
        UUID outsider = fx.user();
        UUID workspace = fx.teamWorkspace(owner);
        fx.addWorkspaceMember(workspace, member, "MEMBER");
        fx.addWorkspaceMember(workspace, workspaceOnly, "MEMBER");
        UUID project = fx.project(workspace, owner);
        fx.addProjectMember(project, workspace, member, "MEMBER");
        UUID todo = fx.status(project, "NOT_STARTED", true, 0);
        UUID doing = fx.status(project, "IN_PROGRESS", false, 1);
        UUID done = fx.status(project, "DONE", false, 2);
        UUID cancelled = fx.status(project, "CANCELLED", false, 3);
        UUID otherProject = fx.project(workspace, owner);
        UUID otherTodo = fx.status(otherProject, "NOT_STARTED", true, 0);
        return new World(owner, member, workspaceOnly, outsider, workspace, project, todo, doing, done, cancelled,
                otherProject, otherTodo);
    }

    record World(UUID owner, UUID member, UUID workspaceOnly, UUID outsider, UUID workspace, UUID project,
                 UUID todo, UUID doing, UUID done, UUID cancelled, UUID otherProject, UUID otherTodo) {
    }
}
