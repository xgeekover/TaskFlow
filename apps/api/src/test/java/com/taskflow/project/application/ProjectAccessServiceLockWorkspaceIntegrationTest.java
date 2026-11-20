package com.taskflow.project.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * P8-FIX-B11 ⑨(P8-T02 리뷰 c2 N4) — 공개 API {@link ProjectAccessService#lockWorkspaceForUpdate}(첨부 용량 판정의 첫 행 잠금, D-092)를 직접
 * 부른다: 트랜잭션 밖이면 {@code MANDATORY} 의 {@link IllegalTransactionStateException}, 없는 프로젝트면 프로젝트의 404
 * {@code RESOURCE_NOT_FOUND}("Project was not found." — 워크스페이스 잠금에 닿기 전: 그 길의 404 는 "Workspace was not found." 다), 있는
 * 프로젝트면 그 워크스페이스 ID 를 돌려주고 그 행을 트랜잭션 끝까지 배타로 잠근다(다른 연결의 {@code FOR UPDATE NOWAIT} 가 잠금 충돌로 실패 — MariaDB
 * 오류 {@value #LOCK_CONFLICT_ERROR_CODE}, 실행으로 확인 — P8-FIX-B11 리뷰 c1 R3).
 */
class ProjectAccessServiceLockWorkspaceIntegrationTest extends IntegrationTest {

    private static final String LOCK_WORKSPACE_NOWAIT = "SELECT id FROM workspaces WHERE id = ? FOR UPDATE NOWAIT";

    /** MariaDB 가 {@code NOWAIT} 잠금 충돌에 주는 오류 번호({@code ER_LOCK_WAIT_TIMEOUT}). */
    static final int LOCK_CONFLICT_ERROR_CODE = 1205;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ProjectAccessService access;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    DataSource dataSource;

    @Test
    void aCallOutsideATransactionFailsImmediately() {
        ProjectWorld world = ProjectWorld.create(new TestApi(mockMvc), "b11lockout");

        assertThatThrownBy(() -> access.lockWorkspaceForUpdate(world.p1Id())).as("트랜잭션 밖(MANDATORY)")
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> access.lockWorkspaceForUpdate(UUID.randomUUID())).as("없는 프로젝트도 먼저 트랜잭션 판정")
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void anUnknownProjectIsTheProjectNotFoundBeforeAnyWorkspaceLock() {
        Throwable failure = catchThrowable(() -> transactions.executeWithoutResult(
                status -> access.lockWorkspaceForUpdate(UUID.randomUUID())));

        assertThat(failure).isInstanceOf(DomainException.class);
        DomainException notFound = (DomainException) failure;
        assertThat(notFound.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(notFound.detail()).as("프로젝트 조회에서 거절 — 워크스페이스 잠금(그 404 는 'Workspace was not found.')에 닿지 않는다")
                .isEqualTo("Project was not found.");
    }

    @Test
    void anExistingProjectLocksItsWorkspaceRowUntilTheTransactionEnds() {
        ProjectWorld world = ProjectWorld.create(new TestApi(mockMvc), "b11lockin");

        UUID locked = transactions.execute(status -> {
            UUID workspaceId = access.lockWorkspaceForUpdate(world.p1Id());
            assertThatThrownBy(() -> lockFromAnotherConnection(workspaceId)).as("트랜잭션 안 — 다른 연결은 그 워크스페이스 행을 잠그지 못한다")
                    .isInstanceOfSatisfying(SQLException.class, conflict -> {
                        assertThat(conflict.getErrorCode()).as("잠금 충돌의 오류 번호").isEqualTo(LOCK_CONFLICT_ERROR_CODE);
                        assertThat(conflict.getSQLState()).as("잠금 충돌의 SQLState").isEqualTo("HY000");
                    });
            return workspaceId;
        });

        assertThat(locked).as("돌려준 ID 는 프로젝트의 워크스페이스").isEqualTo(world.w1Id());
        assertThatCode(() -> lockFromAnotherConnection(locked)).as("트랜잭션이 끝나면 잠금이 풀린다").doesNotThrowAnyException();
    }

    /** 트랜잭션에 묶이지 않은 새 연결(자동 커밋)로 그 워크스페이스 행을 기다리지 않고 잠근다 — 잠겨 있으면 {@link SQLException}. */
    private void lockFromAnotherConnection(UUID workspaceId) throws SQLException {
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement = connection.prepareStatement(LOCK_WORKSPACE_NOWAIT)) {
            statement.setString(1, workspaceId.toString());
            try (var rows = statement.executeQuery()) {
                assertThat(rows.next()).as("전제 — 워크스페이스 행이 있다").isTrue();
            }
        }
    }
}
