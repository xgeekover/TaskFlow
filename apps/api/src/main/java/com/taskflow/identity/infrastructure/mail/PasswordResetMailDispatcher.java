package com.taskflow.identity.infrastructure.mail;

import com.taskflow.identity.application.event.PasswordResetMailRequested;
import com.taskflow.identity.application.port.EmailSender;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 재설정 메일을 <b>요청 트랜잭션이 커밋된 뒤</b>, <b>별도 실행기에서</b> 보낸다 (D-044, overview §4.2 E7, AR-11c).
 *
 * <ul>
 *   <li>커밋 뒤({@code AFTER_COMMIT}) — 롤백된 토큰으로 메일이 나가지 않는다. 트랜잭션 밖에서 발행된 이벤트는 받지 않는다
 *       (fallbackExecution 끔).</li>
 *   <li>별도 실행기 — 요청 스레드가 SMTP 왕복을 기다리지 않는다. 동기로 보내면 "가입된 이메일"만 응답이 느려져 응답 시간으로
 *       계정 존재가 드러난다. AR-11b 가 리스너의 {@code @Async} 를 막으므로 이 클래스가 가진 실행기를 직접 쓴다(빈으로 내놓지
 *       않는다 — {@code Executor} 빈이 있으면 Boot 기본 {@code applicationTaskExecutor} 가 만들어지지 않는다).</li>
 *   <li>DB 를 쓰지 않는다(E7). 실패는 로그만 남긴다 — 사용자가 다시 요청한다. 로그에 토큰·링크·수신 주소를 넣지 않는다.
 *       MDC(traceId)를 실행기 스레드로 넘겨 실패 로그가 요청과 이어진다.</li>
 * </ul>
 */
@Component
public class PasswordResetMailDispatcher implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetMailDispatcher.class);

    private final PasswordResetMailComposer composer;
    private final EmailSender emailSender;
    private final ThreadPoolTaskExecutor executor;

    public PasswordResetMailDispatcher(PasswordResetMailComposer composer, EmailSender emailSender) {
        this.composer = composer;
        this.emailSender = emailSender;
        this.executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("reset-mail-");
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(500);
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.initialize();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMailRequested(PasswordResetMailRequested request) {
        Map<String, String> mdc = MDC.getCopyOfContextMap();
        try {
            executor.execute(() -> withMdc(mdc, () -> deliver(request)));
        } catch (TaskRejectedException rejected) {
            log.warn("Password reset mail for user {} was not queued (executor saturated)", request.userId());
        }
    }

    @Override
    public void destroy() {
        executor.shutdown();
    }

    private void deliver(PasswordResetMailRequested request) {
        try {
            emailSender.send(composer.compose(request));
        } catch (RuntimeException failure) {
            // 예외 메시지에는 수신 주소·SMTP 응답이 들어 있을 수 있다 — 종류만 남긴다.
            log.warn("Password reset mail delivery failed for user {}: {}", request.userId(),
                    failure.getClass().getSimpleName());
        }
    }

    private static void withMdc(Map<String, String> context, Runnable task) {
        if (context == null) {
            MDC.clear();
        } else {
            MDC.setContextMap(context);
        }
        try {
            task.run();
        } finally {
            MDC.clear();
        }
    }
}
