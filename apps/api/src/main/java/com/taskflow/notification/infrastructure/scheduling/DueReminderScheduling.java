package com.taskflow.notification.infrastructure.scheduling;

import com.taskflow.notification.application.DueReminderService;
import com.taskflow.shared.domain.IdGenerator;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 마감 임박·지연 알림 작업의 스케줄 구성 (ADR-012 §3.6·§3.10, D-032·D-073). {@code taskflow.notification.due-reminder.enabled} 가
 * {@code false} 면 이 구성 전체가 빠진다 — {@code @EnableScheduling} 도 트리거 빈도 없다(통합 테스트는 끄고
 * {@code DueReminderService} 를 직접 부른다 — 테스트 전략 E-14, 운영·개발 실행의 기본은 켜짐).
 *
 * <p>단일 인스턴스 가정이다 — 여러 인스턴스가 동시에 돌아도 dedupe 로 결과는 같지만 작업이 인스턴스 수만큼 돈다(다중 인스턴스 전환 시
 * ShedLock — ADR-012 §3.10). 스케줄러 스레드는 Boot 기본(1개)이고 Spring Session 의 세션 정리는 자기 스케줄러를 쓴다.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnBooleanProperty(name = DueReminderScheduling.ENABLED_PROPERTY, matchIfMissing = true)
public class DueReminderScheduling {

    /** 켜고 끄는 설정 — 환경 변수로는 {@code TASKFLOW_NOTIFICATION_DUEREMINDER_ENABLED}(완화 바인딩). */
    public static final String ENABLED_PROPERTY = "taskflow.notification.due-reminder.enabled";

    @Bean
    DueReminderTrigger dueReminderTrigger(DueReminderService dueReminders, IdGenerator idGenerator, Clock clock) {
        return new DueReminderTrigger(dueReminders, idGenerator, clock);
    }
}
