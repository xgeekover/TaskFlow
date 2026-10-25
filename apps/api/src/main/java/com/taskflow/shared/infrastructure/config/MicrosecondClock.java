package com.taskflow.shared.infrastructure.config;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * 기준 시계의 시각을 마이크로초로 끊는 시계 — DATETIME(6) 정밀도와 같게 해 저장 전후 값이 정확히 같도록 한다.
 *
 * <p>JDK 의 {@code Clock.tick(base, Duration.ofNanos(1000))} 를 쓰지 않는 이유: 1ms 미만 tick 이면
 * {@code millis()} 가 {@code ArithmeticException: / by zero} 를 던진다(JDK 21.0.11 에서 재현 — {@code instant()} 만
 * 동작). {@code millis()} 를 부르는 코드(UUIDv7 생성기 등)가 터진다.
 */
final class MicrosecondClock extends Clock {

    private final Clock base;

    MicrosecondClock(Clock base) {
        this.base = Objects.requireNonNull(base, "base");
    }

    @Override
    public ZoneId getZone() {
        return base.getZone();
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return zone.equals(base.getZone()) ? this : new MicrosecondClock(base.withZone(zone));
    }

    @Override
    public long millis() {
        return base.millis();
    }

    @Override
    public Instant instant() {
        return base.instant().truncatedTo(ChronoUnit.MICROS);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof MicrosecondClock clock && base.equals(clock.base);
    }

    @Override
    public int hashCode() {
        return base.hashCode() ^ 0x5F3759DF;
    }

    @Override
    public String toString() {
        return "MicrosecondClock[" + base + "]";
    }
}
