package com.taskflow.performance;

import com.taskflow.support.MariaDbTestContainer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.testcontainers.mariadb.MariaDBContainer;

/**
 * 대표 규모 시드 DB (NFR-121 · 테스트 전략 §12 · D-081) — 같은 Testcontainers 컨테이너 안에 <b>새 데이터베이스</b>를 만들어 Flyway 로
 * 마이그레이션을 적용한 뒤 {@code database/seed/representative-seed.sql} 을 적재한다(사람이 쓰는 절차 {@code database/seed/README.md} 와
 * 같은 순서·같은 파일). 단계마다 시간을 재고, 적재 직후 표 36개의 행 수와 {@code CHECKSUM TABLE} 을 찍어 둔다(결정성 확인 — 같은 기준
 * 날짜로 다시 적재하면 같아야 한다).
 *
 * <ul>
 *   <li>마이그레이션·시드는 앱 사용자로(권한은 root 가 그 DB 에만 준다 — {@code MigrationHistoryTest} 와 같은 방식). 시드 스크립트는 JDBC
 *       한 연결에서 Spring {@link ScriptUtils} 로 문장 단위로 실행한다 — 세션 변수 {@code @seed_today} 와 임시 표가 한 세션에 있어야 한다.</li>
 *   <li>앱이 붙는 URL 은 {@code application.yml} 의 {@code spring.datasource.url} 그대로에서 DB 이름 자리만 바꾼다 — 시간대·격리 수준·
 *       LOCAL INFILE 옵션을 테스트가 따로 적지 않는다({@link MariaDbTestContainer} 와 같은 원칙). {@code TASKFLOW_DB_NAME} 은 상위
 *       {@code IntegrationTest} 의 {@code @DynamicPropertySource} 가 나중에 등록해 이기므로(Spring 7.0.10 — 하위 클래스 메서드 먼저, 같은
 *       이름은 마지막 값) URL 자체를 등록한다.</li>
 *   <li>기준 시각: 시드의 "지금"({@code @seed_today} 03:00 UTC)과 앱의 {@link #seedClock() 시계}가 같은 순간에서 출발한다 — 실행 날짜가
 *       달라도 지연·임박 분포·응답·검사합이 같다(테스트 전략 §3.2 의 기준 시각 {@value #SEED_NOW_TEXT} — D-045 P-06).</li>
 * </ul>
 */
final class RepresentativeSeedDatabase {

    /** 측정용 DB 이름 — 개발 DB({@code taskflow})·E2E DB 와 다르다(시드의 가드가 그 둘을 거부한다). */
    static final String MEASUREMENT = "taskflow_representative";
    /** 결정성 확인용 두 번째 적재. 확인 뒤 지운다. */
    static final String TWIN = "taskflow_representative_twin";

    static final String SEED_NOW_TEXT = "2026-10-25T03:00:00Z";
    static final Instant SEED_NOW = Instant.parse(SEED_NOW_TEXT);
    static final LocalDate SEED_TODAY = LocalDate.parse("2026-10-25");
    /** 시드 계정의 비밀번호 — 시험 전용 값(시드 머리말·README). */
    static final String PASSWORD = "seed-test-only-Passw0rd";

    /** 앱 스키마의 표 전부(V1~V11 — flyway_schema_history 는 적용 시각이 있어 뺀다). representative-seed-check.sql 과 같은 목록. */
    static final List<String> TABLES = List.of("users", "password_reset_tokens", "SPRING_SESSION", "SPRING_SESSION_ATTRIBUTES",
            "audit_logs", "workspaces", "workspace_members", "teams", "team_members", "projects", "project_members",
            "project_settings", "project_views", "workflow_statuses", "workflow_transitions", "tasks", "task_participants",
            "task_dependencies", "task_activities", "custom_field_definitions", "custom_field_options", "task_field_text_values",
            "task_field_number_values", "task_field_date_values", "task_field_datetime_values", "task_field_boolean_values",
            "task_field_option_values", "task_field_multi_option_values", "task_field_user_values", "milestones",
            "milestone_tasks", "task_comments", "attachments", "notifications", "wiki_pages", "wiki_files");

    private static final String SEED_DIR_PROPERTY = "taskflow.seed.dir";
    private static final String DEFAULT_SEED_DIR = "../../database/seed";
    private static final String SEED_FILE = "representative-seed.sql";
    private static final String CHECK_FILE = "representative-seed-check.sql";
    private static final String DB_NAME_PLACEHOLDER = "${TASKFLOW_DB_NAME:taskflow}";

    private static RepresentativeSeedDatabase measurement;

    final String name;
    final int migrations;
    final Duration migration;
    final Duration seed;
    final Map<String, TableSnapshot> snapshot;

    private RepresentativeSeedDatabase(String name, int migrations, Duration migration, Duration seed,
            Map<String, TableSnapshot> snapshot) {
        this.name = name;
        this.migrations = migrations;
        this.migration = migration;
        this.seed = seed;
        this.snapshot = snapshot;
    }

    /** 측정 DB — JVM 에 한 번 만든다(앱 컨텍스트가 뜨기 전, {@code @DynamicPropertySource} 에서). */
    static synchronized RepresentativeSeedDatabase measurement() {
        if (measurement == null) {
            measurement = load(MEASUREMENT);
        }
        return measurement;
    }

    /** 새 DB 를 만들고(있으면 지우고) 마이그레이션 → 시드 → 적재 직후 스냅샷. */
    static RepresentativeSeedDatabase load(String name) {
        MariaDBContainer container = MariaDbTestContainer.started();
        try (Connection root = root(); Statement admin = root.createStatement()) {
            admin.execute("DROP DATABASE IF EXISTS " + name);
            admin.execute("CREATE DATABASE " + name + " CHARACTER SET utf8mb4 COLLATE utf8mb4_uca1400_ai_ci");
            admin.execute("GRANT ALL PRIVILEGES ON " + name + ".* TO '" + container.getUsername() + "'@'%'");
        } catch (SQLException e) {
            throw new IllegalStateException("시드 DB 를 만들지 못했다: " + name, e);
        }
        long started = System.nanoTime();
        MigrateResult migrated = Flyway.configure()
                .dataSource(directUrl(name), container.getUsername(), container.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        long migratedAt = System.nanoTime();
        if (!migrated.success) {
            throw new IllegalStateException("마이그레이션 실패: " + name);
        }
        Path seedFile = seedFile();
        try (Connection connection = DriverManager.getConnection(directUrl(name), container.getUsername(),
                container.getPassword())) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET @seed_today = '" + SEED_TODAY + "'");
            }
            ScriptUtils.executeSqlScript(connection, new EncodedResource(new FileSystemResource(seedFile),
                    StandardCharsets.UTF_8));
        } catch (SQLException e) {
            throw new IllegalStateException("시드 적재 실패: " + seedFile, e);
        }
        long seededAt = System.nanoTime();
        return new RepresentativeSeedDatabase(name, migrated.migrationsExecuted, Duration.ofNanos(migratedAt - started),
                Duration.ofNanos(seededAt - migratedAt), snapshot(name));
    }

    /** 표마다 행 수와 {@code CHECKSUM TABLE}(행 순서와 무관한 행별 검사합의 합 — 같은 내용이면 같다). */
    static Map<String, TableSnapshot> snapshot(String name) {
        MariaDBContainer container = MariaDbTestContainer.started();
        Map<String, TableSnapshot> tables = new LinkedHashMap<>();
        try (Connection connection = DriverManager.getConnection(directUrl(name), container.getUsername(),
                container.getPassword()); Statement statement = connection.createStatement()) {
            for (String table : TABLES) {
                long rows;
                try (ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
                    rs.next();
                    rows = rs.getLong(1);
                }
                long checksum;
                try (ResultSet rs = statement.executeQuery("CHECKSUM TABLE " + table)) {
                    rs.next();
                    checksum = rs.getLong(2);
                }
                tables.put(table, new TableSnapshot(rows, checksum));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("스냅샷 실패: " + name, e);
        }
        return tables;
    }

    static void drop(String name) {
        try (Connection root = root(); Statement admin = root.createStatement()) {
            admin.execute("DROP DATABASE IF EXISTS " + name);
        } catch (SQLException e) {
            throw new IllegalStateException("시드 DB 를 지우지 못했다: " + name, e);
        }
    }

    /** 앱 연결 URL — {@code application.yml} 의 값에서 DB 이름 자리표시자만 바꾼다(호스트·포트 자리표시자는 Environment 가 푼다). */
    String applicationUrl() {
        try {
            List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("application",
                    new ClassPathResource("application.yml"));
            Object url = sources.getFirst().getProperty("spring.datasource.url");
            String template = String.valueOf(url);
            if (url == null || !template.contains(DB_NAME_PLACEHOLDER)) {
                throw new IllegalStateException("application.yml 의 spring.datasource.url 에 " + DB_NAME_PLACEHOLDER
                        + " 가 없다 — 이 테스트의 DB 바꾸기를 고쳐야 한다: " + template);
            }
            return template.replace(DB_NAME_PLACEHOLDER, name);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * 앱 시계 — 시드의 "지금"({@value #SEED_NOW_TEXT})에서 실제 시간만큼 흐른다. 마이크로초로 끊는다(앱의 {@code MicrosecondClock} 과
     * 같이 — DATETIME(6) 왕복이 같은 값). 서울·UTC 모두 그날 자정까지 9시간 이상 남아 실행 중에 "오늘" 이 바뀌지 않는다.
     * ⚠ {@code Clock.tick(…, 1µs)} 는 쓰지 않는다 — JDK 21 의 {@code TickClock.millis()} 가 1ms 미만 틱에서 0 으로 나눈다(실측).
     */
    static Clock seedClock() {
        return new MicrosecondOffsetClock(Clock.offset(Clock.systemUTC(), Duration.between(Instant.now(), SEED_NOW)));
    }

    /** 바탕 시계의 순간을 마이크로초로 끊는다({@code millis()} 는 바탕 그대로 — 끊어도 같은 밀리초). */
    private static final class MicrosecondOffsetClock extends Clock {

        private final Clock base;

        MicrosecondOffsetClock(Clock base) {
            this.base = base;
        }

        @Override
        public ZoneId getZone() {
            return base.getZone();
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MicrosecondOffsetClock(base.withZone(zone));
        }

        @Override
        public Instant instant() {
            return base.instant().truncatedTo(ChronoUnit.MICROS);
        }

        @Override
        public long millis() {
            return base.millis();
        }
    }

    /** root 로 서버에 직접(DB 없이) — DB 생성·권한·일반 로그. */
    static Connection root() throws SQLException {
        MariaDBContainer container = MariaDbTestContainer.started();
        return DriverManager.getConnection(MariaDbTestContainer.serverUrl(), "root", container.getPassword());
    }

    /** root 로 그 DB 에 — 실행 계획(ANALYZE)용. */
    static Connection rootOn(String name) throws SQLException {
        MariaDBContainer container = MariaDbTestContainer.started();
        return DriverManager.getConnection(MariaDbTestContainer.serverUrlWithoutOptions() + name + "?"
                + MariaDbTestContainer.DRIVER_SAFETY_OPTIONS, "root", container.getPassword());
    }

    private static String directUrl(String name) {
        return MariaDbTestContainer.serverUrlWithoutOptions() + name
                + "?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&preserveInstants=true&"
                + MariaDbTestContainer.DRIVER_SAFETY_OPTIONS;
    }

    static Path seedFile() {
        return seedDirFile(SEED_FILE);
    }

    static Path checkFile() {
        return seedDirFile(CHECK_FILE);
    }

    private static Path seedDirFile(String fileName) {
        Path file = Path.of(System.getProperty(SEED_DIR_PROPERTY, DEFAULT_SEED_DIR)).resolve(fileName).toAbsolutePath()
                .normalize();
        if (!Files.isRegularFile(file)) {
            throw new IllegalStateException("대표 규모 시드가 없다(NFR-121 — database/seed/): " + file);
        }
        return file;
    }

    /**
     * 계층 검사(WBS-13 — D-128·D-129·D-130): {@code representative-seed-check.sql} 의 계층 세 문장을 <b>그 파일에서 읽어</b> 그 DB 에서
     * 돌린다(사람이 CLI 로 돌리는 것과 같은 글자 — 테스트가 옮겨 적지 않는다). 문장은 첫 열 이름으로 가른다: {@code hierarchy_stat}(모양 —
     * 이름 → 값), {@code hierarchy_check}(규칙 → 위반 수 — 모두 0 이어야 한다), {@code rollup_violation_task_id}(요약 날짜가 자식 집계와
     * 어긋난 행 — 0행이어야 한다). 표 행 수·검사합 문장은 돌리지 않는다({@link #snapshot} 이 따로 잰다). 규칙은 9줄이다(WBS-15 —
     * 조상–자손 의존성 줄이 더해졌고 같은 프로젝트 부모·순환 줄은 {@code [재진술]} 표시) — 줄 수와 모양은 호출자가 단언한다.
     */
    static HierarchyCheck hierarchyCheck(String name) {
        MariaDBContainer container = MariaDbTestContainer.started();
        Map<String, String> stats = new LinkedHashMap<>();
        Map<String, Long> violations = new LinkedHashMap<>();
        List<String> rollupViolations = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection(directUrl(name), container.getUsername(),
                container.getPassword()); Statement statement = connection.createStatement()) {
            for (String sql : statements(checkFile())) {
                if (!sql.contains("hierarchy_") && !sql.contains("rollup_violation_task_id")) {
                    continue;
                }
                try (ResultSet rs = statement.executeQuery(sql)) {
                    ResultSetMetaData meta = rs.getMetaData();
                    String kind = meta.getColumnLabel(1);
                    while (rs.next()) {
                        switch (kind) {
                            case "hierarchy_stat" -> stats.put(rs.getString(1), rs.getString(2));
                            case "hierarchy_check" -> violations.put(rs.getString(1), rs.getLong(2));
                            case "rollup_violation_task_id" -> {
                                StringBuilder row = new StringBuilder();
                                for (int i = 1; i <= meta.getColumnCount(); i++) {
                                    row.append(i == 1 ? "" : " · ").append(meta.getColumnLabel(i)).append('=')
                                            .append(rs.getString(i));
                                }
                                rollupViolations.add(row.toString());
                            }
                            default -> throw new IllegalStateException("모르는 계층 검사 문장(첫 열 " + kind + "): " + sql);
                        }
                    }
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("계층 검사 실패: " + name, e);
        }
        return new HierarchyCheck(stats, violations, rollupViolations);
    }

    /** SQL 파일의 문장들 — {@code --} 로 시작하는 줄을 빼고, 줄 끝의 {@code ;} 에서 끊는다(검사 파일은 문자열 안에 {@code ;} 를 쓰지 않는다). */
    private static List<String> statements(Path file) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String trimmed = line.strip();
                if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                    continue;
                }
                if (trimmed.endsWith(";")) {
                    current.append(line, 0, line.lastIndexOf(';'));
                    statements.add(current.toString().strip());
                    current.setLength(0);
                } else {
                    current.append(line).append('\n');
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (!current.toString().isBlank()) {
            throw new IllegalStateException("끝나지 않은 문장(';' 없음): " + file);
        }
        return statements;
    }

    /** 표 하나의 적재 직후 상태. */
    record TableSnapshot(long rows, long checksum) {
    }

    /** 계층 검사의 결과 — 모양(이름 → 값), 규칙마다 위반 수, 집계가 어긋난 요약 행. */
    record HierarchyCheck(Map<String, String> stats, Map<String, Long> violations, List<String> rollupViolations) {

        /** "프로젝트 — 단계 수…" 줄의 값({@code 1단계: 36 · 2단계: 106 · …}) — 단계 수 → 프로젝트 수. */
        Map<Integer, Long> projectsByLevels() {
            String value = stat("프로젝트 — 단계 수");
            Map<Integer, Long> levels = new TreeMap<>();
            Matcher part = Pattern.compile("(\\d+)단계: (\\d+)").matcher(value);
            int end = 0;
            while (part.find()) {
                if (!value.substring(end, part.start()).matches("( · )?")) {
                    throw new IllegalStateException("단계 수 줄을 읽을 수 없다: " + value);
                }
                if (levels.put(Integer.parseInt(part.group(1)), Long.parseLong(part.group(2))) != null) {
                    throw new IllegalStateException("단계 수가 두 번 나온다: " + value);
                }
                end = part.end();
            }
            if (levels.isEmpty() || end != value.length()) {
                throw new IllegalStateException("단계 수 줄을 읽을 수 없다: " + value);
            }
            return levels;
        }

        /** "5단계(깊이 4)에 닿는 트리…" 줄의 값({@code 11 (2)}) — [뿌리 수, 프로젝트 수]. */
        long[] depth4RootsAndProjects() {
            String value = stat("5단계(깊이 4)에 닿는 트리");
            Matcher matcher = Pattern.compile("(\\d+) \\((\\d+)\\)").matcher(value);
            if (!matcher.matches()) {
                throw new IllegalStateException("깊이 4 뿌리 줄을 읽을 수 없다: " + value);
            }
            return new long[] {Long.parseLong(matcher.group(1)), Long.parseLong(matcher.group(2))};
        }

        /** 이름이 {@code prefix} 로 시작하는 모양 줄 하나의 값 — 없거나 둘 이상이면 실패(이름이 바뀌면 조용히 건너뛰지 않는다). */
        private String stat(String prefix) {
            List<String> values = stats.entrySet().stream().filter(entry -> entry.getKey().startsWith(prefix))
                    .map(Map.Entry::getValue).toList();
            if (values.size() != 1 || values.get(0) == null) {
                throw new IllegalStateException("모양 줄 '" + prefix + "…' 이 하나가 아니다: " + stats.keySet());
            }
            return values.get(0).strip();
        }
    }
}
