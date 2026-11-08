package com.taskflow.shared.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.SpringFactoriesLoader;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.mock.env.MockEnvironment;

class ProductionSettingsInitializerTest {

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
        return environment;
    }

    private static GenericApplicationContext contextWith(MockEnvironment environment) {
        GenericApplicationContext context = new GenericApplicationContext();
        context.setEnvironment(environment);
        return context;
    }
}
