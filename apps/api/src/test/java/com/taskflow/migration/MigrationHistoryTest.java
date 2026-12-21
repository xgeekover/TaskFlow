package com.taskflow.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.MariaDbTestContainer;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.mariadb.MariaDBContainer;

/** ① 마이그레이션 적용 — 애플리케이션 기동 경로(Spring Boot Flyway)와, 빈 DB 에 처음부터 적용하는 경로. */
class MigrationHistoryTest extends IntegrationTest {

    static final List<String> EXPECTED = List.of(
            "1|create identity tables",
            "2|create workspace and team tables",
            "3|create project tables",
            "4|create workflow tables",
            "5|create task tables",
            "6|create custom field tables",
            "7|create milestone tables",
            "8|create comment and attachment tables",
            "9|create notification tables",
            "10|create wiki tables",
            "11|task hierarchy multi level",
            "12|attachment limit settings");

    private static final String FRESH_DATABASE = "taskflow_migration_check";

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("애플리케이션 DB: Flyway(Spring Boot 기동)가 V1~V12 를 순서대로 모두 성공 적용했다 — V11 은 V10 뒤, V12 는 V11 뒤")
    void applicationDatabaseHasV1ToV12() {
        List<String> applied = jdbc.sql("SELECT CONCAT(version, '|', description) FROM flyway_schema_history "
                        + "WHERE type = 'SQL' AND success = 1 AND checksum IS NOT NULL ORDER BY installed_rank")
                .query(String.class).list();
        assertThat(applied).containsExactlyElementsOf(EXPECTED);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM flyway_schema_history WHERE success = 0").query(Integer.class).single()).isZero();
    }

    @Test
    @DisplayName("빈 DB 에 앱 사용자 권한으로 V1~V12 를 처음부터 적용하면 12개 모두 성공하고(버전 12, flyway_schema_history 12행) 검증(validate)도 통과한다")
    void emptyDatabaseMigratesFromScratch() throws SQLException {
        MariaDBContainer container = MariaDbTestContainer.started();
        String server = MariaDbTestContainer.serverUrlWithoutOptions();
        try (Connection root = DriverManager.getConnection(MariaDbTestContainer.serverUrl(), "root", container.getPassword());
             Statement admin = root.createStatement()) {
            admin.execute("DROP DATABASE IF EXISTS " + FRESH_DATABASE);
            admin.execute("CREATE DATABASE " + FRESH_DATABASE + " CHARACTER SET utf8mb4 COLLATE utf8mb4_uca1400_ai_ci");
            admin.execute("GRANT ALL PRIVILEGES ON " + FRESH_DATABASE + ".* TO '" + container.getUsername() + "'@'%'");
            try {
                String url = server + FRESH_DATABASE + "?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&preserveInstants=true"
                        + "&" + MariaDbTestContainer.DRIVER_SAFETY_OPTIONS;
                Flyway flyway = Flyway.configure()
                        .dataSource(url, container.getUsername(), container.getPassword())
                        .locations("classpath:db/migration")
                        .load();

                MigrateResult result = flyway.migrate();
                assertThat(result.success).isTrue();
                assertThat(result.migrationsExecuted).isEqualTo(12);
                assertThat(result.targetSchemaVersion).isEqualTo("12");
                assertThat(flyway.validateWithResult().validationSuccessful).isTrue();

                try (ResultSet rs = admin.executeQuery("SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = '"
                        + FRESH_DATABASE + "' AND TABLE_TYPE = 'BASE TABLE' AND TABLE_NAME <> 'flyway_schema_history'")) {
                    rs.next();
                    assertThat(rs.getInt(1)).isEqualTo(36);
                }
                try (ResultSet rs = admin.executeQuery("SELECT COUNT(*), SUM(success), MAX(installed_rank) FROM " + FRESH_DATABASE
                        + ".flyway_schema_history")) {
                    rs.next();
                    assertThat(rs.getInt(1)).as("flyway_schema_history 행 수").isEqualTo(12);
                    assertThat(rs.getInt(2)).as("모두 성공").isEqualTo(12);
                    assertThat(rs.getInt(3)).isEqualTo(12);
                }
                assertThat(flyway.info().current().getVersion().getVersion()).as("현재 버전").isEqualTo("12");
                assertThat(flyway.migrate().migrationsExecuted).as("두 번째 실행은 할 일이 없다").isZero();
            } finally {
                admin.execute("DROP DATABASE IF EXISTS " + FRESH_DATABASE);
            }
        }
    }
}
