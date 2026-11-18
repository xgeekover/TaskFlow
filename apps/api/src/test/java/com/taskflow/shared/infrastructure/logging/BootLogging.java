package com.taskflow.shared.infrastructure.logging;

import com.taskflow.shared.infrastructure.config.ProductionSettingsInitializer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;

/**
 * 테스트 JVM 의 로깅을 "그 프로필로 앱이 시작할 때"와 같은 경로로 다시 구성한다 (P8-T05).
 *
 * <p>왜 필요한가: Logback 의 LoggerContext 는 JVM 에 하나이고, Boot 는 이미 구성한 LoggerContext 를 다시 구성하지 않는다
 * ({@code LogbackLoggingSystem.initialize} 의 "already initialized" 표시 — Boot 4.1.2 바이트코드로 확인, 표시는
 * {@code LoggingSystem.cleanUp()} 이 지운다). 테스트 JVM 에서는 캐시된 다른 컨텍스트가 먼저 로깅을 구성해 두므로, prod 프로필
 * 컨텍스트를 하나 더 띄우는 것만으로는 운영 형식이 적용된다는 보장이 없다(실행 순서에 따라 다르다).
 *
 * <p>그래서 표시를 지우고({@link #forgetInitialization()}) 빈이 없는 애플리케이션을 그 프로필로 시작한다 — 설정 파일
 * ({@code application.yml} + {@code application-<프로필>.yml} + {@code logback-spring.xml})을 읽어 로깅을 구성하는 것은 Boot 자신
 * ({@code LoggingApplicationListener})이고, prod 면 {@link ProductionSettingsInitializer} 도 그대로 돈다. 시작한 컨텍스트는
 * 닫지 않는다: 닫으면 Boot 가 다시 {@code cleanUp()}(JUL 다리 제거·표시 지움)을 해서, 다른 테스트가 보는 상태가 "앱이 살아 있는 상태"와
 * 달라진다. 빈이 없어 비용은 거의 없다(JVM 이 끝날 때 함께 사라진다).
 */
final class BootLogging {

    /** 시작한 빈 없는 애플리케이션 — 닫지 않으려고 참조만 쥔다. */
    private static final List<ConfigurableApplicationContext> STARTED = new ArrayList<>();

    private BootLogging() {
    }

    /** 운영 프로필의 로깅 구성(application-prod.yml·logback-spring.xml 의 prod 절)으로 바꾼다. */
    static void configureAsProduction() {
        start(true);
    }

    /** 기본(개발·테스트) 프로필의 로깅 구성으로 되돌린다 — 다른 테스트 클래스가 보는 원래 상태. */
    static void configureAsDefault() {
        start(false);
    }

    /** 다음 애플리케이션 시작이 로깅을 다시 구성하게 "이미 구성됨" 표시를 지운다(Spring 테스트 컨텍스트가 뜨기 전에 부른다). */
    static void forgetInitialization() {
        LoggingSystem.get(BootLogging.class.getClassLoader()).cleanUp();
    }

    /**
     * prod 필수 변수(D-036 — {@link ProductionSettingsInitializer#REQUIRED_IN_PRODUCTION})의 자리 값. 로깅 검증에는 쓰이지 않는다
     * (빈 없는 시작은 어디에도 연결하지 않는다). 포트는 숫자여야 바인딩되므로 숫자로 둔다. 신뢰 프록시 대역은 값의 모양도 검사하므로
     * (P8-FIX-B2 ⑩ — CIDR 목록) 아무도 믿지 않는 TEST-NET-1 의 /32 다.
     */
    static Map<String, String> productionPlaceholders() {
        Map<String, String> values = new LinkedHashMap<>();
        for (String name : ProductionSettingsInitializer.REQUIRED_IN_PRODUCTION) {
            values.put(name, name.endsWith("_PORT") ? "1025" : name.equals(ProductionSettingsInitializer.DB_SSL_MODE) ? "verify-full" : "p8t05-placeholder");
        }
        values.put("TASKFLOW_APP_BASE_URL", "https://taskflow.test");
        values.put("TASKFLOW_MAIL_FROM", "no-reply@taskflow.test");
        values.put(ProductionSettingsInitializer.TRUSTED_PROXIES, "192.0.2.1/32");
        return values;
    }

    private static synchronized void start(boolean production) {
        forgetInitialization();
        SpringApplicationBuilder builder = new SpringApplicationBuilder(NoBeans.class)
                .web(WebApplicationType.NONE)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false)
                .registerShutdownHook(false);
        String[] arguments = new String[0];
        if (production) {
            builder.profiles(ProductionSettingsInitializer.PRODUCTION_PROFILE);
            arguments = productionPlaceholders().entrySet().stream()
                    .map(entry -> "--" + entry.getKey() + "=" + entry.getValue())
                    .toArray(String[]::new);
        }
        STARTED.add(builder.run(arguments));
    }

    /** 빈 없는 구성 — 자동 구성도 없다(설정 파일 읽기와 로깅 구성만 일어난다). */
    @Configuration(proxyBeanMethods = false)
    static class NoBeans {
    }
}
