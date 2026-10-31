package com.taskflow.workflow.infrastructure.persistence;

import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.workflow.application.port.WorkflowTransitionRepository;
import com.taskflow.workflow.domain.WorkflowTransition;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code workflow_transitions} JDBC 어댑터 (스키마 명세 §2.15). 기본 키 {@code (project_id, from_status_id, to_status_id)} 가 중복을,
 * 복합 FK 가 "같은 프로젝트의 상태"를 DB 에서 강제한다(D-019). 보관된 상태로의 전환이 없게 하는 것은 앱이다(교체 때 활성 상태만 받고,
 * 상태를 보관하면 그 상태가 들어간 행을 지운다).
 */
@Repository
public class JdbcWorkflowTransitionRepository implements WorkflowTransitionRepository {

    private final JdbcClient jdbc;

    public JdbcWorkflowTransitionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<WorkflowTransition> list(UUID projectId) {
        return jdbc.sql("""
                SELECT from_status_id, to_status_id FROM workflow_transitions
                 WHERE project_id = :projectId
                 ORDER BY from_status_id, to_status_id
                """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> new WorkflowTransition(JdbcValues.getUuid(rs, "from_status_id"),
                        JdbcValues.getUuid(rs, "to_status_id")))
                .list();
    }

    @Override
    public boolean exists(UUID projectId, WorkflowTransition transition) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM workflow_transitions
                 WHERE project_id = :projectId AND from_status_id = :from AND to_status_id = :to
                """)
                .param("projectId", projectId)
                .param("from", transition.fromStatusId())
                .param("to", transition.toStatusId())
                .query(Long.class)
                .single() > 0;
    }

    @Override
    public void insert(UUID projectId, Collection<WorkflowTransition> transitions, Instant createdAt) {
        for (WorkflowTransition transition : transitions) {
            jdbc.sql("""
                    INSERT INTO workflow_transitions (project_id, from_status_id, to_status_id, created_at)
                    VALUES (:projectId, :from, :to, :createdAt)
                    """)
                    .param("projectId", projectId)
                    .param("from", transition.fromStatusId())
                    .param("to", transition.toStatusId())
                    .param("createdAt", JdbcValues.utc(createdAt))
                    .update();
        }
    }

    @Override
    public void delete(UUID projectId, Collection<WorkflowTransition> transitions) {
        for (WorkflowTransition transition : transitions) {
            jdbc.sql("""
                    DELETE FROM workflow_transitions
                     WHERE project_id = :projectId AND from_status_id = :from AND to_status_id = :to
                    """)
                    .param("projectId", projectId)
                    .param("from", transition.fromStatusId())
                    .param("to", transition.toStatusId())
                    .update();
        }
    }

    /** 출발 쪽은 기본 키 접두, 도착 쪽은 {@code ix_workflow_transitions__project_id_to_status_id} 로 — 두 문장으로 나눠 지운다. */
    @Override
    public int deleteInvolving(UUID projectId, UUID statusId) {
        int fromRows = jdbc.sql("DELETE FROM workflow_transitions WHERE project_id = :projectId AND from_status_id = :id")
                .param("projectId", projectId)
                .param("id", statusId)
                .update();
        int toRows = jdbc.sql("DELETE FROM workflow_transitions WHERE project_id = :projectId AND to_status_id = :id")
                .param("projectId", projectId)
                .param("id", statusId)
                .update();
        return fromRows + toRows;
    }
}
