package com.taskflow.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.shared.domain.RateLimitExceededException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

/** 고정 창 레이트 리밋 단위 검사 — 창 경계·Retry-After·되돌리기·여러 키 원자성·메모리 상한 (D-031, 테스트 전략 R-06). */
class RateLimiterTest {

    private static final Instant T0 = Instant.parse("2026-10-25T03:00:00Z");

    private final MutableClock clock = new MutableClock(T0);

    private RateLimiter limiter(int limit, Duration window, int maxTrackedKeys) {
        Map<RateLimitKey, RateLimitRules.Rule> rules = new EnumMap<>(RateLimitKey.class);
        for (RateLimitKey key : RateLimitKey.values()) {
            rules.put(key, new RateLimitRules.Rule(limit, window));
        }
        return new RateLimiter(clock, new RateLimitRules(rules, maxTrackedKeys));
    }

    @Test
    void allowsUpToTheLimitWithinAWindowAndThenRejectsWithRetryAfter() {
        RateLimiter limiter = limiter(3, Duration.ofMinutes(15), 100);
        for (int i = 0; i < 3; i++) {
            limiter.acquire(RateLimitKey.LOGIN_ACCOUNT, "user@example.com");
        }
        clock.advance(Duration.ofMinutes(5).plusMillis(1));

        assertThatThrownBy(() -> limiter.acquire(RateLimitKey.LOGIN_ACCOUNT, "user@example.com"))
                .isInstanceOfSatisfying(RateLimitExceededException.class,
                        e -> assertThat(e.retryAfterSeconds()).isEqualTo(600)); // 9분 59.999초 → 올림 600초
    }

    @Test
    void theWindowResetsExactlyAtItsEnd() {
        RateLimiter limiter = limiter(1, Duration.ofMinutes(10), 100);
        limiter.acquire(RateLimitKey.LOGIN_IP, "198.51.100.1");
        clock.advance(Duration.ofMinutes(10).minusMillis(1));
        assertThatThrownBy(() -> limiter.acquire(RateLimitKey.LOGIN_IP, "198.51.100.1"))
                .isInstanceOfSatisfying(RateLimitExceededException.class,
                        e -> assertThat(e.retryAfterSeconds()).as("1ms 남음 → 최소 1초").isEqualTo(1));
        clock.advance(Duration.ofMillis(1));
        limiter.acquire(RateLimitKey.LOGIN_IP, "198.51.100.1"); // 창 끝 = 새 창
    }

    /**
     * 세지 않는 이른 판정(P8-T02 리뷰 R2): 지금 창이 이미 찼을 때만 429(같은 Retry-After), 몇 번을 불러도 아무것도 세지 않고 창을 만들지
     * 않는다(추적 키 0). 창이 끝나면 통과한다. 다른 대상·대상 없음은 판정하지 않는다.
     */
    @Test
    void checkRefusesOnlyAFullWindowAndNeverCounts() {
        RateLimiter limiter = limiter(2, Duration.ofMinutes(1), 100);
        for (int i = 0; i < 5; i++) {
            limiter.check(RateLimitKey.TASK_CREATE_USER, "u1");
        }
        assertThat(limiter.trackedKeys()).as("이른 판정은 창을 만들지 않는다").isZero();

        limiter.acquire(RateLimitKey.TASK_CREATE_USER, "u1");
        for (int i = 0; i < 5; i++) {
            limiter.check(RateLimitKey.TASK_CREATE_USER, "u1"); // 1/2 — 통과, 세지 않는다
        }
        limiter.acquire(RateLimitKey.TASK_CREATE_USER, "u1"); // 이른 판정이 셌다면 여기서 429
        clock.advance(Duration.ofSeconds(20));

        assertThatThrownBy(() -> limiter.check(RateLimitKey.TASK_CREATE_USER, "u1"))
                .isInstanceOfSatisfying(RateLimitExceededException.class,
                        e -> assertThat(e.retryAfterSeconds()).isEqualTo(40));
        limiter.check(RateLimitKey.TASK_CREATE_USER, "u2");
        limiter.check(RateLimitKey.COMMENT_CREATE_USER, "u1");
        limiter.check(RateLimitKey.TASK_CREATE_USER, null);
        assertThat(limiter.trackedKeys()).isEqualTo(1);

        clock.advance(Duration.ofSeconds(40));
        limiter.check(RateLimitKey.TASK_CREATE_USER, "u1"); // 창 끝 = 통과
        limiter.acquire(RateLimitKey.TASK_CREATE_USER, "u1");
    }

    @Test
    void keysAreIndependentPerKeyAndSubject() {
        RateLimiter limiter = limiter(1, Duration.ofHours(1), 100);
        limiter.acquire(RateLimitKey.RESET_ACCOUNT, "a@example.com");
        limiter.acquire(RateLimitKey.RESET_ACCOUNT, "b@example.com");
        limiter.acquire(RateLimitKey.RESET_IP, "a@example.com");
        assertThatThrownBy(() -> limiter.acquire(RateLimitKey.RESET_ACCOUNT, "a@example.com"))
                .isInstanceOf(RateLimitExceededException.class);
    }

    @Test
    void refundGivesBackTheCountOnlyWithinTheSameWindow() {
        RateLimiter limiter = limiter(1, Duration.ofMinutes(10), 100);
        RateLimiter.Permit permit = limiter.acquire(RateLimitKey.LOGIN_ACCOUNT, "x@example.com");
        permit.refund();
        permit.refund(); // 두 번 되돌려도 한 번만
        RateLimiter.Permit second = limiter.acquire(RateLimitKey.LOGIN_ACCOUNT, "x@example.com");
        assertThatThrownBy(() -> limiter.acquire(RateLimitKey.LOGIN_ACCOUNT, "x@example.com"))
                .isInstanceOf(RateLimitExceededException.class);

        clock.advance(Duration.ofMinutes(10));
        limiter.acquire(RateLimitKey.LOGIN_ACCOUNT, "x@example.com"); // 새 창 1회 사용
        second.refund(); // 옛 창의 허가 — 새 창 카운터를 줄이지 않는다
        assertThatThrownBy(() -> limiter.acquire(RateLimitKey.LOGIN_ACCOUNT, "x@example.com"))
                .isInstanceOf(RateLimitExceededException.class);
    }

    @Test
    void multipleKeysAreCheckedTogetherAndNothingIsCountedWhenOneIsExhausted() {
        RateLimiter limiter = limiter(2, Duration.ofMinutes(10), 100);
        limiter.acquire(RateLimitKey.LOGIN_ACCOUNT, "victim@example.com");
        limiter.acquire(RateLimitKey.LOGIN_ACCOUNT, "victim@example.com");
        List<RateLimiter.Request> attempt = List.of(new RateLimiter.Request(RateLimitKey.LOGIN_IP, "203.0.113.9"),
                new RateLimiter.Request(RateLimitKey.LOGIN_ACCOUNT, "victim@example.com"));

        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> limiter.acquire(attempt)).isInstanceOf(RateLimitExceededException.class);
        }
        // IP 카운터는 하나도 오르지 않았다
        limiter.acquire(RateLimitKey.LOGIN_IP, "203.0.113.9");
        limiter.acquire(RateLimitKey.LOGIN_IP, "203.0.113.9");
    }

    @Test
    void nullSubjectsAreNotCounted() {
        RateLimiter limiter = limiter(1, Duration.ofMinutes(10), 100);
        for (int i = 0; i < 3; i++) {
            limiter.acquire(RateLimitKey.REGISTER_IP, null);
        }
        assertThat(limiter.trackedKeys()).isZero();
    }

    @Test
    void trackedKeysStayBoundedEvictingExpiredWindowsFirst() {
        RateLimiter limiter = limiter(5, Duration.ofMinutes(1), 10);
        for (int i = 0; i < 10; i++) {
            limiter.acquire(RateLimitKey.RESET_ACCOUNT, "old" + i + "@example.com");
        }
        clock.advance(Duration.ofMinutes(2));
        limiter.acquire(RateLimitKey.RESET_ACCOUNT, "new@example.com");
        assertThat(limiter.trackedKeys()).as("끝난 창 10개를 지웠다").isEqualTo(1);

        for (int i = 0; i < 50; i++) {
            limiter.acquire(RateLimitKey.RESET_ACCOUNT, "flood" + i + "@example.com");
        }
        assertThat(limiter.trackedKeys()).isLessThanOrEqualTo(10);
    }

    @Test
    void defaultRulesAreTheDecisionLogTable() {
        RateLimitRules defaults = RateLimitRules.defaults();
        // D-047 표 — 운영 기본값(설정값으로 바꿀 수 있다)
        assertThat(defaults.rule(RateLimitKey.LOGIN_IP)).isEqualTo(new RateLimitRules.Rule(20, Duration.ofMinutes(10)));
        assertThat(defaults.rule(RateLimitKey.LOGIN_ACCOUNT)).isEqualTo(new RateLimitRules.Rule(5, Duration.ofMinutes(15)));
        assertThat(defaults.rule(RateLimitKey.REGISTER_IP)).isEqualTo(new RateLimitRules.Rule(10, Duration.ofHours(1)));
        assertThat(defaults.rule(RateLimitKey.RESET_IP)).isEqualTo(new RateLimitRules.Rule(10, Duration.ofHours(1)));
        assertThat(defaults.rule(RateLimitKey.RESET_ACCOUNT)).isEqualTo(new RateLimitRules.Rule(3, Duration.ofHours(1)));
        assertThat(defaults.rule(RateLimitKey.PASSWORD_CHANGE_ACCOUNT))
                .isEqualTo(new RateLimitRules.Rule(5, Duration.ofMinutes(15)));
        assertThat(defaults.rule(RateLimitKey.MEMBER_ADD_ACTOR)).isEqualTo(new RateLimitRules.Rule(30, Duration.ofMinutes(10)));
        // 쓰기 한도 넷 — D-093(P8-T02), 사용자 기준
        assertThat(defaults.rule(RateLimitKey.COMMENT_CREATE_USER)).isEqualTo(new RateLimitRules.Rule(20, Duration.ofMinutes(1)));
        assertThat(defaults.rule(RateLimitKey.ATTACHMENT_UPLOAD_USER))
                .isEqualTo(new RateLimitRules.Rule(10, Duration.ofMinutes(1)));
        assertThat(defaults.rule(RateLimitKey.TASK_CREATE_USER)).isEqualTo(new RateLimitRules.Rule(60, Duration.ofMinutes(1)));
        assertThat(defaults.rule(RateLimitKey.PROJECT_CREATE_USER)).isEqualTo(new RateLimitRules.Rule(20, Duration.ofHours(1)));
        assertThat(RateLimitKey.values()).extracting(RateLimitKey::code).containsExactly("login:ip", "login:account",
                "register:ip", "reset:ip", "reset:account", "password-change:account", "member-add:actor",
                "comment-create:user", "attachment-upload:user", "task-create:user", "project-create:user");
    }

    @AfterEach
    void clearTransactionSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    /** 트랜잭션을 흉내 낸다 — 동기화를 켜고 {@code work} 를 부른 뒤 등록된 완료 콜백에 {@code status} 를 알린다. */
    private static void inTransaction(int status, Runnable work) {
        TransactionSynchronizationManager.initSynchronization();
        try {
            work.run();
            TransactionSynchronizationUtils.invokeAfterCompletion(TransactionSynchronizationManager.getSynchronizations(), status);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    /** D-093 쓰기 한도: 커밋된 쓰기만 센다 — 롤백(뒤 단계의 실패)·알 수 없는 결과면 되돌린다. 한도를 넘으면 429, 아무것도 올리지 않는다. */
    @Test
    void writePermitsCountOnlyCommittedTransactions() {
        RateLimiter limiter = limiter(2, Duration.ofMinutes(1), 100);
        for (int i = 0; i < 5; i++) {
            inTransaction(TransactionSynchronization.STATUS_ROLLED_BACK,
                    () -> limiter.acquireForWrite(RateLimitKey.TASK_CREATE_USER, "u1"));
            inTransaction(TransactionSynchronization.STATUS_UNKNOWN,
                    () -> limiter.acquireForWrite(RateLimitKey.TASK_CREATE_USER, "u1"));
        }
        inTransaction(TransactionSynchronization.STATUS_COMMITTED,
                () -> limiter.acquireForWrite(RateLimitKey.TASK_CREATE_USER, "u1"));
        inTransaction(TransactionSynchronization.STATUS_COMMITTED,
                () -> limiter.acquireForWrite(RateLimitKey.TASK_CREATE_USER, "u1"));

        assertThatThrownBy(() -> inTransaction(TransactionSynchronization.STATUS_ROLLED_BACK,
                () -> limiter.acquireForWrite(RateLimitKey.TASK_CREATE_USER, "u1")))
                .isInstanceOfSatisfying(RateLimitExceededException.class,
                        e -> assertThat(e.retryAfterSeconds()).isBetween(1L, 60L));
        // 거절된 시도는 아무것도 올리지 않았다 — 다른 키·다른 사용자는 그대로
        inTransaction(TransactionSynchronization.STATUS_COMMITTED,
                () -> limiter.acquireForWrite(RateLimitKey.TASK_CREATE_USER, "u2"));
        inTransaction(TransactionSynchronization.STATUS_COMMITTED,
                () -> limiter.acquireForWrite(RateLimitKey.COMMENT_CREATE_USER, "u1"));
        clock.advance(Duration.ofMinutes(1));
        inTransaction(TransactionSynchronization.STATUS_COMMITTED,
                () -> limiter.acquireForWrite(RateLimitKey.TASK_CREATE_USER, "u1"));
    }

    /** 되돌릴 시점(트랜잭션 완료)을 모르면 세지 않고 실패한다 — 설계 결함을 바로 드러낸다. */
    @Test
    void writePermitsRequireATransaction() {
        RateLimiter limiter = limiter(2, Duration.ofMinutes(1), 100);
        assertThatThrownBy(() -> limiter.acquireForWrite(RateLimitKey.PROJECT_CREATE_USER, "u1"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(limiter.trackedKeys()).isZero();
    }

    /** 테스트용 가변 시계 (테스트 전략 §3.2 — 단위 테스트에서만 시계를 움직인다). */
    static final class MutableClock extends Clock {

        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
