package com.taskflow.performance;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 덮는 인덱스 후보 — {@code tasks} 의 덮는 인덱스(예전 기록·문서의 "V10 후보" — 위키 마이그레이션 V10 과 무관하다, 카드 W3 에서 이름만 바꿈) {@value #NAME} {@value #COLUMNS}(D-087 보류 → P8-T09 1단계의 결정 자료). <b>측정 DB 에서만</b>
 * 만들고 지운다 — 마이그레이션이 아니다(3단계 마이그레이션은 Queen 승인 뒤). 개발 DB({@code taskflow})·E2E DB 는 건드리지 않는다
 * (생성자가 이름을 확인한다).
 *
 * <p>쓰기 비용의 <b>서버 쪽 몫</b>(인덱스 유지)은 같은 문장을 root 연결로 직접 잰다({@link #bulk}) — 트랜잭션 안에서 한 번 실행하고
 * {@code ROLLBACK} 한다(데이터는 그대로). HTTP 시간에는 앱·드라이버·세션 비용이 함께 들어 인덱스 하나의 몫이 묻히므로, 같은 행 수를 바꾸는
 * 묶음 문장으로 인덱스 있음/없음의 차이를 행당 µs 로 본다.
 */
final class CoveringIndexCandidate {

    static final String NAME = "ix_tasks__project_id_archived_at_status_category_due_date";
    static final String COLUMNS = "(project_id, archived_at, status_category, due_date)";

    private final String database;

    CoveringIndexCandidate(String database) {
        if (!database.startsWith(RepresentativeSeedDatabase.MEASUREMENT)) {
            throw new IllegalArgumentException("덮는 인덱스 후보는 측정 DB 에서만 만든다: " + database);
        }
        this.database = database;
    }

    boolean exists() {
        return query("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = ? AND table_name = 'tasks'"
                + " AND index_name = ?", database, NAME).getFirst().getFirst() instanceof Number n && n.longValue() > 0;
    }

    /** 인덱스를 만든다(걸린 시간 — 온라인 DDL, 표의 행 전부) 뒤 통계를 다시 잰다. */
    Duration create() {
        Duration took = timed("CREATE INDEX " + NAME + " ON tasks " + COLUMNS);
        analyze();
        return took;
    }

    /** 인덱스를 지운다(걸린 시간) 뒤 통계를 다시 잰다. 없으면 아무것도 하지 않는다. */
    Duration drop() {
        Duration took = timed("DROP INDEX IF EXISTS " + NAME + " ON tasks");
        analyze();
        return took;
    }

    /** {@code ANALYZE TABLE tasks} — 단계마다 같은 조건(새 통계)에서 재기 위해. */
    void analyze() {
        try (Connection root = RepresentativeSeedDatabase.rootOn(database); Statement statement = root.createStatement()) {
            statement.execute("ANALYZE TABLE tasks");
        } catch (SQLException e) {
            throw new IllegalStateException("ANALYZE TABLE tasks 실패", e);
        }
    }

    /** {@code tasks} 의 보조 인덱스 이름(PRIMARY 제외, 정의 순서). */
    List<String> secondaryIndexes() {
        return query("SELECT DISTINCT index_name FROM information_schema.statistics WHERE table_schema = ? AND table_name = 'tasks'"
                + " AND index_name <> 'PRIMARY' ORDER BY index_name", database).stream()
                .map(row -> String.valueOf(row.getFirst())).toList();
    }

    /** 인덱스마다 페이지 수(영구 통계 {@code mysql.innodb_index_stats} 의 {@code size} — {@link #analyze()} 뒤의 값). */
    Map<String, Long> indexPages() {
        Map<String, Long> pages = new LinkedHashMap<>();
        query("SELECT index_name, stat_value FROM mysql.innodb_index_stats WHERE database_name = ? AND table_name = 'tasks'"
                + " AND stat_name = 'size' ORDER BY index_name", database)
                .forEach(row -> pages.put(String.valueOf(row.get(0)), ((Number) row.get(1)).longValue()));
        return pages;
    }

    long pageSize() {
        return ((Number) query("SELECT @@innodb_page_size").getFirst().getFirst()).longValue();
    }

    /**
     * 묶음 쓰기 문장 하나를 {@code repeats} 번 — 매번 새 트랜잭션에서 실행하고 되돌린다. 실행 시간만 잰다({@code executeUpdate} 호출 → 반환).
     *
     * @return 바뀐 행 수와 실행 시간들(ms, 잰 순서)
     */
    Bulk bulk(String sql, int repeats, Object... params) {
        List<Double> millis = new ArrayList<>();
        int rows = -1;
        try (Connection root = RepresentativeSeedDatabase.rootOn(database)) {
            try (Statement session = root.createStatement()) {
                session.execute("SET time_zone = '+00:00'");
            }
            root.setAutoCommit(false);
            for (int run = 0; run < repeats; run++) {
                try (PreparedStatement statement = root.prepareStatement(sql)) {
                    for (int i = 0; i < params.length; i++) {
                        statement.setObject(i + 1, params[i]);
                    }
                    long started = System.nanoTime();
                    int changed = statement.executeUpdate();
                    millis.add((System.nanoTime() - started) / 1e6);
                    if (rows >= 0 && rows != changed) {
                        throw new IllegalStateException("되돌린 뒤 같은 문장이 다른 행 수를 바꿨다: " + rows + " → " + changed);
                    }
                    rows = changed;
                } finally {
                    root.rollback();
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("묶음 쓰기 실패: " + QueryPlans.abbreviate(sql, 300), e);
        }
        return new Bulk(rows, List.copyOf(millis));
    }

    /** {@code tasks} 의 열(생성 열 제외, 정의 순서) — 묶음 복사 INSERT 의 열 목록. */
    List<String> insertableTaskColumns() {
        return query("SELECT column_name FROM information_schema.columns WHERE table_schema = ? AND table_name = 'tasks'"
                + " AND extra NOT LIKE '%GENERATED%' ORDER BY ordinal_position", database).stream()
                .map(row -> String.valueOf(row.getFirst())).toList();
    }

    /**
     * 그 프로젝트의 보관되지 않은 Task 를 새 ID({@code UUID_v7()})로 복사하는 INSERT — 생성의 인덱스 유지 비용(보조 인덱스마다 한 항목)을
     * 같은 행 수로 본다. 자리 {@code ?} 하나 = 프로젝트 ID. {@code version} 은 0.
     */
    String copyActiveTasksSql() {
        List<String> columns = insertableTaskColumns();
        String select = columns.stream().map(column -> switch (column) {
            case "id" -> "UUID_v7()";
            case "version" -> "0";
            default -> column;
        }).collect(Collectors.joining(", "));
        return "INSERT INTO tasks (" + String.join(", ", columns) + ") SELECT " + select
                + " FROM tasks WHERE project_id = ? AND archived_at IS NULL";
    }

    private Duration timed(String ddl) {
        try (Connection root = RepresentativeSeedDatabase.rootOn(database); Statement statement = root.createStatement()) {
            long started = System.nanoTime();
            statement.execute(ddl);
            return Duration.ofNanos(System.nanoTime() - started);
        } catch (SQLException e) {
            throw new IllegalStateException("DDL 실패: " + ddl, e);
        }
    }

    private List<List<Object>> query(String sql, Object... params) {
        List<List<Object>> rows = new ArrayList<>();
        try (Connection root = RepresentativeSeedDatabase.rootOn(database);
             PreparedStatement statement = root.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                statement.setObject(i + 1, params[i]);
            }
            try (ResultSet rs = statement.executeQuery()) {
                int columns = rs.getMetaData().getColumnCount();
                while (rs.next()) {
                    List<Object> row = new ArrayList<>();
                    for (int i = 1; i <= columns; i++) {
                        row.add(rs.getObject(i));
                    }
                    rows.add(row);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("조회 실패: " + sql, e);
        }
        return rows;
    }

    /**
     * 묶음 문장 한 번의 결과.
     *
     * @param rows   바뀐 행 수(되돌리기 전)
     * @param millis 실행 시간(ms) — 잰 순서
     */
    record Bulk(int rows, List<Double> millis) {

        double min() {
            return millis.stream().mapToDouble(Double::doubleValue).min().orElse(Double.NaN);
        }

        double median() {
            List<Double> sorted = millis.stream().sorted().toList();
            return sorted.isEmpty() ? Double.NaN : sorted.get((sorted.size() - 1) / 2);
        }

        /** 행당 µs(중앙값 기준). */
        double microsPerRow() {
            return rows <= 0 ? Double.NaN : median() * 1_000 / rows;
        }
    }
}
