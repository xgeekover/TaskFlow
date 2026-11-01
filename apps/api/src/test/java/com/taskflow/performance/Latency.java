package com.taskflow.performance;

import java.util.Arrays;

/**
 * 순차 측정의 분포(ms) — 백분위는 최근접 순위(nearest-rank): 정렬한 값의 ⌈q·n⌉ 번째. n = 200 이면 p95 는 190번째, n = 20 이면 19번째다
 * (보간하지 않는다 — 실제로 관측된 값만 보고한다).
 */
record Latency(int runs, double min, double p50, double p95, double max, double mean) {

    static Latency of(long[] nanos) {
        if (nanos.length == 0) {
            throw new IllegalArgumentException("측정값이 없다");
        }
        double[] millis = Arrays.stream(nanos).mapToDouble(value -> value / 1e6).sorted().toArray();
        return new Latency(millis.length, millis[0], percentile(millis, 0.50), percentile(millis, 0.95),
                millis[millis.length - 1], Arrays.stream(millis).average().orElseThrow());
    }

    static double percentile(double[] sorted, double quantile) {
        int rank = (int) Math.ceil(quantile * sorted.length);
        return sorted[Math.max(0, Math.min(sorted.length, rank) - 1)];
    }
}
