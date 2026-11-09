package com.taskflow.shared.infrastructure.persistence;

import static com.taskflow.shared.infrastructure.persistence.ProductionDatabaseTlsSupport.causeChain;
import static com.taskflow.shared.infrastructure.persistence.ProductionDatabaseTlsSupport.databaseValues;
import static com.taskflow.shared.infrastructure.persistence.ProductionDatabaseTlsSupport.productionUrl;
import static com.taskflow.shared.infrastructure.persistence.ProductionDatabaseTlsSupport.sessionStatus;
import static com.taskflow.shared.infrastructure.persistence.ProductionDatabaseTlsSupport.single;
import static com.taskflow.shared.infrastructure.persistence.ProductionDatabaseTlsSupport.startProductionProfile;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.mariadb.MariaDBContainer;

/**
 * P8-T04 — 운영 프로필의 DB 연결은 검증된 TLS 다. 이 클래스만 쓰는 TLS MariaDB(mariadb:12.3, 공용 싱글턴과 별개) 하나에 테스트 시점에
 * 만든 CA 가 서명한 서버 인증서(SAN = 테스트가 접속하는 호스트 이름 하나)를 준다 — 저장소에 인증서·키를 넣지 않는다.
 *
 * <ul>
 *   <li><b>AC1</b> — prod 프로필 기동(application-prod.yml 의 URL 그대로 + 기동 시 Flyway)이 성공하고, 풀의 연결은 서버가 보기에 TLS
 *       세션이다({@code Ssl_cipher}·{@code Ssl_version}). 이전 옵션(시간대·격리 수준)도 그대로 적용된다.</li>
 *   <li><b>대조</b> — 같은 서버는 평문도 받는다(sslMode 만 disable 로 바꾸면 평문 세션) → 암호화는 서버 설정이 아니라 운영 URL 의 옵션
 *       때문이고, 아래 거부도 클라이언트(드라이버) 쪽 검증이다.</li>
 *   <li><b>AC2</b> — 다른 CA 를 믿게 하면, 또는 인증서에 없는 이름(같은 서버의 IP)으로 부르면 기동 실패(fail closed). 이름 검사는
 *       verify-full 만 한다(verify-ca 대조는 연결된다).</li>
 * </ul>
 * 평문 서버 거부는 {@link ProductionDatabaseTlsPlaintextServerIntegrationTest}.
 *
 * <p><b>testing-strategy 예외(P8-FIX-B2 ③)</b>:
 * <ul>
 *   <li><b>E-1</b> — {@code IntegrationTest} 를 상속하지 않고 공용 싱글턴({@code MariaDbTestContainer})을 쓰지 않는다. 서버 인증서·키를
 *       테스트 시점에 만들어 넣은 TLS 서버가 필요하고(AC1 — 공용 싱글턴은 자체 서명 인증서뿐이고 바꾸면 다른 모든 테스트에 번진다), 이
 *       컨테이너는 이 클래스 안에서 시작·정지한다. 캐시된 Spring 컨텍스트가 이 컨테이너를 가리키지 않으므로 E-1 의 이유(죽은 컨테이너를
 *       가리키는 캐시 컨텍스트)가 생기지 않는다.</li>
 *   <li><b>E-7</b> — 공용 컨텍스트 대신 prod 프로필 컨텍스트를 테스트마다 직접 만들고({@link ProductionDatabaseTlsSupport#startProductionProfile})
 *       곧바로 닫는다. 검사 대상이 운영 프로필의 기동 자체(성공과 fail-closed 실패)라서 공유할 수 없고, 컨텍스트 캐시에 들어가지 않는다.</li>
 * </ul>
 */
@Tag("P8-T04")
class ProductionDatabaseTlsIntegrationTest {

    private static final String SERVER_CERTIFICATE = "/etc/mysql/tls/server-cert.pem";
    private static final String SERVER_KEY = "/etc/mysql/tls/server-key.pem";

    @TempDir
    static Path temp;

    private static MariaDBContainer server;
    /** 서버 인증서를 서명한 CA. */
    private static TestCertificateAuthority trusted;
    /** 서버와 아무 관계가 없는 CA. */
    private static TestCertificateAuthority unrelated;
    /** 인증서 SAN 에 있는 이름(테스트가 컨테이너에 닿는 호스트). */
    private static String host;

    @BeforeAll
    static void startTlsServer() throws IOException {
        trusted = TestCertificateAuthority.create(temp, "trusted");
        unrelated = TestCertificateAuthority.create(temp, "unrelated");
        server = ProductionDatabaseTlsSupport.newServer("--ssl-cert=" + SERVER_CERTIFICATE, "--ssl-key=" + SERVER_KEY);
        host = server.getHost();
        TestCertificateAuthority.ServerCertificate certificate = trusted.issueServerCertificate(host);
        // 컨테이너 안의 mariadbd(mysql 사용자)가 읽어야 하므로 0644 — 테스트 전용 키, 컨테이너와 함께 사라진다.
        server.withCopyToContainer(Transferable.of(Files.readAllBytes(certificate.certificatePem()), 0644),
                        SERVER_CERTIFICATE)
                .withCopyToContainer(Transferable.of(Files.readAllBytes(certificate.privateKeyPem()), 0644), SERVER_KEY);
        server.start();
    }

    @AfterAll
    static void stopTlsServer() {
        if (server != null) {
            server.stop();
        }
    }

    @Test
    void theProductionProfileStartsAndItsConnectionsAreTls() throws SQLException {
        try (ConfigurableApplicationContext context = startProductionProfile(
                databaseValues(server, host, "verify-full", trusted.certificatePem()), temp)) {
            DataSource dataSource = context.getBean(DataSource.class);
            assertThat(dataSource.unwrap(HikariDataSource.class).getJdbcUrl())
                    .as("풀은 application-prod.yml 의 URL 을 쓴다")
                    .isEqualTo(productionUrl(server, host, "verify-full", trusted.certificatePem()));

            try (Connection connection = dataSource.getConnection()) {
                assertThat(sessionStatus(connection, "Ssl_cipher")).as("서버가 본 이 세션의 암호 스위트").isNotBlank();
                assertThat(sessionStatus(connection, "Ssl_version")).isIn("TLSv1.2", "TLSv1.3");
                assertThat(single(connection, "SELECT @@ssl_cert")).as("서버는 테스트 CA 가 서명한 인증서를 쓴다")
                        .isEqualTo(SERVER_CERTIFICATE);
                assertThat(single(connection, "SELECT @@session.time_zone")).as("D-007a 옵션 유지").isEqualTo("+00:00");
                assertThat(single(connection, "SELECT @@session.transaction_isolation")).as("D-042 옵션 유지")
                        .isEqualTo("READ-COMMITTED");
                assertThat(Integer.parseInt(single(connection,
                        "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 1")))
                        .as("기동 중 Flyway 가 이 TLS 연결로 마이그레이션했다").isPositive();
            }
        }
    }

    @Test
    void theSameServerAcceptsPlaintextSoTheEncryptionComesFromTheProductionUrl() throws SQLException {
        String plaintext = ProductionDatabaseUrl.withOption(
                productionUrl(server, host, "verify-full", trusted.certificatePem()), "sslMode", "disable");

        try (Connection connection = DriverManager.getConnection(plaintext, ProductionDatabaseTlsSupport.USERNAME,
                ProductionDatabaseTlsSupport.PASSWORD)) {
            assertThat(sessionStatus(connection, "Ssl_cipher")).as("대조: 클라이언트가 TLS 를 요구하지 않으면 평문 세션").isEmpty();
            assertThat(single(connection, "SELECT @@have_ssl")).as("그래도 서버는 TLS 를 켜 두었다").isEqualTo("YES");
        }
    }

    @Test
    void aServerCertificateFromAnotherCaMakesStartupFail() {
        Throwable failure = catchThrowable(() -> startProductionProfile(
                databaseValues(server, host, "verify-full", unrelated.certificatePem()), temp).close());

        assertThat(failure).as("믿는 CA 가 서버 인증서를 서명하지 않았다 — 기동하지 않는다").isNotNull();
        assertThat(causeChain(failure)).as("원인: 드라이버의 인증서 체인 검증 실패 %s", causeChain(failure))
                .anyMatch(cause -> cause.startsWith("java.sql.SQL")
                        && cause.contains("unable to find valid certification path"));
    }

    @Test
    void aHostNameThatTheCertificateDoesNotNameMakesStartupFail() throws SQLException {
        String sameServerByAddress = TestCertificateAuthority.ipv4LiteralOf(host);
        assertThat(sameServerByAddress).as("인증서 SAN 은 %s 하나뿐이다", host).isNotEqualTo(host);

        Throwable failure = catchThrowable(() -> startProductionProfile(
                databaseValues(server, sameServerByAddress, "verify-full", trusted.certificatePem()), temp).close());

        assertThat(failure).as("verify-full — 인증서에 없는 이름이면 기동하지 않는다").isNotNull();
        assertThat(causeChain(failure)).as("원인: 드라이버의 호스트 이름 검증 실패 %s", causeChain(failure))
                .anyMatch(cause -> cause.startsWith("java.sql.SQL") && cause.contains("SSL hostname verification failed"));

        String verifyCa = productionUrl(server, sameServerByAddress, "verify-ca", trusted.certificatePem());
        try (Connection connection = DriverManager.getConnection(verifyCa, ProductionDatabaseTlsSupport.USERNAME,
                ProductionDatabaseTlsSupport.PASSWORD)) {
            assertThat(sessionStatus(connection, "Ssl_cipher"))
                    .as("대조: verify-ca 는 같은 주소·같은 CA 로 연결된다(이름을 보지 않는다) — 위 거부는 이름 검사다").isNotBlank();
        }
    }
}
