package com.taskflow.attachment.infrastructure.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.taskflow.attachment.application.OrphanFileCleanupService;
import com.taskflow.attachment.infrastructure.config.OrphanCleanupConfiguration;
import com.taskflow.notification.application.DueReminderService;
import com.taskflow.notification.infrastructure.scheduling.DueReminderScheduling;
import com.taskflow.notification.infrastructure.scheduling.DueReminderTrigger;
import com.taskflow.shared.domain.IdGenerator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.scheduling.config.Task;

/**
 * 두 예약 작업을 한 컨텍스트에 함께 켠다 (P8-FIX-B8 — T22 리뷰 R7). 고아 파일 정리(켬)와 마감 알림(실제 {@code application.yml} — 기본 켬)은
 * 각자 {@code @EnableScheduling} 을 들고 있지만 스케줄링 구성은 한 번만 들어온다: 모든 {@link ScheduledTaskHolder} 를 합쳐 cron 작업
 * 하나(정리)와 고정 지연 작업 하나(알림) — 어느 작업도 두 번 잡히거나 빠지지 않는다. DB·저장소 없는 작은 컨텍스트(서비스는 가짜 — E-7,
 * 공용 Spring 컨텍스트를 가르지 않는다). 각 작업 혼자의 배선은 {@code OrphanCleanupSchedulingTest}·{@code DueReminderSchedulingTest}.
 */
class ScheduledJobsTogetherTest {

    private static final Instant NOW = Instant.parse("2026-11-14T12:00:00Z");

    @Test
    void bothJobsTogetherRegisterExactlyOneCronTaskAndOneFixedDelayTask() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer()) // 실제 application.yml
                .withUserConfiguration(OrphanCleanupConfiguration.class, OrphanCleanupScheduling.class,
                        DueReminderScheduling.class)
                .withBean(OrphanFileCleanupService.class, () -> mock(OrphanFileCleanupService.class))
                .withBean(DueReminderService.class, () -> mock(DueReminderService.class))
                .withBean(IdGenerator.class, () -> UUID::randomUUID)
                .withBean(Clock.class, () -> Clock.fixed(NOW, ZoneOffset.UTC))
                .withPropertyValues(OrphanCleanupScheduling.ENABLED_PROPERTY + "=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(OrphanCleanupTrigger.class);
                    assertThat(context).hasSingleBean(DueReminderTrigger.class);
                    List<Task> tasks = context.getBeansOfType(ScheduledTaskHolder.class).values().stream()
                            .flatMap(holder -> holder.getScheduledTasks().stream()).map(ScheduledTask::getTask).toList();

                    assertThat(tasks).as("작업 둘 — 두 번 잡힌 것도, 빠진 것도 없다").hasSize(2);
                    assertThat(tasks).filteredOn(CronTask.class::isInstance).singleElement()
                            .satisfies(task -> assertThat(task.getRunnable().toString()).contains("runOrphanCleanup"));
                    assertThat(tasks).filteredOn(FixedDelayTask.class::isInstance).singleElement()
                            .satisfies(task -> assertThat(task.getRunnable().toString()).contains("runDueReminders"));
                });
    }
}
