package com.taskflow.shared.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * P8-T04 — 운영 JDBC URL 의 옵션(컨테이너 없이). 연결 동작은 {@code ProductionDatabaseTlsIntegrationTest}·
 * {@code ProductionDatabaseTlsPlaintextServerIntegrationTest} 가 실제 서버로 확인한다.
 *
 * <ul>
 *   <li>운영 URL = 개발 URL 의 옵션 전부(시간대 D-007a·격리 D-042·LOCAL INFILE 끔 D-078) + TLS 옵션 셋뿐.</li>
 *   <li>개발 URL({@code application.yml})은 이 카드에서 바뀌지 않았다 — TLS 옵션 없음(드라이버 기본 = 평문, 개발·테스트 DB 그대로).</li>
 *   <li>운영 URL 의 옵션 이름을 드라이버(MariaDB Connector/J 3.5.11)가 모두 알아보고 의도한 값으로 읽는다 — 철자가 틀린 옵션은 드라이버가
 *       오류 없이 무시하므로(알 수 없는 옵션은 {@code nonMappedOptions}) 이 검사가 필요하다.</li>
 *   <li>TLS 변수가 빈 값이면 드라이버는 평문으로 연결한다 — 그래서 기본값이 없고 빈 값도 기동 거부다(ProductionSettingsInitializer).</li>
 * </ul>
 */
class ProductionDatabaseUrlTest {

    /** base 922013a 의 개발 URL 그대로(P8-T04 는 개발 프로필을 바꾸지 않는다). */
    private static final String DEVELOPMENT_URL = "jdbc:mariadb://${TASKFLOW_DB_HOST:localhost}:${TASKFLOW_DB_PORT:3306}/"
            + "${TASKFLOW_DB_NAME:taskflow}?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
            + "&preserveInstants=true&transactionIsolation=READ_COMMITTED&allowLocalInfile=false";

    private static final Map<String, String> TLS_OPTIONS = Map.of(
            "sslMode", "${TASKFLOW_DB_SSL_MODE}",
            "serverSslCert", "${TASKFLOW_DB_SSL_CA}",
            "fallbackToSystemTrustStore", "false");

    @Test
    void productionUrlKeepsEveryDevelopmentOptionAndAddsOnlyTheTlsOptions() {
        Map<String, String> production = ProductionDatabaseUrl.options(
                ProductionDatabaseUrl.template(ProductionDatabaseUrl.PRODUCTION_FILE));
        Map<String, String> development = ProductionDatabaseUrl.options(
                ProductionDatabaseUrl.template(ProductionDatabaseUrl.DEVELOPMENT_FILE));

        assertThat(production).as("이전 옵션 유지 — 시간대 D-007a·격리 D-042·LOCAL INFILE 끔 D-078 P6-S-03").contains(
                entry("connectionTimeZone", "UTC"),
                entry("forceConnectionTimeZoneToSession", "true"),
                entry("preserveInstants", "true"),
                entry("transactionIsolation", "READ_COMMITTED"),
                entry("allowLocalInfile", "false"));
        Map<String, String> expected = new LinkedHashMap<>(development);
        expected.putAll(TLS_OPTIONS);
        assertThat(production).as("운영 = 개발 옵션 + TLS 옵션 셋(그 밖의 차이 없음)").containsExactlyInAnyOrderEntriesOf(expected);
        assertThat(ProductionDatabaseUrl.template(ProductionDatabaseUrl.PRODUCTION_FILE))
                .as("호스트·포트·DB 이름은 기본값 없는 D-036 변수")
                .startsWith("jdbc:mariadb://${TASKFLOW_DB_HOST}:${TASKFLOW_DB_PORT}/${TASKFLOW_DB_NAME}?");
    }

    @Test
    void developmentUrlIsUnchangedAndHasNoTlsOption() {
        String development = ProductionDatabaseUrl.template(ProductionDatabaseUrl.DEVELOPMENT_FILE);

        assertThat(development).isEqualTo(DEVELOPMENT_URL);
        assertThat(ProductionDatabaseUrl.options(development).keySet())
                .as("개발·테스트 연결은 드라이버 기본(sslMode 없음 = disable) 그대로")
                .noneMatch(name -> name.toLowerCase(Locale.ROOT).contains("ssl")
                        || name.toLowerCase(Locale.ROOT).contains("trust"));
    }

    @Test
    void theDriverRecognisesEveryProductionOptionWithTheIntendedValue() throws SQLException {
        String url = ProductionDatabaseUrl.resolve(productionValues("verify-full", "/run/taskflow/db-ca.pem"));
        Map<String, String> parsed = driverView(url);

        for (String option : ProductionDatabaseUrl.options(url).keySet()) {
            assertThat(parsed).as("드라이버가 아는 옵션 이름: %s", option).containsKey(option.toLowerCase(Locale.ROOT));
        }
        assertThat(parsed).contains(
                entry("sslmode", "VERIFY_FULL"),
                entry("serversslcert", "/run/taskflow/db-ca.pem"),
                entry("fallbacktosystemtruststore", "false"),
                entry("allowlocalinfile", "false"),
                entry("transactionisolation", "READ_COMMITTED"),
                entry("connectiontimezone", "UTC"),
                entry("forceconnectiontimezonetosession", "true"),
                entry("preserveinstants", "true"));
        assertThat(driverView(ProductionDatabaseUrl.resolve(productionValues("verify-ca", "/ca.pem"))))
                .as("호스트 이름 검사를 뺀 검증 모드").containsEntry("sslmode", "VERIFY_CA");
    }

    /** 기본값을 두지 않고 빈 값도 거부하는 이유 — 빈 sslMode 는 드라이버 기본(평문)이다. */
    @Test
    void aBlankTlsModeWouldMeanPlaintextToTheDriver() throws SQLException {
        String url = ProductionDatabaseUrl.resolve(productionValues("", "/run/taskflow/db-ca.pem"));

        assertThat(ProductionDatabaseUrl.options(url)).containsEntry("sslMode", "");
        assertThat(driverView(url)).containsEntry("sslmode", "DISABLE");
    }

    static Map<String, String> productionValues(String sslMode, String ca) {
        return Map.of("TASKFLOW_DB_HOST", "db.internal", "TASKFLOW_DB_PORT", "3306", "TASKFLOW_DB_NAME", "taskflow",
                "TASKFLOW_DB_SSL_MODE", sslMode, "TASKFLOW_DB_SSL_CA", ca);
    }

    /**
     * 드라이버가 URL 을 해석한 결과(연결하지 않는다) — 표준 {@link java.sql.Driver#getPropertyInfo}. Connector/J 3.5.11 은 알아보는
     * 옵션마다 해석된 현재 값을 돌려준다(이름은 소문자로 맞춘다).
     */
    private static Map<String, String> driverView(String url) throws SQLException {
        DriverPropertyInfo[] info = DriverManager.getDriver(url).getPropertyInfo(url, new Properties());
        return Arrays.stream(info).collect(Collectors.toMap(property -> property.name.toLowerCase(Locale.ROOT),
                property -> String.valueOf(property.value), (first, second) -> first));
    }
}
