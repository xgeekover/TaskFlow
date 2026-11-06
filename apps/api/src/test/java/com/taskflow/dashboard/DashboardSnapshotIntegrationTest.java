package com.taskflow.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.DashboardApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 프로젝트 대시보드의 "한 시점" (D-081, ADR-011 §3.3): 활성 상태 목록(workflow)과 집계(task)는 다른 문장이라, 그 사이에 다른 트랜잭션이 새
 * 상태와 그 상태의 Task 를 커밋해도 응답의 숫자는 서로 맞아야 한다 — Σ {@code byStatus.count} = {@code taskCounts.total} = Σ
 * {@code byAssignee.taskCounts.total}. 끼어들기는 결정적이다: {@link InterleavingWorkflowQueryService} 가 상태 목록을 읽은 <b>직후</b> 별도
 * 트랜잭션({@code REQUIRES_NEW} — 다른 연결)으로 커밋한다. {@code REPEATABLE_READ} 를 빼면(READ COMMITTED) 집계가 새 Task 를 세고 상태
 * 목록에는 그 상태가 없어 Σ 상태별 < 전체가 된다.
 */
@Tag("D-081")
class DashboardSnapshotIntegrationTest extends DashboardClockIntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Test
    void statusesAndCountsComeFromOneSnapshotEvenIfAStatusAndATaskAreCommittedInBetween() {
        ProjectWorld world = ProjectWorld.create(new TestApi(mockMvc), "dsnap");
        TaskApi.createTask(world.pmember1(), world.p1(), "스냅샷 전 1");
        TaskApi.createTask(world.pmember1(), world.p1(), "스냅샷 전 2");
        UUID project = world.p1Id();
        UUID[] committed = new UUID[2];
        interleavingWorkflow.afterNextList(() -> {
            TransactionTemplate separate = new TransactionTemplate(transactionManager);
            separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            separate.executeWithoutResult(status -> {
                committed[0] = insertStatus(project);
                committed[1] = insertTask(project, committed[0], world.manager1().id());
            });
        });

        ApiResponse during = DashboardApi.projectDashboard(world.manager1(), world.p1());
        assertThat(committed).as("끼어들기가 실제로 돌았다").doesNotContainNull();
        assertThat(during.<List<String>>json("$.byStatus[*].status.id")).as("상태 목록을 읽은 순간의 활성 상태")
                .hasSize(4).doesNotContain(committed[0].toString());
        assertConsistent(during, 2);

        ApiResponse after = DashboardApi.projectDashboard(world.manager1(), world.p1());
        assertThat(after.<List<String>>json("$.byStatus[*].status.id")).as("다음 요청은 새 상태를 본다")
                .hasSize(5).endsWith(committed[0].toString());
        assertConsistent(after, 3);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private static void assertConsistent(ApiResponse dashboard, int expectedTotal) {
        int total = dashboard.<Integer>json("$.taskCounts.total");
        int byStatus = dashboard.<List<Integer>>json("$.byStatus[*].count").stream().mapToInt(Integer::intValue).sum();
        int byAssignee = dashboard.<List<Integer>>json("$.byAssignee[*].taskCounts.total").stream()
                .mapToInt(Integer::intValue).sum();
        assertThat(total).as("taskCounts.total").isEqualTo(expectedTotal);
        assertThat(byStatus).as("한 시점 — Σ byStatus.count = taskCounts.total").isEqualTo(total);
        assertThat(byAssignee).as("한 시점 — Σ byAssignee.taskCounts.total = taskCounts.total").isEqualTo(total);
    }

    /** 활성 상태 하나(기본 4종 뒤 — position 4, 기본 아님). 앱이 만들 수 있는 값만. */
    private UUID insertStatus(UUID projectId) {
        UUID id = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.of(2026, 11, 7, 3, 0);
        jdbc.sql("""
                INSERT INTO workflow_statuses (id, project_id, category, name_ko, name_en, position, is_default, version,
                                               created_at, updated_at)
                VALUES (:id, :p, 'NOT_STARTED', '끼어든 상태', 'Interleaved', 4, 0, 0, :now, :now)
                """).param("id", id).param("p", projectId).param("now", now).update();
        return id;
    }

    private UUID insertTask(UUID projectId, UUID statusId, UUID createdBy) {
        UUID id = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.of(2026, 11, 7, 3, 0);
        jdbc.sql("""
                INSERT INTO tasks (id, project_id, depth, parent_depth, status_id, status_category, title, position,
                                   created_by, created_at, updated_at)
                VALUES (:id, :p, 0, 0, :s, 'NOT_STARTED', '끼어든 Task', 1, :u, :now, :now)
                """).param("id", id).param("p", projectId).param("s", statusId).param("u", createdBy).param("now", now)
                .update();
        return id;
    }
}
