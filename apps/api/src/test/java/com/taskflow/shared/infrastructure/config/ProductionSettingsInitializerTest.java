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
        ProductionSettingsInitializer.REQUIRED_IN_PRODUCTION.forEach(name -> absent.setProperty(name, "set"));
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
        ProductionSettingsInitializer.REQUIRED_IN_PRODUCTION.forEach(name -> variables.put(name, "set"));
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
        ProductionSettingsInitializer.REQUIRED_IN_PRODUCTION.forEach(name -> variables.put(name, "set"));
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
        ProductionSettingsInitializer.REQUIRED_IN_PRODUCTION.forEach(name -> variables.put(name, "set"));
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
        ProductionSettingsInitializer.REQUIRED_IN_PRODUCTION.forEach(name -> variables.put(name, "set"));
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
        ProductionSettingsInitializer.REQUIRED_IN_PRODUCTION.forEach(name -> variables.put(name, "set"));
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
        ProductionSettingsInitializer.REQUIRED_IN_PRODUCTION.stream()
                .filter(name -> !name.equals(excluded))
                .forEach(name -> environment.setProperty(name, "set"));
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
        return Binder.get(environment).bind(property, String.class).orElse("(없음)");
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
