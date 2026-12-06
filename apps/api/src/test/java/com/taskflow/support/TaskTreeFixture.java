package com.taskflow.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 다단계 Task 트리 SQL 픽스처 (WBS-03 — 앱 규칙은 WBS-04 전까지 깊이 1 이라 API 로는 손자를 만들 수 없었다. WBS-04 부터는 자손 1,999 경계처럼
 * API 로 만들기에 큰 트리를 {@link #insertActiveDescendants} 로 넣는다). V11 은 깊이를 DB 로 막지 않으므로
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

    /**
     * {@code root} 아래에 보관되지 않은 자손 {@code count} 개를 두 단계로 넣는다(경계 픽스처 — DI-4 예외): 깊이 1 에 {@code ceil(count / 200)}
     * 개, 나머지는 그 아래 깊이 2 에 부모마다 최대 199개(자식 200 상한 아래 — 1,999 경계 테스트가 자식 한도에 걸리지 않게, WBS-01 L1).
     * 상태는 뿌리와 같은 상태, 만든 사람도 뿌리와 같다. 200행씩 한 문장.
     *
     * @return 깊이 1 에 넣은 Task ID(자식이 199개 이하 — 다른 Task 를 받을 수 있는 부모)
     */
    public static List<String> insertActiveDescendants(JdbcClient jdbc, String root, int count) {
        UUID rootId = UUID.fromString(root);
        Map<String, Object> rootRow = jdbc.sql("SELECT project_id, status_id, status_category, created_by FROM tasks WHERE id = :r")
                .param("r", rootId).query().singleRow();
        int levelOne = (count + 199) / 200;
        List<UUID> parents = new ArrayList<>();
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < levelOne; i++) {
            UUID id = UUID.randomUUID();
            parents.add(id);
            rows.add(new Object[] {id, rootId, (long) (i + 1) * 65_536L, "픽스처 1단계 " + i});
        }
        int remaining = count - levelOne;
        for (int p = 0; p < levelOne && remaining > 0; p++) {
            int take = Math.min(199, remaining);
            for (int i = 0; i < take; i++) {
                rows.add(new Object[] {UUID.randomUUID(), parents.get(p), (long) (i + 1) * 65_536L, "픽스처 2단계 " + p + "-" + i});
            }
            remaining -= take;
        }
        assertThat(remaining).as("픽스처: %d 개를 두 단계에 다 넣지 못했다", count).isZero();
        LocalDateTime now = LocalDateTime.of(2026, 12, 6, 3, 0);
        for (int from = 0; from < rows.size(); from += 200) {
            List<Object[]> chunk = rows.subList(from, Math.min(rows.size(), from + 200));
            StringBuilder sql = new StringBuilder("""
                    INSERT INTO tasks (id, project_id, parent_task_id, status_id, status_category, title, position,
                                       wbs_position, created_by, created_at, updated_at) VALUES""");
            Map<String, Object> params = new HashMap<>();
            params.put("p", rootRow.get("project_id"));
            params.put("s", rootRow.get("status_id"));
            params.put("c", rootRow.get("status_category"));
            params.put("u", rootRow.get("created_by"));
            params.put("now", now);
            for (int i = 0; i < chunk.size(); i++) {
                Object[] row = chunk.get(i);
                sql.append(i == 0 ? " " : ", ").append("(:id%d, :p, :parent%d, :s, :c, :title%d, :pos%d, :pos%d, :u, :now, :now)"
                        .formatted(i, i, i, i, i));
                params.put("id" + i, row[0]);
                params.put("parent" + i, row[1]);
                params.put("pos" + i, row[2]);
                params.put("title" + i, row[3]);
            }
            jdbc.sql(sql.toString()).params(params).update();
        }
        return parents.stream().map(UUID::toString).toList();
    }

    /** {@code first} 의 {@code id} 가 {@code second} 보다 작은가 — MariaDB {@code UUID} 정렬(잠금 문장의 {@code ORDER BY id} 와 같다). */
    public static boolean idBefore(JdbcClient jdbc, String first, String second) {
        return jdbc.sql("SELECT id FROM tasks WHERE id IN (:a, :b) ORDER BY id LIMIT 1")
                .param("a", UUID.fromString(first)).param("b", UUID.fromString(second))
                .query(UUID.class).single().toString().equals(first);
    }
}
