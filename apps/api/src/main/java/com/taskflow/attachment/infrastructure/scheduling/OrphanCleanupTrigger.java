package com.taskflow.attachment.infrastructure.scheduling;

import com.taskflow.attachment.application.OrphanCleanupSettings;
import com.taskflow.attachment.application.OrphanFileCleanupService;
import com.taskflow.shared.domain.IdGenerator;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * {@code @Scheduled} 트리거 — application 서비스 {@link OrphanFileCleanupService#run} 만 부른다(AR-16a·b — 일과 안전장치는 서비스에).
 * 실행 시각은 설정값 {@code taskflow.attachment.orphan-cleanup.cron}(기본 {@value OrphanCleanupSettings#DEFAULT_CRON} — 매일 03:30)이고
 * 시간대는 <b>UTC 고정</b>이다(서버 JVM 기본 시간대에 따라 달라지지 않게 — {@link OrphanCleanupSettings#DEFAULT_CRON}).
 *
 * <p>실행마다 실행 ID 를 MDC {@code traceId} 자리에 둔다(로그 줄이 한 실행으로 묶인다). 요약은 서비스가 남긴다. 실행 전체가 실패하면 오류
 * 종류만 남기고 삼킨다 — 다음 실행이 다시 한다(메시지·스택은 경로·SQL 을 담을 수 있다 — 로그는 키와 수만). 오류 종류는 최상위 예외의 클래스와
 * 근본 원인(마지막 {@code getCause()})의 클래스 둘 — 저장소 오류는 {@code UncheckedIOException} 으로 감싸여 오므로 원인 클래스가 있어야
 * 권한·없음·DB 오류를 가른다(P8-FIX-B8, T22 리뷰 R3).
 */
public class OrphanCleanupTrigger {

    private static final Logger log = LoggerFactory.getLogger(OrphanCleanupTrigger.class);
    private static final String TRACE_ID = "traceId";

    private final OrphanFileCleanupService cleanup;
    private final IdGenerator idGenerator;

    OrphanCleanupTrigger(OrphanFileCleanupService cleanup, IdGenerator idGenerator) {
        this.cleanup = cleanup;
        this.idGenerator = idGenerator;
    }

    @Scheduled(cron = "${taskflow.attachment.orphan-cleanup.cron:" + OrphanCleanupSettings.DEFAULT_CRON + "}", zone = "UTC")
    public void runOrphanCleanup() {
        UUID runId = idGenerator.newId();
        MDC.put(TRACE_ID, runId.toString());
        try {
            cleanup.run();
        } catch (RuntimeException e) {
            log.error("orphan-cleanup run {} failed ({}; root cause {}) — retried next run", runId,
                    e.getClass().getName(), rootCause(e).getClass().getName());
        } finally {
            MDC.remove(TRACE_ID);
        }
    }

    /** {@code getCause()} 사슬의 마지막 — 원인이 없으면 자기 자신. 순환이면 이미 본 예외로 돌아가기 전에서 멈춘다. 메시지는 읽지 않는다. */
    static Throwable rootCause(Throwable failure) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(failure);
        Throwable current = failure;
        while (current.getCause() != null && seen.add(current.getCause())) {
            current = current.getCause();
        }
        return current;
    }
}
