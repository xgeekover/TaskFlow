package com.taskflow.task.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.MariaDbTestContainer;
import com.taskflow.task.application.TaskViews.TaskFilter;
import com.taskflow.task.application.TaskViews.TaskPageQuery;
import com.taskflow.task.application.TaskViews.TaskSort;
import com.taskflow.task.application.TaskViews.TaskSortField;
import com.taskflow.task.application.port.TaskQueryRepository.TaskScope;
import com.taskflow.task.application.port.TaskQueryRepository.TaskSummaryRow;
import com.taskflow.task.domain.Priority;
import com.taskflow.workflow.domain.StatusCategory;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 리스트 기본 정렬(스키마 명세 §3 Q12 — {@code listTasks} 기본 {@code createdAt,desc} → {@code id desc})의 실행 계획은 통계와 무관하게
 * D-051 인덱스로 고정돼 있다(P8-T08 ①, D-084 — D-069·D-071 "통계에 기대지 않는다"). 고정한 문장은 그 프로젝트의 보관되지 않은 범위를
 * {@value JdbcTaskQueryRepository#LIST_DEFAULT_SORT_INDEX} 의 인덱스 순서로 앞에서부터만 읽고(정렬·임시 표 없음) 표시 재료는 키로 한 행씩
 * 찾는다. 결과·순서는 고정하지 않은 문장과 같다({@code created_at} 같은 행은 {@code id DESC}). 조건이나 정렬이 다르면 문장이 고정 전과 글자까지
 * 같다(그 조합들의 계획은 그대로).
 *
 * <p>공용 테스트 DB 는 다른 테스트가 만든 데이터로 통계가 계속 바뀌어 결정적이지 않으므로 {@code CommentListPlanIntegrationTest} 와 같이 같은
 * 컨테이너에 데이터베이스를 하나 만들어 조인하는 네 테이블의 정의만 복사하고({@code CREATE TABLE … LIKE} — 인덱스 포함, FK 제외) 대표 규모와
 * 비슷한 모양(큰 프로젝트 하나 + 다른 테넌트의 Task 가 훨씬 많음)으로 채운 뒤 {@code ANALYZE TABLE} 한다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("D-084")
@Tag("NFR-124")
class TaskListDefaultSortPlanIntegrationTest extends IntegrationTest {

    private static final String DATABASE = "taskflow_task_list_plan";
    private static final String D051_INDEX = "ix_tasks__project_id_archived_at_created_at";
    /** 개수·집계의 고정(P8-FIX-B13 — 리스트 기본 정렬과 같은 인덱스) — 인덱스 이름만(힌트 글자는 {@code JdbcTaskQueryRepository} 의 상수). */
    private static final String PROJECT_COUNT_INDEX = "ix_tasks__project_id_archived_at_created_at";
    private static final String STATUS_SCOPE_INDEX = "ix_tasks__project_id_archived_at_status_id_position";
    private static final int BIG_TASKS = 3_000;
    private static final int OTHER_TASKS = 300;
    private static final int PROJECTS = 50;

    private JdbcClient jdbc;
    private UUID bigProject;

    @BeforeAll
    void createDatabase() throws SQLException {
        try (Connection root = rootConnection(); Statement admin = root.createStatement()) {
            admin.execute("DROP DATABASE IF EXISTS " + DATABASE);
            admin.execute("CREATE DATABASE " + DATABASE + " CHARACTER SET utf8mb4 COLLATE utf8mb4_uca1400_ai_ci");
            String source = MariaDbTestContainer.started().getDatabaseName();
            for (String table : List.of("users", "projects", "workflow_statuses", "tasks")) {
                admin.execute("CREATE TABLE " + DATABASE + "." + table + " LIKE " + source + "." + table);
            }
        }
        jdbc = JdbcClient.create(new DriverManagerDataSource(MariaDbTestContainer.serverUrlWithoutOptions() + DATABASE
                + "?" + MariaDbTestContainer.DRIVER_SAFETY_OPTIONS, "root", MariaDbTestContainer.started().getPassword()));
        fill();
        jdbc.sql("ANALYZE TABLE users, projects, workflow_statuses, tasks").query().listOfRows();
    }

    @AfterAll
    void dropDatabase() throws SQLException {
        try (Connection root = rootConnection(); Statement admin = root.createStatement()) {
            admin.execute("DROP DATABASE IF EXISTS " + DATABASE);
        }
    }

    @Test
    void theDefaultSortReadsOnlyThePageFromTheD051IndexWithoutSorting() {
        TaskFilterSql filter = TaskFilterSql.of(scope(filter(false, null)));
        String pinned = JdbcTaskQueryRepository.pageItemsSql(filter, TaskPageQuery.DEFAULT_SORT);
        assertThat(pinned).as("기본 정렬 · 범위뿐 → 고정").contains(JdbcTaskQueryRepository.LIST_DEFAULT_SORT_INDEX);

        SoftAssertions softly = new SoftAssertions();
        for (int offset : List.of(0, 40)) {
            Map<String, Map<String, Object>> plan = explain(filter, pinned, offset);
            System.out.printf("Q12 고정 offset=%d: %s%n", offset, plan.values());
            softly.assertThat(plan.get("t")).as("offset %d — tasks 는 D-051 인덱스", offset)
                    .containsEntry("key", D051_INDEX);
            softly.assertThat(firstNonConstTable(plan)).as("offset %d — tasks 가 맨 앞(행 순서 = 인덱스 순서)", offset)
                    .isEqualTo("t");
            softly.assertThat(extras(plan)).as("offset %d — 정렬·임시 표 없음", offset).doesNotContain("filesort")
                    .doesNotContain("temporary");
            softly.assertThat(plan.get("s")).as("offset %d — 상태는 키로 한 행", offset).containsEntry("type", "eq_ref");
        }
        Map<String, Map<String, Object>> unpinned = explain(filter, withoutHints(pinned), 0);
        System.out.printf("Q12 힌트 뺀 문장: %s%n", unpinned.values());
        softly.assertThat(unpinned.get("t").get("key") + " " + extras(unpinned))
                .as("전제 — 힌트가 없으면 다른 인덱스로 프로젝트의 보관되지 않은 Task 를 전부 읽고 정렬한다(D-084)")
                .doesNotContain(D051_INDEX).contains("filesort");
        softly.assertAll();
    }

    @Test
    void thePinnedDefaultSortReturnsTheSameRowsInTheSameOrder() {
        TaskFilterSql filter = TaskFilterSql.of(scope(filter(false, null)));
        String pinned = JdbcTaskQueryRepository.pageItemsSql(filter, TaskPageQuery.DEFAULT_SORT);
        List<UUID> expected = jdbc.sql("""
                SELECT id FROM tasks WHERE project_id = :p AND archived_at IS NULL ORDER BY created_at DESC, id DESC
                """).param("p", bigProject).query(UUID.class).list();
        assertThat(expected).as("전제: 큰 프로젝트의 보관되지 않은 Task").hasSize(BIG_TASKS - BIG_TASKS / 6);
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM (SELECT created_at FROM tasks WHERE project_id = :p AND archived_at IS NULL
                                       GROUP BY created_at HAVING COUNT(*) > 1) ties
                """).param("p", bigProject).query(Long.class).single()).as("전제: created_at 같은 행이 있다").isPositive();
        int size = 20;
        int lastPage = (expected.size() - 1) / size;
        for (int page : List.of(0, 1, 7, lastPage)) {
            int offset = page * size;
            List<UUID> want = expected.subList(offset, Math.min(offset + size, expected.size()));
            assertThat(ids(filter, pinned, offset, size)).as("고정 문장 page %d", page).containsExactlyElementsOf(want);
            assertThat(ids(filter, withoutHints(pinned), offset, size)).as("힌트 뺀 문장 page %d", page)
                    .containsExactlyElementsOf(want);
        }
        PageResult<TaskSummaryRow> viaRepository = new JdbcTaskQueryRepository(jdbc).page(scope(filter(false, null)), 1,
                size, TaskPageQuery.DEFAULT_SORT);
        assertThat(viaRepository.items()).extracting(TaskSummaryRow::id).as("저장소 page 1")
                .containsExactlyElementsOf(expected.subList(size, 2 * size));
        assertThat(viaRepository.totalElements()).isEqualTo(expected.size());
    }

    @Test
    void otherFiltersAndSortsRunTheSameStatementAsBeforeThePin() {
        Map<String, TaskScope> scopes = new LinkedHashMap<>();
        scopes.put("보관된 범위", scope(filter(true, null)));
        scopes.put("검색", scope(filter(false, "Task 1")));
        scopes.put("우선순위", scope(new TaskFilter(false, null, null, null, false, Set.of(Priority.HIGH), null, null,
                null, null)));
        scopes.put("담당자 없음", scope(new TaskFilter(false, null, null, null, true, null, null, null, null, null)));
        scopes.put("마감 범위", scope(new TaskFilter(false, null, null, null, false, null, LocalDate.of(2026, 12, 31),
                null, null, null)));
        scopes.put("마일스톤 Task 묶음", new TaskScope(bigProject, filter(false, null), Set.of(UUID.randomUUID())));
        for (Map.Entry<String, TaskScope> scope : scopes.entrySet()) {
            String sql = JdbcTaskQueryRepository.pageItemsSql(TaskFilterSql.of(scope.getValue()),
                    TaskPageQuery.DEFAULT_SORT);
            assertThat(sql).as(scope.getKey()).isEqualTo(unpinnedBefore(TaskFilterSql.of(scope.getValue()),
                    TaskPageQuery.DEFAULT_SORT)).doesNotContain("FORCE INDEX");
        }
        TaskFilterSql plain = TaskFilterSql.of(scope(filter(false, null)));
        for (List<TaskSort> sort : List.of(List.of(new TaskSort(TaskSortField.CREATED_AT, SortDirection.ASC)),
                List.of(new TaskSort(TaskSortField.TITLE, SortDirection.DESC)),
                List.of(new TaskSort(TaskSortField.CREATED_AT, SortDirection.DESC),
                        new TaskSort(TaskSortField.TITLE, SortDirection.ASC)))) {
            assertThat(JdbcTaskQueryRepository.pageItemsSql(plain, sort)).as("정렬 %s", sort)
                    .isEqualTo(unpinnedBefore(plain, sort)).doesNotContain("FORCE INDEX");
        }
        TaskFilterSql board = TaskFilterSql.of(scope(filter(false, null))).withinStatuses(List.of(UUID.randomUUID()));
        assertThat(board.activeScopeOnly()).as("열 조건이 붙으면 범위뿐이 아니다").isFalse();
    }

    /**
     * P8-FIX-B13 (DEF-20261120-01 — 고정하지 않은 개수 문장이 통계 표본에 따라 {@code tasks} 전체 훑기로 뒤집혔다): 리스트 개수는 조건이
     * 무엇이든 프로젝트 범위 인덱스로 고정한다 — 힌트 글자(통계가 우연히 맞는 계획을 골라도 힌트를 빼면 빨강), 계획(그 인덱스·전체 훑기
     * 아님), 결과(힌트 뺀 문장과 같은 수). 보드 열 개수·상태 사용 수·프로젝트 대시보드의 (상태, 담당자) 집계도 힌트 글자와 계획을 본다.
     */
    @Test
    void theCountStatementsArePinnedToAProjectPrefixedIndexForEveryFilter() {
        Map<String, TaskScope> scopes = new LinkedHashMap<>();
        scopes.put("범위뿐", scope(filter(false, null)));
        scopes.put("보관된 범위", scope(filter(true, null)));
        scopes.put("검색", scope(filter(false, "Task 1")));
        scopes.put("상태 분류 2 + 우선순위 2", scope(new TaskFilter(false, null,
                Set.of(StatusCategory.NOT_STARTED, StatusCategory.IN_PROGRESS), null, false,
                Set.of(Priority.HIGH, Priority.URGENT), null, null, null, null)));
        scopes.put("상태", scope(new TaskFilter(false, Set.of(UUID.randomUUID()), null, null, false, null, null, null,
                null, null)));
        scopes.put("담당자 + 담당자 없음", scope(new TaskFilter(false, null, null, Set.of(UUID.randomUUID()), true, null,
                null, null, null, null)));
        scopes.put("마감 범위", scope(new TaskFilter(false, null, null, null, false, null, LocalDate.of(2026, 11, 20),
                LocalDate.of(2026, 11, 10), null, null)));
        scopes.put("마일스톤 Task 묶음", new TaskScope(bigProject, filter(false, null), Set.of(UUID.randomUUID())));
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, TaskScope> scope : scopes.entrySet()) {
            TaskFilterSql filter = TaskFilterSql.of(scope.getValue());
            String sql = JdbcTaskQueryRepository.pageCountSql(filter);
            softly.assertThat(sql).as(scope.getKey() + " — 힌트 글자").startsWith("SELECT COUNT(*) FROM tasks t "
                    + JdbcTaskQueryRepository.PROJECT_COUNT_INDEX + " WHERE t.project_id = :projectId");
            Map<String, Object> plan = filter.bind(jdbc.sql("EXPLAIN " + sql)).query().listOfRows().getFirst();
            System.out.printf("개수 고정 %s: %s%n", scope.getKey(), plan);
            softly.assertThat(plan).as(scope.getKey() + " — 계획은 고정한 인덱스").containsEntry("key", PROJECT_COUNT_INDEX);
            softly.assertThat(plan.get("type")).as(scope.getKey() + " — tasks 전체 훑기 아님").isNotEqualTo("ALL");
            softly.assertThat(filter.bind(jdbc.sql(sql)).query(Long.class).single()).as(scope.getKey() + " — 같은 수")
                    .isEqualTo(filter.bind(jdbc.sql(withoutHints(sql))).query(Long.class).single());
        }
        TaskFilterSql board = TaskFilterSql.of(scope(filter(false, null))).withinStatuses(List.of(UUID.randomUUID()));
        String boardCount = JdbcTaskQueryRepository.boardCountSql(board);
        softly.assertThat(boardCount).as("보드 열 개수 — 힌트 글자").startsWith("SELECT t.status_id, COUNT(*) AS task_count FROM"
                + " tasks t " + JdbcTaskQueryRepository.STATUS_SCOPE_INDEX + " WHERE t.project_id = :projectId");
        softly.assertThat(board.bind(jdbc.sql("EXPLAIN " + boardCount)).query().listOfRows().getFirst())
                .as("보드 열 개수 — 계획").containsEntry("key", STATUS_SCOPE_INDEX);
        softly.assertThat(JdbcTaskQueryRepository.ACTIVE_TASK_COUNTS_BY_STATUS_SQL).as("상태 사용 수 — 힌트 글자")
                .startsWith("SELECT status_id, COUNT(*) AS task_count FROM tasks "
                        + JdbcTaskQueryRepository.STATUS_SCOPE_INDEX + "\n");
        softly.assertThat(jdbc.sql("EXPLAIN " + JdbcTaskQueryRepository.ACTIVE_TASK_COUNTS_BY_STATUS_SQL)
                .param("projectId", bigProject).query().listOfRows().getFirst()).as("상태 사용 수 — 계획")
                .containsEntry("key", STATUS_SCOPE_INDEX);
        softly.assertThat(JdbcTaskQueryRepository.STATUS_ASSIGNEE_COUNTS_SQL).as("(상태, 담당자) 집계 — 힌트 글자")
                .contains("\n  FROM tasks t " + JdbcTaskQueryRepository.PROJECT_COUNT_INDEX + "\n");
        Map<String, Object> aggregate = jdbc.sql("EXPLAIN " + JdbcTaskQueryRepository.STATUS_ASSIGNEE_COUNTS_SQL)
                .param("projectId", bigProject).param("today", LocalDate.of(2026, 11, 20))
                .param("dueSoonUntil", LocalDate.of(2026, 11, 27)).query().listOfRows().stream()
                .filter(row -> "t".equals(row.get("table"))).findFirst().orElseThrow();
        System.out.printf("(상태, 담당자) 집계 고정: %s%n", aggregate);
        softly.assertThat(aggregate).as("(상태, 담당자) 집계 — 계획").containsEntry("key", PROJECT_COUNT_INDEX);
        softly.assertAll();
    }

    // ── 픽스처·도우미 ──────────────────────────────────────────────────────────────

    /**
     * 사용자 20명, 프로젝트 {@value #PROJECTS}개(상태 4개씩). 큰 프로젝트 P1 = Task {@value #BIG_TASKS}(6개 중 1개 보관), 나머지 = Task
     * {@value #OTHER_TASKS}씩(다른 테넌트가 큰 몫 — 대표 규모 P101 의 모양). {@code created_at} 은 3개씩 같다(id 로 순서가 갈린다).
     */
    private void fill() {
        jdbc.sql("""
                INSERT INTO users (id, email, password_hash, display_name, created_at, updated_at)
                SELECT UUID(), CONCAT('q12-', seq, '@example.com'), 'x', CONCAT('사용자 ', seq), '2026-01-01', '2026-01-01'
                  FROM seq_1_to_20
                """).update();
        UUID owner = jdbc.sql("SELECT id FROM users ORDER BY email LIMIT 1").query(UUID.class).single();
        jdbc.sql("""
                INSERT INTO projects (id, workspace_id, name, owner_id, created_at, updated_at)
                SELECT UUID(), UUID(), CONCAT('P', seq), :owner, '2026-01-01', '2026-01-01' FROM seq_1_to_%d
                """.formatted(PROJECTS)).param("owner", owner).update();
        bigProject = jdbc.sql("SELECT id FROM projects WHERE name = 'P1'").query(UUID.class).single();
        jdbc.sql("""
                INSERT INTO workflow_statuses (id, project_id, category, name_ko, name_en, position, created_at, updated_at)
                SELECT UUID(), p.id, ELT(s.seq + 1, 'NOT_STARTED', 'IN_PROGRESS', 'DONE', 'CANCELLED'),
                       CONCAT('상태 ', s.seq), CONCAT('Status ', s.seq), s.seq, '2026-01-01', '2026-01-01'
                  FROM projects p JOIN seq_0_to_3 s
                """).update();
        jdbc.sql("""
                INSERT INTO tasks (id, project_id, status_id, status_category, title, assignee_id,
                                   priority, due_date, position, wbs_position, archived_at, archived_by, created_by, created_at,
                                   updated_at)
                SELECT UUID(), p.id, ws.id, ws.category, CONCAT('Task ', n.seq), IF(n.seq %% 3 = 0, NULL, :owner),
                       ELT(n.seq %% 5 + 1, 'NONE', 'LOW', 'MEDIUM', 'HIGH', 'URGENT'),
                       DATE_ADD('2026-11-01', INTERVAL n.seq %% 60 DAY), n.seq, 65536 * n.seq,
                       IF(n.seq %% 6 = 0, '2026-06-01', NULL), IF(n.seq %% 6 = 0, :owner, NULL), :owner,
                       TIMESTAMPADD(SECOND, n.seq DIV 3, '2026-01-01'), '2026-01-01'
                  FROM projects p
                  JOIN seq_1_to_%d n ON n.seq <= IF(p.id = :big, %d, %d)
                  JOIN workflow_statuses ws ON ws.project_id = p.id AND ws.position = n.seq %% 2
                """.formatted(BIG_TASKS, BIG_TASKS, OTHER_TASKS)).param("owner", owner).param("big", bigProject)
                .update();
    }

    private TaskScope scope(TaskFilter filter) {
        return new TaskScope(bigProject, filter, null);
    }

    private static TaskFilter filter(boolean archived, String search) {
        return new TaskFilter(archived, null, null, null, false, null, null, null, null, search);
    }

    /**
     * 고정 전(base {@code 32e923e})의 항목 문장 앞부분 — 그때의 {@code "SELECT " + SUMMARY_COLUMNS + SUMMARY_FROM} 을 글자 그대로 옮겨 둔
     * 독립 기대값(리뷰 R2: 새 {@code pageItemsSql} 에서 힌트를 빼 만들면 새 코드를 자기 자신과 비교한다 — 고정하지 않는 경로의 열·조인이
     * 바뀌어도 잡지 못한다).
     */
    private static final String SELECT_FROM_BEFORE_THE_PIN = "SELECT " + """
            t.id, t.project_id, p.name AS project_name, p.workspace_id, t.parent_task_id, pt.title AS parent_title,
            pt.status_category AS parent_status_category, pt.archived_at AS parent_archived_at, t.status_id,
            t.status_category, s.name_ko AS status_name_ko, s.name_en AS status_name_en, s.color AS status_color,
            t.title, t.assignee_id, au.display_name AS assignee_name, t.priority, t.start_date, t.due_date,
            t.completed_at, t.archived_at, t.version, t.created_at, t.updated_at""" + "  FROM tasks t\n" + """
              JOIN projects p ON p.id = t.project_id
              JOIN workflow_statuses s ON s.project_id = t.project_id AND s.id = t.status_id
              LEFT JOIN tasks pt ON pt.project_id = t.project_id AND pt.id = t.parent_task_id
              LEFT JOIN users au ON au.id = t.assignee_id
            """;

    /** 고정 전(base {@code 32e923e} 의 {@code page})의 항목 문장 — 앞부분 + 조건 + 정렬 + 페이지. */
    private static String unpinnedBefore(TaskFilterSql filter, List<TaskSort> sort) {
        return SELECT_FROM_BEFORE_THE_PIN + filter.where() + JdbcTaskQueryRepository.orderBy(sort)
                + " LIMIT :limit OFFSET :offset";
    }

    private List<UUID> ids(TaskFilterSql filter, String sql, int offset, int size) {
        return filter.bind(jdbc.sql(sql)).param("limit", size).param("offset", offset)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "id")).list();
    }

    /** EXPLAIN 의 행 — 표 별칭 → 열(같은 별칭이 둘이면 처음 것), 실행 순서. */
    private Map<String, Map<String, Object>> explain(TaskFilterSql filter, String sql, int offset) {
        Map<String, Map<String, Object>> byTable = new LinkedHashMap<>();
        for (Map<String, Object> row : filter.bind(jdbc.sql("EXPLAIN " + sql)).param("limit", 20)
                .param("offset", offset).query().listOfRows()) {
            byTable.putIfAbsent((String) row.get("table"), row);
        }
        return byTable;
    }

    private static String firstNonConstTable(Map<String, Map<String, Object>> plan) {
        return plan.entrySet().stream().filter(row -> !List.of("const", "system").contains(row.getValue().get("type")))
                .map(Map.Entry::getKey).findFirst().orElseThrow();
    }

    private static String extras(Map<String, Map<String, Object>> plan) {
        StringBuilder all = new StringBuilder();
        plan.values().forEach(row -> all.append(row.get("Extra")).append(';'));
        return all.toString();
    }

    /** 같은 문장에서 힌트만 뺀 것 — 전제(힌트가 없으면 나쁜 계획)·결과 비교용. */
    private static String withoutHints(String sql) {
        return sql.replaceAll(" FORCE INDEX \\([^)]*\\)", "");
    }

    private static Connection rootConnection() throws SQLException {
        return DriverManager.getConnection(MariaDbTestContainer.serverUrl(), "root",
                MariaDbTestContainer.started().getPassword());
    }
}
