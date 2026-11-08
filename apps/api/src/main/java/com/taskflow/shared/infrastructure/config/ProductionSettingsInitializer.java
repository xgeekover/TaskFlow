package com.taskflow.shared.infrastructure.config;

import java.util.List;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.util.StringUtils;

/**
 * 운영(prod) 프로필은 D-036 의 접속·비밀 변수를 반드시 주입받아야 한다 — 기동 전에 한 번에 검사하고, 빠진 이름을 모두
 * 알려 준 뒤 기동을 거부한다(값은 출력하지 않는다).
 *
 * <p>필요한 이유: Spring Boot 의 설정 바인딩({@code @ConfigurationProperties})은 해석하지 못한 {@code ${...}} 자리표시자를
 * 오류 없이 문자 그대로 남긴다. 그래서 변수가 빠지면 JDBC URL 에 "${TASKFLOW_DB_PORT}" 가 들어가 엉뚱한 오류로 죽거나,
 * 아직 소비자가 없는 값(저장 경로 등)은 나중에 "${TASKFLOW_STORAGE_DIR}" 같은 문자열로 조용히 쓰인다.
 *
 * <p>목록은 {@code application-prod.yml} 의 기본값 없는 자리표시자와 같아야 한다 — 테스트가 강제한다.
 * {@code META-INF/spring.factories} 로 등록된다.
 *
 * <p>DB TLS 변수(P8-T04)는 빈 값도 위험하다: MariaDB Connector/J 3.5.11 은 빈 옵션 값({@code sslMode=})을 옵션이 없는 것으로 보고
 * 기본값 {@code disable}(평문)로 연결한다. 그래서 "없음"과 같이 "비어 있음"도 거부한다(아래 {@code hasText}).
 *
 * <p>신뢰 프록시 대역 {@code TASKFLOW_TRUSTED_PROXIES}(P8-T25 — {@code server.tomcat.remoteip.internal-proxies})는 배포 망에 따라
 * 다르므로 기본값을 두지 않는다. 빈 값이면 Tomcat 은 아무도 믿지 않아 안전하지만 모든 사용자가 프록시 IP 의 레이트 리밋을 함께 쓰게 되므로
 * 역시 거부한다.
 */
public class ProductionSettingsInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    public static final String PRODUCTION_PROFILE = "prod";

    public static final List<String> REQUIRED_IN_PRODUCTION = List.of(
            "TASKFLOW_DB_HOST", "TASKFLOW_DB_PORT", "TASKFLOW_DB_NAME", "TASKFLOW_DB_USERNAME", "TASKFLOW_DB_PASSWORD",
            "TASKFLOW_DB_SSL_MODE", "TASKFLOW_DB_SSL_CA",
            "TASKFLOW_MAIL_HOST", "TASKFLOW_MAIL_PORT", "TASKFLOW_MAIL_FROM",
            "TASKFLOW_APP_BASE_URL", "TASKFLOW_STORAGE_DIR",
            "TASKFLOW_TRUSTED_PROXIES");

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        ConfigurableEnvironment environment = context.getEnvironment();
        if (!environment.matchesProfiles(PRODUCTION_PROFILE)) {
            return;
        }
        List<String> missing = REQUIRED_IN_PRODUCTION.stream()
                .filter(name -> !StringUtils.hasText(environment.getProperty(name)))
                .toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException(
                    "prod 프로필에 필요한 환경 변수가 없거나 비어 있다 (D-036): " + String.join(", ", missing));
        }
    }
}
