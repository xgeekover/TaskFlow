package com.taskflow.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.MariaDbTestContainer;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.mariadb.MariaDBContainer;

/**
 * V11 — WBS 다단계 트리 마이그레이션(명세 §2.16.1, D-128·D-129·D-130, 카드 WBS-02). AC-378: 앱 DB 의 V11 뒤 구조. AC-379: V10 까지
 * 적용한 새 DB 에 한 단계 부모들을 넣고 V11 을 적용해 두 채우기(형제 순서·부모 날짜)를 확인한다 — V11 은 커밋하면 고칠 수 없다.
 */
class TaskHierarchyMigrationTest extends ConstraintTestSupport {

    private static final String TS = Fixture.TS;
    private static final String V10_DATABASE = "taskflow_v11_backfill_check";
    private static final long STEP = 65_536L;
    /** V10 모양의 Task 행 — depth 는 V5 CHECK 대로 부모 유무, wbs_position 은 아직 없다. */
    private static final String INSERT_V10_TASK = """
            INSERT INTO tasks (id, project_id, parent_task_id, depth, status_id, status_category, title, start_date, due_date,
                               position, archived_at, archived_by, archived_via_parent, created_by, version, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, 'NOT_STARTED', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""";

    @Test
    @Tag("AC-378")
    @DisplayName("AC-378: V11 뒤 tasks 에 depth·parent_depth 가 없고 wbs_position(BIGINT NOT NULL, 기본값 없음)이 있다 · fk_tasks__tasks__parent = (project_id, parent_task_id) → tasks(project_id, id) · 새 인덱스 둘 · cause CHECK 가 SUBTASK_ROLLUP 을 받는다")
    void schemaAfterV11() throws Exception {
        assertThat(count("SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tasks' "
                + "AND COLUMN_NAME IN ('depth', 'parent_depth')")).isZero();
        assertThat(count("SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tasks' "
                + "AND COLUMN_NAME = 'wbs_position' AND COLUMN_TYPE = 'bigint(20)' AND IS_NULLABLE = 'NO' AND COLUMN_DEFAULT IS NULL")).isEqualTo(1);
        assertThat(columns("SELECT CONCAT(COLUMN_NAME, '>', REFERENCED_TABLE_NAME, '.', REFERENCED_COLUMN_NAME) FROM information_schema.KEY_COLUMN_USAGE "
                + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tasks' AND CONSTRAINT_NAME = 'fk_tasks__tasks__parent' ORDER BY ORDINAL_POSITION"))
                .containsExactly("project_id>tasks.project_id", "parent_task_id>tasks.id");
        assertThat(columns("SELECT CONCAT(UPDATE_RULE, '/', DELETE_RULE) FROM information_schema.REFERENTIAL_CONSTRAINTS "
                + "WHERE CONSTRAINT_SCHEMA = DATABASE() AND CONSTRAINT_NAME = 'fk_tasks__tasks__parent'")).containsExactly("RESTRICT/RESTRICT");
        assertThat(columns("SELECT CONCAT(INDEX_NAME, ':', GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX)) FROM information_schema.STATISTICS "
                + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tasks' AND INDEX_NAME LIKE '%wbs_position' GROUP BY INDEX_NAME ORDER BY INDEX_NAME"))
                .containsExactly(
                        "ix_tasks__project_id_archived_at_parent_task_id_wbs_position:project_id,archived_at,parent_task_id,wbs_position",
                        "ix_tasks__project_id_parent_task_id_wbs_position:project_id,parent_task_id,wbs_position");
        assertThat(count("SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tasks' "
                + "AND INDEX_NAME IN ('uq_tasks__project_id_id_depth', 'ix_tasks__project_id_parent_task_id_parent_depth')")).isZero();
        assertThat(count("SELECT COUNT(*) FROM information_schema.CHECK_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = 'tasks' "
                + "AND CONSTRAINT_NAME IN ('ck_tasks__depth', 'ck_tasks__parent_depth')")).isZero();

        World w = world();
        UUID task = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        String activity = "INSERT INTO task_activities (id, project_id, task_id, actor_id, type, field, cause, old_value, new_value, created_at) "
                + "VALUES (?, ?, ?, ?, 'UPDATED', 'DUE_DATE', ?, '\"2026-11-01\"', '\"2026-11-02\"', ?)";
        ok(activity, Fixture.newId(), w.project(), task, w.owner(), "SUBTASK_ROLLUP", TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_activities__cause", activity, Fixture.newId(), w.project(), task, w.owner(), "subtask_rollup", TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_task_activities__cause", activity, Fixture.newId(), w.project(), task, w.owner(), "SUBTASK_ROLLUP ", TS);
    }

    @Test
    @Tag("AC-379")
    @DisplayName("AC-379: V10 에 한 단계 부모들을 넣고 V11 을 적용하면 형제 묶음마다 wbs_position = 65,536 × (created_at, id) 순위, 부모 날짜 = 자식 구간(보관되지 않은 부모 ← 보관되지 않은 자식, 보관된 부모 ← archived_via_parent 자식), 한쪽 날짜뿐인 자식도 시작 ≤ 마감, 다른 컬럼·활동·알림은 그대로")
    void backfillsSiblingOrderAndParentDates() throws Exception {
        MariaDBContainer container = MariaDbTestContainer.started();
        try (Connection root = DriverManager.getConnection(MariaDbTestContainer.serverUrl(), "root", container.getPassword());
             Statement admin = root.createStatement()) {
            admin.execute("DROP DATABASE IF EXISTS " + V10_DATABASE);
            admin.execute("CREATE DATABASE " + V10_DATABASE + " CHARACTER SET utf8mb4 COLLATE utf8mb4_uca1400_ai_ci");
            admin.execute("GRANT ALL PRIVILEGES ON " + V10_DATABASE + ".* TO '" + container.getUsername() + "'@'%'");
            try {
                String url = MariaDbTestContainer.serverUrlWithoutOptions() + V10_DATABASE
                        + "?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&preserveInstants=true&"
                        + MariaDbTestContainer.DRIVER_SAFETY_OPTIONS;
                Flyway v10 = Flyway.configure().dataSource(url, container.getUsername(), container.getPassword())
                        .locations("classpath:db/migration").target("10").load();
                assertThat(v10.migrate().targetSchemaVersion).isEqualTo("10");

                try (Connection c = DriverManager.getConnection(url, container.getUsername(), container.getPassword())) {
                    Seeded seeded = seed(c);
                    Map<UUID, List<Object>> untouched = untouchedColumns(c);
                    Map<String, List<UUID>> visibleOrder = visibleSiblingOrder(c);
                    long activities = count(c, "SELECT COUNT(*) FROM task_activities");
                    long notifications = count(c, "SELECT COUNT(*) FROM notifications");

                    // V11 만 적용한다(V12 — D-148 — 는 이 시험의 대상이 아니다)
                    Flyway latest = Flyway.configure().dataSource(url, container.getUsername(), container.getPassword())
                            .locations("classpath:db/migration").target("11").load();
                    assertThat(latest.migrate().targetSchemaVersion).isEqualTo("11");

                    assertSiblingOrder(c, visibleOrder, seeded);
                    assertParentDates(c, seeded);
                    assertThat(untouchedColumns(c)).as("version·updated_at·그 밖의 컬럼(부모 날짜·wbs_position 빼고)은 그대로")
                            .isEqualTo(untouched);
                    assertThat(count(c, "SELECT COUNT(*) FROM task_activities")).as("활동 행 없음").isEqualTo(activities);
                    assertThat(count(c, "SELECT COUNT(*) FROM notifications")).as("알림 행 없음").isEqualTo(notifications);
                    assertThat(count(c, "SELECT COUNT(*) FROM tasks WHERE wbs_position IS NULL OR wbs_position % 65536 <> 0")).isZero();
                    assertThat(count(c, "SELECT COUNT(*) FROM tasks WHERE start_date > due_date")).isZero();
                }
            } finally {
                admin.execute("DROP DATABASE IF EXISTS " + V10_DATABASE);
            }
        }
    }

    // ── 시드(V10 모양) ─────────────────────────────────────────────────────────────

    /** 이름 → id, 그리고 날짜를 기대하는 부모(이름 → [시작, 마감], null 원소 허용)와 그대로여야 하는 부모(이름 → V10 의 [시작, 마감]). */
    private record Seeded(Map<String, UUID> ids, Map<String, LocalDate[]> expectedDates) {
    }

    private Seeded seed(Connection c) throws SQLException {
        Fixture f = new Fixture(c);
        UUID owner = f.user();
        UUID workspace = f.teamWorkspace(owner);
        UUID p = f.project(workspace, owner);
        UUID q = f.project(workspace, owner);
        UUID ps = f.status(p, "NOT_STARTED", true, 0);
        UUID qs = f.status(q, "NOT_STARTED", true, 0);
        Map<String, UUID> ids = new LinkedHashMap<>();
        Map<String, LocalDate[]> expected = new LinkedHashMap<>();
        Seeder s = new Seeder(f, ids, owner);

        // 최상위 — 만든 순서와 넣는 순서를 일부러 다르게, 같은 created_at 둘(id 로 순서를 정한다).
        s.task("T2", p, ps, null, "2026-11-01 00:00:03", d("2026-12-20"), d("2026-12-21"), null, false);
        s.task("T1", p, ps, null, "2026-11-01 00:00:01", d("2026-11-10"), d("2026-11-12"), null, false);
        s.task("T3", p, ps, null, "2026-11-01 00:00:04", d("2026-11-01"), d("2026-11-02"), null, false);
        s.task("T4", p, ps, null, "2026-11-01 00:00:05", d("2026-11-07"), null, null, false);
        s.task("T5", p, ps, null, "2026-11-01 00:00:06", d("2026-01-01"), d("2026-01-02"), "2026-11-03 00:00:00", false);
        s.task("T6", p, ps, null, "2026-11-01 00:00:07", d("2026-02-01"), null, "2026-11-03 00:00:00", false);
        s.task("T7a", p, ps, null, "2026-11-01 00:00:08", d("2026-05-01"), d("2026-05-02"), null, false);
        s.task("T7b", p, ps, null, "2026-11-01 00:00:08", null, null, null, false);
        s.task("Q1", q, qs, null, "2026-11-01 00:00:02", null, null, null, false);

        // T1 — 보관되지 않은 부모: 날짜 둘·시작만·날짜 없음·스스로 보관된(세지 않음) 자식. 넣는 순서 ≠ 만든 순서.
        s.task("C1c", p, ps, "T1", "2026-11-02 00:00:03", null, null, null, false);
        s.task("C1a", p, ps, "T1", "2026-11-02 00:00:01", d("2026-11-01"), d("2026-11-05"), null, false);
        s.task("C1d", p, ps, "T1", "2026-11-02 00:00:04", d("2026-10-01"), d("2026-12-31"), "2026-11-03 00:00:00", false);
        s.task("C1b", p, ps, "T1", "2026-11-02 00:00:02", d("2026-11-20"), null, null, false);
        expected.put("T1", new LocalDate[] {d("2026-11-01"), d("2026-11-20")});
        // T2 — 한쪽 날짜만 있는 자식들만: MIN(start)=12-10 > MAX(due)=12-03 이 되는 함정 — COALESCE 로 [12-03, 12-10].
        s.task("C2a", p, ps, "T2", "2026-11-02 00:00:05", d("2026-12-10"), null, null, false);
        s.task("C2b", p, ps, "T2", "2026-11-02 00:00:06", null, d("2026-12-03"), null, false);
        expected.put("T2", new LocalDate[] {d("2026-12-03"), d("2026-12-10")});
        // T3 — 날짜 없는 자식뿐: 둘 다 NULL.
        s.task("C3a", p, ps, "T3", "2026-11-02 00:00:07", null, null, null, false);
        expected.put("T3", new LocalDate[] {null, null});
        // T4 — 자식이 모두 스스로 보관됨: 보관되지 않은 자식이 없으니 그대로.
        s.task("C4a", p, ps, "T4", "2026-11-02 00:00:08", d("2026-06-01"), d("2026-06-30"), "2026-11-03 00:00:00", false);
        expected.put("T4", new LocalDate[] {d("2026-11-07"), null});
        // T5 — 보관된 부모(자식과 맞지 않는 날짜): 함께 보관된 자식 둘(하나는 마감만) + 스스로 보관된 자식(세지 않음).
        s.task("C5a", p, ps, "T5", "2026-11-02 00:00:09", d("2026-03-01"), d("2026-03-10"), "2026-11-03 00:00:00", true);
        s.task("C5b", p, ps, "T5", "2026-11-02 00:00:10", null, d("2026-04-01"), "2026-11-03 00:00:00", true);
        s.task("C5c", p, ps, "T5", "2026-11-02 00:00:11", d("2025-01-01"), d("2027-01-01"), "2026-11-02 12:00:00", false);
        expected.put("T5", new LocalDate[] {d("2026-03-01"), d("2026-04-01")});
        // T6 — 보관된 부모, 스스로 보관된 자식뿐: 그대로.
        s.task("C6a", p, ps, "T6", "2026-11-02 00:00:12", d("2026-07-01"), d("2026-07-02"), "2026-11-02 12:00:00", false);
        expected.put("T6", new LocalDate[] {d("2026-02-01"), null});
        // 잎 — 그대로.
        expected.put("T7a", new LocalDate[] {d("2026-05-01"), d("2026-05-02")});
        expected.put("C1a", new LocalDate[] {d("2026-11-01"), d("2026-11-05")});
        expected.put("C2a", new LocalDate[] {d("2026-12-10"), null});
        expected.put("C5b", new LocalDate[] {null, d("2026-04-01")});
        // 다른 프로젝트 Q 의 부모 — 자식 날짜로.
        s.task("CQ", q, qs, "Q1", "2026-11-02 00:00:13", d("2026-08-01"), d("2026-08-31"), null, false);
        expected.put("Q1", new LocalDate[] {d("2026-08-01"), d("2026-08-31")});
        return new Seeded(ids, expected);
    }

    private final class Seeder {
        private final Fixture f;
        private final Map<String, UUID> ids;
        private final UUID owner;
        private long position = STEP;
        private long version = 3;

        Seeder(Fixture f, Map<String, UUID> ids, UUID owner) {
            this.f = f;
            this.ids = ids;
            this.owner = owner;
        }

        void task(String name, UUID project, UUID status, String parent, String createdAt, LocalDate start, LocalDate due,
                String archivedAt, boolean viaParent) throws SQLException {
            UUID id = Fixture.newId();
            UUID parentId = parent == null ? null : ids.get(parent);
            f.exec(INSERT_V10_TASK, id, project, parentId, parentId == null ? 0 : 1, status, name, start, due, position,
                    archivedAt, archivedAt == null ? null : owner, viaParent, owner, version, createdAt, "2026-11-04 00:00:00." + version);
            ids.put(name, id);
            position += STEP;
            version++;
        }
    }

    // ── 확인 ─────────────────────────────────────────────────────────────────────

    /** V10 의 보이는 순서 — 지금 {@code Task.subtasks}·형제 목록의 ORDER BY(created_at, id). 묶음 키 = 프로젝트|부모. */
    private static Map<String, List<UUID>> visibleSiblingOrder(Connection c) throws SQLException {
        Map<String, List<UUID>> groups = new LinkedHashMap<>();
        try (Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT project_id, parent_task_id, id FROM tasks ORDER BY project_id, parent_task_id, created_at, id")) {
            while (rs.next()) {
                groups.computeIfAbsent(rs.getString(1) + "|" + rs.getString(2), k -> new ArrayList<>()).add(UUID.fromString(rs.getString(3)));
            }
        }
        return groups;
    }

    private static void assertSiblingOrder(Connection c, Map<String, List<UUID>> visibleOrder, Seeded seeded) throws SQLException {
        Map<UUID, Long> wbs = new HashMap<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT id, wbs_position FROM tasks")) {
            while (rs.next()) {
                wbs.put(UUID.fromString(rs.getString(1)), rs.getLong(2));
            }
        }
        assertThat(visibleOrder.values().stream().mapToInt(List::size).sum()).isEqualTo(wbs.size());
        for (List<UUID> group : visibleOrder.values()) {
            for (int i = 0; i < group.size(); i++) {
                assertThat(wbs.get(group.get(i))).as("묶음 %s 의 %d번째", group, i + 1).isEqualTo(STEP * (i + 1));
            }
        }
        Map<String, UUID> ids = seeded.ids();
        // 만든 순서 그대로(넣은 순서가 아니다) — 최상위는 프로젝트마다, 하위는 부모마다 1부터.
        assertThat(wbs.get(ids.get("T1"))).isEqualTo(STEP);
        assertThat(wbs.get(ids.get("T2"))).isEqualTo(2 * STEP);
        assertThat(wbs.get(ids.get("Q1"))).as("다른 프로젝트의 최상위 묶음").isEqualTo(STEP);
        assertThat(List.of(wbs.get(ids.get("C1a")), wbs.get(ids.get("C1b")), wbs.get(ids.get("C1c")), wbs.get(ids.get("C1d"))))
                .as("보관된 형제도 순위에 든다").containsExactly(STEP, 2 * STEP, 3 * STEP, 4 * STEP);
        assertThat(wbs.get(ids.get("C2a"))).isEqualTo(STEP);
        assertThat(wbs.get(ids.get("CQ"))).isEqualTo(STEP);
        UUID t7a = ids.get("T7a");
        UUID t7b = ids.get("T7b");
        assertThat(Math.abs(wbs.get(t7a) - wbs.get(t7b))).as("같은 created_at 둘은 이웃한 순위(id 로 정함)").isEqualTo(STEP);
    }

    private static void assertParentDates(Connection c, Seeded seeded) throws SQLException {
        for (Map.Entry<String, LocalDate[]> e : seeded.expectedDates().entrySet()) {
            try (PreparedStatement s = c.prepareStatement("SELECT start_date, due_date FROM tasks WHERE id = ?")) {
                s.setString(1, seeded.ids().get(e.getKey()).toString());
                try (ResultSet rs = s.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    LocalDate start = rs.getObject(1, LocalDate.class);
                    LocalDate due = rs.getObject(2, LocalDate.class);
                    assertThat(new LocalDate[] {start, due}).as("%s 의 [시작, 마감]", e.getKey()).containsExactly(e.getValue());
                }
            }
        }
    }

    /** 채우기가 건드리면 안 되는 컬럼(부모의 시작·마감과 새 wbs_position 을 뺀 모두) — 행마다. 부모 날짜는 {@link #assertParentDates}. */
    private static Map<UUID, List<Object>> untouchedColumns(Connection c) throws SQLException {
        Map<UUID, List<Object>> rows = new HashMap<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("""
                SELECT t.id, t.project_id, t.parent_task_id, t.status_id, t.status_category, t.title, t.position, t.archived_at,
                       t.archived_by, t.archived_via_parent, t.version, t.created_at, t.updated_at,
                       IF(EXISTS (SELECT 1 FROM tasks c WHERE c.parent_task_id = t.id), NULL, t.start_date) AS leaf_start,
                       IF(EXISTS (SELECT 1 FROM tasks c WHERE c.parent_task_id = t.id), NULL, t.due_date) AS leaf_due
                  FROM tasks t""")) {
            int columns = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                List<Object> values = new ArrayList<>();
                for (int i = 2; i <= columns; i++) {
                    values.add(Objects.toString(rs.getObject(i), null));
                }
                rows.put(UUID.fromString(rs.getString(1)), values);
            }
        }
        return rows;
    }

    private static long count(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private List<String> columns(String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (PreparedStatement s = connection.prepareStatement(sql); ResultSet rs = s.executeQuery()) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        }
        return values;
    }

    private static LocalDate d(String text) {
        return LocalDate.parse(text);
    }
}
