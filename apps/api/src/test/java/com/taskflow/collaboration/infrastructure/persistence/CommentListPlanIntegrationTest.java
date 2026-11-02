package com.taskflow.collaboration.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.domain.SortDirection;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.MariaDbTestContainer;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * 댓글 목록 문장의 실행 계획은 통계와 무관하게 고정돼 있다 (P6-FIX-B2 실측 — D-071 원칙 "통계에 기대지 않는다", D-080). 힌트가 없으면
 * 옵티마이저가 통계에 따라 두 가지로 틀렸다(스크래치 측정):
 * <ul>
 *   <li><b>낡은 통계</b>(대량으로 늘어난 직후 — 인덱스 카디널리티가 아직 0): 작성자 인덱스가 아주 선택적으로 보여 {@code users} 를 먼저
 *       훑고 작성자 인덱스로 <b>그 사람들의 모든 Task 의 댓글</b>(본문 포함)을 읽은 뒤 정렬 — 사용자 7·댓글 11만 행에서 최상위 페이지·대댓글
 *       페이지가 요청마다 0.7 ~ 1.3 s(고정하면 1 ms 미만). 이 계획은 대량 입력 직후 엔진의 메모리 추정치에 따라 몇 초 사이에도 나왔다
 *       안 나왔다 해서 전제로 단언하지 않는다(낡은 통계에서도 고정 계획이 지켜지는지만 본다).</li>
 *   <li><b>새 통계</b>(ANALYZE 뒤): 최상위 댓글이 많은 Task 의 최상위 페이지를 {@code uq_task_comments__task_id_id} 범위로 읽어 그 Task 의
 *       댓글 전부를 정렬한다(LIMIT 이 일찍 멈추지 못한다) — 결정적이라 전제로 단언한다.</li>
 * </ul>
 * 고정한 문장은 목록 인덱스({@value JdbcCommentRepository#LIST_INDEX})로 그 Task·그 부모의 행을 인덱스 순서대로 앞에서부터만 읽고(정렬 없음)
 * 작성자는 기본 키로 찾는다. 미리보기는 번호 매기기를 인덱스만으로 하고 본문은 미리보기 행만 기본 키로 읽는다.
 *
 * <p>공용 테스트 DB 는 다른 테스트가 만든 사용자가 많고 통계가 계속 바뀌어 결정적이지 않으므로 같은 컨테이너에 데이터베이스 둘을 만들어
 * 두 테이블의 정의만 복사한다({@code CREATE TABLE … LIKE} — 인덱스 포함, FK 제외): <b>낡은 통계</b>는 {@code STATS_AUTO_RECALC=0} 으로 데이터를
 * 넣은 뒤 다시 세지 않고, <b>새 통계</b>는 {@code ANALYZE TABLE} 을 한다. 공용 통합 테스트 컨텍스트를 물려받는 것은 Flyway 가 원본 테이블을
 * 만들어 두게 하려는 것뿐이다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("D-080")
@Tag("NFR-124")
class CommentListPlanIntegrationTest extends IntegrationTest {

    private static final String STALE = "taskflow_comment_plan_stale";
    private static final String FRESH = "taskflow_comment_plan_fresh";
    private static final UUID TASK = UUID.fromString("0192f1a0-0000-7000-8000-00000000a001");
    private static final UUID CROWDED_TASK = UUID.fromString("0192f1a0-0000-7000-8000-00000000a002");
    private static final int PARENTS = 40;
    private static final int REPLIES = 60;

    private final Map<String, JdbcClient> databases = new LinkedHashMap<>();
    private final Map<String, List<UUID>> parents = new LinkedHashMap<>();

    @BeforeAll
    void createBothStatistics() throws SQLException {
        for (String database : List.of(STALE, FRESH)) {
            try (Connection root = rootConnection(); Statement admin = root.createStatement()) {
                admin.execute("DROP DATABASE IF EXISTS " + database);
                admin.execute("CREATE DATABASE " + database + " CHARACTER SET utf8mb4 COLLATE utf8mb4_uca1400_ai_ci");
                String source = MariaDbTestContainer.started().getDatabaseName();
                for (String table : List.of("users", "task_comments")) {
                    admin.execute("CREATE TABLE " + database + "." + table + " LIKE " + source + "." + table);
                    if (database.equals(STALE)) {
                        admin.execute("ALTER TABLE " + database + "." + table + " STATS_AUTO_RECALC=0");
                    }
                }
            }
            JdbcClient jdbc = JdbcClient.create(new DriverManagerDataSource(MariaDbTestContainer.serverUrlWithoutOptions()
                    + database + "?" + MariaDbTestContainer.DRIVER_SAFETY_OPTIONS, "root",
                    MariaDbTestContainer.started().getPassword()));
            parents.put(database, fill(jdbc));
            if (database.equals(FRESH)) {
                jdbc.sql("ANALYZE TABLE users, task_comments").query().listOfRows();
            }
            databases.put(database, jdbc);
        }
    }

    @AfterAll
    void dropDatabases() throws SQLException {
        try (Connection root = rootConnection(); Statement admin = root.createStatement()) {
            for (String database : List.of(STALE, FRESH)) {
                admin.execute("DROP DATABASE IF EXISTS " + database);
            }
        }
    }

    @Test
    void topLevelPagesReadOnlyThatTasksRowsInIndexOrderUnderAnyStatistics() {
        SoftAssertions softly = new SoftAssertions();
        for (SortDirection direction : SortDirection.values()) {
            String sql = JdbcCommentRepository.topLevelPageSql(direction);
            Map<String, Object> params = Map.of("taskId", CROWDED_TASK, "limit", 20, "offset", 40);
            databases.forEach((database, jdbc) -> {
                String label = database + " · " + direction;
                Map<String, Map<String, Object>> pinned = explain(jdbc, sql, params);
                softly.assertThat(order(pinned)).as("%s — Task 의 댓글 → 작성자", label).containsExactly("c", "u");
                softly.assertThat(pinned.get("c")).as("%s — 목록 인덱스로 그 Task 의 최상위만", label)
                        .containsEntry("key", JdbcCommentRepository.LIST_INDEX).containsEntry("type", "ref");
                softly.assertThat(pinned.get("u")).as(label).containsEntry("type", "eq_ref").containsEntry("key", "PRIMARY");
                softly.assertThat(extras(pinned)).as("%s — 정렬 없이 인덱스 순서", label).doesNotContain("filesort");
            });
            softly.assertThat(explain(databases.get(FRESH), withoutHints(sql), params).get("c"))
                    .as("전제(새 통계) — 힌트가 없으면 다른 인덱스로 Task 의 댓글 전부를 읽는다")
                    .doesNotContainEntry("key", JdbcCommentRepository.LIST_INDEX);
        }
        softly.assertAll();
    }

    @Test
    void aReplyPageReadsOnlyThatThreadInIndexOrderUnderAnyStatistics() {
        SoftAssertions softly = new SoftAssertions();
        databases.forEach((database, jdbc) -> {
            Map<String, Object> params = Map.of("taskId", TASK, "parentId", parents.get(database).get(7), "limit", 20,
                    "offset", 40);
            Map<String, Map<String, Object>> pinned = explain(jdbc, JdbcCommentRepository.REPLY_PAGE_SQL, params);
            softly.assertThat(order(pinned)).as(database).containsExactly("c", "u");
            softly.assertThat(pinned.get("c")).as(database).containsEntry("key", JdbcCommentRepository.LIST_INDEX)
                    .containsEntry("type", "ref");
            softly.assertThat(pinned.get("u")).as(database).containsEntry("type", "eq_ref")
                    .containsEntry("key", "PRIMARY");
            softly.assertThat(extras(pinned)).as(database).doesNotContain("filesort");
        });
        softly.assertAll();
    }

    @Test
    void thePreviewNumbersRepliesFromTheIndexAloneAndReadsBodiesOnlyForThePreviewRows() {
        SoftAssertions softly = new SoftAssertions();
        databases.forEach((database, jdbc) -> {
            Map<String, Object> params = Map.of("taskId", TASK, "parentIds", parents.get(database), "limit", 5);
            Map<String, Map<String, Object>> pinned = explain(jdbc, JdbcCommentRepository.REPLY_PREVIEWS_SQL, params);
            softly.assertThat(order(pinned)).as("%s — 파생 표 → 댓글 → 작성자", database)
                    .containsSubsequence("<derived2>", "c", "u");
            softly.assertThat(pinned.get("p")).as("%s — 번호 매기기는 목록 인덱스만(본문 없음)", database)
                    .containsEntry("key", JdbcCommentRepository.LIST_INDEX);
            softly.assertThat(String.valueOf(pinned.get("p").get("Extra"))).as(database).contains("Using index");
            softly.assertThat(pinned.get("c")).as("%s — 본문은 미리보기 행만 기본 키로", database)
                    .containsEntry("type", "eq_ref").containsEntry("key", "PRIMARY");
            softly.assertThat(pinned.get("u")).as(database).containsEntry("type", "eq_ref")
                    .containsEntry("key", "PRIMARY");

            List<Map<String, Object>> rows = jdbc.sql(JdbcCommentRepository.REPLY_PREVIEWS_SQL).params(params).query()
                    .listOfRows();
            softly.assertThat(rows).as("%s — 부모 %d × 미리보기 5", database, PARENTS).hasSize(PARENTS * 5);
            softly.assertThat(rows).extracting(row -> ((Number) row.get("reply_count")).intValue())
                    .as("%s — 전체 수", database).containsOnly(REPLIES);
        });
        softly.assertAll();
    }

    // ── 픽스처·도우미 ──────────────────────────────────────────────────────────────

    /**
     * 작은 팀: 사용자 7명. TASK = 최상위 {@value #PARENTS} × 대댓글 {@value #REPLIES}, CROWDED_TASK = 최상위만 약 4만(사용자마다 5,715) — 댓글은
     * 모두 그 7명이 썼다. 부모 ID 를 작성순으로 돌려준다.
     */
    private static List<UUID> fill(JdbcClient jdbc) {
        jdbc.sql("""
                INSERT INTO users (id, email, password_hash, display_name, created_at, updated_at)
                SELECT UUID(), CONCAT('plan', seq, '@example.com'), 'x', CONCAT('작성자 ', seq), UTC_TIMESTAMP(6),
                       UTC_TIMESTAMP(6)
                  FROM seq_1_to_7
                """).update();
        List<UUID> authors = jdbc.sql("SELECT id FROM users").query(UUID.class).list();
        jdbc.sql("""
                INSERT INTO task_comments (id, task_id, parent_comment_id, author_id, body, version, created_at, updated_at)
                SELECT UUID(), :task, NULL, :author, CONCAT('최상위 ', seq), 0,
                       TIMESTAMPADD(MICROSECOND, seq, '2026-01-01 00:00:00'), '2026-01-01 00:00:00'
                  FROM seq_1_to_%d
                """.formatted(PARENTS)).param("task", TASK).param("author", authors.getFirst()).update();
        List<UUID> parentIds = jdbc.sql("SELECT id FROM task_comments WHERE task_id = :t ORDER BY created_at, id")
                .param("t", TASK).query(UUID.class).list();
        for (UUID parent : parentIds) {
            jdbc.sql("""
                    INSERT INTO task_comments (id, task_id, parent_comment_id, author_id, body, version, created_at,
                                               updated_at)
                    SELECT UUID(), :task, :parent, :author, REPEAT('답', 200), 0,
                           TIMESTAMPADD(MICROSECOND, seq, '2026-02-01 00:00:00'), '2026-02-01 00:00:00'
                      FROM seq_1_to_%d
                    """.formatted(REPLIES)).param("task", TASK).param("parent", parent)
                    .param("author", authors.getFirst()).update();
        }
        for (UUID author : authors) {
            jdbc.sql("""
                    INSERT INTO task_comments (id, task_id, parent_comment_id, author_id, body, version, created_at,
                                               updated_at)
                    SELECT UUID(), :task, NULL, :author, REPEAT('많', 200), 0,
                           TIMESTAMPADD(MICROSECOND, seq, '2026-03-01 00:00:00'), '2026-03-01 00:00:00'
                      FROM seq_1_to_5715
                    """).param("task", CROWDED_TASK).param("author", author).update();
        }
        return parentIds;
    }

    /** EXPLAIN 의 행 — 표 별칭 → 열(같은 별칭이 둘이면 처음 것), 실행 순서. */
    private static Map<String, Map<String, Object>> explain(JdbcClient jdbc, String sql, Map<String, Object> params) {
        Map<String, Map<String, Object>> byTable = new LinkedHashMap<>();
        for (Map<String, Object> row : jdbc.sql("EXPLAIN " + sql).params(params).query().listOfRows()) {
            byTable.putIfAbsent((String) row.get("table"), row);
        }
        return byTable;
    }

    private static List<String> order(Map<String, Map<String, Object>> plan) {
        return List.copyOf(plan.keySet());
    }

    private static String extras(Map<String, Map<String, Object>> plan) {
        StringBuilder all = new StringBuilder();
        plan.values().forEach(row -> all.append(row.get("Extra")).append(';'));
        return all.toString();
    }

    private static String withoutHints(String sql) {
        String stripped = sql.replaceAll(" FORCE INDEX \\([^)]*\\)", "");
        assertThat(stripped).as("전제: 문장에 힌트가 있었다").isNotEqualTo(sql);
        return stripped;
    }

    private static Connection rootConnection() throws SQLException {
        return DriverManager.getConnection(MariaDbTestContainer.serverUrl(), "root",
                MariaDbTestContainer.started().getPassword());
    }
}
