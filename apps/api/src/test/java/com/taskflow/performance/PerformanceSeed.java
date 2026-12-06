package com.taskflow.performance;

import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.task.domain.TaskPolicies;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 성능 시드 — 대량 Task·의존성·마일스톤 연결을 SQL 배치로 넣는다(테스트 전략 DI-4 가 원시 SQL 을 허용하는 "성능 시드"). <b>앱이 만들 수
 * 있는 값만</b> 넣는다: 같은 프로젝트의 활성 상태와 그 카테고리 사본, DONE 이면 완료 시각(그 밖은 없음), 보관이면 보관 시각·보관자(최상위
 * Task 만 — 부모 보관 연쇄는 흉내 내지 않는다), 하위 Task 는 보관되지 않은 최상위 Task 아래 깊이 1 · 부모당 200 이하 · 형제 순서
 * {@code wbs_position} 은 만든 순서대로 형제 묶음 맨 뒤(D-130), 담당자는 프로젝트
 * 구성원, 일정은 시작 ≤ 마감, 의존성은 같은 프로젝트·자기 참조 없음·Task 당 100 이하·순환 없음(만든 순서의 앞 → 뒤로만 잇는다 — 호출자의
 * 책임, {@link #insertDependencies} 가 개수를 다시 센다), 마일스톤 연결은 Task 당 하나. 나머지는 DB 제약(복합 FK·CHECK·UNIQUE)이 강제한다 —
 * 어기면 시드가 실패한다. 시각은 {@link JdbcValues#utc}(UTC 벽시계 — CLAUDE.md §4 의 Instant 바인딩 규칙)로 넣는다. 값은 형식을 밝혀
 * 바인딩한다(NULL 마다 드라이버 메타데이터를 묻지 않게).
 */
final class PerformanceSeed {

    /** 한 JDBC 배치의 행 수. */
    private static final int BATCH = 2_000;

    private static final String INSERT_TASK = """
            INSERT INTO tasks (id, project_id, parent_task_id, status_id, status_category, title, assignee_id, priority,
                               start_date, due_date, position, wbs_position, completed_at, archived_at, archived_by,
                               archived_via_parent, created_by, version, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, 0, ?, ?)
            """;

    private static final String INSERT_DEPENDENCY = """
            INSERT INTO task_dependencies (id, project_id, predecessor_task_id, successor_task_id, type, created_by,
                                           created_at)
            VALUES (?, ?, ?, ?, 'FINISH_TO_START', ?, ?)
            """;

    private static final String INSERT_LINK = """
            INSERT INTO milestone_tasks (task_id, milestone_id, project_id, created_at) VALUES (?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbc;
    private final IdGenerator ids;

    PerformanceSeed(JdbcTemplate jdbc, IdGenerator ids) {
        this.jdbc = jdbc;
        this.ids = ids;
    }

    UUID newId() {
        return ids.newId();
    }

    /** 카테고리 이름 → 그 프로젝트의 활성 상태(카테고리마다 {@code position} 순 첫 번째 — 기본 시드는 카테고리마다 하나). */
    Map<String, UUID> statuses(UUID projectId) {
        Map<String, UUID> byCategory = new LinkedHashMap<>();
        jdbc.query("SELECT id, category FROM workflow_statuses WHERE project_id = ? AND archived_at IS NULL ORDER BY position",
                rs -> {
                    byCategory.putIfAbsent(rs.getString("category"), rs.getObject("id", UUID.class));
                }, projectId);
        return byCategory;
    }

    /** 한 프로젝트의 Task 묶음 — 만든 순서대로 쌓고 {@link ProjectTasks#insert()} 로 넣는다. */
    ProjectTasks project(UUID projectId, UUID createdBy, Instant firstCreatedAt) {
        return new ProjectTasks(projectId, statuses(projectId), createdBy, firstCreatedAt);
    }

    /**
     * 의존성(선행 → 후행 쌍)을 넣고 간선 ID 를 넣은 순서대로 돌려준다 — ID 는 UUIDv7 이라 넣은 순서 = {@code id} 순(타임라인 간선 상한이
     * 앞에서부터 담는 순서). 넣은 뒤 Task 당 의존성이 100 이하인지 다시 센다(D-049 — 앱이 만들 수 있는 그래프).
     */
    List<UUID> insertDependencies(UUID projectId, UUID createdBy, List<UUID[]> pairs) {
        Object at = JdbcValues.utc(Instant.parse("2026-10-01T00:00:00Z"));
        List<Object[]> rows = new ArrayList<>(pairs.size());
        List<UUID> edgeIds = new ArrayList<>(pairs.size());
        for (UUID[] pair : pairs) {
            UUID id = ids.newId();
            edgeIds.add(id);
            rows.add(new Object[] {id, pair[0], pair[1]});
        }
        jdbc.batchUpdate(INSERT_DEPENDENCY, rows, BATCH, (ps, row) -> {
            uuid(ps, 1, (UUID) row[0]);
            uuid(ps, 2, projectId);
            uuid(ps, 3, (UUID) row[1]);
            uuid(ps, 4, (UUID) row[2]);
            uuid(ps, 5, createdBy);
            ps.setObject(6, at);
        });
        long max = count("""
                SELECT COALESCE(MAX(n), 0) FROM (
                  SELECT task_id, COUNT(*) AS n FROM (
                    SELECT predecessor_task_id AS task_id FROM task_dependencies WHERE project_id = ?
                    UNION ALL
                    SELECT successor_task_id FROM task_dependencies WHERE project_id = ?) e
                  GROUP BY task_id) c
                """, projectId, projectId);
        if (max > TaskPolicies.MAX_DEPENDENCIES_PER_TASK) {
            throw new IllegalStateException("시드가 Task 당 의존성 상한(D-049)을 넘었다: " + max);
        }
        return edgeIds;
    }

    /** 마일스톤 연결(Task 당 하나 — {@code milestone_tasks} 기본 키). 마일스톤은 API 로 만든 보관되지 않은 것이어야 한다. */
    void link(UUID projectId, UUID milestoneId, List<UUID> taskIds) {
        Instant start = Instant.parse("2026-10-02T00:00:00Z");
        List<Object[]> rows = new ArrayList<>(taskIds.size());
        for (int i = 0; i < taskIds.size(); i++) {
            rows.add(new Object[] {taskIds.get(i), JdbcValues.utc(start.plusMillis(i))});
        }
        jdbc.batchUpdate(INSERT_LINK, rows, BATCH, (ps, row) -> {
            uuid(ps, 1, (UUID) row[0]);
            uuid(ps, 2, milestoneId);
            uuid(ps, 3, projectId);
            ps.setObject(4, row[1]);
        });
    }

    /** 시드 뒤 통계를 다시 만든다 — 실행 계획이 운영처럼 실제 분포를 보게(P5-S-05 는 통계에 따라 갈렸다 — D-069·D-071). */
    void analyze() {
        jdbc.execute("ANALYZE TABLE tasks, task_dependencies, milestone_tasks, milestones, project_members");
    }

    long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }

    private static void uuid(PreparedStatement ps, int index, UUID value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.VARCHAR);
        } else {
            ps.setObject(index, value);
        }
    }

    private static void date(PreparedStatement ps, int index, LocalDate value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.DATE);
        } else {
            ps.setObject(index, value);
        }
    }

    private static void instant(PreparedStatement ps, int index, Instant value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.TIMESTAMP);
        } else {
            ps.setObject(index, JdbcValues.utc(value));
        }
    }

    /** Task 행 하나 — 보관되지 않음({@code archivedAt == null}) 또는 보관(최상위). {@code wbsPosition} 은 형제 묶음 맨 뒤(D-130). */
    record TaskRow(UUID id, UUID parentId, String category, UUID statusId, String title, UUID assigneeId,
            String priority, LocalDate startDate, LocalDate dueDate, long position, long wbsPosition, Instant createdAt,
            Instant archivedAt, UUID archivedBy) {

        boolean archived() {
            return archivedAt != null;
        }
    }

    /**
     * 한 프로젝트의 Task — 만든 순서대로. 상태별 {@code position} 은 열 끝 + 65,536(스키마 명세 §4), 생성 시각은 1초씩(보드 열 안
     * 정렬·타임라인 정렬·리스트 기본 정렬이 결정적), DONE 은 완료 시각 = 생성 + 1시간, 보관 시각 = 생성 + 2시간.
     */
    final class ProjectTasks {

        final UUID projectId;
        final Map<String, UUID> statuses;
        private final UUID createdBy;
        private final Map<UUID, Long> positions = new HashMap<>();
        /** 형제 묶음(부모 ID — 최상위는 {@link #projectId})의 마지막 {@code wbs_position}. */
        private final Map<UUID, Long> wbsPositions = new HashMap<>();
        private final List<TaskRow> rows = new ArrayList<>();
        private int inserted;
        private Instant cursor;

        private ProjectTasks(UUID projectId, Map<String, UUID> statuses, UUID createdBy, Instant firstCreatedAt) {
            if (statuses.size() != 4) {
                throw new IllegalStateException("기본 상태 4개(카테고리마다 하나)를 기대한다: " + statuses);
            }
            this.projectId = projectId;
            this.statuses = statuses;
            this.createdBy = createdBy;
            this.cursor = firstCreatedAt;
        }

        TaskRow add(String category, UUID parentId, String title, UUID assigneeId, String priority, LocalDate start,
                LocalDate due, UUID archivedBy) {
            UUID statusId = statuses.get(category);
            long position = TaskPolicies.nextPosition(positions.get(statusId));
            positions.put(statusId, position);
            UUID siblingGroup = parentId == null ? projectId : parentId;
            long wbsPosition = TaskPolicies.nextWbsPosition(wbsPositions.get(siblingGroup));
            wbsPositions.put(siblingGroup, wbsPosition);
            Instant createdAt = cursor;
            cursor = cursor.plusSeconds(1);
            TaskRow row = new TaskRow(ids.newId(), parentId, category, statusId, title, assigneeId, priority, start, due,
                    position, wbsPosition, createdAt, archivedBy == null ? null : createdAt.plus(Duration.ofHours(2)), archivedBy);
            rows.add(row);
            return row;
        }

        List<TaskRow> rows() {
            return List.copyOf(rows);
        }

        List<TaskRow> active() {
            return rows.stream().filter(row -> !row.archived()).toList();
        }

        /** 아직 넣지 않은 행을 만든 순서대로 넣는다(부모가 하위보다 먼저 — 복합 FK). */
        void insert() {
            List<TaskRow> pending = List.copyOf(rows.subList(inserted, rows.size()));
            jdbc.batchUpdate(INSERT_TASK, pending, BATCH, (ps, row) -> {
                Instant completedAt = row.category().equals("DONE") ? row.createdAt().plus(Duration.ofHours(1)) : null;
                uuid(ps, 1, row.id());
                uuid(ps, 2, projectId);
                uuid(ps, 3, row.parentId());
                uuid(ps, 4, row.statusId());
                ps.setString(5, row.category());
                ps.setString(6, row.title());
                uuid(ps, 7, row.assigneeId());
                ps.setString(8, row.priority());
                date(ps, 9, row.startDate());
                date(ps, 10, row.dueDate());
                ps.setLong(11, row.position());
                ps.setLong(12, row.wbsPosition());
                instant(ps, 13, completedAt);
                instant(ps, 14, row.archivedAt());
                uuid(ps, 15, row.archivedBy());
                uuid(ps, 16, createdBy);
                instant(ps, 17, row.createdAt());
                instant(ps, 18, row.createdAt());
            });
            inserted = rows.size();
        }
    }
}
