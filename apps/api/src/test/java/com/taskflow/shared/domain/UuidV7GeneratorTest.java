package com.taskflow.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class UuidV7GeneratorTest {

    private static final Instant NOW = Instant.parse("2026-10-25T08:00:00.123Z");

    @Test
    void setsVersion7AndRfcVariant() {
        UuidV7Generator generator = new UuidV7Generator(Clock.systemUTC(), new SecureRandom());

        for (int i = 0; i < 1_000; i++) {
            UUID id = generator.newId();
            assertThat(id.version()).isEqualTo(7);
            assertThat(id.variant()).isEqualTo(2); // IETF RFC 9562 variant (0b10)
            assertThat(id.toString()).matches("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
        }
    }

    @Test
    void encodesUnixMillisecondsInTheFirst48Bits() {
        UuidV7Generator generator = new UuidV7Generator(Clock.fixed(NOW, ZoneOffset.UTC), new SecureRandom());

        UUID id = generator.newId();

        assertThat(id.getMostSignificantBits() >>> 16).isEqualTo(NOW.toEpochMilli());
    }

    @Test
    void isStrictlyIncreasingInGenerationOrder() {
        UuidV7Generator generator = new UuidV7Generator(Clock.systemUTC(), new SecureRandom());

        assertStrictlyIncreasing(generate(generator, 20_000));
    }

    @Test
    void staysIncreasingWithinOneMillisecondBeyondTheCounterRange() {
        // 같은 밀리초에 카운터(12비트) 범위보다 많이 만들어도 순서가 유지된다 — 넘치면 타임스탬프를 1ms 앞당긴다.
        UuidV7Generator generator = new UuidV7Generator(Clock.fixed(NOW, ZoneOffset.UTC), new SecureRandom());

        List<UUID> ids = generate(generator, 10_000);

        assertStrictlyIncreasing(ids);
        assertThat(ids.getFirst().getMostSignificantBits() >>> 16).isEqualTo(NOW.toEpochMilli());
    }

    @Test
    void staysIncreasingWhenTheClockGoesBackwards() {
        MutableClock clock = new MutableClock(NOW);
        UuidV7Generator generator = new UuidV7Generator(clock, new SecureRandom());

        UUID before = generator.newId();
        clock.set(NOW.minusSeconds(5));
        UUID after = generator.newId();

        assertThat(after.toString()).isGreaterThan(before.toString());
    }

    @Test
    void isUniqueAcrossThreads() throws Exception {
        UuidV7Generator generator = new UuidV7Generator(Clock.systemUTC(), new SecureRandom());
        int threads = 8;
        int perThread = 25_000;
        Set<UUID> seen = ConcurrentHashMap.newKeySet();

        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            List<Future<List<UUID>>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(executor.submit(() -> generate(generator, perThread)));
            }
            for (Future<List<UUID>> future : futures) {
                List<UUID> ids = future.get();
                assertStrictlyIncreasing(ids); // 한 스레드가 받은 순서도 증가한다
                seen.addAll(ids);
            }
        }

        assertThat(seen).hasSize(threads * perThread);
    }

    @Test
    void separateGeneratorsWithTheSameClockDoNotCollide() {
        Clock fixed = Clock.fixed(NOW, ZoneOffset.UTC);
        Set<UUID> ids = ConcurrentHashMap.newKeySet();

        ids.addAll(generate(new UuidV7Generator(fixed, new SecureRandom()), 5_000));
        ids.addAll(generate(new UuidV7Generator(fixed, new SecureRandom()), 5_000));

        assertThat(ids).hasSize(10_000);
    }

    @Test
    void isDeterministicWithAFixedClockAndSeededRandom() {
        Clock fixed = Clock.fixed(NOW, ZoneOffset.UTC);

        List<UUID> first = generate(new UuidV7Generator(fixed, new SplittableRandom(42)), 10);
        List<UUID> second = generate(new UuidV7Generator(fixed, new SplittableRandom(42)), 10);

        assertThat(first).isEqualTo(second);
    }

    private static List<UUID> generate(IdGenerator generator, int count) {
        List<UUID> ids = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ids.add(generator.newId());
        }
        return ids;
    }

    /** 소문자 hex 문자열의 사전순 = 128비트 부호 없는 정수 순서 = DB 정렬 순서. */
    private static void assertStrictlyIncreasing(List<UUID> ids) {
        for (int i = 1; i < ids.size(); i++) {
            assertThat(ids.get(i).toString()).isGreaterThan(ids.get(i - 1).toString());
        }
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        MutableClock(Instant instant) {
            this.instant = instant;
        }

        void set(Instant instant) {
            this.instant = instant;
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
            return instant;
        }
    }
}
