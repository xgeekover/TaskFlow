package com.taskflow.shared.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.MariaDbTestContainer;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.mariadb.MariaDBContainer;

/**
 * 실제 MariaDB 에서 시간·UUID 왕복 (D-006, D-007).
 *
 * <p>JVM 기본 시간대를 일부러 UTC 가 아닌 Asia/Seoul 로 둔다 — 이 Mac 의 기본값과 같고, UTC 인 CI 에서도 시간대 버그가
 * 드러나게 한다. ({@code -Duser.timezone=UTC} 로 문제를 감추지 않는다.) 테스트 안에서 임시 테이블을 만들고, 같은 연결을
 * 쓰도록 트랜잭션 안에서 실행한 뒤 롤백한다.
 */
class TimeAndUuidRoundTripTest extends IntegrationTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter RAW_DATETIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS");
    /** UTC 로는 10월 25일, 서울로는 10월 26일 — 시간대가 섞이면 날짜까지 달라진다. */
    private static final Instant LATE_EVENING_UTC = Instant.parse("2026-10-25T23:59:59.123456Z");

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Autowired
    DataSource dataSource;

    @Autowired
    IdGenerator ids;

    private TimeZone originalDefaultZone;

    @BeforeEach
    void useNonUtcJvmDefaultZone() {
        originalDefaultZone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone(SEOUL));
    }

    @AfterEach
    void restoreJvmDefaultZone() {
        TimeZone.setDefault(originalDefaultZone);
    }

    @Test
    void containerUsesTheComposeServerConfiguration() {
        Map<String, Object> server = jdbc.sql("""
                SELECT @@global.time_zone AS time_zone,
                       @@global.character_set_server AS charset,
                       @@global.collation_server AS collation,
                       VERSION() AS version
                """).query().singleRow();

        // deploy/docker/mariadb/conf.d/taskflow.cnf 가 적용됐다 (time_zone 기본값은 'SYSTEM' 이다).
        assertThat(server.get("time_zone")).isEqualTo("+00:00");
        assertThat(server.get("charset")).isEqualTo("utf8mb4");
        assertThat(server.get("collation")).isEqualTo("utf8mb4_uca1400_ai_ci");
        assertThat((String) server.get("version")).startsWith("12.3.");
    }

    @Test
    void instantUuidAndDateRoundTripAndAreStoredAsUtc() {
        UUID id = ids.newId();
        LocalDate dueDate = LocalDate.of(2026, 10, 25);

        inTemporaryProbeTable(table -> {
            jdbc.sql("INSERT INTO " + table + " (id, occurred_at, due_date) VALUES (:id, :occurredAt, :dueDate)")
                    .param("id", id)
                    .param("occurredAt", JdbcValues.utc(LATE_EVENING_UTC))
                    .param("dueDate", dueDate)
                    .update();

            // DB 에 저장된 원시 값: UTC 벽시계 (서울 시간 2026-10-26 08:59 가 아니다)
            Map<String, Object> raw = rawRow(table, id);
            assertThat(raw.get("raw_at")).isEqualTo("2026-10-25 23:59:59.123456");
            assertThat(raw.get("raw_date")).isEqualTo("2026-10-25");
            assertThat(raw.get("raw_id")).isEqualTo(id.toString());

            // 헬퍼로 읽으면 같은 값
            ProbeRow row = jdbc.sql("SELECT id, occurred_at, due_date FROM " + table + " WHERE id = :id")
                    .param("id", id)
                    .query((rs, rowNum) -> new ProbeRow(JdbcValues.getUuid(rs, "id"),
                            JdbcValues.getInstant(rs, "occurred_at"), JdbcValues.getLocalDate(rs, "due_date")))
                    .single();
            assertThat(row).isEqualTo(new ProbeRow(id, LATE_EVENING_UTC, dueDate));
        });
    }

    @Test
    void instantIsTruncatedToMicrosecondsLikeTheColumn() {
        Instant withNanos = Instant.parse("2026-10-25T08:00:00.123456789Z");
        UUID id = ids.newId();

        inTemporaryProbeTable(table -> {
            insertProbe(table, id, JdbcValues.utc(withNanos));
            Instant read = jdbc.sql("SELECT occurred_at FROM " + table + " WHERE id = :id").param("id", id)
                    .query((rs, rowNum) -> JdbcValues.getInstant(rs, "occurred_at")).single();
            assertThat(read).isEqualTo(Instant.parse("2026-10-25T08:00:00.123456Z"));
        });
    }

    @Test
    void sessionTimeZoneIsForcedToUtcEvenWhenServerDefaultIsNot() throws SQLException {
        MariaDBContainer container = MariaDbTestContainer.started();
        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
        String appUrl = pool.getJdbcUrl();
        // 시간대 옵션을 뺀 대조군 URL — LOCAL INFILE 끔(D-078 P6-S-03)만 남긴다(시간대와 무관)
        String urlWithoutTimeZoneOptions = appUrl.substring(0, appUrl.indexOf('?')) + "?"
                + MariaDbTestContainer.DRIVER_SAFETY_OPTIONS;
        String rootUrl = MariaDbTestContainer.serverUrl();

        try (Connection root = DriverManager.getConnection(rootUrl, "root", container.getPassword())) {
            String originalGlobal = scalar(root, "SELECT @@global.time_zone");
            execute(root, "SET GLOBAL time_zone = '+09:00'");
            try {
                // 대조군: 시간대 옵션이 없으면 서버 기본값(+09:00)을 그대로 받는다.
                try (Connection plain = DriverManager.getConnection(urlWithoutTimeZoneOptions, pool.getUsername(),
                        pool.getPassword())) {
                    assertThat(scalar(plain, "SELECT @@session.time_zone")).isEqualTo("+09:00");
                }
                // 애플리케이션 URL 로 새로 연결하면 서버 기본값과 무관하게 UTC 이고, NOW() 도 UTC 다.
                try (Connection app = DriverManager.getConnection(appUrl, pool.getUsername(), pool.getPassword())) {
                    assertThat(scalar(app, "SELECT @@session.time_zone")).isEqualTo("+00:00");
                    assertThat(scalar(app, "SELECT TIMESTAMPDIFF(SECOND, UTC_TIMESTAMP(6), NOW(6))")).isEqualTo("0");
                }
            } finally {
                execute(root, "SET GLOBAL time_zone = '" + originalGlobal + "'");
            }
        }
        // 풀의 연결도 같다.
        assertThat(jdbc.sql("SELECT @@session.time_zone").query(String.class).single()).isEqualTo("+00:00");
    }

    @Test
    void sqlTimestampBindingIsUtcBecauseOfPreserveInstants() {
        UUID id = ids.newId();

        inTemporaryProbeTable(table -> {
            insertProbe(table, id, Timestamp.from(LATE_EVENING_UTC));
            assertThat(rawRow(table, id).get("raw_at")).isEqualTo("2026-10-25 23:59:59.123456");
        });
    }

    /**
     * 특성 고정 테스트: Connector/J 3.5.10(3.5.11 도 같다 — D-078 상향 때 실측)은 {@code Instant} 파라미터를 URL 의
     * 시간대 옵션과 무관하게 JVM 기본 시간대 벽시계로 저장한다. 이것이 {@link JdbcValues#utc(Instant)} 를 반드시 써야 하는
     * 이유다. 드라이버가 이 동작을 고치면 이 테스트가 실패한다 — 그때 헬퍼 규칙을 다시 검토한다.
     */
    @Test
    void naiveInstantBindingUsesTheJvmZoneSoTheHelperIsRequired() {
        UUID id = ids.newId();

        inTemporaryProbeTable(table -> {
            insertProbe(table, id, LATE_EVENING_UTC);
            String seoulWallClock = RAW_DATETIME.format(LATE_EVENING_UTC.atZone(SEOUL));
            assertThat(rawRow(table, id).get("raw_at")).isEqualTo(seoulWallClock).isNotEqualTo("2026-10-25 23:59:59.123456");
        });
    }

    @Test
    void nativeUuidColumnMapsToJavaUuidAndKeepsUuidV7Order() {
        List<UUID> generated = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            generated.add(ids.newId());
        }
        List<UUID> shuffled = new ArrayList<>(generated);
        Collections.shuffle(shuffled);

        inTemporaryProbeTable(table -> {
            for (UUID id : shuffled) {
                insertProbe(table, id, JdbcValues.utc(Instant.EPOCH));
            }
            Object rawObject = jdbc.sql("SELECT id FROM " + table + " LIMIT 1")
                    .query((ResultSet rs, int rowNum) -> rs.getObject("id")).single();
            assertThat(rawObject).isInstanceOf(UUID.class);

            List<UUID> ordered = jdbc.sql("SELECT id FROM " + table + " ORDER BY id")
                    .query((rs, rowNum) -> JdbcValues.getUuid(rs, "id")).list();
            assertThat(ordered).containsExactlyElementsOf(generated);
        });
    }

    private record ProbeRow(UUID id, Instant occurredAt, LocalDate dueDate) {
    }

    private void inTemporaryProbeTable(Consumer<String> body) {
        String table = "tmp_probe_" + Long.toHexString(System.nanoTime());
        transactionTemplate.executeWithoutResult(status -> {
            jdbc.sql("CREATE TEMPORARY TABLE " + table
                    + " (id UUID NOT NULL PRIMARY KEY, occurred_at DATETIME(6) NOT NULL, due_date DATE NOT NULL)")
                    .update();
            try {
                body.accept(table);
            } finally {
                jdbc.sql("DROP TEMPORARY TABLE IF EXISTS " + table).update();
                status.setRollbackOnly();
            }
        });
    }

    private void insertProbe(String table, UUID id, Object occurredAt) {
        jdbc.sql("INSERT INTO " + table + " (id, occurred_at, due_date) VALUES (:id, :occurredAt, :dueDate)")
                .param("id", id)
                .param("occurredAt", occurredAt)
                .param("dueDate", LocalDate.of(2026, 10, 25))
                .update();
    }

    private Map<String, Object> rawRow(String table, UUID id) {
        return jdbc.sql("""
                SELECT CAST(id AS CHAR) AS raw_id,
                       DATE_FORMAT(occurred_at, '%Y-%m-%d %H:%i:%s.%f') AS raw_at,
                       DATE_FORMAT(due_date, '%Y-%m-%d') AS raw_date
                  FROM """ + " " + table + " WHERE id = :id")
                .param("id", id)
                .query()
                .singleRow();
    }

    private static String scalar(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
