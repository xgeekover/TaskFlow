package com.taskflow.task.infrastructure.persistence;

import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.task.application.port.TaskCommentLockRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 댓글 쓰기용 Task 행 공유 잠금 (P6-T02 2단계 — {@code TaskComments}).
 *
 * <p>{@code FORCE INDEX (PRIMARY)} 로 <b>클러스터드 인덱스의 그 행</b>을 잠근다: 조건·열이 보조 인덱스({@code uq_tasks__project_id_id})만으로
 * 답할 수 있으면 옵티마이저가 그 인덱스를 골라 보조 인덱스 레코드만 공유 잠금할 수 있는데, 그러면 Task 보관·복원·첨부 쓰기의
 * {@code FOR UPDATE}(기본 키)와 충돌하지 않아 직렬화가 깨진다({@code JdbcTaskRepository} 의 P3-S-01 실측과 같은 이유 — ADR-011 §3.4 ④).
 * 공유 잠금 문법은 MariaDB 12.3 의 {@code LOCK IN SHARE MODE}({@code FOR SHARE} 는 1064 — D-052).
 */
@Repository
public class JdbcTaskCommentLockRepository implements TaskCommentLockRepository {

    private final JdbcClient jdbc;

    public JdbcTaskCommentLockRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<SharedTaskLock> lockForShare(UUID projectId, UUID taskId) {
        return jdbc.sql("""
                SELECT id, archived_at
                  FROM tasks FORCE INDEX (PRIMARY)
                 WHERE id = :id AND project_id = :projectId
                 LOCK IN SHARE MODE
                """)
                .param("id", taskId)
                .param("projectId", projectId)
                .query((rs, rowNum) -> new SharedTaskLock(JdbcValues.getUuid(rs, "id"),
                        JdbcValues.getInstant(rs, "archived_at") != null))
                .optional();
    }
}
