package com.taskflow.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 스키마 스냅샷 — 마이그레이션이 만든 객체의 개수·성질을 고정해 의도치 않은 변경(제약 누락, 콜레이션 실수, 자동 생성 인덱스,
 * SET NULL 같은 금지 동작)을 잡는다. 값은 docs/database/schema-specification.md 와 같다. 바꿀 때는 명세와 함께 바꾼다.
 */
class SchemaSnapshotTest extends IntegrationTest {

    /** 테이블별 [컬럼, 인덱스(PK 포함), FK, CHECK(JSON 자동 CHECK 포함)]. */
    private static final Map<String, List<Integer>> TABLES = new TreeMap<>(Map.ofEntries(
            Map.entry("SPRING_SESSION", List.of(7, 4, 0, 0)),
            Map.entry("SPRING_SESSION_ATTRIBUTES", List.of(3, 1, 1, 0)),
            Map.entry("attachments", List.of(12, 5, 4, 5)),
            Map.entry("audit_logs", List.of(11, 3, 0, 5)),
            Map.entry("custom_field_definitions", List.of(12, 3, 1, 7)),
            Map.entry("custom_field_options", List.of(9, 2, 1, 3)),
            Map.entry("milestone_tasks", List.of(4, 3, 2, 0)),
            Map.entry("milestones", List.of(10, 2, 1, 2)),
            Map.entry("notifications", List.of(10, 7, 5, 6)),
            Map.entry("password_reset_tokens", List.of(6, 4, 1, 1)),
            Map.entry("project_members", List.of(7, 4, 2, 1)),
            Map.entry("project_settings", List.of(5, 1, 1, 1)),
            Map.entry("project_views", List.of(9, 3, 2, 4)),
            Map.entry("projects", List.of(14, 4, 3, 5)),
            Map.entry("task_activities", List.of(11, 3, 2, 8)),
            Map.entry("task_comments", List.of(11, 5, 4, 3)),
            Map.entry("task_dependencies", List.of(7, 5, 3, 2)),
            Map.entry("task_field_boolean_values", List.of(5, 3, 2, 2)),
            Map.entry("task_field_date_values", List.of(5, 3, 2, 1)),
            Map.entry("task_field_datetime_values", List.of(5, 3, 2, 1)),
            Map.entry("task_field_multi_option_values", List.of(5, 4, 3, 1)),
            Map.entry("task_field_number_values", List.of(5, 3, 2, 1)),
            Map.entry("task_field_option_values", List.of(5, 4, 3, 1)),
            Map.entry("task_field_text_values", List.of(5, 3, 2, 2)),
            Map.entry("task_field_user_values", List.of(5, 4, 3, 1)),
            Map.entry("task_participants", List.of(4, 3, 2, 0)),
            Map.entry("tasks", List.of(21, 13, 6, 12)),
            Map.entry("team_members", List.of(4, 3, 2, 0)),
            Map.entry("teams", List.of(9, 3, 2, 1)),
            Map.entry("users", List.of(9, 2, 0, 4)),
            Map.entry("wiki_files", List.of(12, 5, 3, 5)),
            Map.entry("wiki_pages", List.of(15, 8, 6, 7)),
            Map.entry("workflow_statuses", List.of(13, 4, 1, 7)),
            Map.entry("workflow_transitions", List.of(4, 2, 2, 1)),
            Map.entry("workspace_members", List.of(8, 4, 2, 3)),
            Map.entry("workspaces", List.of(12, 4, 1, 5))));

    /** 정확 일치 컬럼 — utf8mb4_nopad_bin (D-035/D-041 P-08). */
    private static final Set<String> NOPAD_COLUMNS = Set.of(
            "users.email", "users.password_hash", "users.locale", "users.time_zone",
            "audit_logs.event_type", "audit_logs.target_type", "audit_logs.ip_address",
            "workspaces.type", "workspace_members.workspace_type", "workspace_members.role",
            "projects.status", "project_members.role", "project_views.view_type",
            "workflow_statuses.category", "workflow_statuses.color",
            "tasks.status_category", "tasks.priority", "task_dependencies.type",
            "task_activities.type", "task_activities.field", "task_activities.cause",
            "custom_field_definitions.field_key", "custom_field_definitions.field_type", "custom_field_options.color",
            "task_field_text_values.field_type", "task_field_number_values.field_type", "task_field_date_values.field_type",
            "task_field_datetime_values.field_type", "task_field_boolean_values.field_type", "task_field_option_values.field_type",
            "task_field_multi_option_values.field_type", "task_field_user_values.field_type",
            "milestones.status", "attachments.storage_key", "attachments.content_type",
            "notifications.type", "notifications.dedupe_key",
            "wiki_files.storage_key", "wiki_files.content_type");

    /** MariaDB 의 JSON 별칭이 강제로 utf8mb4_bin 을 붙이는 컬럼. */
    private static final Set<String> JSON_COLUMNS = Set.of(
            "audit_logs.details", "custom_field_definitions.settings", "project_views.config",
            "task_activities.old_value", "task_activities.new_value");

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("테이블 36개와 테이블별 컬럼·인덱스·FK·CHECK 개수가 명세와 같다 (합계 299·137·79·108 — V11: tasks 컬럼 −2+1·인덱스 −2+2·FK 다시 만듦·CHECK −2+1, V12: workspaces 컬럼·CHECK +2, projects 컬럼·CHECK +1)")
    void objectCountsMatchTheSpecification() {
        Map<String, List<Integer>> actual = new TreeMap<>();
        for (String table : tableNames()) {
            actual.put(table, List.of(
                    count("SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?", table),
                    count("SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?", table),
                    count("SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = ?", table),
                    count("SELECT COUNT(*) FROM information_schema.CHECK_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = ?", table)));
        }
        assertThat(actual).isEqualTo(TABLES);
        assertThat(sum(actual, 0)).isEqualTo(299);
        assertThat(sum(actual, 1)).isEqualTo(137);
        assertThat(sum(actual, 2)).isEqualTo(79);
        assertThat(sum(actual, 3)).isEqualTo(108);
    }

    @Test
    @DisplayName("모든 테이블이 InnoDB + utf8mb4_uca1400_ai_ci, 정확 일치 39개 컬럼은 nopad_bin, utf8mb4_bin 은 JSON 5개뿐")
    void enginesAndCollations() {
        assertThat(jdbc.sql("SELECT DISTINCT ENGINE FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_TYPE = 'BASE TABLE'")
                .query(String.class).set()).containsExactly("InnoDB");
        assertThat(jdbc.sql("SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_TYPE = 'BASE TABLE' "
                        + "AND TABLE_NAME <> 'flyway_schema_history' AND TABLE_COLLATION <> 'utf8mb4_uca1400_ai_ci'")
                .query(String.class).list()).isEmpty();

        Map<String, Set<String>> byCollation = new TreeMap<>();
        jdbc.sql("SELECT CONCAT(TABLE_NAME, '.', COLUMN_NAME) AS col, COLLATION_NAME FROM information_schema.COLUMNS "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND COLLATION_NAME IS NOT NULL AND TABLE_NAME <> 'flyway_schema_history'")
                .query((rs, n) -> Map.entry(rs.getString(1), rs.getString(2)))
                .list()
                .forEach(e -> byCollation.computeIfAbsent(e.getValue(), k -> new TreeSet<>()).add(e.getKey()));

        assertThat(byCollation.keySet()).containsExactlyInAnyOrder("utf8mb4_nopad_bin", "utf8mb4_bin", "utf8mb4_uca1400_ai_ci");
        assertThat(byCollation.get("utf8mb4_nopad_bin")).containsExactlyInAnyOrderElementsOf(NOPAD_COLUMNS);
        assertThat(byCollation.get("utf8mb4_bin")).containsExactlyInAnyOrderElementsOf(JSON_COLUMNS);
    }

    @Test
    @DisplayName("FK 는 RESTRICT 가 기본 — CASCADE 는 세션 속성·재설정 토큰 2개뿐, SET NULL·ON UPDATE CASCADE 없음, 이름은 스키마 전체에서 유일")
    void foreignKeyRules() {
        Map<String, Long> rules = new LinkedHashMap<>();
        jdbc.sql("SELECT CONCAT(UPDATE_RULE, '/', DELETE_RULE) AS rule, COUNT(*) AS n FROM information_schema.REFERENTIAL_CONSTRAINTS "
                        + "WHERE CONSTRAINT_SCHEMA = DATABASE() GROUP BY rule ORDER BY rule")
                .query((rs, n) -> Map.entry(rs.getString(1), rs.getLong(2)))
                .list()
                .forEach(e -> rules.put(e.getKey(), e.getValue()));
        assertThat(rules).containsExactly(Map.entry("RESTRICT/CASCADE", 2L), Map.entry("RESTRICT/RESTRICT", 77L));

        assertThat(jdbc.sql("SELECT TABLE_NAME FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND DELETE_RULE = 'CASCADE'")
                .query(String.class).set()).containsExactlyInAnyOrder("password_reset_tokens", "SPRING_SESSION_ATTRIBUTES");

        // MariaDB 11.8 은 같은 FK 이름을 두 테이블에 허용하지 않는다(errno 121) — 폴백(D-002)을 위해 유일하게 둔다.
        assertThat(jdbc.sql("SELECT CONSTRAINT_NAME FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() "
                        + "GROUP BY CONSTRAINT_NAME HAVING COUNT(*) > 1").query(String.class).list()).isEmpty();
    }

    @Test
    @DisplayName("FK 자식 인덱스는 모두 이름 있는 ix_/uq_ 인덱스 — InnoDB 가 자동으로 만든 fk_ 인덱스 0개")
    void noAutoCreatedForeignKeyIndexes() {
        assertThat(jdbc.sql("SELECT DISTINCT CONCAT(TABLE_NAME, '.', INDEX_NAME) FROM information_schema.STATISTICS "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND INDEX_NAME LIKE 'fk\\_%'").query(String.class).list()).isEmpty();
        assertThat(jdbc.sql("SELECT DISTINCT CONCAT(TABLE_NAME, '.', INDEX_NAME) FROM information_schema.STATISTICS "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME NOT IN ('SPRING_SESSION', 'SPRING_SESSION_ATTRIBUTES', 'flyway_schema_history') "
                        + "AND INDEX_NAME <> 'PRIMARY' AND INDEX_NAME NOT LIKE 'ix\\_%' AND INDEX_NAME NOT LIKE 'uq\\_%'").query(String.class).list()).isEmpty();
    }

    @Test
    @DisplayName("생성 컬럼은 부분 유니크용 STORED 3개뿐 (PERSONAL 소유자·PERSONAL 구성원·기본 상태)")
    void generatedColumns() {
        assertThat(jdbc.sql("SELECT CONCAT(TABLE_NAME, '.', COLUMN_NAME, ':', EXTRA) FROM information_schema.COLUMNS "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND GENERATION_EXPRESSION IS NOT NULL").query(String.class).set())
                .containsExactlyInAnyOrder(
                        "workspaces.personal_owner_id:STORED GENERATED",
                        "workspace_members.personal_workspace_id:STORED GENERATED",
                        "workflow_statuses.default_marker:STORED GENERATED");
    }

    private Set<String> tableNames() {
        return new TreeSet<>(jdbc.sql("SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() "
                        + "AND TABLE_TYPE = 'BASE TABLE' AND TABLE_NAME <> 'flyway_schema_history'")
                .query(String.class).list());
    }

    private int count(String sql, String table) {
        return jdbc.sql(sql).param(table).query(Integer.class).single();
    }

    private static int sum(Map<String, List<Integer>> counts, int index) {
        return counts.values().stream().mapToInt(v -> v.get(index)).sum();
    }
}
