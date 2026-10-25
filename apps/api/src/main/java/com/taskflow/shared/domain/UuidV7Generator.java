package com.taskflow.shared.domain;

import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.random.RandomGenerator;

/**
 * RFC 9562 UUID version 7 생성기 (D-006).
 *
 * <pre>
 *  0                   1                   2                   3
 *  unix_ts_ms (48) | ver=0b0111 (4) | rand_a (12) | var=0b10 (2) | rand_b (62)
 * </pre>
 *
 * <p>같은 인스턴스가 만든 ID 는 엄격히 증가한다: rand_a 를 RFC 9562 §6.2 Method 1 의 카운터로 쓴다.
 * 밀리초가 바뀌면 카운터를 0~2047 사이 난수로 시작하고(같은 밀리초 안에서 최소 2048 개 보장), 같은 밀리초이거나
 * 시계가 뒤로 가면 카운터를 올린다. 카운터가 넘치면 타임스탬프를 1ms 앞당겨 순서를 지킨다.
 * rand_b 62비트는 매번 새 난수라 여러 인스턴스(프로세스) 사이의 유일성을 보장한다.
 *
 * <p>스레드 안전. 시계와 난수원을 주입받으므로 테스트에서 결정적으로 만들 수 있다.
 */
public final class UuidV7Generator implements IdGenerator {

    private static final long TIMESTAMP_MASK = 0xFFFF_FFFF_FFFFL;
    private static final long MAX_COUNTER = 0xFFFL;
    private static final int COUNTER_SEED_BOUND = 0x800;
    private static final long VERSION_7 = 0x7L << 12;
    private static final long VARIANT_RFC = 0x8000_0000_0000_0000L;
    private static final long RAND_B_MASK = 0x3FFF_FFFF_FFFF_FFFFL;

    private final Clock clock;
    private final RandomGenerator random;
    private final Lock lock = new ReentrantLock();

    private long lastMillis = Long.MIN_VALUE;
    private long counter;

    public UuidV7Generator(Clock clock, RandomGenerator random) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.random = Objects.requireNonNull(random, "random");
    }

    @Override
    public UUID newId() {
        long millis;
        long sequence;
        long randomBits;
        lock.lock();
        try {
            long now = clock.millis();
            if (now > lastMillis) {
                lastMillis = now;
                counter = random.nextInt(COUNTER_SEED_BOUND);
            } else if (++counter > MAX_COUNTER) {
                lastMillis++;
                counter = random.nextInt(COUNTER_SEED_BOUND);
            }
            millis = lastMillis;
            sequence = counter;
            randomBits = random.nextLong();
        } finally {
            lock.unlock();
        }
        long mostSignificant = ((millis & TIMESTAMP_MASK) << 16) | VERSION_7 | sequence;
        long leastSignificant = VARIANT_RFC | (randomBits & RAND_B_MASK);
        return new UUID(mostSignificant, leastSignificant);
    }
}
