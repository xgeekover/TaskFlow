package com.taskflow.performance;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 시스템 load average(1·5·15분) — 같은 컴퓨터에서 다른 빌드가 돌면 수치가 흔들리므로 측정마다 앞뒤로 남긴다. macOS 는
 * {@code sysctl -n vm.loadavg}, 리눅스는 {@code /proc/loadavg}, 둘 다 안 되면 JVM 의 1분 값만(나머지는 NaN).
 *
 * @param one     1분 평균
 * @param five    5분 평균
 * @param fifteen 15분 평균
 */
record LoadAverage(double one, double five, double fifteen) {

    /** 1분 평균이 이보다 높으면 측정 전에 잠시 기다린다(작업 지시 — 다른 빌드가 도는 중). */
    static final double QUIET = 4.0;
    /** 한 번에 기다리는 최대 시간 — 그래도 높으면 그대로 재고 그 사실을 기록한다. */
    static final Duration MAX_WAIT = Duration.ofSeconds(60);
    /** JVM 하나(한 번의 perfTest)에서 기다리는 시간의 합 상한 — 오래 바쁜 컴퓨터에서 실행이 끝없이 늘지 않게. */
    static final Duration WAIT_BUDGET = Duration.ofMinutes(5);

    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)?");
    private static long waitedNanos;

    static LoadAverage read() {
        List<Double> values = fromSysctl();
        if (values.size() < 3) {
            values = fromProc();
        }
        if (values.size() >= 3) {
            return new LoadAverage(values.get(0), values.get(1), values.get(2));
        }
        return new LoadAverage(ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage(), Double.NaN,
                Double.NaN);
    }

    /**
     * 1분 평균이 {@link #QUIET} 이하가 될 때까지 최대 {@link #MAX_WAIT} 기다린다(5초 간격). 이 JVM 에서 기다린 합이 {@link #WAIT_BUDGET} 에
     * 닿으면 더 기다리지 않는다(기록만).
     */
    static synchronized Wait awaitQuiet() {
        LoadAverage before = read();
        LoadAverage now = before;
        long started = System.nanoTime();
        while (now.one() > QUIET && System.nanoTime() - started < MAX_WAIT.toNanos()
                && waitedNanos + (System.nanoTime() - started) < WAIT_BUDGET.toNanos()) {
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            now = read();
        }
        long waited = System.nanoTime() - started;
        waitedNanos += waited;
        return new Wait(before, now, Duration.ofNanos(waited).toSeconds());
    }

    String format() {
        return String.format(Locale.ROOT, "%.2f %.2f %.2f", one, five, fifteen);
    }

    private static List<Double> fromSysctl() {
        try {
            Process process = new ProcessBuilder("sysctl", "-n", "vm.loadavg").redirectErrorStream(true).start();
            if (!process.waitFor(3, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return List.of();
            }
            return numbers(new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return List.of();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        }
    }

    private static List<Double> fromProc() {
        try {
            return numbers(Files.readString(Path.of("/proc/loadavg")));
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }

    private static List<Double> numbers(String text) {
        List<Double> values = new ArrayList<>();
        Matcher matcher = NUMBER.matcher(text);
        while (matcher.find() && values.size() < 3) {
            values.add(Double.parseDouble(matcher.group().replace(',', '.')));
        }
        return values;
    }

    /** 측정 전 대기 결과 — 기다린 뒤에도 {@link #QUIET} 보다 높으면 {@link #stillHigh()}. */
    record Wait(LoadAverage before, LoadAverage after, long waitedSeconds) {

        boolean stillHigh() {
            return after.one() > QUIET;
        }
    }
}
