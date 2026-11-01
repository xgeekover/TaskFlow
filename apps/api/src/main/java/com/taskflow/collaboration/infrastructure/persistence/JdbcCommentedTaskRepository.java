package com.taskflow.collaboration.infrastructure.persistence;

import com.taskflow.collaboration.application.port.CommentedTaskRepository;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code tasks} 읽기 전용 JDBC 어댑터 — 하위 모듈(task) 테이블의 읽기(overview §3.4 R1). 쓰지 않는다(W1 — {@code tasks} 는 task 소유).
 *
 * <p>공유 잠금 문장은 {@code FORCE INDEX (PRIMARY)} 로 <b>클러스터드 인덱스의 그 행</b>을 잠근다: 열 목록·조건이 보조 인덱스
 * ({@code uq_tasks__project_id_id})만으로 답할 수 있으면 옵티마이저가 그 인덱스를 골라 보조 인덱스 레코드만 공유 잠금할 수 있는데, 그러면
 * Task 보관의 {@code FOR UPDATE}(기본 키)·{@code UPDATE} 와 충돌하지 않아 직렬화가 깨진다(JdbcTaskRepository 의 P3-S-01 실측과 같은 이유 —
 * ADR-011 §3.4 ④).
 */
@Repository
public class JdbcCommentedTaskRepository implements CommentedTaskRepository {

    private final JdbcClient jdbc;

    public JdbcCommentedTaskRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<UUID> findProjectId(UUID taskId) {
        return jdbc.sql("SELECT project_id FROM tasks WHERE id = :id")
                .param("id", taskId)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "project_id"))
                .optional();
    }

    @Override
    public Optional<CommentedTask> lockForShare(UUID projectId, UUID taskId) {
        return jdbc.sql("""
                SELECT id, project_id, archived_at
                  FROM tasks FORCE INDEX (PRIMARY)
                 WHERE id = :id AND project_id = :projectId
                 LOCK IN SHARE MODE
                """)
                .param("id", taskId)
                .param("projectId", projectId)
                .query((rs, rowNum) -> new CommentedTask(JdbcValues.getUuid(rs, "id"),
                        JdbcValues.getUuid(rs, "project_id"), JdbcValues.getInstant(rs, "archived_at") != null))
                .optional();
    }
}
