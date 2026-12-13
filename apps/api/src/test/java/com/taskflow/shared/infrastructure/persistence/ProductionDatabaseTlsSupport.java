package com.taskflow.shared.infrastructure.persistence;

import com.taskflow.shared.infrastructure.logging.ProductionContextLogging;
import com.taskflow.support.MariaDbTestContainer;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.testcontainers.mariadb.MariaDBContainer;

/**
 * P8-T04 TLS 테스트 공용 — 공용 싱글턴({@link MariaDbTestContainer})과 별개인 MariaDB 컨테이너(테스트 클래스마다 하나)와, 운영 프로필
 * 그대로의 DB 연결(application.yml + application-prod.yml + ProductionSettingsInitializer + 데이터소스 + 기동 시 Flyway)만 띄우는 최소
 * Spring 애플리케이션.
 */
final class ProductionDatabaseTlsSupport {

    static final String DATABASE = "taskflow";
    static final String USERNAME = "taskflow";
    /** 테스트 전용 공개 값(임시 컨테이너). */
    static final String PASSWORD = "taskflow-tls-test-password";

    private ProductionDatabaseTlsSupport() {
    }

    /**
     * 공용 싱글턴과 같은 컨테이너 생성 자리({@link MariaDbTestContainer#newContainer} — 같은 이미지·같은 서버 설정 정본
     * {@code taskflow.cnf}(D-035 — 바꾸지 않고 복사만)·라벨·상한, test 태스크에서는 tmpfs 데이터 디렉터리)에 클래스별 서버의 상한
     * ({@link MariaDbTestContainer#PER_CLASS_LIMITS})과 이 테스트의 명령행 옵션만 더한 컨테이너(시작은 호출한 쪽이).
     */
    static MariaDBContainer newServer(String... serverOptions) {
        MariaDBContainer server = MariaDbTestContainer.newContainer(MariaDbTestContainer.PER_CLASS_LIMITS)
                .withDatabaseName(DATABASE)
                .withUsername(USERNAME)
                .withPassword(PASSWORD);
        server.withCommand(serverOptions);
        return server;
    }

    /** 운영 URL 의 자리표시자 값(DB 부분) — {@link ProductionDatabaseUrl#resolve} 와 운영 프로필 기동이 같은 값을 쓴다. 포트는 서버의 매핑 포트. */
    static Map<String, String> databaseValues(MariaDBContainer server, String host, String sslMode, Path ca) {
        return databaseValues(host, server.getMappedPort(MariaDbTestContainer.PORT), sslMode, ca);
    }

    /** {@link #databaseValues(MariaDBContainer, String, String, Path)} 의 포트를 직접 주는 판 — 루프백 릴레이({@link LoopbackTcpRelay})를 거칠 때. */
    static Map<String, String> databaseValues(String host, int port, String sslMode, Path ca) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("TASKFLOW_DB_HOST", host);
        values.put("TASKFLOW_DB_PORT", String.valueOf(port));
        values.put("TASKFLOW_DB_NAME", DATABASE);
        values.put("TASKFLOW_DB_USERNAME", USERNAME);
        values.put("TASKFLOW_DB_PASSWORD", PASSWORD);
        values.put("TASKFLOW_DB_SSL_MODE", sslMode);
        values.put("TASKFLOW_DB_SSL_CA", ca.toString());
        return values;
    }

    /** 운영 URL(application-prod.yml)에 값을 채운 것. */
    static String productionUrl(MariaDBContainer server, String host, String sslMode, Path ca) {
        return ProductionDatabaseUrl.resolve(databaseValues(server, host, sslMode, ca));
    }

    /** {@link #productionUrl(MariaDBContainer, String, String, Path)} 의 포트를 직접 주는 판. */
    static String productionUrl(String host, int port, String sslMode, Path ca) {
        return ProductionDatabaseUrl.resolve(databaseValues(host, port, sslMode, ca));
    }

    /**
     * prod 프로필로 기동한다 — 실제 앱처럼 기동 중에 Flyway 가 데이터소스로 연결해 마이그레이션한다(연결이 안 되면 기동 실패). 값은 명령행
     * 인자({@code --NAME=value})로 넘겨 OS 환경 변수보다 우선한다. DB 밖의 필수 변수는 쓰이지 않는 자리 값이다.
     */
    static ConfigurableApplicationContext startProductionProfile(Map<String, String> databaseValues, Path storage) {
        Map<String, String> values = new LinkedHashMap<>(databaseValues);
        values.put("TASKFLOW_MAIL_HOST", "localhost");
        values.put("TASKFLOW_MAIL_PORT", "1025");
        values.put("TASKFLOW_MAIL_FROM", "no-reply@taskflow.local");
        values.put("TASKFLOW_APP_BASE_URL", "https://taskflow.test");
        values.put("TASKFLOW_STORAGE_DIR", storage.toString());
        values.put("TASKFLOW_TRUSTED_PROXIES", "192.0.2.1/32");
        values.put("spring.datasource.hikari.maximum-pool-size", "2");
        values.put("spring.datasource.hikari.connection-timeout", "10000");
        String[] arguments = values.entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue())
                .toArray(String[]::new);
        // P8-T05·P8-FIX-B2 ⑥: 이 컨텍스트는 JVM 의 로깅을 건드리지 않는다(공용 보호 ProductionContextLogging — prod 절의 JSON Appender 가
        // 캐시된 다른 컨텍스트의 로그 형식을 바꾸지 않게). 기동이 실패해도(여러 테스트가 기대) 되돌린다.
        return ProductionContextLogging.withoutTouchingJvmLogging(() -> new SpringApplicationBuilder(ProductionDatabaseOnly.class)
                .profiles("prod")
                .web(WebApplicationType.NONE)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false)
                .registerShutdownHook(false)
                .run(arguments));
    }

    /** 서버가 본 이 세션의 상태 변수(예: {@code Ssl_cipher} — 평문 세션이면 빈 문자열). */
    static String sessionStatus(Connection connection, String name) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery("SHOW SESSION STATUS LIKE '" + name + "'")) {
            if (!row.next()) {
                throw new IllegalStateException("상태 변수가 없다: " + name);
            }
            return row.getString(2);
        }
    }

    static String single(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet row = statement.executeQuery(sql)) {
            if (!row.next()) {
                throw new IllegalStateException("결과 없음: " + sql);
            }
            return row.getString(1);
        }
    }

    /** 예외와 원인들의 "클래스: 메시지" — 기동 실패의 진짜 원인(드라이버의 TLS 거부)을 찾는 데 쓴다. */
    static List<String> causeChain(Throwable failure) {
        List<String> chain = new ArrayList<>();
        for (Throwable cause = failure; cause != null && chain.size() < 20; cause = cause.getCause()) {
            chain.add(cause.getClass().getName() + ": " + cause.getMessage());
        }
        return chain;
    }

    /** 운영 프로필의 DB 연결만 — 웹·보안·세션·모듈 빈 없이 데이터소스와 기동 시 Flyway(실제 앱의 첫 DB 연결)만 자동 구성한다. */
    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class})
    static class ProductionDatabaseOnly {
    }
}
