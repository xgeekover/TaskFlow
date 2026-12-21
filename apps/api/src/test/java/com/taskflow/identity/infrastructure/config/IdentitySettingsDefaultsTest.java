package com.taskflow.identity.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.identity.application.RateLimitRules;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * 설정 기본값 — {@code application.yml} 그대로 바인딩했을 때(통합 테스트 컨텍스트는 BCrypt 강도만 낮춘다):
 * BCrypt 강도 12(D-012, 테스트 전략 P-07 "설정이 없으면 12"), 재설정 토큰 30분, 레이트 리밋 = D-047 표(R-10).
 * 속성이 아예 없어도 같은 기본값이다. 환경 변수로 한도를 올리는 이름(완화 바인딩)도 확인한다.
 */
class IdentitySettingsDefaultsTest {

    private static IdentityProperties bind(StandardEnvironment environment) {
        return Binder.get(environment).bind("taskflow", IdentityProperties.class)
                .orElseGet(() -> new IdentityProperties(null, null, null, null));
    }

    /** 실제 OS 환경 변수·시스템 속성을 뺀 빈 환경(CI 의 TASKFLOW_* 가 기본값 검사를 흔들지 않게). */
    private static StandardEnvironment emptyEnvironment() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        return environment;
    }

    private static StandardEnvironment applicationYaml() throws IOException {
        StandardEnvironment environment = emptyEnvironment();
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("application.yml", new ClassPathResource("application.yml"));
        sources.forEach(environment.getPropertySources()::addLast);
        ConfigurationPropertySources.attach(environment);
        return environment;
    }

    @Test
    void applicationYamlDefaultsAreTheDecisionLogValues() throws IOException {
        IdentityProperties properties = bind(applicationYaml());
        IdentityConfiguration configuration = new IdentityConfiguration();

        assertThat(properties.bcryptStrength()).isEqualTo(12);
        assertThat(properties.resetTokenValidity()).isEqualTo(Duration.ofMinutes(30));
        assertThat(configuration.rateLimitRules(properties)).isEqualTo(RateLimitRules.defaults());
    }

    @Test
    void missingPropertiesFallBackToTheSameDefaults() {
        IdentityProperties properties = bind(emptyEnvironment());
        assertThat(properties.bcryptStrength()).isEqualTo(IdentityProperties.DEFAULT_BCRYPT_STRENGTH).isEqualTo(12);
        assertThat(new IdentityConfiguration().rateLimitRules(properties)).isEqualTo(RateLimitRules.defaults());
    }

    /** E2E 런처·compose.e2e.yml 이 쓰기 한도 넷(D-093)을 올리는 이름 — 그 두 파일과 같은 이름이어야 한다(F5). 창은 기본값 그대로. */
    @Test
    void writeLimitsCanBeRaisedThroughTheE2eEnvironmentNames() throws IOException {
        StandardEnvironment environment = applicationYaml();
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("test-systemEnvironment",
                Map.of("TASKFLOW_RATELIMIT_COMMENTCREATEUSER_LIMIT", "100000",
                        "TASKFLOW_RATELIMIT_ATTACHMENTUPLOADUSER_LIMIT", "100000",
                        "TASKFLOW_RATELIMIT_TASKCREATEUSER_LIMIT", "100000",
                        "TASKFLOW_RATELIMIT_PROJECTCREATEUSER_LIMIT", "100000")));
        ConfigurationPropertySources.attach(environment);

        RateLimitRules rules = new IdentityConfiguration().rateLimitRules(bind(environment));

        assertThat(rules.rule(com.taskflow.identity.application.RateLimitKey.COMMENT_CREATE_USER))
                .isEqualTo(new RateLimitRules.Rule(100_000, Duration.ofMinutes(1)));
        assertThat(rules.rule(com.taskflow.identity.application.RateLimitKey.ATTACHMENT_UPLOAD_USER))
                .isEqualTo(new RateLimitRules.Rule(100_000, Duration.ofMinutes(1)));
        assertThat(rules.rule(com.taskflow.identity.application.RateLimitKey.TASK_CREATE_USER))
                .isEqualTo(new RateLimitRules.Rule(100_000, Duration.ofMinutes(1)));
        assertThat(rules.rule(com.taskflow.identity.application.RateLimitKey.PROJECT_CREATE_USER))
                .isEqualTo(new RateLimitRules.Rule(100_000, Duration.ofHours(1)));
    }

    /** E2E 실행이 한도를 올리는 방법 — 환경 변수 TASKFLOW_RATELIMIT_LOGINACCOUNT_LIMIT 등(완화 바인딩). */
    @Test
    void limitsCanBeRaisedThroughEnvironmentStyleNames() throws IOException {
        StandardEnvironment environment = applicationYaml();
        // 실제 OS 환경 변수와 같은 종류의 속성 원천(완화 바인딩: 점 → _, 대시 제거, 대문자)
        // 이름이 systemEnvironment(또는 "-systemEnvironment" 로 끝남)여야 Boot 가 환경 변수식 이름 매핑을 적용한다
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("test-systemEnvironment",
                Map.of("TASKFLOW_RATELIMIT_LOGINACCOUNT_LIMIT", "1000", "TASKFLOW_RATELIMIT_REGISTERIP_WINDOW", "1m")));
        ConfigurationPropertySources.attach(environment);

        RateLimitRules rules = new IdentityConfiguration().rateLimitRules(bind(environment));

        assertThat(rules.rule(com.taskflow.identity.application.RateLimitKey.LOGIN_ACCOUNT))
                .isEqualTo(new RateLimitRules.Rule(1000, Duration.ofMinutes(15)));
        assertThat(rules.rule(com.taskflow.identity.application.RateLimitKey.REGISTER_IP))
                .isEqualTo(new RateLimitRules.Rule(10, Duration.ofMinutes(1)));
    }
}
