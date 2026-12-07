package com.taskflow.performance;

import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 앱이 <b>실제로 보낸</b> SQL 의 실행 계획 (테스트 전략 §12 "EXPLAIN 을 기록해 {@code tasks} 전체 스캔 여부를 본다"). 요청 하나 동안 서버의
 * 일반 로그({@code general_log}, 출력 = {@code mysql.general_log} 표)를 켜서 문장을 모으고, 끈 뒤 SELECT 마다 같은 DB 에서 MariaDB 의
 * {@code ANALYZE}(실행 + 계획 + 실제 행 수 {@code r_rows})를 돌린다. 드라이버는 클라이언트 쪽 준비 문장(Connector/J 기본)이라 로그에는
 * 값이 들어간 최종 SQL 이 남는다 — 테스트가 앱의 SQL 을 손으로 옮겨 적지 않는다(드리프트 없음).
 *
 * <p>일반 로그는 서버 전역 설정이다 — 이 JVM 의 다른 측정이 돌지 않는 동안에만 켜고(측정 수치에 섞이지 않게) 끝나면 끄고 비운다. 세션 저장소
 * ({@code SPRING_SESSION})·연결 확인 문장은 뺀다. 잠그는 읽기({@code FOR UPDATE}·{@code LOCK IN SHARE MODE})는 실행하지 않고
 * {@code EXPLAIN} 만 한다.
 */
final class QueryPlans {

    private static final Pattern TASK_ALIAS = Pattern.compile(
            "(?i)\\b(?:FROM|JOIN|STRAIGHT_JOIN)\\s+tasks(?:\\s+FORCE\\s+INDEX\\s*\\([^)]*\\))?(?:\\s+(?:AS\\s+)?(?!ON\\b|WHERE\\b|JOIN\\b|LEFT\\b|ORDER\\b|GROUP\\b)(\\w+))?");
    private static final Pattern FORCED_TASK_INDEX = Pattern.compile(
            "(?i)\\b(?:FROM|JOIN|STRAIGHT_JOIN)\\s+tasks(?:\\s+(?:AS\\s+)?(?!FORCE\\b|USE\\b|IGNORE\\b|ON\\b|WHERE\\b|JOIN\\b|LEFT\\b|ORDER\\b|GROUP\\b"
                    + "|STRAIGHT_JOIN\\b)(\\w+))?\\s+FORCE\\s+INDEX\\s*\\(\\s*(\\w+)\\s*\\)");

    /**
     * {@code tasks} 를 테넌트 범위 없이 읽는 인덱스 — 앞 열이 프로젝트·담당자가 아니라 범위가 곧 <b>모든 테넌트</b>의 같은 상태·날짜다(마감
     * 작업의 후보 인덱스 — 그 작업에는 맞고, 사람이 보는 목록·집계가 이것으로 읽으면 비용이 서비스 전체에 비례한다, D-087).
     */
    static final String GLOBAL_TASK_INDEX = "ix_tasks__archived_at_status_category_due_date";

    private final String database;

    QueryPlans(String database) {
        this.database = database;
    }

    /** {@code action} 동안 서버가 받은 SELECT 문장(순서대로 — 세션 저장소·연결 확인 제외). */
    List<String> capture(Runnable action) {
        return capture(action, QueryPlans::relevant);
    }

    /**
     * {@code action} 동안 서버가 받은 <b>모든</b> 문장(쓰기·잠그는 읽기·트랜잭션 제어 포함, 순서대로 — 세션 저장소·연결 확인만 뺀다). 쓰기 요청의
     * 문장 수를 센다({@link #verbs}). 서버 전역 로그라 같은 동안 테스트가 보낸 문장도 잡힌다 — {@code action} 안에서는 요청만 보낸다(준비 조회는
     * 그 전에).
     */
    List<String> captureAll(Runnable action) {
        return capture(action, sql -> sql != null && !sql.contains("SPRING_SESSION") && !isConnectionCheck(sql)
                && !sql.stripLeading().toUpperCase(Locale.ROOT).startsWith("SET GLOBAL GENERAL_LOG"));
    }

    /** 문장 수를 첫 낱말로 나눈다 — SELECT·INSERT·UPDATE·DELETE 와 그 밖(트랜잭션 제어·SET 등). */
    static Map<String, Integer> verbs(List<String> statements) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String verb : List.of("SELECT", "INSERT", "UPDATE", "DELETE", "그 밖")) {
            counts.put(verb, 0);
        }
        for (String sql : statements) {
            String head = sql.stripLeading().toUpperCase(Locale.ROOT);
            String verb = List.of("SELECT", "INSERT", "UPDATE", "DELETE").stream().filter(head::startsWith).findFirst()
                    .orElse("그 밖");
            counts.merge(verb, 1, Integer::sum);
        }
        return counts;
    }

    private List<String> capture(Runnable action, java.util.function.Predicate<String> keep) {
        List<String> statements = new ArrayList<>();
        try (Connection root = RepresentativeSeedDatabase.root(); Statement admin = root.createStatement()) {
            admin.execute("SET GLOBAL general_log = 0");
            admin.execute("SET GLOBAL log_output = 'TABLE'");
            admin.execute("TRUNCATE TABLE mysql.general_log");
            admin.execute("SET GLOBAL general_log = 1");
            try {
                action.run();
            } finally {
                admin.execute("SET GLOBAL general_log = 0");
            }
            try (ResultSet rs = admin.executeQuery(
                    "SELECT CONVERT(argument USING utf8mb4) FROM mysql.general_log WHERE command_type = 'Query' ORDER BY event_time")) {
                while (rs.next()) {
                    String sql = rs.getString(1);
                    if (keep.test(sql)) {
                        statements.add(sql.strip());
                    }
                }
            }
            admin.execute("TRUNCATE TABLE mysql.general_log");
        } catch (SQLException e) {
            throw new IllegalStateException("일반 로그로 문장을 모으지 못했다", e);
        }
        return statements;
    }

    /** 문장 하나의 계획 — 잠그는 읽기는 EXPLAIN, 나머지는 ANALYZE(실행). */
    Plan plan(String sql) {
        boolean locking = sql.toUpperCase(Locale.ROOT).contains("FOR UPDATE")
                || sql.toUpperCase(Locale.ROOT).contains("LOCK IN SHARE MODE");
        List<PlanRow> rows = new ArrayList<>();
        try (Connection connection = RepresentativeSeedDatabase.rootOn(database);
             Statement statement = connection.createStatement()) {
            statement.execute("SET time_zone = '+00:00'");
            try (ResultSet rs = statement.executeQuery((locking ? "EXPLAIN " : "ANALYZE ") + sql)) {
                ResultSetMetaData meta = rs.getMetaData();
                Map<String, Integer> columns = new LinkedHashMap<>();
                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    columns.put(meta.getColumnLabel(i).toLowerCase(Locale.ROOT), i);
                }
                while (rs.next()) {
                    rows.add(new PlanRow(value(rs, columns, "id"), value(rs, columns, "select_type"),
                            value(rs, columns, "table"), value(rs, columns, "type"), value(rs, columns, "key"),
                            value(rs, columns, "rows"), value(rs, columns, "r_rows"), value(rs, columns, "extra")));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("실행 계획을 읽지 못했다: " + abbreviate(sql, 300), e);
        }
        return new Plan(sql, !locking, rows, taskAliases(sql));
    }

    /** 한 번 실행한 시간 — {@code ANALYZE FORMAT=JSON} 의 {@code query_block.r_total_time_ms}(서버 안 실행 시간, 한 번이라 참고값). */
    double analyzedMillis(String sql) {
        try (Connection connection = RepresentativeSeedDatabase.rootOn(database);
             Statement statement = connection.createStatement()) {
            statement.execute("SET time_zone = '+00:00'");
            try (ResultSet rs = statement.executeQuery("ANALYZE FORMAT=JSON " + sql)) {
                rs.next();
                Number millis = JsonPath.read(rs.getString(1), "$.query_block.r_total_time_ms");
                return millis.doubleValue();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("ANALYZE FORMAT=JSON 실패: " + abbreviate(sql, 300), e);
        }
    }

    /** 문장의 첫 {@code anchor} 뒤에 {@code hint} 를 넣은 변형(수정안 비교용) — 앵커가 없으면 앱 SQL 이 바뀐 것이다. */
    static String withHint(String sql, String anchor, String hint) {
        Matcher matcher = Pattern.compile(Pattern.quote(anchor) + "(?=\\s)").matcher(sql);
        if (!matcher.find()) {
            throw new IllegalStateException("앵커 '" + anchor + "' 가 없다 — 앱의 SQL 이 바뀌었다: " + abbreviate(sql, 300));
        }
        return sql.substring(0, matcher.end()) + " " + hint + sql.substring(matcher.end());
    }

    /**
     * 앱이 이미 넣은 {@code hint} 를 뺀 변형 — "고정 전" 계획(옵티마이저가 통계로 고른 것)을 같은 값으로 다시 보기 위해(D-087 의 고정이
     * 실제로 무엇을 막는지). 힌트가 없으면 앱 SQL 이 바뀐 것이다.
     */
    static String withoutHint(String sql, String hint) {
        Matcher matcher = Pattern.compile("\\s+" + Pattern.quote(hint)).matcher(sql);
        if (!matcher.find()) {
            throw new IllegalStateException("힌트 '" + hint + "' 가 없다 — 앱의 SQL 이 바뀌었다: " + abbreviate(sql, 300));
        }
        return sql.substring(0, matcher.start()) + sql.substring(matcher.end());
    }

    /** 앱이 넣은 {@code hint} 를 {@code replacement} 로 바꾼 변형(다른 인덱스 후보를 같은 문장으로 비교). */
    static String replaceHint(String sql, String hint, String replacement) {
        if (!sql.contains(hint)) {
            throw new IllegalStateException("힌트 '" + hint + "' 가 없다 — 앱의 SQL 이 바뀌었다: " + abbreviate(sql, 300));
        }
        return sql.replace(hint, replacement);
    }

    /**
     * SQL 의 {@code tasks} 인덱스 고정 — 별칭(없으면 {@code tasks}) → 고정한 인덱스 이름. MariaDB 문법은 {@code tasks t FORCE INDEX (…)}
     * (별칭 다음 힌트)다.
     */
    static Map<String, String> forcedTaskIndexes(String sql) {
        Map<String, String> forced = new LinkedHashMap<>();
        Matcher matcher = FORCED_TASK_INDEX.matcher(sql);
        while (matcher.find()) {
            forced.put(matcher.group(1) == null ? "tasks" : matcher.group(1), matcher.group(2));
        }
        return forced;
    }

    private static String value(ResultSet rs, Map<String, Integer> columns, String name) throws SQLException {
        Integer index = columns.get(name);
        if (index == null) {
            return "";
        }
        String value = rs.getString(index);
        return value == null ? "" : value;
    }

    /** SQL 에서 {@code tasks} 의 별칭(별칭이 없으면 표 이름) — 계획의 {@code table} 열은 별칭이다. */
    static Set<String> taskAliases(String sql) {
        Set<String> aliases = new LinkedHashSet<>();
        Matcher matcher = TASK_ALIAS.matcher(sql);
        while (matcher.find()) {
            aliases.add(matcher.group(1) == null ? "tasks" : matcher.group(1));
        }
        return aliases;
    }

    private static boolean relevant(String sql) {
        if (sql == null) {
            return false;
        }
        String head = sql.stripLeading().toUpperCase(Locale.ROOT);
        return head.startsWith("SELECT") && !isConnectionCheck(sql) && !sql.contains("SPRING_SESSION");
    }

    private static boolean isConnectionCheck(String sql) {
        String head = sql.stripLeading().toUpperCase(Locale.ROOT);
        return head.startsWith("SELECT 1") || head.startsWith("SELECT @@");
    }

    static String abbreviate(String sql, int max) {
        String compact = sql.strip().replaceAll("\\s+", " ");
        return compact.length() <= max ? compact : compact.substring(0, max) + "…";
    }

    /** 계획의 한 줄(ANALYZE 면 {@code r_rows} = 실제 읽은 행, EXPLAIN 이면 빈 값). */
    record PlanRow(String id, String selectType, String table, String type, String key, String rows, String actualRows,
            String extra) {

        boolean filesort() {
            return extra.contains("filesort");
        }

        boolean temporary() {
            return extra.contains("temporary");
        }
    }

    /**
     * 문장 하나의 계획.
     *
     * @param analyzed    ANALYZE 로 실제 실행했는가(잠그는 읽기는 EXPLAIN 만)
     * @param taskAliases 이 문장에서 {@code tasks} 를 가리키는 별칭
     */
    record Plan(String sql, boolean analyzed, List<PlanRow> rows, Set<String> taskAliases) {

        /** {@code tasks} 를 처음부터 끝까지 훑는 줄({@code type=ALL}). */
        List<PlanRow> fullTaskScans() {
            return rows.stream().filter(row -> "ALL".equals(row.type()) && taskAliases.contains(row.table())).toList();
        }

        /**
         * 1,000 행 넘게 예상하는 전체 훑기 — 표 전체({@code type=ALL})와 인덱스 전체({@code type=index} — 다른 테넌트의 행까지 순서대로
         * 다 읽는다). 작은 표의 ALL 은 정상이다.
         */
        List<PlanRow> largeFullScans() {
            return rows.stream().filter(row -> ("ALL".equals(row.type()) || "index".equals(row.type()))
                    && number(row.rows()) > 1_000).toList();
        }

        /** {@code tasks} 를 전역 인덱스({@link #GLOBAL_TASK_INDEX})로 읽는 줄 — 모든 테넌트의 범위. */
        List<PlanRow> globalTaskRanges() {
            return rows.stream().filter(row -> taskAliases.contains(row.table()) && GLOBAL_TASK_INDEX.equals(row.key()))
                    .toList();
        }

        /** 고정한 인덱스마다 "별칭 고정 → 실제 key" — 계획의 그 별칭 줄이 고정한 인덱스를 쓰면 ✓. */
        List<String> forcedTaskIndexUse() {
            List<String> uses = new ArrayList<>();
            forcedTaskIndexes(sql).forEach((alias, index) -> {
                List<String> keys = rows.stream().filter(row -> row.table().equals(alias)).map(PlanRow::key).toList();
                boolean used = !keys.isEmpty() && keys.stream().allMatch(index::equals);
                uses.add(alias + " " + index + (used ? " ✓" : " ✗ 실제 " + (keys.isEmpty() ? "(줄 없음)" : keys)));
            });
            return uses;
        }

        /** 고정한 인덱스를 계획이 쓰지 않은 것(D-087 의 고정이 무너졌다). */
        List<String> forcedTaskIndexMismatches() {
            return forcedTaskIndexUse().stream().filter(use -> use.contains("✗")).toList();
        }

        boolean filesort() {
            return rows.stream().anyMatch(PlanRow::filesort);
        }

        boolean temporary() {
            return rows.stream().anyMatch(PlanRow::temporary);
        }

        /** {@code tasks} 줄 요약 — "별칭 type/key rows→r_rows". */
        String taskAccess() {
            List<String> parts = new ArrayList<>();
            for (PlanRow row : rows) {
                if (taskAliases.contains(row.table())) {
                    parts.add(row.table() + " " + row.type() + "/" + (row.key().isEmpty() ? "-" : row.key()) + " " + row.rows()
                            + (row.actualRows().isEmpty() ? "" : "→" + row.actualRows()));
                }
            }
            return parts.isEmpty() ? "-" : String.join("; ", parts);
        }

        private static double number(String text) {
            try {
                return text.isEmpty() ? 0 : Double.parseDouble(text);
            } catch (NumberFormatException e) {
                return 0;
            }
        }
    }
}
