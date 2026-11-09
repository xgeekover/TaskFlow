package com.taskflow.shared.infrastructure.logging;

import java.util.function.Supplier;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.boot.logging.LoggingSystem;

/**
 * prod 프로필 컨텍스트를 띄우는 테스트의 로깅 보호 <b>한 곳</b> (P8-FIX-B2 ⑥ — P8-T05 리뷰 R1).
 *
 * <p>왜 필요한가: 테스트 JVM 의 Logback LoggerContext 는 하나다. prod 프로필 컨텍스트가 시작하면 Boot 의
 * {@code LoggingApplicationListener} 가 {@code logback-spring.xml} 의 prod 절(JSON)로 Logback 을 다시 구성하고, 그 컨텍스트가 닫힌 뒤에도
 * 그 Appender 가 남아 캐시된 다른 컨텍스트의 로그 형식이 바뀐다(패턴을 단언하는 {@code ProblemResponseTest} 등이 빨강 — P8-T05 에서 실제로
 * 새었다). 그래서 로그 형식 자체를 검사하지 않는 prod 컨텍스트는 시작하는 동안 {@link LoggingSystem#SYSTEM_PROPERTY} =
 * {@link LoggingSystem#NONE} 으로 JVM 의 로깅을 건드리지 않게 하고, 시작이 끝나면(실패해도) 이전 값으로 되돌린다 — 그 뒤의 컨텍스트는
 * 다시 Boot 로깅을 쓴다.
 *
 * <p>쓰는 곳 — prod 프로필 컨텍스트를 띄우는 테스트는 모두 이것을 쓴다:
 * <ul>
 *   <li>직접 시작하는 컨텍스트({@code SpringApplicationBuilder}): {@link #withoutTouchingJvmLogging(Supplier)} —
 *       {@code ProductionDatabaseTlsSupport}.</li>
 *   <li>{@code @SpringBootTest} + {@code @ActiveProfiles("prod")}: 클래스에 {@code @ExtendWith(ProductionContextLogging.Extension.class)}
 *       — {@code ForwardedClientIpHttpSecurityTest}. 컨텍스트는 테스트 인스턴스를 준비할 때 뜨므로(PER_METHOD 수명) 클래스의
 *       {@code beforeAll} 이 먼저다. {@code @Nested} 클래스에도 물려져 단계마다 자기가 본 값을 되돌린다.</li>
 * </ul>
 * 예외: prod 로그 형식을 검사하는 {@link ProductionLoggingIntegrationTest} 는 prod 로깅이 필요하므로 이것 대신
 * {@link BootLogging} 으로 구성하고 끝나면 기본 형식으로 되돌린다.
 */
public final class ProductionContextLogging {

    private ProductionContextLogging() {
    }

    /** {@code start} 동안만 JVM 의 로깅을 건드리지 않게 하고, 끝나면(예외여도) 이전 값으로 되돌린다. */
    public static <T> T withoutTouchingJvmLogging(Supplier<T> start) {
        String previous = suspend();
        try {
            return start.get();
        } finally {
            restore(previous);
        }
    }

    /** {@link LoggingSystem#NONE} 으로 바꾸고 이전 값(없으면 {@code null})을 돌려준다. */
    static String suspend() {
        return System.setProperty(LoggingSystem.SYSTEM_PROPERTY, LoggingSystem.NONE);
    }

    static void restore(String previous) {
        if (previous == null) {
            System.clearProperty(LoggingSystem.SYSTEM_PROPERTY);
        } else {
            System.setProperty(LoggingSystem.SYSTEM_PROPERTY, previous);
        }
    }

    /**
     * {@code @SpringBootTest} 용 — 클래스(와 {@code @Nested})의 테스트 동안 {@link LoggingSystem#NONE}. 단계마다 자기 저장소에 이전 값을
     * 두고 {@code afterAll} 에서 그 값으로 되돌린다(바깥 클래스가 마지막에 원래 값으로).
     */
    public static final class Extension implements BeforeAllCallback, AfterAllCallback {

        private static final ExtensionContext.Namespace NAMESPACE = ExtensionContext.Namespace.create(Extension.class);
        private static final String NOT_SET = "";

        @Override
        public void beforeAll(ExtensionContext context) {
            String previous = suspend();
            context.getStore(NAMESPACE).put(key(context), previous == null ? NOT_SET : previous);
        }

        @Override
        public void afterAll(ExtensionContext context) {
            String previous = context.getStore(NAMESPACE).remove(key(context), String.class);
            restore(previous == null || previous.equals(NOT_SET) ? null : previous);
        }

        private static String key(ExtensionContext context) {
            return context.getRequiredTestClass().getName();
        }
    }
}
