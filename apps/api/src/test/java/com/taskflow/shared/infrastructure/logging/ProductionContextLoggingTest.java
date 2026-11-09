package com.taskflow.shared.infrastructure.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.boot.logging.LoggingSystem;

/**
 * P8-FIX-B2 ⑥ — {@link ProductionContextLogging}: prod 컨텍스트가 시작하는 동안만 {@link LoggingSystem#NONE} 이고, 끝나면(실패해도)
 * 이전 값으로 돌아간다 — 그 뒤의 컨텍스트는 다시 Boot 로깅을 쓴다. 실제 효과(캐시된 컨텍스트의 로그 형식이 그대로)는 전체 빌드에서
 * {@code ProblemResponseTest}·로깅 테스트가 녹색인 것으로 본다.
 */
class ProductionContextLoggingTest {

    private String original;

    @BeforeEach
    void rememberTheJvmValue() {
        original = System.getProperty(LoggingSystem.SYSTEM_PROPERTY);
    }

    @AfterEach
    void restoreTheJvmValue() {
        ProductionContextLogging.restore(original);
    }

    @Test
    void theStartRunsWithoutBootLoggingAndThePreviousValueComesBack() {
        System.clearProperty(LoggingSystem.SYSTEM_PROPERTY);

        String during = ProductionContextLogging.withoutTouchingJvmLogging(
                () -> System.getProperty(LoggingSystem.SYSTEM_PROPERTY));

        assertThat(during).isEqualTo(LoggingSystem.NONE);
        assertThat(System.getProperty(LoggingSystem.SYSTEM_PROPERTY)).as("없던 값은 다시 없다(Boot 기본 로깅)").isNull();
    }

    @Test
    void aFailedStartAlsoRestoresThePreviousValue() {
        System.setProperty(LoggingSystem.SYSTEM_PROPERTY, "custom.LoggingSystem");

        assertThatIllegalStateException().isThrownBy(() -> ProductionContextLogging.withoutTouchingJvmLogging(() -> {
            throw new IllegalStateException("기동 실패");
        }));

        assertThat(System.getProperty(LoggingSystem.SYSTEM_PROPERTY)).isEqualTo("custom.LoggingSystem");
    }

    @Nested
    class AsAJUnitExtension {

        private final ProductionContextLogging.Extension extension = new ProductionContextLogging.Extension();

        @Test
        void eachLevelRestoresWhatItSawAndTheOuterClassRestoresTheOriginal() {
            System.clearProperty(LoggingSystem.SYSTEM_PROPERTY);
            ExtensionContext outer = context(ProductionContextLoggingTest.class);
            ExtensionContext nested = context(AsAJUnitExtension.class);

            extension.beforeAll(outer);
            assertThat(System.getProperty(LoggingSystem.SYSTEM_PROPERTY)).isEqualTo(LoggingSystem.NONE);
            extension.beforeAll(nested);
            extension.afterAll(nested);
            assertThat(System.getProperty(LoggingSystem.SYSTEM_PROPERTY)).as("@Nested 뒤 — 바깥 클래스는 아직 진행 중")
                    .isEqualTo(LoggingSystem.NONE);
            extension.afterAll(outer);

            assertThat(System.getProperty(LoggingSystem.SYSTEM_PROPERTY)).as("바깥 클래스 뒤 — 원래 값(없음)").isNull();
        }

        @Test
        void aValueSetBeforeTheClassComesBack() {
            System.setProperty(LoggingSystem.SYSTEM_PROPERTY, "custom.LoggingSystem");
            ExtensionContext outer = context(ProductionContextLoggingTest.class);

            extension.beforeAll(outer);
            extension.afterAll(outer);

            assertThat(System.getProperty(LoggingSystem.SYSTEM_PROPERTY)).isEqualTo("custom.LoggingSystem");
        }

        /** 자기 저장소를 가진 단계(클래스 하나) — JUnit 이 단계마다 주는 것과 같다. */
        private ExtensionContext context(Class<?> testClass) {
            Map<Object, Object> values = new HashMap<>();
            ExtensionContext.Store store = mock(ExtensionContext.Store.class);
            doAnswer(call -> values.put(call.getArgument(0), call.getArgument(1))).when(store).put(any(), any());
            when(store.remove(any(), eq(String.class))).thenAnswer(call -> (String) values.remove(call.getArgument(0)));
            ExtensionContext context = mock(ExtensionContext.class);
            when(context.getStore(any())).thenReturn(store);
            doAnswer(call -> testClass).when(context).getRequiredTestClass();
            return context;
        }
    }
}
