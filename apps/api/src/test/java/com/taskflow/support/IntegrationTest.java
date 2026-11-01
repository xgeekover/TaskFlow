package com.taskflow.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 통합 테스트 베이스 — 실제 MariaDB(Testcontainers 싱글턴, H2 금지) + 전체 Spring 컨텍스트 + MockMvc (D-030).
 * 같은 설정을 쓰는 테스트 클래스는 Spring 컨텍스트 캐시를 공유한다.
 *
 * <ul>
 *   <li>경계 가짜: {@link IntegrationTestBoundaries}(메일 발송을 기록만 한다).</li>
 *   <li>BCrypt 강도 4 — 테스트마다 사용자를 만들므로 강도 12(운영 기본 — D-012)면 해시가 실행 시간을 지배한다(테스트 전략 E-12·
 *       P-07). 기본값 12 는 {@code IdentitySettingsDefaultsTest} 가 따로 지킨다. 레이트 리밋 한도는 바꾸지 않는다(D-047 기본값 그대로
 *       — 테스트는 행위자마다 고유 IP·이메일로 키를 나눈다, DI-7).</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(IntegrationTestBoundaries.class)
public abstract class IntegrationTest {

    /** 통합 테스트 컨텍스트의 BCrypt 강도(운영 12). */
    public static final int TEST_BCRYPT_STRENGTH = 4;

    @DynamicPropertySource
    static void mariaDb(DynamicPropertyRegistry registry) {
        MariaDbTestContainer.registerDataSourceProperties(registry);
        registry.add("taskflow.security.bcrypt-strength", () -> TEST_BCRYPT_STRENGTH);
    }

    /**
     * 스케줄 작업은 테스트에서 자동으로 돌리지 않는다(테스트 전략 E-14 — 실행 시점이 비결정적이다): 마감 알림 트리거를 끄고
     * ({@code notification.infrastructure.scheduling} 구성이 빠진다) 테스트가 {@code DueReminderService} 를 직접 부른다(P6-T03).
     */
    @DynamicPropertySource
    static void scheduledJobs(DynamicPropertyRegistry registry) {
        registry.add("taskflow.notification.due-reminder.enabled", () -> false);
    }
}
