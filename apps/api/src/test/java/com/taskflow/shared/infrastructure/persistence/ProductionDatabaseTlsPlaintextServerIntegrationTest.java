package com.taskflow.shared.infrastructure.persistence;

import static com.taskflow.shared.infrastructure.persistence.ProductionDatabaseTlsSupport.causeChain;
import static com.taskflow.shared.infrastructure.persistence.ProductionDatabaseTlsSupport.databaseValues;
import static com.taskflow.shared.infrastructure.persistence.ProductionDatabaseTlsSupport.productionUrl;
import static com.taskflow.shared.infrastructure.persistence.ProductionDatabaseTlsSupport.sessionStatus;
import static com.taskflow.shared.infrastructure.persistence.ProductionDatabaseTlsSupport.single;
import static com.taskflow.shared.infrastructure.persistence.ProductionDatabaseTlsSupport.startProductionProfile;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.mariadb.MariaDBContainer;

/**
 * P8-T04 AC2 — TLS 를 끈 서버(mariadb:12.3 {@code --skip-ssl}, 이 클래스만 쓰는 컨테이너)에는 운영 프로필이 연결하지 않는다(fail closed —
 * 평문으로 내려가지 않는다). mariadb 12.3 은 옵션이 없으면 자체 서명 인증서로 TLS 를 켜므로(공용 싱글턴·compose DB 도 그렇다) 평문 서버는
 * 따로 띄운다. 대조: 같은 서버·같은 운영 URL 에서 sslMode 만 disable 이면 연결된다 → 거부의 원인은 TLS 요구뿐이다.
 *
 * <p><b>testing-strategy 예외(P8-FIX-B2 ③)</b>:
 * <ul>
 *   <li><b>E-1</b> — {@code IntegrationTest} 를 상속하지 않고 공용 싱글턴({@code MariaDbTestContainer})을 쓰지 않는다. TLS 를 끈 서버가
 *       필요한데 공용 싱글턴은 TLS 를 켠 채 모든 테스트가 쓴다. 이 컨테이너는 이 클래스 안에서 시작·정지하고 캐시된 Spring 컨텍스트가
 *       가리키지 않으므로 E-1 의 이유가 생기지 않는다.</li>
 *   <li><b>E-7</b> — prod 프로필 컨텍스트를 테스트에서 직접 만들고({@link ProductionDatabaseTlsSupport#startProductionProfile}) 닫는다.
 *       검사 대상이 운영 프로필의 기동 실패(fail closed)와 대조 기동이라 공용 컨텍스트로는 볼 수 없고, 컨텍스트 캐시에 들어가지 않는다.</li>
 * </ul>
 */
@Tag("P8-T04")
class ProductionDatabaseTlsPlaintextServerIntegrationTest {

    @TempDir
    static Path temp;

    private static MariaDBContainer server;
    private static TestCertificateAuthority authority;

    @BeforeAll
    static void startPlaintextServer() {
        authority = TestCertificateAuthority.create(temp, "plaintext-case");
        server = ProductionDatabaseTlsSupport.newServer("--skip-ssl");
        server.start();
    }

    @AfterAll
    static void stopPlaintextServer() {
        if (server != null) {
            server.stop();
        }
    }

    @Test
    void theServerIsReachableButHasNoTls() throws SQLException {
        String plaintext = ProductionDatabaseUrl.withOption(
                productionUrl(server, server.getHost(), "verify-full", authority.certificatePem()), "sslMode", "disable");

        try (Connection connection = DriverManager.getConnection(plaintext, ProductionDatabaseTlsSupport.USERNAME,
                ProductionDatabaseTlsSupport.PASSWORD)) {
            assertThat(single(connection, "SELECT @@have_ssl")).as("대조: 이 서버는 TLS 를 끈 서버다").isEqualTo("DISABLED");
            assertThat(sessionStatus(connection, "Ssl_cipher")).isEmpty();
        }
    }

    @Test
    void theProductionProfileRefusesToStartAgainstAPlaintextServer() {
        Throwable failure = catchThrowable(() -> startProductionProfile(
                databaseValues(server, server.getHost(), "verify-full", authority.certificatePem()), temp).close());

        assertThat(failure).as("verify-full — 평문 서버면 기동하지 않는다").isNotNull();
        assertThat(causeChain(failure)).as("원인: 드라이버가 TLS 없는 서버를 거부 %s", causeChain(failure))
                .anyMatch(cause -> cause.startsWith("java.sql.SQL")
                        && cause.contains("Trying to connect with ssl, but ssl not enabled in the server"));
    }

    @Test
    void verifyCaAlsoRefusesAPlaintextServer() {
        String verifyCa = productionUrl(server, server.getHost(), "verify-ca", authority.certificatePem());

        Throwable failure = catchThrowable(() -> DriverManager.getConnection(verifyCa,
                ProductionDatabaseTlsSupport.USERNAME, ProductionDatabaseTlsSupport.PASSWORD).close());

        assertThat(failure).isInstanceOf(SQLException.class)
                .hasMessageContaining("Trying to connect with ssl, but ssl not enabled in the server");
    }
}
