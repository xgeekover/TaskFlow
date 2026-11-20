package com.taskflow.shared.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.catalina.util.NetMaskSet;
import org.apache.catalina.valves.RemoteIpValve;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.tomcat.autoconfigure.TomcatServerProperties;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.boot.web.server.autoconfigure.ServerProperties.ForwardHeadersStrategy;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.SpringFactoriesLoader;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

class ProductionSettingsInitializerTest {

    /** P8-FIX-B7 ① 의 거부 오류 머리 — 속성 이름과 이유(값은 적지 않는다). */
    private static final String FORWARD_HEADERS_STRATEGY_REFUSAL = "server.forward-headers-strategy 는 prod 에서 native 만 받는다";

    private final ProductionSettingsInitializer initializer = new ProductionSettingsInitializer();

    @Test
    void prodProfileRefusesToStartAndNamesEveryMissingOrBlankVariable() {
        MockEnvironment partial = new MockEnvironment();
        partial.setActiveProfiles("prod");
        partial.setProperty("TASKFLOW_DB_HOST", "db.internal");
        partial.setProperty("TASKFLOW_DB_PASSWORD", "   ");

        assertThatThrownBy(() -> initializer.initialize(contextWith(partial)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TASKFLOW_DB_PASSWORD")
                .hasMessageContaining("TASKFLOW_STORAGE_DIR")
                .hasMessageContaining("TASKFLOW_APP_BASE_URL")
                .hasMessageContaining("TASKFLOW_DB_SSL_MODE")
                .hasMessageContaining("TASKFLOW_DB_SSL_CA")
                .hasMessageNotContaining("TASKFLOW_DB_HOST")
                .hasMessageNotContaining("db.internal");
    }

    /**
     * P8-T04 — DB TLS 변수는 기본값이 없다. 빈 값은 "없음"과 같이 거부한다: MariaDB Connector/J 3.5.11 은 빈 옵션 값({@code sslMode=})을
     * 옵션이 없는 것으로 보고 평문(disable)으로 연결한다(ProductionDatabaseUrlTest 가 드라이버에서 확인).
     */
    @Test
    void prodProfileRefusesToStartWithoutDatabaseTlsSettingsOrWithBlankOnes() {
        for (String name : List.of("TASKFLOW_DB_SSL_MODE", "TASKFLOW_DB_SSL_CA")) {
            for (String blank : new String[] {null, "", "  "}) {
                MockEnvironment environment = prodEnvironmentWithAllVariablesExcept(name);
                if (blank != null) {
                    environment.setProperty(name, blank);
                }

                assertThatThrownBy(() -> initializer.initialize(contextWith(environment)))
                        .as("%s = %s", name, blank == null ? "(없음)" : "'" + blank + "'")
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageEndingWith("(D-036): " + name);
            }
        }
    }

    /** P8-FIX-B2 ⑤ 의 거부 오류 머리 — 변수 이름과 받는 값만(받지 않은 값은 적지 않는다). */
    private static final String SSL_MODE_REFUSAL = "TASKFLOW_DB_SSL_MODE 는 prod 에서 DB 서버 인증서를 검증하는 TLS 모드만 받는다";

    /**
     * P8-FIX-B2 ⑤(D-097 = A) — prod 는 DB 서버를 검증하지 않는 {@code TASKFLOW_DB_SSL_MODE} 를 모두 거부한다: {@code trust}(별칭 {@code REQUIRED})·
     * {@code allow}·{@code disable}(별칭 {@code DISABLED}·{@code 0}·{@code false})를 대소문자를 바꿔 가며, 그리고 드라이버가 모르는 값. 값마다 실제
     * 드라이버(Connector/J 3.5.11 {@code SslMode.from})가 읽는 모드를 전제로 단언한다 — 드라이버가 바뀌면 전제가 먼저 빨개진다.
     */
    @Test
    void prodProfileRefusesEveryDatabaseTlsModeThatDoesNotVerifyTheServer() {
        Map<String, String> refused = new LinkedHashMap<>();
        refused.put("trust", "TRUST");
        refused.put("TRUST", "TRUST");
        refused.put("REQUIRED", "TRUST");
        refused.put("required", "TRUST");
        refused.put("allow", "ALLOW");
        refused.put("ALLOW", "ALLOW");
        refused.put("disable", "DISABLE");
        refused.put("DISABLE", "DISABLE");
        refused.put("DISABLED", "DISABLE");
        refused.put("disabled", "DISABLE");
        refused.put("0", "DISABLE");
        refused.put("false", "DISABLE");
        refused.put("FALSE", "DISABLE");
        refused.put(" trust ", "(모름)");
        refused.put("verify-identity", "(모름)");
        refused.put("verify full", "(모름)");
        refused.put("PREFERRED", "(모름)");
        refused.put("p8fixb2-unknown-mode", "(모름)");
        // P8-FIX-B11 ②(P8-FIX-B2 리뷰 R2): 받는 철자에 앞뒤 공백이 붙은 값도 거부한다 — 드라이버는 그 값을 읽지 못한다(아래 전제).
        PADDED_VERIFYING_SSL_MODES.forEach(padded -> refused.put(padded, "(모름)"));
        refused.forEach((value, driverReads) -> {
            assertThat(driverSslMode(value)).as("전제 — 드라이버는 '%s' 를 이렇게 읽는다", value).isEqualTo(driverReads);
            MockEnvironment environment = prodEnvironmentWithAllVariables();
            environment.setProperty(ProductionSettingsInitializer.DB_SSL_MODE, value);

            Throwable refusal = catchThrowable(() -> initializer.initialize(contextWith(environment)));
            assertThat(refusal).as("TASKFLOW_DB_SSL_MODE = '%s'", value)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith(SSL_MODE_REFUSAL)
                    .hasMessageEndingWith("(D-097, P8-FIX-B2 ⑤)")
                    .hasNoCause();
            boolean paddedAcceptedSpelling = ProductionSettingsInitializer.VERIFYING_SSL_MODES.stream().anyMatch(value.strip()::equalsIgnoreCase);
            if (value.strip().length() > 5 && !paddedAcceptedSpelling) {
                assertThat(refusal.getMessage()).as("받지 않은 값은 오류에 적지 않는다: '%s'", value).doesNotContainIgnoringCase(value.strip());
            }
        });
        for (String padded : PADDED_VERIFYING_SSL_MODES) {
            assertThat(driverUrlSslMode(padded)).as("전제 — 드라이버 URL 해석도 '%s' 를 읽지 못한다(받으면 첫 DB 연결에서 실패할 값)", padded)
                    .isEqualTo("(거부)");
        }
    }

    /** 받는 철자에 앞뒤 공백을 붙인 값(P8-FIX-B11 ② — 자르지 않고 거부한다). */
    private static final List<String> PADDED_VERIFYING_SSL_MODES = List.of(" verify-full", "verify-ca ", "  VERIFY_IDENTITY  ");

    /**
     * P8-FIX-B2 ⑤ — 받는 값: 드라이버가 {@code VERIFY_FULL}·{@code VERIFY_CA} 로 읽는 철자 전부(값·enum 이름·별칭, 대소문자 무관 — 전제로 단언).
     * 앞뒤 공백이 붙은 값은 받지 않는다(P8-FIX-B11 ② — 위 거부 테스트). 목록의 철자는 모두 검증 모드다.
     */
    @Test
    void prodProfileAcceptsTheVerifyingDatabaseTlsModesInEveryDriverSpelling() {
        Map<String, String> accepted = new LinkedHashMap<>();
        for (String value : List.of("verify-full", "VERIFY-FULL", "Verify-Full", "VERIFY_FULL", "verify_full", "VERIFY_IDENTITY",
                "verify_identity", "1", "true", "TRUE", "True")) {
            accepted.put(value, "VERIFY_FULL");
        }
        for (String value : List.of("verify-ca", "VERIFY-CA", "VERIFY_CA", "verify_ca")) {
            accepted.put(value, "VERIFY_CA");
        }
        accepted.forEach((value, driverReads) -> {
            assertThat(driverSslMode(value)).as("전제 — 드라이버는 '%s' 를 %s 로 읽는다", value, driverReads).isEqualTo(driverReads);
            MockEnvironment environment = prodEnvironmentWithAllVariables();
            environment.setProperty(ProductionSettingsInitializer.DB_SSL_MODE, value);

            assertThatCode(() -> initializer.initialize(contextWith(environment))).as("TASKFLOW_DB_SSL_MODE = '%s'", value)
                    .doesNotThrowAnyException();
        });

        assertThat(ProductionSettingsInitializer.VERIFYING_SSL_MODES).as("받는 목록은 모두 검증 모드")
                .allSatisfy(mode -> assertThat(driverSslMode(mode)).isIn("VERIFY_FULL", "VERIFY_CA"));
    }

    /**
     * P8-FIX-B2 ⑤ — 실제 application-prod.yml 과 실제 기동의 완화 바인딩: 검사하는 값은 JDBC URL 의 {@code sslMode=} 에 들어가는 값과 같다(환경
     * 변수·명령줄). 약한 값은 기동 거부, 배포 값 {@code verify-full} 은 기동(대조).
     */
    @Test
    void theCheckedTlsModeIsTheOneTheRealProdYmlPutsIntoTheJdbcUrl() throws IOException {
        Map<String, Object> variables = new LinkedHashMap<>(requiredVariables());
        variables.put(ProductionSettingsInitializer.TRUSTED_PROXIES, "172.30.0.10/32");
        ConfigurableEnvironment deployed = bootEnvironmentWithTheRealProdYml(variables);
        assertThat(bound(deployed, "spring.datasource.url")).as("전제 — 실제 yml 의 URL").contains("&sslMode=verify-full&");
        assertThatCode(() -> initializer.initialize(contextWith(deployed))).as("대조 — verify-full 은 기동").doesNotThrowAnyException();

        for (String weak : List.of("REQUIRED", "trust", "disable", "false")) {
            variables.put(ProductionSettingsInitializer.DB_SSL_MODE, weak);
            ConfigurableEnvironment environment = bootEnvironmentWithTheRealProdYml(variables);
            assertThat(bound(environment, "spring.datasource.url")).as("전제 — URL 에 들어가는 값").contains("&sslMode=" + weak + "&");
            assertThatThrownBy(() -> initializer.initialize(contextWith(environment))).as("TASKFLOW_DB_SSL_MODE = '%s'", weak)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith(SSL_MODE_REFUSAL);
        }
        variables.put(ProductionSettingsInitializer.DB_SSL_MODE, "verify-full");

        ConfigurableEnvironment commandLine = bootEnvironmentWithTheRealProdYml(variables);
        commandLine.getPropertySources().addFirst(new MapPropertySource("commandLineArgs",
                Map.of(ProductionSettingsInitializer.DB_SSL_MODE, "allow")));
        assertThat(bound(commandLine, "spring.datasource.url")).as("전제 — 명령줄 값이 URL 에").contains("&sslMode=allow&");
        assertThatThrownBy(() -> initializer.initialize(contextWith(commandLine))).as("명령줄 --TASKFLOW_DB_SSL_MODE=allow")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith(SSL_MODE_REFUSAL);
    }

    /** P8-FIX-B11 ① 의 거부 오류 머리 — 변수 이름만 댄다(값은 적지 않는다). */
    private static final String URL_DELIMITER_REFUSAL = "prod 프로필의 JDBC URL 변수 값이 받는 모양이 아니다: ";

    /**
     * P8-FIX-B11 ①(P8-FIX-B2 리뷰 R1 — D-112): JDBC URL 에 값 그대로 들어가는 변수 넷에 {@code & ? # ;} 가 있으면 기동 거부(호스트·포트는 허용 목록 밖, DB 이름·CA 경로는 거부 문자) — 변수마다,
     * 문자마다, 값의 앞·가운데·끝. 오류는 변수 이름만 대고 값은 적지 않는다. 여럿이면 모두 이름을 댄다. 대조: URL 에 들어가지 않는 변수(DB 암호 등)는
     * 그 문자가 있어도 기동한다.
     */
    @Test
    void prodProfileRefusesUrlDelimitersInTheVariablesTheJdbcUrlInterpolates() {
        assertThat(ProductionSettingsInitializer.DB_URL_VARIABLES).as("전제 — 넷 모두 prod 필수 변수")
                .isSubsetOf(ProductionSettingsInitializer.REQUIRED_IN_PRODUCTION);
        assertThat(ProductionSettingsInitializer.URL_DELIMITERS).isEqualTo("&?#;");
        for (String name : ProductionSettingsInitializer.DB_URL_VARIABLES) {
            for (char delimiter : ProductionSettingsInitializer.URL_DELIMITERS.toCharArray()) {
                for (String value : List.of(delimiter + "p8fixb11", "p8fixb11" + delimiter + "sslMode=trust", "p8fixb11" + delimiter)) {
                    MockEnvironment environment = prodEnvironmentWithAllVariables();
                    environment.setProperty(name, value);

                    Throwable refusal = catchThrowable(() -> initializer.initialize(contextWith(environment)));
                    assertThat(refusal).as("%s 에 '%s'", name, delimiter)
                            .isInstanceOf(IllegalStateException.class)
                            .hasMessageStartingWith(URL_DELIMITER_REFUSAL + name + " — ")
                            .hasMessageEndingWith("(D-112, P8-FIX-B11 ①)")
                            .hasNoCause();
                    assertThat(refusal.getMessage()).as("값은 오류에 적지 않는다 — %s 에 '%s'", name, delimiter)
                            .doesNotContain("p8fixb11").doesNotContain("sslMode=trust");
                }
            }
        }

        MockEnvironment two = prodEnvironmentWithAllVariables();
        two.setProperty("TASKFLOW_DB_SSL_CA", "/run/taskflow/db-ca.pem&sslMode=trust");
        two.setProperty("TASKFLOW_DB_HOST", "db.internal?sslMode=trust");
        assertThatThrownBy(() -> initializer.initialize(contextWith(two))).as("둘이면 둘 다(목록 순서)")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith(URL_DELIMITER_REFUSAL + "TASKFLOW_DB_HOST, TASKFLOW_DB_SSL_CA — ");

        MockEnvironment notInTheUrl = prodEnvironmentWithAllVariables();
        notInTheUrl.setProperty("TASKFLOW_DB_PASSWORD", "p8&fix?b11#pass;word");
        notInTheUrl.setProperty("TASKFLOW_DB_USERNAME", "p8;fixb11");
        assertThatCode(() -> initializer.initialize(contextWith(notInTheUrl))).as("대조 — URL 밖의 변수(DB 계정·암호)는 그 문자를 받는다")
                .doesNotThrowAnyException();
    }

    /**
     * P8-FIX-B11 ① — 실제 application-prod.yml: {@code serverSslCert=${TASKFLOW_DB_SSL_CA}} 는 {@code sslMode=} 뒤에 온다. CA 경로에
     * {@code &sslMode=trust} 를 덧붙이면 URL 에 sslMode 가 둘이고 드라이버(Connector/J 3.5.11 {@code Configuration.parse})는 뒤의 trust 를 쓴다
     * (전제 — 실행으로 확인, 드라이버가 바뀌면 전제가 먼저 빨개진다). 변수 {@code TASKFLOW_DB_SSL_MODE} 는 verify-full 이라 sslMode 검사는 통과하므로
     * 구분자 거부가 이 길을 막는다. 호스트에 {@code ?} 를 넣는 길도 같다.
     */
    @Test
    void aTlsModeAppendedToAJdbcUrlVariableOfTheRealProdYmlWouldWinAndIsRefused() throws IOException {
        Map<String, Object> variables = new LinkedHashMap<>(requiredVariables());
        variables.put(ProductionSettingsInitializer.TRUSTED_PROXIES, "172.30.0.10/32");
        variables.putAll(Map.of("TASKFLOW_DB_HOST", "db.internal", "TASKFLOW_DB_PORT", "3306", "TASKFLOW_DB_NAME", "taskflow"));
        variables.put("TASKFLOW_DB_SSL_CA", "/run/taskflow/db-ca.pem");
        ConfigurableEnvironment deployed = bootEnvironmentWithTheRealProdYml(variables);
        assertThat(driverSslModeOfUrl(bound(deployed, "spring.datasource.url"))).as("대조 — 덧붙이지 않으면 드라이버는 verify-full")
                .isEqualTo("VERIFY_FULL");
        assertThatCode(() -> initializer.initialize(contextWith(deployed))).as("대조 — 배포 꼴의 값은 기동").doesNotThrowAnyException();

        variables.put("TASKFLOW_DB_SSL_CA", "/run/taskflow/db-ca.pem&sslMode=trust");
        ConfigurableEnvironment appended = bootEnvironmentWithTheRealProdYml(variables);
        String url = bound(appended, "spring.datasource.url");
        assertThat(url).as("전제 — URL 에 sslMode 가 둘").contains("&sslMode=verify-full&").contains("&sslMode=trust&");
        assertThat(driverSslModeOfUrl(url)).as("전제 — 드라이버는 뒤의 sslMode 를 쓴다").isEqualTo("TRUST");
        assertThatThrownBy(() -> initializer.initialize(contextWith(appended))).as("CA 경로에 덧붙인 sslMode")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith(URL_DELIMITER_REFUSAL + "TASKFLOW_DB_SSL_CA — ");

        variables.put("TASKFLOW_DB_SSL_CA", "/run/taskflow/db-ca.pem");
        variables.put("TASKFLOW_DB_HOST", "db.internal:3306/taskflow?sslMode=trust#");
        ConfigurableEnvironment host = bootEnvironmentWithTheRealProdYml(variables);
        assertThatThrownBy(() -> initializer.initialize(contextWith(host))).as("호스트에 넣은 옵션")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith(URL_DELIMITER_REFUSAL + "TASKFLOW_DB_HOST — ");
    }

    /**
     * P8-FIX-B11 ①(리뷰 c1 R1) — 주소별 TLS 모드: Connector/J 3.5.11 은 호스트 부분을 {@code ,} 로 나눠 {@code address=(host=…)(port=…)(sslMode=…)}
     * 를 받고 그 주소의 {@code sslMode}({@code HostAddress.sslMode})가 URL 옵션 {@code sslMode=verify-full} 보다 앞선다. 실제 application-prod.yml 에
     * 그 꼴을 호스트로 넣거나 포트 뒤에 붙이면 드라이버가 읽는 주소의 모드가 DISABLE 이다(전제 — 실행, {@code Configuration.parse(url).addresses()}).
     * {@code & ? # ;} 는 하나도 없지만 호스트·포트 허용 목록이 거부한다. 대조: 배포 꼴의 값은 주소 하나, 주소 모드 없음(URL 의 verify-full 을 쓴다).
     */
    @Test
    void aPerAddressTlsModeInTheHostOrPortOfTheRealProdYmlWouldWinAndIsRefused() throws IOException {
        Map<String, Object> variables = new LinkedHashMap<>(requiredVariables());
        variables.put(ProductionSettingsInitializer.TRUSTED_PROXIES, "172.30.0.10/32");
        variables.putAll(Map.of("TASKFLOW_DB_HOST", "db.internal", "TASKFLOW_DB_PORT", "3306", "TASKFLOW_DB_NAME", "taskflow",
                "TASKFLOW_DB_SSL_CA", "/run/taskflow/db-ca.pem"));
        ConfigurableEnvironment deployed = bootEnvironmentWithTheRealProdYml(variables);
        assertThat(driverAddressSslModes(bound(deployed, "spring.datasource.url"))).as("대조 — 주소 하나, 주소 모드 없음")
                .containsExactly("(없음)");

        variables.put("TASKFLOW_DB_HOST", "address=(host=db.internal)(port=3306)(sslMode=disable),db.internal");
        ConfigurableEnvironment host = bootEnvironmentWithTheRealProdYml(variables);
        String hostUrl = bound(host, "spring.datasource.url");
        assertThat(hostUrl).as("전제 — 거부 문자 & ? # ; 없음, URL 옵션은 verify-full").doesNotContain("#", ";").contains("&sslMode=verify-full&");
        assertThat(driverSslModeOfUrl(hostUrl)).as("전제 — URL 옵션 모드").isEqualTo("VERIFY_FULL");
        assertThat(driverAddressSslModes(hostUrl)).as("전제 — 드라이버의 첫 주소 모드는 DISABLE(평문)").first().isEqualTo("DISABLE");
        assertThatThrownBy(() -> initializer.initialize(contextWith(host))).as("호스트에 넣은 address=(…sslMode=disable)")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith(URL_DELIMITER_REFUSAL + "TASKFLOW_DB_HOST — ");

        variables.put("TASKFLOW_DB_HOST", "db.internal");
        variables.put("TASKFLOW_DB_PORT", "3306,address=(host=db.internal)(port=3306)(sslMode=disable)");
        ConfigurableEnvironment port = bootEnvironmentWithTheRealProdYml(variables);
        assertThat(driverAddressSslModes(bound(port, "spring.datasource.url"))).as("전제 — 포트 뒤에 붙이면 둘째 주소가 DISABLE")
                .containsExactly("(없음)", "DISABLE");
        assertThatThrownBy(() -> initializer.initialize(contextWith(port))).as("포트 뒤에 붙인 address=(…sslMode=disable)")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith(URL_DELIMITER_REFUSAL + "TASKFLOW_DB_PORT — ");
    }

    /**
     * P8-FIX-B11 ①(리뷰 c1 R1) — 호스트는 호스트 이름·IPv4·대괄호 IPv6 리터럴만, 포트는 1~65535 의 십진 숫자만(허용 목록). 거부 값마다 변수 이름만 대고
     * 값은 적지 않는다. 대조: 받는 꼴은 기동한다.
     */
    @Test
    void prodProfileAcceptsOnlyAHostNameIpv4OrBracketedIpv6HostAndADecimalPort() {
        List<String> refusedHosts = List.of("db,db2", "address=(host=db)(port=3306)(sslMode=disable),db", "(db)", "db)", "db=1",
                "user@db", "db host", " db", "db ", "db\t", "db..internal", ".db", "db.", "db:3306", "db/taskflow", "::1", "[::1", "[::1]:3307",
                "[fe80::1%en0]", "db_internal", "데이터베이스", "db\u00a0");
        List<String> refusedPorts = List.of("abc", "0", "00000", "65536", "99999", "123456", "3306,3307", "3306)", "3306=", "+3306", "-1",
                " 3306", "3306 ", "３３０６", "3306,address=(host=db)(port=3306)(sslMode=disable)");
        Map<String, List<String>> refused = new LinkedHashMap<>();
        refused.put("TASKFLOW_DB_HOST", refusedHosts);
        refused.put("TASKFLOW_DB_PORT", refusedPorts);
        refused.forEach((name, values) -> values.forEach(value -> {
            MockEnvironment environment = prodEnvironmentWithAllVariables();
            environment.setProperty(name, value);
            Throwable refusal = catchThrowable(() -> initializer.initialize(contextWith(environment)));
            assertThat(refusal).as("%s 의 거부 값 %d번", name, values.indexOf(value) + 1)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith(URL_DELIMITER_REFUSAL + name + " — ")
                    .hasMessageEndingWith("(D-112, P8-FIX-B11 ①)");
            if (value.strip().length() > 3) {
                assertThat(refusal.getMessage()).as("값은 오류에 적지 않는다 — %s 의 거부 값 %d번", name, values.indexOf(value) + 1)
                        .doesNotContain(value.strip());
            }
        }));

        Map<String, List<String>> accepted = new LinkedHashMap<>();
        accepted.put("TASKFLOW_DB_HOST", List.of("localhost", "db", "fullstack-db", "db.internal", "a-1.b-2.example", "127.0.0.1", "10.0.0.5",
                "[::1]", "[2001:db8::10]", "[::ffff:192.0.2.1]", "DB.Internal"));
        accepted.put("TASKFLOW_DB_PORT", List.of("1", "3306", "32768", "65535"));
        accepted.forEach((name, values) -> values.forEach(value -> {
            MockEnvironment environment = prodEnvironmentWithAllVariables();
            environment.setProperty(name, value);
            assertThatCode(() -> initializer.initialize(contextWith(environment))).as("%s = '%s'", name, value).doesNotThrowAnyException();
        }));
    }

    /**
     * P8-FIX-B11 ①(리뷰 c1 R2) — 배포 값은 그 파일에서 읽어 넣는다: {@code docker-compose.yml} 의 api 서비스 {@code environment} 와
     * {@code deploy/env/taskflow.env.example}(저장소 루트 — 테스트 작업 디렉터리 {@code apps/api} 에서 {@code ../..}). 사본을 두지 않은 이유: 배포
     * 파일이 거부되는 값으로 바뀌면 이 테스트가 먼저 빨개져야 한다(사본은 같이 바뀌지 않는다). 그 밖의 묶음은 <b>사본</b>이다 — E2E 실행기
     * {@code apps/web/e2e/support/start-api.ts}(TypeScript 코드라 읽지 않는다: 기본 localhost·3306, DB {@code taskflow_e2e}), Testcontainers 꼴의
     * 호스트·포트·임시 CA 경로, prod 프로필 테스트의 자리 값({@code BootLogging}·{@code ForwardedClientIpHttpSecurityTest}·이 클래스). 실제
     * Testcontainers 값은 prod 프로필로 기동하는 테스트(쿠키 HTTP·DB TLS)가 전체 빌드에서 그대로 넣는다.
     */
    @Test
    void theDeployedLauncherAndTestValuesOfTheJdbcUrlVariablesStillStart() throws IOException {
        Map<String, Map<String, String>> valueSets = new LinkedHashMap<>();
        valueSets.put("docker-compose.yml api", composeApiDatabaseValues());
        valueSets.put("deploy/env/taskflow.env.example", envExampleDatabaseValues());
        String temporaryCa = java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "junit-p8fixb11", "ca.pem").toString();
        valueSets.put("사본 — E2E start-api.ts", databaseValues("localhost", "3306", "taskflow_e2e", "/run/taskflow/db-ca.pem"));
        valueSets.put("사본 — Testcontainers 꼴 IPv4", databaseValues("127.0.0.1", "49153", "taskflow", temporaryCa));
        valueSets.put("사본 — Testcontainers 꼴 이름", databaseValues("localhost", "32768", "taskflow", temporaryCa));
        valueSets.put("사본 — IPv6 루프백", databaseValues("[::1]", "3306", "taskflow", temporaryCa));
        valueSets.put("사본 — BootLogging", databaseValues("p8t05-placeholder", "1025", "p8t05-placeholder", "p8t05-placeholder"));
        valueSets.put("사본 — ForwardedClientIp", databaseValues("p8t25-placeholder", "1025", "p8t25-placeholder", "p8t25-placeholder"));
        valueSets.forEach((source, values) -> {
            assertThat(values).as("전제 — %s 에 넷 모두", source).containsOnlyKeys(ProductionSettingsInitializer.DB_URL_VARIABLES);
            MockEnvironment environment = prodEnvironmentWithAllVariables();
            values.forEach(environment::setProperty);
            assertThatCode(() -> initializer.initialize(contextWith(environment))).as("%s 의 값", source).doesNotThrowAnyException();
        });
    }

    /** 저장소 루트(테스트 작업 디렉터리 {@code apps/api} 에서 — {@code OpenApiContract} 와 같은 기준). */
    private static final java.nio.file.Path REPOSITORY_ROOT = java.nio.file.Path.of("../..");

    private static Map<String, String> databaseValues(String host, String port, String name, String ca) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("TASKFLOW_DB_HOST", host);
        values.put("TASKFLOW_DB_PORT", port);
        values.put("TASKFLOW_DB_NAME", name);
        values.put("TASKFLOW_DB_SSL_CA", ca);
        return values;
    }

    /** {@code docker-compose.yml} 의 api 서비스 {@code environment} 에서 JDBC URL 변수 넷(YAML 별칭은 SnakeYAML 이 푼다). */
    @SuppressWarnings("unchecked")
    private static Map<String, String> composeApiDatabaseValues() throws IOException {
        try (java.io.Reader reader = java.nio.file.Files.newBufferedReader(REPOSITORY_ROOT.resolve("docker-compose.yml"), StandardCharsets.UTF_8)) {
            Map<String, Object> compose = new org.yaml.snakeyaml.Yaml().load(reader);
            Map<String, Object> api = (Map<String, Object>) ((Map<String, Object>) compose.get("services")).get("api");
            Map<String, Object> environment = (Map<String, Object>) api.get("environment");
            Map<String, String> values = new LinkedHashMap<>();
            ProductionSettingsInitializer.DB_URL_VARIABLES.stream().filter(environment::containsKey)
                    .forEach(name -> values.put(name, String.valueOf(environment.get(name))));
            return values;
        }
    }

    /** {@code deploy/env/taskflow.env.example} 의 {@code 이름=값} 줄에서 JDBC URL 변수 넷(주석 줄은 건너뛴다). */
    private static Map<String, String> envExampleDatabaseValues() throws IOException {
        Pattern assignment = Pattern.compile("([A-Z0-9_]+)=(.*)");
        Map<String, String> values = new LinkedHashMap<>();
        for (String line : java.nio.file.Files.readAllLines(REPOSITORY_ROOT.resolve("deploy/env/taskflow.env.example"), StandardCharsets.UTF_8)) {
            java.util.regex.Matcher matcher = assignment.matcher(line);
            if (matcher.matches() && ProductionSettingsInitializer.DB_URL_VARIABLES.contains(matcher.group(1))) {
                values.put(matcher.group(1), matcher.group(2));
            }
        }
        return values;
    }

    /**
     * 받아들인 잔여 위험의 기록(D-112 — P8-FIX-B2 ⑤ F2, Queen 결정 b): {@code spring.datasource.url} 자체를 덮으면(예: 환경 변수
     * {@code SPRING_DATASOURCE_URL}) 드라이버가 받는 URL 이 통째로 바뀌고, 이 초기화기는 그 URL 을 보지 않는다 — {@code sslMode} 검사도
     * {@code TASKFLOW_DB_SSL_CA} 요구도 닿지 않는다. D-097 이 막는 것은 변수 값의 실수이고, URL 전체(호스트·DB·TLS·CA)를 바꾸는 것은 운영자의
     * 의도적인 다른 행동이다(운영 문서·출시 점검표에 적는다). 이 테스트는 지금의 동작을 단언한다 — 덮어쓰기를 막게 되면 이 테스트를 거부 테스트로 바꾼다.
     * prod 프로필의 HTTP·로그 테스트 넷(ForwardedClientIp·ProductionHostPrefixCookie·ProductionLogging·ProductionLogFormat)이 이 길로 평문 테스트 DB 에 붙는다.
     */
    @Test
    void aSpringDatasourceUrlOverrideReplacesTheUrlAndIsNotCheckedAcceptedResidual() throws IOException {
        Map<String, Object> variables = new LinkedHashMap<>(requiredVariables());
        variables.put(ProductionSettingsInitializer.TRUSTED_PROXIES, "172.30.0.10/32");
        variables.put("SPRING_DATASOURCE_URL", "jdbc:mariadb://db.internal:3306/taskflow?sslMode=disable");
        ConfigurableEnvironment environment = bootEnvironmentWithTheRealProdYml(variables);
        assertThat(bound(environment, "spring.datasource.url")).as("Boot 는 SPRING_DATASOURCE_URL 로 yml 의 URL 을 통째로 덮는다")
                .isEqualTo("jdbc:mariadb://db.internal:3306/taskflow?sslMode=disable");

        assertThatCode(() -> initializer.initialize(contextWith(environment)))
                .as("잔여 위험(D-112) — 덮은 평문 URL 은 검사되지 않는다(변수 verify-full 은 통과)").doesNotThrowAnyException();
    }

    /**
     * P8-T25 — 신뢰 프록시 대역(application-prod.yml 의 {@code server.tomcat.remoteip.internal-proxies})은 배포 망마다 달라 기본값이 없다.
     * 빈 값도 거부한다: Tomcat 은 빈 값을 "아무도 믿지 않음"으로 보므로 모든 사용자가 프록시 IP 의 레이트 리밋을 함께 쓰게 된다.
     */
    @Test
    void prodProfileRefusesToStartWithoutATrustedProxyRangeOrWithABlankOne() {
        for (String blank : new String[] {null, "", "  "}) {
            MockEnvironment environment = prodEnvironmentWithAllVariablesExcept("TASKFLOW_TRUSTED_PROXIES");
            if (blank != null) {
                environment.setProperty("TASKFLOW_TRUSTED_PROXIES", blank);
            }

            assertThatThrownBy(() -> initializer.initialize(contextWith(environment)))
                    .as("TASKFLOW_TRUSTED_PROXIES = %s", blank == null ? "(없음)" : "'" + blank + "'")
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageEndingWith("(D-036): TASKFLOW_TRUSTED_PROXIES");
        }
    }

    /**
     * P8-FIX-B2 ⑩(P8-T25 리뷰 R1) — 신뢰 대역은 CIDR 목록만 받는다. 전제: Tomcat 11.0.27 은 아래 셋을 오류 없이 받는다 — {@code /} 가 없는
     * 값은 정규식({@code .*} = 누구나), 접두사 길이 0 은 모든 주소. 그래서 기동 전에 이 클래스가 거부한다(변수 이름·항목 번호·이유).
     */
    @Test
    void prodProfileRefusesATrustedProxyValueThatIsNotACidrList() throws Exception {
        assertThatCode(() -> new RemoteIpValve().setInternalProxies(".*")).as("전제 — Tomcat 은 '.*' 를 정규식으로 받는다")
                .doesNotThrowAnyException();
        assertThat(NetMaskSet.parse("0.0.0.0/0").contains("203.0.113.9")).as("전제 — /0 은 모든 IPv4").isTrue();
        assertThat(NetMaskSet.parse("::/0").contains("2001:db8::9")).as("전제 — ::/0 은 모든 IPv6").isTrue();

        Map<String, String> refused = new LinkedHashMap<>();
        refused.put(".*", "1번째 항목 — '/접두사 길이' 가 없다");
        refused.put("172.30.0.*", "1번째 항목 — '/접두사 길이' 가 없다");
        refused.put("172.30.0.10", "1번째 항목 — '/접두사 길이' 가 없다");
        refused.put("10.0.0.0/8, .*", "2번째 항목 — '/접두사 길이' 가 없다");
        refused.put("0.0.0.0/0", "1번째 항목 — 접두사 길이 0");
        refused.put("::/0", "1번째 항목 — 접두사 길이 0");
        refused.put("10.0.0.0/8, 0.0.0.0/0", "2번째 항목 — 접두사 길이 0");
        refused.put("10.0.0.0/0000", "1번째 항목 — 접두사 길이 0");
        refused.put("10.0.0.0/8,,192.168.1.0/24", "2번째 항목 — 빈 항목");
        refused.put("10.0.0.0/8,", "2번째 항목 — 빈 항목");
        refused.put(" , 10.0.0.0/8", "1번째 항목 — 빈 항목");
        refused.put("10.11.12.13/33", "1번째 항목 — 접두사 길이가 주소 길이(32)보다 크다");
        refused.put("fd00::1/129", "1번째 항목 — 접두사 길이가 주소 길이(128)보다 크다");
        refused.put("10.0.0.0/-1", "1번째 항목 — 접두사 길이가 0 이상의 정수가 아니다");
        refused.put("10.0.0.0/", "1번째 항목 — 접두사 길이가 0 이상의 정수가 아니다");
        refused.put("10.0.0.0/8/8", "1번째 항목 — 접두사 길이가 0 이상의 정수가 아니다");
        refused.put("10.0.0.0/1000", "1번째 항목 — 접두사 길이가 주소 길이(32)보다 크다");
        refused.put("/8", "1번째 항목 — IPv4·IPv6 주소 리터럴이 아니다");
        refused.put("256.0.0.1/32", "1번째 항목 — IPv4·IPv6 주소 리터럴이 아니다");
        refused.put("010.0.0.1/32", "1번째 항목 — IPv4·IPv6 주소 리터럴이 아니다");
        refused.put("localhost/32", "1번째 항목 — IPv4·IPv6 주소 리터럴이 아니다");
        refused.put("fd00::zz/128", "1번째 항목 — IPv4·IPv6 주소 리터럴이 아니다");
        refused.put("fe80::1%en0/128", "1번째 항목 — IPv4·IPv6 주소 리터럴이 아니다");
        // P8-FIX-B5 ④(P8-FIX-B2 리뷰 R1): '.' 로 시작하는 IPv6 꼴 — InetAddress 가 이름 해석기로 보낼 값은 해석 전에 거부한다.
        refused.put("..:/8", "1번째 항목 — IPv4·IPv6 주소 리터럴이 아니다(첫 글자가 16진 숫자나 ':' 가 아니다");
        refused.put(".1::1/128", "1번째 항목 — IPv4·IPv6 주소 리터럴이 아니다(첫 글자가 16진 숫자나 ':' 가 아니다");
        refused.put("172.30.0.10/32, .::/64", "2번째 항목 — IPv4·IPv6 주소 리터럴이 아니다(첫 글자가 16진 숫자나 ':' 가 아니다");

        refused.forEach((value, reason) -> {
            MockEnvironment environment = prodEnvironmentWithAllVariables();
            environment.setProperty(ProductionSettingsInitializer.TRUSTED_PROXIES, value);

            assertThatThrownBy(() -> initializer.initialize(contextWith(environment)))
                    .as("TASKFLOW_TRUSTED_PROXIES = '%s'", value)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith("TASKFLOW_TRUSTED_PROXIES ")
                    .hasMessageContaining("(P8-FIX-B2): " + reason);
        });
        MockEnvironment echoed = prodEnvironmentWithAllVariables();
        echoed.setProperty(ProductionSettingsInitializer.TRUSTED_PROXIES, "10.11.12.13/33");
        assertThatThrownBy(() -> initializer.initialize(contextWith(echoed))).as("값은 오류에 적지 않는다")
                .hasMessageNotContaining("10.11.12.13");
    }

    /**
     * P8-FIX-B2 ⑩ — 받는 모양: 지금 쓰는 값(compose 풀스택 172.30.0.10/32, 테스트 192.0.2.1/32·127.0.0.1/32, env 예시 172.30.0.0/24)과
     * 목록·IPv6. 받는 값은 모두 Tomcat 도 CIDR 로 읽는다({@code /} 가 있어 정규식이 아니고 {@code NetMaskSet} 이 오류 없이 읽는다).
     */
    @Test
    void prodProfileAcceptsCidrListsOfIpv4AndIpv6() {
        for (String value : List.of("172.30.0.10/32", "192.0.2.1/32", "127.0.0.1/32", "172.30.0.0/24",
                "10.0.0.0/8, 192.168.1.0/24", "10.0.0.0/8,192.168.1.0/24", " 10.0.0.0/8 ", "fd00::1/128",
                "2001:db8::/32, 172.30.0.10/32", "::1/128", "128.0.0.0/1", "::ffff:192.0.2.1/32")) {
            MockEnvironment environment = prodEnvironmentWithAllVariables();
            environment.setProperty(ProductionSettingsInitializer.TRUSTED_PROXIES, value);

            assertThatCode(() -> initializer.initialize(contextWith(environment))).as("'%s'", value)
                    .doesNotThrowAnyException();
            assertThat(NetMaskSet.parse(value).isEmpty()).as("Tomcat 도 CIDR 로 읽는다: '%s'", value).isFalse();
        }
    }

    /**
     * P8-FIX-B5 ④(P8-FIX-B2 리뷰 R3) — Tomcat 이 실제로 받는 속성 {@code server.tomcat.remoteip.internal-proxies} 도 같은 검사다. 변수는 맞는데
     * 속성을 직접 덮어쓴 값(정규식·/0·빈 값·해석기로 갈 꼴)은 속성 이름·항목 번호·이유로 거부하고(값은 적지 않는다), 다른 CIDR 은 받는다.
     * 속성이 없으면 Spring Boot 기본값(사설 대역 전부)을 믿게 되므로 거부한다.
     */
    @Test
    void prodProfileAlsoChecksTheEffectiveInternalProxiesProperty() {
        Map<String, String> refused = new LinkedHashMap<>();
        refused.put(".*", "1번째 항목 — '/접두사 길이' 가 없다");
        refused.put("10.11.12.13/32, 0.0.0.0/0", "2번째 항목 — 접두사 길이 0");
        refused.put("", "1번째 항목 — 빈 항목");
        refused.put("..:/8", "1번째 항목 — IPv4·IPv6 주소 리터럴이 아니다(첫 글자가 16진 숫자나 ':' 가 아니다");
        refused.forEach((value, reason) -> {
            MockEnvironment environment = prodEnvironmentWithAllVariables();
            environment.setProperty(ProductionSettingsInitializer.INTERNAL_PROXIES_PROPERTY, value);

            assertThatThrownBy(() -> initializer.initialize(contextWith(environment)))
                    .as("internal-proxies = '%s'", value)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith("server.tomcat.remoteip.internal-proxies ")
                    .hasMessageContaining("(P8-FIX-B2): " + reason)
                    .hasMessageNotContaining("10.11.12.13");
        });

        MockEnvironment absent = new MockEnvironment();
        absent.setActiveProfiles("prod");
        requiredVariables().forEach(absent::setProperty);
        absent.setProperty(ProductionSettingsInitializer.TRUSTED_PROXIES, "192.0.2.1/32");
        assertThatThrownBy(() -> initializer.initialize(contextWith(absent))).as("속성 없음")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("server.tomcat.remoteip.internal-proxies 가 없다");

        MockEnvironment overriddenWithACidr = prodEnvironmentWithAllVariables();
        overriddenWithACidr.setProperty(ProductionSettingsInitializer.INTERNAL_PROXIES_PROPERTY, "10.0.0.0/8, fd00::/8");
        assertThatCode(() -> initializer.initialize(contextWith(overriddenWithACidr))).as("다른 CIDR 목록은 받는다")
                .doesNotThrowAnyException();
    }

    /**
     * P8-FIX-B5 ④ — 운영자가 속성을 환경 변수로 덮어쓰는 길(Spring Boot 완화 바인딩 {@code SERVER_TOMCAT_REMOTEIP_INTERNALPROXIES} — prod 의
     * application-prod.yml 보다 우선)도 기동 전에 보인다: 실제 기동과 같이 {@code ConfigurationPropertySources} 를 붙인 환경.
     */
    @Test
    void anEnvironmentVariableOverrideOfTheInternalProxiesPropertyIsChecked() {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.putAll(requiredVariables());
        variables.put(ProductionSettingsInitializer.TRUSTED_PROXIES, "172.30.0.10/32");
        variables.put("SERVER_TOMCAT_REMOTEIP_INTERNALPROXIES", ".*");

        assertThatThrownBy(() -> initializer.initialize(contextWith(bootEnvironment(variables))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("server.tomcat.remoteip.internal-proxies ")
                .hasMessageContaining("(P8-FIX-B2): 1번째 항목 — '/접두사 길이' 가 없다");

        variables.remove("SERVER_TOMCAT_REMOTEIP_INTERNALPROXIES");
        assertThatCode(() -> initializer.initialize(contextWith(bootEnvironment(variables)))).as("덮어쓰지 않으면 변수 값 그대로")
                .doesNotThrowAnyException();
    }

    /**
     * P8-FIX-B6 ①(P8-FIX-B5 리뷰 R1) — 형제 속성 {@code server.tomcat.remoteip.trusted-proxies} 는 prod 에서 있기만 해도(CIDR·정규식·빈 값
     * 모두) 거부한다 — 속성 이름과 이유만, 값은 적지 않는다. 전제: Tomcat 11.0.27 은 {@code /} 없는 값을 오류 없이 정규식으로 받고, Boot 4.1.2 에는
     * 이 속성의 기본값이 없다(그래서 "있다" = 누군가 넣었다).
     */
    @Test
    void prodProfileRefusesTheTrustedProxiesSiblingPropertyWhenItIsSetAtAll() {
        assertThatCode(() -> new RemoteIpValve().setTrustedProxies(".*")).as("전제 — Tomcat 은 '.*' 를 정규식으로 받는다")
                .doesNotThrowAnyException();
        assertThat(new TomcatServerProperties().getRemoteip().getTrustedProxies()).as("전제 — Boot 기본값 없음").isNull();

        for (String value : List.of(".*", "10.11.12.13/32", "10.11.12.13/32, fd00::/8", "", "  ")) {
            MockEnvironment environment = prodEnvironmentWithAllVariables();
            environment.setProperty(ProductionSettingsInitializer.TRUSTED_PROXIES_PROPERTY, value);

            assertThatThrownBy(() -> initializer.initialize(contextWith(environment)))
                    .as("trusted-proxies = '%s'", value)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith("server.tomcat.remoteip.trusted-proxies 는 prod 에서 두지 않는다")
                    .hasMessageEndingWith("(P8-FIX-B6)")
                    .hasMessageNotContaining("10.11.12.13")
                    .hasMessageNotContaining("fd00")
                    .hasMessageNotContaining(".*");
        }

        MockEnvironment development = new MockEnvironment();
        development.setProperty(ProductionSettingsInitializer.TRUSTED_PROXIES_PROPERTY, ".*");
        assertThatCode(() -> initializer.initialize(contextWith(development))).as("prod 가 아니면 보지 않는다")
                .doesNotThrowAnyException();
    }

    /**
     * P8-FIX-B6 ① — 운영자가 덮는 길(실제 기동과 같은 {@code ConfigurationPropertySources} 완화 바인딩): 환경 변수
     * {@code SERVER_TOMCAT_REMOTEIP_TRUSTEDPROXIES} 와 설정 파일의 다른 표기({@code trustedProxies})도 기동 거부. 대조: 없으면 기동한다.
     */
    @Test
    void anEnvironmentVariableOrRelaxedNameOverrideOfTheTrustedProxiesPropertyIsRefused() {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.putAll(requiredVariables());
        variables.put(ProductionSettingsInitializer.TRUSTED_PROXIES, "172.30.0.10/32");
        assertThatCode(() -> initializer.initialize(contextWith(bootEnvironment(variables)))).as("대조 — 형제 속성이 없으면 기동")
                .doesNotThrowAnyException();

        for (String value : List.of(".*", "10.11.12.13/32", "")) {
            variables.put("SERVER_TOMCAT_REMOTEIP_TRUSTEDPROXIES", value);

            assertThatThrownBy(() -> initializer.initialize(contextWith(bootEnvironment(variables))))
                    .as("SERVER_TOMCAT_REMOTEIP_TRUSTEDPROXIES = '%s'", value)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith("server.tomcat.remoteip.trusted-proxies 는 prod 에서 두지 않는다")
                    .hasMessageNotContaining("10.11.12.13")
                    .hasMessageNotContaining(".*");
        }
        variables.remove("SERVER_TOMCAT_REMOTEIP_TRUSTEDPROXIES");

        ConfigurableEnvironment camelCase = bootEnvironment(variables);
        camelCase.getPropertySources().addLast(new MapPropertySource("operator.yml",
                Map.of("server.tomcat.remoteip.trustedProxies", ".*")));
        assertThatThrownBy(() -> initializer.initialize(contextWith(camelCase))).as("설정 파일의 trustedProxies 표기")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("server.tomcat.remoteip.trusted-proxies 는 prod 에서 두지 않는다");
    }

    /**
     * P8-FIX-B7 ②(P8-FIX-B6 리뷰 R1) — 환경 변수 철자마다 같은 판정: Boot 4.1.2 가 {@code TomcatServerProperties} 의 trusted-proxies(곧
     * {@code RemoteIpValve.setTrustedProxies})로 묶는 철자는 모두 기동 거부 — 옛 철자 {@code SERVER_TOMCAT_REMOTEIP_TRUSTED_PROXIES}·소문자·
     * 섞인 대소문자·{@code -}·{@code .} 꼴·이중 {@code _}·끝 공백까지(jar 로 확인한 목록 — progress 메모). 묶지 않는 철자는 Tomcat 에 닿지 않으므로
     * 기동한다(대조). 철자마다 Boot 바인딩을 전제로 함께 단언한다 — Boot 가 바뀌면 전제가 먼저 빨개진다.
     */
    @Test
    void everyEnvironmentVariableSpellingThatBootBindsToTrustedProxiesIsRefused() {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.putAll(requiredVariables());
        variables.put(ProductionSettingsInitializer.TRUSTED_PROXIES, "172.30.0.10/32");

        for (String spelling : List.of("SERVER_TOMCAT_REMOTEIP_TRUSTEDPROXIES", "SERVER_TOMCAT_REMOTEIP_TRUSTED_PROXIES",
                "server_tomcat_remoteip_trustedproxies", "server_tomcat_remoteip_trusted_proxies",
                "Server_Tomcat_RemoteIp_TrustedProxies", "SERVER_TOMCAT_REMOTEIP_TRUSTED-PROXIES",
                "server.tomcat.remoteip.trusted-proxies", "SERVER.TOMCAT.REMOTEIP.TRUSTED-PROXIES",
                "server.tomcat.remoteip.trustedProxies", "SERVER_TOMCAT_REMOTEIP__TRUSTEDPROXIES",
                "SERVER_TOMCAT_REMOTEIP_TRUSTEDPROXIES ")) {
            variables.put(spelling, ".*");
            ConfigurableEnvironment environment = bootEnvironment(variables);
            assertThat(bootTrustedProxies(environment)).as("전제 — Boot 는 '%s' 를 trusted-proxies 로 묶는다", spelling)
                    .isEqualTo(".*");

            assertThatThrownBy(() -> initializer.initialize(contextWith(environment)))
                    .as("'%s' = '.*'", spelling)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith("server.tomcat.remoteip.trusted-proxies 는 prod 에서 두지 않는다")
                    .hasMessageEndingWith("(P8-FIX-B6)")
                    .hasMessageNotContaining(".*");
            variables.remove(spelling);
        }

        for (String spelling : List.of("SERVER_TOMCAT_REMOTEIP_TRUSTEDPROXIES_0", "SERVER_TOMCAT_REMOTEIP_TRUSTED__PROXIES",
                "SERVERTOMCATREMOTEIPTRUSTEDPROXIES", "SERVER_TOMCAT_REMOTE_IP_TRUSTED_PROXIES",
                "SERVER_TOMCAT_REMOTEIP_TRUSTED_PROXIES_")) {
            variables.put(spelling, ".*");
            ConfigurableEnvironment environment = bootEnvironment(variables);
            assertThat(bootTrustedProxies(environment)).as("전제 — Boot 는 '%s' 를 묶지 않는다", spelling).isNull();

            assertThatCode(() -> initializer.initialize(contextWith(environment))).as("대조 — 묶이지 않는 '%s'", spelling)
                    .doesNotThrowAnyException();
            variables.remove(spelling);
        }
    }

    /**
     * P8-FIX-B7 ①(P8-FIX-B6 리뷰 R2) — prod 는 Boot 가 묶은 {@code server.forward-headers-strategy} 가 NATIVE 일 때만 기동한다. 전제(실제 Boot
     * 4.1.2 {@code Binder}·{@code ServerProperties} 로): 거부하는 값은 Boot 가 FRAMEWORK·NONE·없음으로 묶거나 묶지 못하는 값이고, 받는 값은
     * 완화 enum 변환(대소문자·공백·구분 문자 무시)으로 NATIVE 가 되는 값이다. 오류에는 속성 이름과 이유만(값은 적지 않는다). prod 가 아니면 보지
     * 않는다(개발·테스트는 Boot 기본값).
     */
    @Test
    void prodProfileStartsOnlyWhenBootBindsTheForwardHeadersStrategyToNative() {
        Map<String, ForwardHeadersStrategy> refused = new LinkedHashMap<>();
        refused.put("framework", ForwardHeadersStrategy.FRAMEWORK);
        refused.put("FRAMEWORK", ForwardHeadersStrategy.FRAMEWORK);
        refused.put("Frame-Work", ForwardHeadersStrategy.FRAMEWORK);
        refused.put(" framework", ForwardHeadersStrategy.FRAMEWORK);
        refused.put("none", ForwardHeadersStrategy.NONE);
        refused.put("NONE", ForwardHeadersStrategy.NONE);
        refused.put("", null);
        refused.put("  ", null);
        refused.put("bogus-strategy", null);
        refused.forEach((value, bootBinds) -> {
            MockEnvironment environment = prodEnvironmentWithAllVariables();
            environment.setProperty(ProductionSettingsInitializer.FORWARD_HEADERS_STRATEGY_PROPERTY, value);
            assertThat(bootBinding(environment)).as("전제 — Boot 가 '%s' 를 묶는 값", value)
                    .isEqualTo(bootBinds == null ? (value.isBlank() ? "(없음)" : "(묶기 실패)") : bootBinds.name());

            Throwable refusal = catchThrowable(() -> initializer.initialize(contextWith(environment)));
            assertThat(refusal).as("forward-headers-strategy = '%s'", value)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith(FORWARD_HEADERS_STRATEGY_REFUSAL)
                    .hasMessageEndingWith("(P8-FIX-B7)")
                    .hasNoCause();
            if (!value.isBlank()) {
                assertThat(refusal.getMessage()).as("값은 오류에 적지 않는다: '%s'", value).doesNotContainIgnoringCase(value.strip());
            }
        });

        MockEnvironment absent = prodEnvironmentWithAllVariablesExcept(ProductionSettingsInitializer.FORWARD_HEADERS_STRATEGY_PROPERTY);
        assertThat(bootBinding(absent)).as("전제 — 없으면 Boot 도 null(클라우드 플랫폼 추정)").isEqualTo("(없음)");
        assertThatThrownBy(() -> initializer.initialize(contextWith(absent))).as("없음 — application-prod.yml 의 native 를 지웠다")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith(FORWARD_HEADERS_STRATEGY_REFUSAL);

        for (String value : List.of("native", "NATIVE", "Native", " native ", "na-tive")) {
            MockEnvironment environment = prodEnvironmentWithAllVariables();
            environment.setProperty(ProductionSettingsInitializer.FORWARD_HEADERS_STRATEGY_PROPERTY, value);
            assertThat(bootBinding(environment)).as("전제 — Boot 는 '%s' 를 NATIVE 로 묶는다", value).isEqualTo("NATIVE");

            assertThatCode(() -> initializer.initialize(contextWith(environment))).as("'%s'", value)
                    .doesNotThrowAnyException();
        }

        MockEnvironment development = new MockEnvironment();
        development.setProperty(ProductionSettingsInitializer.FORWARD_HEADERS_STRATEGY_PROPERTY, "framework");
        assertThatCode(() -> initializer.initialize(contextWith(development))).as("prod 가 아니면 보지 않는다")
                .doesNotThrowAnyException();
    }

    /**
     * P8-FIX-B7 ① — 운영자가 실제 application-prod.yml 의 {@code native} 를 덮는 길(실제 기동과 같은 {@code ConfigurationPropertySources}
     * 완화 바인딩): 환경 변수 {@code SERVER_FORWARDHEADERSSTRATEGY}·옛 철자 {@code SERVER_FORWARD_HEADERS_STRATEGY}·소문자 꼴, 명령줄 인자의
     * {@code forwardHeadersStrategy} 표기 — 모두 기동 거부. 대조: 덮지 않으면(실제 yml 의 native) 기동하고, 같은 길로 NATIVE 를 넣어도 기동한다.
     */
    @Test
    void anOverrideOfTheNativeForwardHeadersStrategyInTheRealProdYmlIsRefused() throws IOException {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.putAll(requiredVariables());
        variables.put(ProductionSettingsInitializer.TRUSTED_PROXIES, "172.30.0.10/32");
        ConfigurableEnvironment deployed = bootEnvironmentWithTheRealProdYml(variables);
        assertThat(bootBinding(deployed)).as("전제 — 실제 application-prod.yml 은 NATIVE").isEqualTo("NATIVE");
        assertThatCode(() -> initializer.initialize(contextWith(deployed))).as("대조 — 덮지 않으면 기동")
                .doesNotThrowAnyException();

        for (String name : List.of("SERVER_FORWARDHEADERSSTRATEGY", "SERVER_FORWARD_HEADERS_STRATEGY", "server_forwardheadersstrategy")) {
            for (String value : List.of("framework", "FRAMEWORK", "none", "")) {
                variables.put(name, value);
                ConfigurableEnvironment environment = bootEnvironmentWithTheRealProdYml(variables);
                assertThat(bootBinding(environment)).as("전제 — Boot 는 %s='%s' 로 yml 의 native 를 덮는다", name, value)
                        .isNotEqualTo("NATIVE");

                assertThatThrownBy(() -> initializer.initialize(contextWith(environment)))
                        .as("%s = '%s'", name, value)
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageStartingWith(FORWARD_HEADERS_STRATEGY_REFUSAL)
                        .hasMessageEndingWith("(P8-FIX-B7)");
            }
            variables.put(name, "NATIVE");
            assertThatCode(() -> initializer.initialize(contextWith(bootEnvironmentWithTheRealProdYml(variables))))
                    .as("%s = 'NATIVE'", name).doesNotThrowAnyException();
            variables.remove(name);
        }

        ConfigurableEnvironment commandLine = bootEnvironmentWithTheRealProdYml(variables);
        commandLine.getPropertySources().addFirst(new MapPropertySource("commandLineArgs",
                Map.of("server.forwardHeadersStrategy", "framework")));
        assertThat(bootBinding(commandLine)).as("전제 — Boot 는 forwardHeadersStrategy 표기도 묶는다").isEqualTo("FRAMEWORK");
        assertThatThrownBy(() -> initializer.initialize(contextWith(commandLine))).as("명령줄 인자의 forwardHeadersStrategy 표기")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith(FORWARD_HEADERS_STRATEGY_REFUSAL);
    }

    /** P8-FIX-B7 ① — 검사하는 배포 값: application-prod.yml 은 {@code server.forward-headers-strategy: native} 를 둔다(값은 바꾸지 않는다). */
    @Test
    void applicationProdYmlSetsTheNativeForwardHeadersStrategy() throws IOException {
        String yaml = new ClassPathResource("application-prod.yml").getContentAsString(StandardCharsets.UTF_8);
        assertThat(yaml).containsPattern("(?m)^server:$").containsPattern("(?m)^  forward-headers-strategy: native$");
    }

    /** 테스트 환경이 흉내 내는 운영 배선 — application-prod.yml 이 속성에 변수를 그대로 넣는다. */
    @Test
    void applicationProdYmlFeedsTheVariableIntoTheInternalProxiesProperty() throws IOException {
        String yaml = new ClassPathResource("application-prod.yml").getContentAsString(StandardCharsets.UTF_8);
        assertThat(yaml).containsPattern("(?m)^    remoteip:\\n      internal-proxies: \\$\\{TASKFLOW_TRUSTED_PROXIES}$");
    }

    /**
     * P8-T26 — prod 는 Boot 가 묶은 세션 쿠키 이름 {@code __Host-TASKFLOW_SESSION}·CSRF 쿠키 이름 {@code __Host-XSRF-TOKEN}·{@code secure} 참일 때만
     * 기동한다. 개발 이름·대소문자만 다른 접두사·앞뒤 공백·빈 값·없음·묶이지 않는 boolean 은 거부, 오류는 속성 이름과 받는 값만(덮어쓴 값은 적지 않음).
     */
    @Test
    void prodProfileStartsOnlyWithTheHostPrefixedCookieNamesAndSecureCookies() {
        Map<String, List<String>> refused = new LinkedHashMap<>();
        refused.put(ProductionSettingsInitializer.SESSION_COOKIE_NAME_PROPERTY,
                List.of("TASKFLOW_SESSION", "__host-TASKFLOW_SESSION", " __Host-TASKFLOW_SESSION", "p8t26-other-name", ""));
        refused.put(ProductionSettingsInitializer.CSRF_COOKIE_NAME_PROPERTY,
                List.of("XSRF-TOKEN", "__Secure-XSRF-TOKEN", "__Host-XSRF-TOKEN ", "p8t26-other-name", ""));
        refused.put(ProductionSettingsInitializer.SESSION_COOKIE_SECURE_PROPERTY, List.of("false", "FALSE", "off", "0", "", "p8t26-maybe"));
        Map<String, String> required = Map.of(
                ProductionSettingsInitializer.SESSION_COOKIE_NAME_PROPERTY, ProductionSettingsInitializer.PRODUCTION_SESSION_COOKIE_NAME,
                ProductionSettingsInitializer.CSRF_COOKIE_NAME_PROPERTY, ProductionSettingsInitializer.PRODUCTION_CSRF_COOKIE_NAME,
                ProductionSettingsInitializer.SESSION_COOKIE_SECURE_PROPERTY, "true");
        refused.forEach((property, values) -> {
            for (String value : values) {
                MockEnvironment environment = prodEnvironmentWithAllVariables();
                environment.setProperty(property, value);

                Throwable refusal = catchThrowable(() -> initializer.initialize(contextWith(environment)));
                assertThat(refusal).as("%s = '%s'", property, value)
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageStartingWith(property + " 는 prod 에서 " + required.get(property) + " 만 받는다")
                        .hasMessageEndingWith("(P8-T26)")
                        .hasNoCause();
                if (value.startsWith("p8t26-")) {
                    assertThat(refusal.getMessage()).as("덮어쓴 값은 오류에 적지 않는다").doesNotContain(value);
                }
            }
            MockEnvironment absent = prodEnvironmentWithAllVariablesExcept(property);
            assertThatThrownBy(() -> initializer.initialize(contextWith(absent))).as("%s 없음", property)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith(property + " 는 prod 에서 ");
        });

        for (String value : List.of("true", "TRUE", "on", "yes", "1")) {
            MockEnvironment environment = prodEnvironmentWithAllVariables();
            environment.setProperty(ProductionSettingsInitializer.SESSION_COOKIE_SECURE_PROPERTY, value);
            assertThatCode(() -> initializer.initialize(contextWith(environment))).as("secure = '%s' 는 Boot 가 참으로 묶는다", value)
                    .doesNotThrowAnyException();
        }

        MockEnvironment development = new MockEnvironment();
        development.setProperty(ProductionSettingsInitializer.SESSION_COOKIE_NAME_PROPERTY, "TASKFLOW_SESSION");
        development.setProperty(ProductionSettingsInitializer.CSRF_COOKIE_NAME_PROPERTY, "XSRF-TOKEN");
        development.setProperty(ProductionSettingsInitializer.SESSION_COOKIE_SECURE_PROPERTY, "false");
        assertThatCode(() -> initializer.initialize(contextWith(development))).as("prod 가 아니면 개발 이름·Secure 없음 그대로")
                .doesNotThrowAnyException();
    }

    /**
     * P8-T26 — 운영자가 실제 application-prod.yml 의 쿠키 이름·{@code secure} 를 덮는 길(실제 기동과 같은 완화 바인딩): 환경 변수(점 → _, 대시 제거·
     * 옛 철자·소문자 꼴), 명령줄 인자의 다른 표기 — 모두 기동 거부. 대조: 덮지 않으면 기동하고, 같은 길로 받는 값을 넣어도 기동한다.
     */
    @Test
    void anOverrideOfTheCookieNamesOrSecureInTheRealProdYmlIsRefused() throws IOException {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.putAll(requiredVariables());
        variables.put(ProductionSettingsInitializer.TRUSTED_PROXIES, "172.30.0.10/32");
        ConfigurableEnvironment deployed = bootEnvironmentWithTheRealProdYml(variables);
        assertThat(bound(deployed, ProductionSettingsInitializer.SESSION_COOKIE_NAME_PROPERTY)).as("전제 — 실제 yml")
                .isEqualTo("__Host-TASKFLOW_SESSION");
        assertThat(bound(deployed, ProductionSettingsInitializer.CSRF_COOKIE_NAME_PROPERTY)).as("전제 — 실제 yml")
                .isEqualTo("__Host-XSRF-TOKEN");
        assertThat(bound(deployed, ProductionSettingsInitializer.SESSION_COOKIE_SECURE_PROPERTY)).as("전제 — 실제 yml").isEqualTo("true");
        assertThatCode(() -> initializer.initialize(contextWith(deployed))).as("대조 — 덮지 않으면 기동").doesNotThrowAnyException();

        record CookieOverride(String property, List<String> variableNames, String value, String required) {
        }
        List<CookieOverride> overrides = List.of(
                new CookieOverride(ProductionSettingsInitializer.SESSION_COOKIE_NAME_PROPERTY,
                        List.of("SERVER_SERVLET_SESSION_COOKIE_NAME", "server_servlet_session_cookie_name"),
                        "TASKFLOW_SESSION", ProductionSettingsInitializer.PRODUCTION_SESSION_COOKIE_NAME),
                new CookieOverride(ProductionSettingsInitializer.CSRF_COOKIE_NAME_PROPERTY,
                        List.of("TASKFLOW_SECURITY_CSRFCOOKIENAME", "TASKFLOW_SECURITY_CSRF_COOKIE_NAME", "taskflow_security_csrfcookiename"),
                        "XSRF-TOKEN", ProductionSettingsInitializer.PRODUCTION_CSRF_COOKIE_NAME),
                new CookieOverride(ProductionSettingsInitializer.SESSION_COOKIE_SECURE_PROPERTY,
                        List.of("SERVER_SERVLET_SESSION_COOKIE_SECURE", "server_servlet_session_cookie_secure"),
                        "false", "true"));
        for (CookieOverride override : overrides) {
            for (String name : override.variableNames()) {
                for (String value : List.of(override.value(), "")) {
                    variables.put(name, value);
                    ConfigurableEnvironment environment = bootEnvironmentWithTheRealProdYml(variables);
                    assertThat(bound(environment, override.property())).as("전제 — Boot 는 %s='%s' 로 yml 값을 덮는다", name, value)
                            .isNotEqualTo(override.required());

                    assertThatThrownBy(() -> initializer.initialize(contextWith(environment))).as("%s = '%s'", name, value)
                            .isInstanceOf(IllegalStateException.class)
                            .hasMessageStartingWith(override.property() + " 는 prod 에서 " + override.required() + " 만 받는다")
                            .hasMessageEndingWith("(P8-T26)");
                }
                variables.put(name, override.required());
                assertThatCode(() -> initializer.initialize(contextWith(bootEnvironmentWithTheRealProdYml(variables))))
                        .as("%s = 받는 값", name).doesNotThrowAnyException();
                variables.remove(name);
            }
        }

        Map<String, String> commandLineSpellings = Map.of(
                "server.servlet.session.cookie.name", ProductionSettingsInitializer.SESSION_COOKIE_NAME_PROPERTY,
                "taskflow.security.csrfCookieName", ProductionSettingsInitializer.CSRF_COOKIE_NAME_PROPERTY,
                "server.servlet.session.cookie.secure", ProductionSettingsInitializer.SESSION_COOKIE_SECURE_PROPERTY);
        commandLineSpellings.forEach((spelling, property) -> {
            ConfigurableEnvironment commandLine;
            try {
                commandLine = bootEnvironmentWithTheRealProdYml(variables);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            commandLine.getPropertySources().addFirst(new MapPropertySource("commandLineArgs",
                    Map.of(spelling, property.endsWith("secure") ? "no" : "p8t26-other-name")));
            assertThat(bound(commandLine, property)).as("전제 — Boot 는 명령줄 %s 를 묶는다", spelling)
                    .isIn("no", "p8t26-other-name");
            assertThatThrownBy(() -> initializer.initialize(contextWith(commandLine))).as("명령줄 %s", spelling)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageStartingWith(property + " 는 prod 에서 ")
                    .hasMessageNotContaining("p8t26-other-name");
        });
    }

    /** P8-T26 — 검사하는 배포 값(application-prod.yml)과 바뀌지 않는 개발·테스트 이름(application.yml). */
    @Test
    void applicationProdYmlSetsTheHostPrefixedCookieNamesAndTheDevelopmentNamesStayPlain() throws IOException {
        PropertySource<?> production = new YamlPropertySourceLoader()
                .load("application-prod.yml", new ClassPathResource("application-prod.yml")).getFirst();
        assertThat(String.valueOf(production.getProperty(ProductionSettingsInitializer.SESSION_COOKIE_NAME_PROPERTY)))
                .isEqualTo("__Host-TASKFLOW_SESSION");
        assertThat(String.valueOf(production.getProperty(ProductionSettingsInitializer.CSRF_COOKIE_NAME_PROPERTY)))
                .isEqualTo("__Host-XSRF-TOKEN");
        assertThat(String.valueOf(production.getProperty(ProductionSettingsInitializer.SESSION_COOKIE_SECURE_PROPERTY))).isEqualTo("true");

        PropertySource<?> development = new YamlPropertySourceLoader()
                .load("application.yml", new ClassPathResource("application.yml")).getFirst();
        assertThat(String.valueOf(development.getProperty(ProductionSettingsInitializer.SESSION_COOKIE_NAME_PROPERTY)))
                .isEqualTo("TASKFLOW_SESSION");
        assertThat(String.valueOf(development.getProperty(ProductionSettingsInitializer.CSRF_COOKIE_NAME_PROPERTY)))
                .isEqualTo("XSRF-TOKEN");
    }

    @Test
    void prodProfileStartsWhenAllVariablesArePresent() {
        assertThatCode(() -> initializer.initialize(contextWith(prodEnvironmentWithAllVariables())))
                .doesNotThrowAnyException();
    }

    @Test
    void otherProfilesUseDevelopmentDefaultsAndAreNotChecked() {
        MockEnvironment development = new MockEnvironment();

        assertThatCode(() -> initializer.initialize(contextWith(development))).doesNotThrowAnyException();
    }

    @Test
    void requiredListMatchesPlaceholdersWithoutDefaultsInApplicationProdYml() throws IOException {
        String yaml = new ClassPathResource("application-prod.yml").getContentAsString(StandardCharsets.UTF_8);
        Set<String> placeholdersWithoutDefault = Pattern.compile("\\$\\{([A-Z0-9_]+)}")
                .matcher(yaml).results().map(match -> match.group(1)).collect(Collectors.toSet());

        assertThat(placeholdersWithoutDefault)
                .containsExactlyInAnyOrderElementsOf(ProductionSettingsInitializer.REQUIRED_IN_PRODUCTION);
        // 기본값 있는 자리표시자(${NAME:default})를 prod 파일에 두지 않는다.
        assertThat(Pattern.compile("\\$\\{[A-Z0-9_]+:").matcher(yaml).results().map(MatchResult::group).toList())
                .isEmpty();
    }

    @Test
    void isRegisteredThroughSpringFactories() {
        assertThat(SpringFactoriesLoader.forDefaultResourceLocation()
                .load(ApplicationContextInitializer.class))
                .anyMatch(ProductionSettingsInitializer.class::isInstance);
    }

    private static MockEnvironment prodEnvironmentWithAllVariables() {
        return prodEnvironmentWithAllVariablesExcept(null);
    }

    private static MockEnvironment prodEnvironmentWithAllVariablesExcept(String excluded) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        requiredVariables().forEach((name, value) -> {
            if (!name.equals(excluded)) {
                environment.setProperty(name, value);
            }
        });
        if (!ProductionSettingsInitializer.TRUSTED_PROXIES.equals(excluded)) {
            // P8-FIX-B2 ⑩: 이 변수는 값의 모양도 검사한다 — 받는 값(TEST-NET-1 의 /32, 아무도 믿지 않는다).
            environment.setProperty(ProductionSettingsInitializer.TRUSTED_PROXIES, "192.0.2.1/32");
        }
        // application-prod.yml 과 같은 배선(P8-FIX-B5 ④ — 실제 속성도 검사한다).
        environment.setProperty(ProductionSettingsInitializer.INTERNAL_PROXIES_PROPERTY, "${TASKFLOW_TRUSTED_PROXIES}");
        if (!ProductionSettingsInitializer.FORWARD_HEADERS_STRATEGY_PROPERTY.equals(excluded)) {
            // application-prod.yml 의 값(P8-FIX-B7 ① — prod 는 native 만 받는다).
            environment.setProperty(ProductionSettingsInitializer.FORWARD_HEADERS_STRATEGY_PROPERTY, "native");
        }
        // application-prod.yml 의 쿠키 값(P8-T26 — prod 는 이 값만 받는다).
        PRODUCTION_COOKIE_SETTINGS.forEach((name, value) -> {
            if (!name.equals(excluded)) {
                environment.setProperty(name, value);
            }
        });
        return environment;
    }

    /**
     * prod 필수 변수의 자리 값 — 모두 "set", 값의 뜻을 검사하는 {@code TASKFLOW_DB_SSL_MODE} 만 배포 값 {@code verify-full}(P8-FIX-B2 ⑤ — env 예시·
     * compose 풀스택과 같은 값), 숫자만 받는 {@code TASKFLOW_DB_PORT} 는 {@code 3306}(P8-FIX-B11 ①). 신뢰 대역은 테스트마다 넣는다.
     */
    private static Map<String, String> requiredVariables() {
        Map<String, String> variables = new LinkedHashMap<>();
        ProductionSettingsInitializer.REQUIRED_IN_PRODUCTION.forEach(name -> variables.put(name, "set"));
        variables.put(ProductionSettingsInitializer.DB_SSL_MODE, "verify-full");
        variables.put("TASKFLOW_DB_PORT", "3306");
        return variables;
    }

    /**
     * Connector/J 3.5.11 이 {@code sslMode} 값을 읽는 모드 — 드라이버의 {@code org.mariadb.jdbc.export.SslMode.from}(런타임 의존성이라 리플렉션)
     * 그대로, 드라이버가 모르는 값이면 "(모름)".
     */
    private static String driverSslMode(String value) {
        try {
            Object mode = Class.forName("org.mariadb.jdbc.export.SslMode").getMethod("from", String.class).invoke(null, value);
            return ((Enum<?>) mode).name();
        } catch (java.lang.reflect.InvocationTargetException e) {
            if (e.getCause() instanceof IllegalArgumentException) {
                return "(모름)";
            }
            throw new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 드라이버가 URL {@code …?sslMode=<value>} 에서 읽는 모드 — {@code org.mariadb.jdbc.Configuration.parse(url).sslMode()}(연결하지 않는다), 해석이
     * 실패하면 "(거부)".
     */
    private static String driverUrlSslMode(String value) {
        return driverSslModeOfUrl("jdbc:mariadb://db.internal:3306/taskflow?sslMode=" + value);
    }

    /**
     * 드라이버가 JDBC URL 의 주소마다 읽는 모드 — {@code Configuration.parse(url).addresses()} 의 {@code HostAddress.sslMode}(Connector/J 3.5.11 공개
     * 필드, 연결하지 않는다), 주소 모드가 없으면 "(없음)"(그 주소는 URL 옵션을 쓴다). 해석이 실패하면 단언 실패.
     */
    private static List<String> driverAddressSslModes(String url) {
        try {
            Class<?> type = Class.forName("org.mariadb.jdbc.Configuration");
            Object configuration = type.getMethod("parse", String.class).invoke(null, url);
            List<?> addresses = (List<?>) type.getMethod("addresses").invoke(configuration);
            Class<?> address = Class.forName("org.mariadb.jdbc.HostAddress");
            java.lang.reflect.Field sslMode = address.getField("sslMode");
            List<String> modes = new java.util.ArrayList<>();
            for (Object each : addresses) {
                Object mode = sslMode.get(each);
                modes.add(mode == null ? "(없음)" : ((Enum<?>) mode).name());
            }
            return modes;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 드라이버가 JDBC URL 에서 읽는 모드 — {@code Configuration.parse(url).sslMode()}(연결하지 않는다), 해석이 실패하면 "(거부)". */
    private static String driverSslModeOfUrl(String url) {
        try {
            Class<?> type = Class.forName("org.mariadb.jdbc.Configuration");
            Object configuration = type.getMethod("parse", String.class).invoke(null, url);
            return ((Enum<?>) type.getMethod("sslMode").invoke(configuration)).name();
        } catch (java.lang.reflect.InvocationTargetException e) {
            return "(거부)";
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** application-prod.yml 의 쿠키 설정(P8-T26) — 속성 → 값. */
    private static final Map<String, String> PRODUCTION_COOKIE_SETTINGS = Map.of(
            ProductionSettingsInitializer.SESSION_COOKIE_NAME_PROPERTY, ProductionSettingsInitializer.PRODUCTION_SESSION_COOKIE_NAME,
            ProductionSettingsInitializer.CSRF_COOKIE_NAME_PROPERTY, ProductionSettingsInitializer.PRODUCTION_CSRF_COOKIE_NAME,
            ProductionSettingsInitializer.SESSION_COOKIE_SECURE_PROPERTY, "true");

    /** 실제 기동처럼 환경 변수(완화 바인딩) + application-prod.yml 의 배선 + {@code ConfigurationPropertySources}. */
    private static ConfigurableEnvironment bootEnvironment(Map<String, Object> variables) {
        Map<String, Object> deployed = new LinkedHashMap<>(PRODUCTION_COOKIE_SETTINGS);
        deployed.put(ProductionSettingsInitializer.INTERNAL_PROXIES_PROPERTY, "${TASKFLOW_TRUSTED_PROXIES}");
        deployed.put(ProductionSettingsInitializer.FORWARD_HEADERS_STRATEGY_PROPERTY, "native");
        return bootEnvironment(variables, List.of(new MapPropertySource("application-prod.yml", deployed)));
    }

    /** Boot 가 묶는 값(실제 기동과 같은 {@link Binder}) — 문자열 그대로, 없으면 "(없음)". */
    private static String bound(ConfigurableEnvironment environment, String property) {
        String binder = Binder.get(environment).bind(property, String.class).orElse("(없음)");
        // P8-FIX-B2 ⑬(P8-T26 리뷰 R4): 소비자 @Value 가 푸는 값(environment.getProperty — Boot 가 붙인 완화 이름 원천)도 같아야 전제가 선다.
        String consumer = environment.getProperty(property);
        assertThat(consumer == null ? "(없음)" : consumer).as("전제 — @Value 경로(environment.getProperty)도 Binder 와 같은 값: %s", property)
                .isEqualTo(binder);
        return binder;
    }

    /** {@link #bootEnvironment(Map)} 과 같되 설정 파일 자리에 실제 {@code application-prod.yml}(Boot 의 YAML 로더로 읽은 그대로). */
    private static ConfigurableEnvironment bootEnvironmentWithTheRealProdYml(Map<String, Object> variables) throws IOException {
        return bootEnvironment(variables,
                new YamlPropertySourceLoader().load("application-prod.yml", new ClassPathResource("application-prod.yml")));
    }

    private static ConfigurableEnvironment bootEnvironment(Map<String, Object> variables, List<PropertySource<?>> configFiles) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables));
        configFiles.forEach(environment.getPropertySources()::addLast);
        ConfigurationPropertySources.attach(environment);
        environment.setActiveProfiles("prod");
        return environment;
    }

    /** Boot 4.1.2 가 {@code TomcatServerProperties}({@code server.tomcat.*})에 묶는 trusted-proxies — 실제 기동과 같은 {@code Binder}, 없으면 null. */
    private static String bootTrustedProxies(ConfigurableEnvironment environment) {
        return Binder.get(environment).bind("server.tomcat", Bindable.of(TomcatServerProperties.class))
                .map(properties -> properties.getRemoteip().getTrustedProxies()).orElse(null);
    }

    /** Boot 4.1.2 가 {@code ServerProperties}({@code server.*})에 묶는 전략 — 실제 기동과 같은 {@code Binder}. 이름, "(없음)" 또는 "(묶기 실패)". */
    private static String bootBinding(ConfigurableEnvironment environment) {
        try {
            return Binder.get(environment).bind("server", Bindable.of(ServerProperties.class))
                    .map(ServerProperties::getForwardHeadersStrategy).map(Enum::name).orElse("(없음)");
        } catch (BindException e) {
            return "(묶기 실패)";
        }
    }

    private static GenericApplicationContext contextWith(ConfigurableEnvironment environment) {
        GenericApplicationContext context = new GenericApplicationContext();
        context.setEnvironment(environment);
        return context;
    }
}
