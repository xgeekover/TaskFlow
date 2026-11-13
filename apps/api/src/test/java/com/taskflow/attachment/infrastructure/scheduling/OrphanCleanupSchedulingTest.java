package com.taskflow.attachment.infrastructure.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.taskflow.attachment.application.OrphanFileCleanupService;
import com.taskflow.attachment.infrastructure.config.OrphanCleanupConfiguration;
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
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.scheduling.support.SimpleTriggerContext;

/**
 * 고아 파일 정리 트리거의 배선 (P8-T22, D-074 방식) — 실제 {@code application.yml} 로 <b>기본은 꺼짐</b>(트리거·{@code @EnableScheduling} 없음),
 * 켜면 자기 {@code @EnableScheduling} 으로 cron 하나(03:30 <b>UTC</b>)를 등록한다. DB·저장소 없는 작은 컨텍스트({@link ApplicationContextRunner}
 * — 서비스는 가짜, 공용 Spring 컨텍스트를 가르지 않는다 E-7). 마감 알림 구성은 넣지 않는다 — 그쪽 {@code @EnableScheduling} 에 기대지 않음을
 * 보인다.
 */
class OrphanCleanupSchedulingTest {

    private final OrphanFileCleanupService service = mock(OrphanFileCleanupService.class);

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer()) // 실제 application.yml
                .withUserConfiguration(OrphanCleanupConfiguration.class, OrphanCleanupScheduling.class)
                .withBean(OrphanFileCleanupService.class, () -> service)
                .withBean(IdGenerator.class, () -> UUID::randomUUID);
    }

    @Test
    void applicationYmlLeavesTheJobOffWithoutAnySchedulingBeans() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getEnvironment().getProperty(OrphanCleanupScheduling.ENABLED_PROPERTY)).isEqualTo("false");
            assertThat(context).doesNotHaveBean(OrphanCleanupScheduling.class);
            assertThat(context).doesNotHaveBean(OrphanCleanupTrigger.class);
            assertThat(context.getBeansOfType(ScheduledTaskHolder.class)).as("@EnableScheduling 도 없다").isEmpty();
        });
    }

    /** 켜면 cron 하나 — 기본 {@code 0 30 3 * * *}, 시간대 UTC: 2026-11-13T12:00Z 다음 실행은 2026-11-14T03:30Z(KST 였다면 11-13T18:30Z). */
    @Test
    void enablingRegistersOneDailyCronTaskAtThreeThirtyUtcWithItsOwnScheduling() {
        runner().withPropertyValues(OrphanCleanupScheduling.ENABLED_PROPERTY + "=true").run(context -> {
            assertThat(context).hasSingleBean(OrphanCleanupTrigger.class);
            CronTask task = singleCronTask(context.getBeansOfType(ScheduledTaskHolder.class).values().stream()
                    .flatMap(holder -> holder.getScheduledTasks().stream()).toList());
            assertThat(task.getExpression()).isEqualTo("0 30 3 * * *");
            Clock noon = Clock.fixed(Instant.parse("2026-11-13T12:00:00Z"), ZoneOffset.UTC);
            assertThat(task.getTrigger().nextExecution(new SimpleTriggerContext(noon)))
                    .isEqualTo(Instant.parse("2026-11-14T03:30:00Z"));
            assertThat(task.getRunnable().toString()).contains("runOrphanCleanup");
        });
    }

    @Test
    void theCronSettingMovesTheSchedule() {
        runner().withPropertyValues(OrphanCleanupScheduling.ENABLED_PROPERTY + "=true",
                "taskflow.attachment.orphan-cleanup.cron=0 30 18 * * *").run(context -> {
                    CronTask task = singleCronTask(context.getBeansOfType(ScheduledTaskHolder.class).values().stream()
                            .flatMap(holder -> holder.getScheduledTasks().stream()).toList());
                    assertThat(task.getExpression()).isEqualTo("0 30 18 * * *");
                    Clock noon = Clock.fixed(Instant.parse("2026-11-13T12:00:00Z"), ZoneOffset.UTC);
                    assertThat(task.getTrigger().nextExecution(new SimpleTriggerContext(noon)))
                            .isEqualTo(Instant.parse("2026-11-13T18:30:00Z"));
                });
    }

    /** 켠 채로도 하한 위반은 기동 실패 — 트리거가 위험한 값으로 돌지 않는다. */
    @Test
    void enabledWithSettingsBelowTheMinimumsRefusesStartup() {
        for (String invalid : List.of("taskflow.attachment.orphan-cleanup.grace-period=PT30M",
                "taskflow.attachment.orphan-cleanup.max-deletions-per-run=0",
                "taskflow.attachment.orphan-cleanup.cron=61 * * * * *")) {
            runner().withPropertyValues(OrphanCleanupScheduling.ENABLED_PROPERTY + "=true", invalid)
                    .run(context -> assertThat(context).as(invalid).hasFailed());
        }
    }

    @Test
    void theTriggerRunsTheServiceAndSurvivesAFailedRun() {
        OrphanCleanupTrigger trigger = new OrphanCleanupTrigger(service, UUID::randomUUID);

        trigger.runOrphanCleanup();
        verify(service).run();

        when(service.run()).thenThrow(new IllegalStateException("storage unreadable"));
        assertThatNoException().as("다음 실행이 다시 한다").isThrownBy(trigger::runOrphanCleanup);
    }

    private static CronTask singleCronTask(List<ScheduledTask> tasks) {
        assertThat(tasks).hasSize(1);
        assertThat(tasks.getFirst().getTask()).isInstanceOf(CronTask.class);
        return (CronTask) tasks.getFirst().getTask();
    }
}
