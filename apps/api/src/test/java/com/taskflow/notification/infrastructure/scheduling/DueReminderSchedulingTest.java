package com.taskflow.notification.infrastructure.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.taskflow.notification.application.DueReminderService;
import com.taskflow.notification.application.DueReminderService.DueReminderRun;
import com.taskflow.shared.domain.IdGenerator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;

/**
 * 스케줄 트리거 배선 (ADR-012 §3.6·§8, D-073) — 통합 테스트 컨텍스트는 트리거를 끄므로(E-14) 실제 {@code application.yml} 로 켜졌을 때의
 * 등록(주기 15분·첫 실행 1분, {@code @EnableScheduling})과 끄는 설정을 DB 없는 작은 컨텍스트({@link ApplicationContextRunner})로 본다.
 * 공용 Spring 컨텍스트를 만들지 않는다(E-7 — 캐시를 가르지 않는다). 트리거 자체는 서비스만 부르고 실패를 삼킨다.
 */
class DueReminderSchedulingTest {

    private static final Instant NOW = Instant.parse("2026-10-25T03:00:00Z");

    private final DueReminderService service = mock(DueReminderService.class);

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer()) // 실제 application.yml
                .withUserConfiguration(DueReminderScheduling.class)
                .withBean(DueReminderService.class, () -> service)
                .withBean(IdGenerator.class, () -> UUID::randomUUID)
                .withBean(Clock.class, () -> Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void applicationYmlEnablesAFixedDelayTriggerOfFifteenMinutesAfterOneMinute() {
        runner().run(context -> {
            assertThat(context).hasSingleBean(DueReminderTrigger.class);
            List<ScheduledTask> tasks = context.getBeansOfType(ScheduledTaskHolder.class).values().stream()
                    .flatMap(holder -> holder.getScheduledTasks().stream()).toList();
            assertThat(tasks).hasSize(1);
            assertThat(tasks.getFirst().getTask()).isInstanceOfSatisfying(FixedDelayTask.class, task -> {
                assertThat(task.getIntervalDuration()).isEqualTo(Duration.ofMinutes(15));
                assertThat(task.getInitialDelayDuration()).isEqualTo(Duration.ofMinutes(1));
                assertThat(task.getRunnable().toString()).contains("runDueReminders");
            });
        });
    }

    @Test
    void theSwitchRemovesTheTriggerAndScheduling() {
        runner().withPropertyValues("taskflow.notification.due-reminder.enabled=false").run(context -> {
            assertThat(context).doesNotHaveBean(DueReminderTrigger.class);
            assertThat(context.getBeansOfType(ScheduledTaskHolder.class)).as("@EnableScheduling 도 빠진다").isEmpty();
        });
    }

    @Test
    void theTriggerRunsTheServiceAtTheClocksInstantAndSurvivesAFailedRun() {
        DueReminderTrigger trigger = new DueReminderTrigger(service, UUID::randomUUID, Clock.fixed(NOW, ZoneOffset.UTC));
        when(service.run(any())).thenReturn(new DueReminderRun(1, 2, 2, List.of()));

        trigger.runDueReminders();
        verify(service).run(NOW);

        when(service.run(any())).thenThrow(new IllegalStateException("db down"));
        assertThatNoException().as("다음 주기가 다시 시도한다").isThrownBy(trigger::runDueReminders);
    }
}
