package com.taskflow.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 다단계 Task 트리 SQL 픽스처 (WBS-03 — 앱 규칙은 WBS-04 전까지 깊이 1 이라 API 로는 손자를 만들 수 없다). V11 은 깊이를 DB 로 막지 않으므로
 * (D-128 — 같은 프로젝트 FK·자기 자신 금지만) API 로 만든 Task 를 SQL 로 다른 Task 아래에 둔다. 옮긴 행의 {@code version}·
 * {@code updated_at} 은 그대로고 활동 이력도 남기지 않는다 — "다른 부모 아래로 한 번 옮겨진" 트리(조상 {@code id} 가 자손보다 클 수
 * 있다 — D-133)도 이렇게 만든다.
 */
public final class TaskTreeFixture {

    private TaskTreeFixture() {
    }

    /** {@code child} 를 {@code parent} 아래 형제 맨 뒤로(같은 프로젝트여야 한다 — 복합 FK). */
    public static void reparent(JdbcClient jdbc, String child, String parent) {
        UUID parentId = UUID.fromString(parent);
        Long max = jdbc.sql("SELECT MAX(wbs_position) FROM tasks WHERE parent_task_id = :p")
                .param("p", parentId).query((rs, rowNum) -> rs.getObject(1, Long.class)).list().getFirst();
        int rows = jdbc.sql("UPDATE tasks SET parent_task_id = :p, wbs_position = :w WHERE id = :c")
                .param("p", parentId)
                .param("w", (max == null ? 0 : max) + 65_536L)
                .param("c", UUID.fromString(child))
                .update();
        assertThat(rows).as("픽스처: %s 를 %s 아래로", child, parent).isEqualTo(1);
    }

    /** {@code first} 의 {@code id} 가 {@code second} 보다 작은가 — MariaDB {@code UUID} 정렬(잠금 문장의 {@code ORDER BY id} 와 같다). */
    public static boolean idBefore(JdbcClient jdbc, String first, String second) {
        return jdbc.sql("SELECT id FROM tasks WHERE id IN (:a, :b) ORDER BY id LIMIT 1")
                .param("a", UUID.fromString(first)).param("b", UUID.fromString(second))
                .query(UUID.class).single().toString().equals(first);
    }
}
