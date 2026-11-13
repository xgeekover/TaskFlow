package com.taskflow.attachment.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 고아 첨부 파일 정리 설정값 ({@code application.yml} 의 {@code taskflow.attachment.orphan-cleanup.*}, P8-T22). 값이 없으면 Queen 이 승인한
 * 기본값을 쓴다({@code OrphanCleanupSettings} — 드라이런 true·PT24H·500·{@code 0 30 3 * * *} UTC). 켜고 끄는 {@code enabled}(기본 false —
 * {@code TASKFLOW_ATTACHMENT_ORPHANCLEANUP_ENABLED})는 스케줄 구성의 조건이 직접 읽는다({@code OrphanCleanupScheduling}).
 *
 * @param dryRun             지우지 않고 보고만(기본 true)
 * @param gracePeriod        이보다 최근에 수정된 파일은 건드리지 않는다(기본 PT24H, 하한 PT1H — 어기면 기동하지 않는다)
 * @param maxDeletionsPerRun 실행 한 번에 손대는 파일 수 상한(기본 500, 하한 1 — 어기면 기동하지 않는다)
 * @param cron               실행 시각(Spring cron 6필드, 시간대 UTC — 기본 매일 03:30 UTC). 형식이 아니면 기동하지 않는다
 */
@ConfigurationProperties("taskflow.attachment.orphan-cleanup")
public record OrphanCleanupProperties(Boolean dryRun, Duration gracePeriod, Integer maxDeletionsPerRun, String cron) {
}
