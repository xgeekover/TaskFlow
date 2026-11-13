package com.taskflow.attachment.infrastructure.config;

import com.taskflow.attachment.application.OrphanCleanupSettings;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.support.CronExpression;

/**
 * 고아 첨부 파일 정리의 설정값 → application 이 쓰는 값(P8-T22). 정리가 <b>꺼져 있어도</b> 늘 만들고 확인한다 — 하한(유예 PT1H·상한 1)을
 * 어기거나 cron 형식이 아니면 기동하지 않는다(켜는 날에야 드러나지 않게). 켜고 끄는 것은 {@code attachment.infrastructure.scheduling}
 * 의 조건이다.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OrphanCleanupProperties.class)
public class OrphanCleanupConfiguration {

    @Bean
    OrphanCleanupSettings orphanCleanupSettings(OrphanCleanupProperties properties) {
        String cron = properties.cron() == null ? OrphanCleanupSettings.DEFAULT_CRON : properties.cron();
        if (!CronExpression.isValidExpression(cron)) {
            throw new IllegalStateException("taskflow.attachment.orphan-cleanup.cron 이 cron 형식(초 분 시 일 월 요일)이 아니다: "
                    + cron);
        }
        return new OrphanCleanupSettings(
                properties.dryRun() == null || properties.dryRun(),
                properties.gracePeriod() == null ? OrphanCleanupSettings.DEFAULT_GRACE_PERIOD : properties.gracePeriod(),
                properties.maxDeletionsPerRun() == null ? OrphanCleanupSettings.DEFAULT_MAX_DELETIONS_PER_RUN
                        : properties.maxDeletionsPerRun());
    }
}
