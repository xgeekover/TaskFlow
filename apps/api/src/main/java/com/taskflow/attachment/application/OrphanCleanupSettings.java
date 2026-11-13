package com.taskflow.attachment.application;

import java.time.Duration;
import java.util.Objects;

/**
 * 고아 첨부 파일 정리 설정값 ({@code application.yml} 의 {@code taskflow.attachment.orphan-cleanup.*} — infrastructure 가 만든다, P8-T22).
 * 하한을 어기면 만들 수 없다 — 기동하지 않는다(정리가 꺼져 있어도: 켜는 순간에야 드러나지 않게).
 *
 * @param dryRun             true 면 분류·보고만 하고 아무것도 지우지 않는다(기본 true — Queen 승인)
 * @param gracePeriod        이보다 최근에 수정된 파일은 건드리지 않는다 — 진행 중인 업로드(파일 이동 ↔ 메타데이터 커밋 사이)와의 경쟁을 막는다
 *                           (기본 PT24H, 하한 PT1H)
 * @param maxDeletionsPerRun 실행 한 번에 손대는(지우거나 지울 것으로 보고하는) 파일 수의 상한 — 나머지는 다음 실행으로 미룬다(기본 500, 하한 1)
 */
public record OrphanCleanupSettings(boolean dryRun, Duration gracePeriod, int maxDeletionsPerRun) {

    public static final Duration DEFAULT_GRACE_PERIOD = Duration.ofHours(24);
    public static final Duration MIN_GRACE_PERIOD = Duration.ofHours(1);
    public static final int DEFAULT_MAX_DELETIONS_PER_RUN = 500;
    public static final int MIN_MAX_DELETIONS_PER_RUN = 1;

    /**
     * 트리거의 기본 실행 시각 — 매일 03:30 <b>UTC</b>(KST 12:30). 시간대는 트리거가 UTC 로 고정한다: 서버 JVM 기본 시간대(이 Mac 은
     * Asia/Seoul, 컨테이너는 UTC)에 따라 실행 시각이 달라지지 않게(시각은 UTC 로 다룬다 — D-007). 한국 새벽에 돌리려면 cron 만 바꾼다
     * (예: {@code 0 30 18 * * *} = KST 03:30).
     */
    public static final String DEFAULT_CRON = "0 30 3 * * *";

    public OrphanCleanupSettings {
        Objects.requireNonNull(gracePeriod, "gracePeriod");
        if (gracePeriod.compareTo(MIN_GRACE_PERIOD) < 0) {
            throw new IllegalArgumentException("taskflow.attachment.orphan-cleanup.grace-period 는 " + MIN_GRACE_PERIOD
                    + " 이상: " + gracePeriod);
        }
        if (maxDeletionsPerRun < MIN_MAX_DELETIONS_PER_RUN) {
            throw new IllegalArgumentException("taskflow.attachment.orphan-cleanup.max-deletions-per-run 은 "
                    + MIN_MAX_DELETIONS_PER_RUN + " 이상: " + maxDeletionsPerRun);
        }
    }

    /** 기본값 — 드라이런, 24시간, 500. */
    public static OrphanCleanupSettings defaults() {
        return new OrphanCleanupSettings(true, DEFAULT_GRACE_PERIOD, DEFAULT_MAX_DELETIONS_PER_RUN);
    }
}
