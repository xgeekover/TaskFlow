package com.taskflow.attachment.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.attachment.application.OrphanCleanupSettings;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * 고아 파일 정리 설정값 (P8-T22) — 실제 {@code application.yml} 의 기본값이 Queen 승인 값(꺼짐·드라이런·PT24H·500·03:30 UTC)이고, 하한을
 * 어기거나 cron 이 형식이 아니면 <b>정리가 꺼져 있어도</b> 기동하지 않는다. DB·저장소 없는 작은 컨텍스트.
 */
class OrphanCleanupConfigurationTest {

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer()) // 실제 application.yml
                .withUserConfiguration(OrphanCleanupConfiguration.class);
    }

    @Test
    void applicationYmlCarriesTheApprovedSafeDefaults() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(OrphanCleanupSettings.class)).isEqualTo(OrphanCleanupSettings.defaults())
                    .isEqualTo(new OrphanCleanupSettings(true, Duration.ofHours(24), 500));
            assertThat(context.getEnvironment().getProperty("taskflow.attachment.orphan-cleanup.enabled"))
                    .isEqualTo("false");
            assertThat(context.getEnvironment().getProperty("taskflow.attachment.orphan-cleanup.cron"))
                    .isEqualTo(OrphanCleanupSettings.DEFAULT_CRON);
        });
    }

    /** 값이 하나도 없어도(yml 밖) 같은 기본값 — 드라이런이 기본이다. */
    @Test
    void missingValuesFallBackToTheSameDefaults() {
        new ApplicationContextRunner().withUserConfiguration(OrphanCleanupConfiguration.class).run(context ->
                assertThat(context.getBean(OrphanCleanupSettings.class)).isEqualTo(OrphanCleanupSettings.defaults()));
    }

    @Test
    void valuesAtTheMinimumsAreAccepted() {
        runner().withPropertyValues("taskflow.attachment.orphan-cleanup.dry-run=false",
                "taskflow.attachment.orphan-cleanup.grace-period=1h",
                "taskflow.attachment.orphan-cleanup.max-deletions-per-run=1").run(context ->
                assertThat(context.getBean(OrphanCleanupSettings.class))
                        .isEqualTo(new OrphanCleanupSettings(false, Duration.ofHours(1), 1)));
    }

    /** 하한 위반·형식 오류는 기동 실패 — 정리가 꺼진 채로도(기본 — 켜는 날에야 드러나지 않게). 켠 채로는 {@code OrphanCleanupSchedulingTest}. */
    @Test
    void invalidSettingsRefuseStartupEvenWhenTheJobIsOff() {
        List<String[]> invalid = List.of(
                new String[] {"taskflow.attachment.orphan-cleanup.grace-period=PT59M", "grace-period"},
                new String[] {"taskflow.attachment.orphan-cleanup.grace-period=-PT24H", "grace-period"},
                new String[] {"taskflow.attachment.orphan-cleanup.grace-period=0s", "grace-period"},
                new String[] {"taskflow.attachment.orphan-cleanup.max-deletions-per-run=0", "max-deletions-per-run"},
                new String[] {"taskflow.attachment.orphan-cleanup.max-deletions-per-run=-5", "max-deletions-per-run"},
                new String[] {"taskflow.attachment.orphan-cleanup.cron=every night", "cron"},
                new String[] {"taskflow.attachment.orphan-cleanup.grace-period=soon", "grace-period"});
        for (String[] each : invalid) {
            runner().withPropertyValues(each[0]).run(context -> {
                assertThat(context).as(each[0]).hasFailed();
                assertThat(messages(context.getStartupFailure())).as(each[0]).contains(each[1]);
            });
        }
    }

    private static String messages(Throwable failure) {
        StringBuilder all = new StringBuilder();
        for (Throwable each = failure; each != null; each = each.getCause()) {
            all.append(each.getMessage()).append('\n');
        }
        return all.toString();
    }
}
