package com.taskflow.identity.application;

import com.taskflow.shared.domain.RateLimitExceededException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 단일 인스턴스 인메모리 <b>고정 창</b> 레이트 리밋 (D-031, ADR-005 §3.6). 키의 첫 요청 시각에서 창이 시작되고, 창이 끝나면
 * 카운터가 새로 시작한다. 시계는 주입된 {@link Clock} 이라 창 경계를 단위 테스트로 검증한다(테스트 전략 R-06).
 *
 * <ul>
 *   <li>{@link #acquire} 는 요청한 키들을 <b>한꺼번에</b> 검사한다: 하나라도 한도에 찼으면 아무 카운터도 올리지 않고 429
 *       ({@link RateLimitExceededException}, {@code Retry-After} = 가장 늦게 풀리는 창까지 남은 초). 모두 여유가 있으면 모두 1씩
 *       올린다. 시도 전에 세므로 동시 요청이 한도를 넘지 않는다.</li>
 *   <li>{@link Permit#refund()} — 세지 않아야 할 결과(성공한 로그인)의 카운터를 되돌린다. 같은 창일 때만 되돌린다.</li>
 *   <li>{@link #acquireForWrite} — 쓰기 한도(D-093): 지금 트랜잭션이 커밋되지 않으면 스스로 되돌린다. {@link #check} — 세지 않는
 *       이른 판정(창이 이미 찼을 때만 429).</li>
 *   <li>메모리 상한: 추적하는 키가 {@link RateLimitRules#maxTrackedKeys()} 를 넘으면 끝난 창부터 지우고, 그래도 넘으면 가장 먼저
 *       끝나는 창부터 지운다. 지워진 키의 카운터는 처음부터 다시 센다 — 키를 대량으로 만들어 남의 카운터를 지우려면 IP 키 한도에
 *       먼저 걸린다(위험 수용, 보고서).</li>
 * </ul>
 * 한계: 인스턴스마다 카운터가 따로라 N 개 인스턴스면 한도가 N 배이고, 재기동하면 초기화된다(D-031 — 다중 인스턴스는 공유 저장소).
 */
@Service
public class RateLimiter {

    /** 한 번의 요청에서 셀 키와 대상. 대상이 null 이면(요청 출처가 없는 실행 경로) 그 키는 세지 않는다. */
    public record Request(RateLimitKey key, String subject) {

        public Request {
            Objects.requireNonNull(key, "key");
        }
    }

    private final Clock clock;
    private final RateLimitRules rules;
    /** 키 → 현재 창. {@code this} 로 보호한다(연산이 짧아 한 잠금으로 충분하다). */
    private final Map<String, Window> windows = new HashMap<>();

    public RateLimiter(Clock clock, RateLimitRules rules) {
        this.clock = clock;
        this.rules = rules;
    }

    public RateLimitRules rules() {
        return rules;
    }

    public Permit acquire(RateLimitKey key, String subject) {
        return acquire(List.of(new Request(key, subject)));
    }

    /** @throws RateLimitExceededException 하나라도 한도에 찼을 때(이때는 어떤 카운터도 올리지 않는다) */
    public synchronized Permit acquire(List<Request> requests) {
        Instant now = clock.instant();
        List<String> keys = new ArrayList<>();
        List<Window> current = new ArrayList<>();
        long retryAfterSeconds = 0;
        for (Request request : requests) {
            if (request.subject() == null) {
                continue;
            }
            RateLimitRules.Rule rule = rules.rule(request.key());
            String key = request.key().code() + ":" + request.subject();
            Window window = windows.get(key);
            if (window == null || !now.isBefore(window.end)) {
                window = new Window(now.plus(rule.window()));
                windows.put(key, window);
            }
            if (window.count >= rule.limit()) {
                retryAfterSeconds = Math.max(retryAfterSeconds, secondsUntil(now, window.end));
            }
            keys.add(key);
            current.add(window);
        }
        if (retryAfterSeconds > 0) {
            throw new RateLimitExceededException(retryAfterSeconds);
        }
        current.forEach(window -> window.count++);
        evictIfNeeded(now);
        return new Permit(this, keys, current);
    }

    /**
     * 쓰기 한도 (D-093, P8-T02 — 댓글 작성·첨부 올리기·Task 생성·프로젝트 생성). 쓰기 서비스가 <b>지금 트랜잭션 안에서, 다른 판정
     * (인증·접근·요청 검증·개수 상한 …)을 모두 통과한 뒤</b> 부른다 — 다른 이유로 거절된 요청은 한도를 쓰지 않는다. 센 뒤 그 트랜잭션이
     * 커밋되지 않으면(뒤 단계의 실패·DB 오류·커밋 실패로 롤백) 이 요청이 올린 카운터를 되돌린다 — 실패한 쓰기는 세지 않는다(폼을 고쳐 다시
     * 보내도 막히지 않는다). 429 를 던지면 아무 카운터도 올리지 않았고, 호출자의 트랜잭션은 롤백되어 아무것도 쓰지 않는다.
     *
     * @throws RateLimitExceededException 한도에 찼을 때
     * @throws IllegalStateException 트랜잭션 동기화가 없을 때(설계 결함 — 되돌릴 시점을 알 수 없다)
     */
    public Permit acquireForWrite(RateLimitKey key, String subject) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("쓰기 한도는 트랜잭션 안에서만 센다: " + key.code());
        }
        Permit permit = acquire(key, subject);
        TransactionSynchronizationManager.registerSynchronization(new RefundUnlessCommitted(permit));
        return permit;
    }

    /**
     * 세지 않는 이른 판정 (P8-T02 리뷰 R2) — 쓰기 서비스가 <b>아무 일도 하기 전에</b>(판정·잠금·파일 받기·INSERT 전에) 부른다. 지금 창이
     * 이미 한도에 찼을 때만 {@link #acquire} 와 같은 429 를 던지고, 어떤 카운터도 올리지 않으며 창을 새로 만들지도 않는다(추적 키가
     * 늘지 않는다). 세는 것은 여전히 판정 순서의 마지막 {@link #acquireForWrite} 다 — 그래서 다른 이유로 거절된 요청은 한도를 쓰지 않고,
     * 이 판정을 통과한 동시 요청끼리는 그 마지막 판정이 한도를 지킨다. 대상이 null 이면 판정하지 않는다({@link Request} 와 같다).
     *
     * @throws RateLimitExceededException 지금 창이 이미 한도에 찼을 때({@code Retry-After} = 창이 끝날 때까지 남은 초)
     */
    public synchronized void check(RateLimitKey key, String subject) {
        Objects.requireNonNull(key, "key");
        if (subject == null) {
            return;
        }
        Window window = windows.get(key.code() + ":" + subject);
        Instant now = clock.instant();
        if (window != null && now.isBefore(window.end) && window.count >= rules.rule(key).limit()) {
            throw new RateLimitExceededException(secondsUntil(now, window.end));
        }
    }

    /** 트랜잭션이 끝날 때 커밋이 아니면(롤백·알 수 없음) 되돌린다. */
    private record RefundUnlessCommitted(Permit permit) implements TransactionSynchronization {

        @Override
        public void afterCompletion(int status) {
            if (status != STATUS_COMMITTED) {
                permit.refund();
            }
        }
    }

    /** 테스트용 — 추적 중인 키 수. */
    synchronized int trackedKeys() {
        return windows.size();
    }

    private synchronized void refund(List<String> keys, List<Window> acquired) {
        for (int i = 0; i < keys.size(); i++) {
            Window window = windows.get(keys.get(i));
            if (window == acquired.get(i) && window.count > 0) {
                window.count--;
            }
        }
    }

    private void evictIfNeeded(Instant now) {
        int max = rules.maxTrackedKeys();
        if (windows.size() <= max) {
            return;
        }
        Iterator<Window> expired = windows.values().iterator();
        while (expired.hasNext()) {
            if (!now.isBefore(expired.next().end)) {
                expired.remove();
            }
        }
        if (windows.size() <= max) {
            return;
        }
        int target = Math.max(1, (int) (max * 0.9));
        List<Map.Entry<String, Window>> oldestFirst = new ArrayList<>(windows.entrySet());
        oldestFirst.sort(Comparator.comparing(entry -> entry.getValue().end));
        for (Map.Entry<String, Window> entry : oldestFirst) {
            if (windows.size() <= target) {
                break;
            }
            windows.remove(entry.getKey());
        }
    }

    private static long secondsUntil(Instant now, Instant end) {
        long millis = Duration.between(now, end).toMillis();
        return Math.max(1, (millis + 999) / 1000);
    }

    private static final class Window {

        private final Instant end;
        private int count;

        private Window(Instant end) {
            this.end = end;
        }
    }

    /** 이번 요청이 올린 카운터 — 세지 않아야 할 결과면 {@link #refund()}. */
    public static final class Permit {

        private final RateLimiter limiter;
        private final List<String> keys;
        private final List<Window> windows;
        private boolean refunded;

        private Permit(RateLimiter limiter, List<String> keys, List<Window> windows) {
            this.limiter = limiter;
            this.keys = List.copyOf(keys);
            this.windows = List.copyOf(windows);
        }

        public void refund() {
            if (!refunded) {
                refunded = true;
                limiter.refund(keys, windows);
            }
        }
    }
}
