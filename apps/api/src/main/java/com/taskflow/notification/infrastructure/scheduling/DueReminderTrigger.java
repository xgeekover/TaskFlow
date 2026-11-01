package com.taskflow.notification.infrastructure.scheduling;

import com.taskflow.notification.application.DueReminderService;
import com.taskflow.notification.application.DueReminderService.ChunkFailure;
import com.taskflow.notification.application.DueReminderService.DueReminderRun;
import com.taskflow.shared.domain.IdGenerator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * {@code @Scheduled} 트리거 — application 서비스 {@link DueReminderService#run} 만 부른다(ADR-012 §8, AR-10·AR-11: 트랜잭션은
 * application 에). 주기는 설정값 {@code taskflow.notification.due-reminder.fixed-delay}(기본 15분 — 끝난 뒤부터 잰다, 겹치지 않는다)·
 * {@code initial-delay}(기본 1분, D-073). 시간은 주입된 {@link Clock}.
 *
 * <p>작업 지표(ADR-012 §6): 실행마다 실행 ID 를 MDC {@code traceId} 자리에 두고(요청의 traceId 대신 — 로그 줄이 한 실행으로 묶인다)
 * 걸린 시간·청크·후보·생성 수·실패 청크를 남긴다. 실패 청크는 오류 종류만(메시지는 SQL·값을 담을 수 있다), 실행 전체가 실패하면 예외를
 * 기록하고 삼킨다 — 다음 주기가 다시 시도한다(dedupe 로 멱등).
 */
public class DueReminderTrigger {

    private static final Logger log = LoggerFactory.getLogger(DueReminderTrigger.class);
    private static final String TRACE_ID = "traceId";

    private final DueReminderService dueReminders;
    private final IdGenerator idGenerator;
    private final Clock clock;

    DueReminderTrigger(DueReminderService dueReminders, IdGenerator idGenerator, Clock clock) {
        this.dueReminders = dueReminders;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    @Scheduled(initialDelayString = "${taskflow.notification.due-reminder.initial-delay:1m}",
            fixedDelayString = "${taskflow.notification.due-reminder.fixed-delay:15m}")
    public void runDueReminders() {
        UUID runId = idGenerator.newId();
        MDC.put(TRACE_ID, runId.toString());
        Instant started = clock.instant();
        try {
            DueReminderRun run = dueReminders.run(started);
            long millis = Duration.between(started, clock.instant()).toMillis();
            log.info("due-reminder run {}: {} ms, chunks={}, candidates={}, created={}, failedChunks={}", runId, millis,
                    run.chunks(), run.candidates(), run.created(), run.failedChunks());
            for (ChunkFailure failure : run.failures()) {
                log.warn("due-reminder run {}: chunk {} failed ({}), tasks {}..{} — retried next run", runId,
                        failure.chunk(), failure.errorType(), failure.firstTaskId(), failure.lastTaskId());
            }
        } catch (RuntimeException e) {
            log.error("due-reminder run {} failed — retried next run", runId, e);
        } finally {
            MDC.remove(TRACE_ID);
        }
    }
}
