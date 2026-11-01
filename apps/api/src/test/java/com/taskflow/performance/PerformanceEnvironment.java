package com.taskflow.performance;

import com.github.dockerjava.api.model.Info;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.DockerClientFactory;

/**
 * 측정 환경 기록(테스트 전략 §12 "수치·하드웨어·Docker 자원·실행 시각") — 수치는 기계에 따라 달라지므로 함께 남긴다. 읽지 못한 항목은
 * "알 수 없음" 으로 적는다(측정을 막지 않는다).
 */
final class PerformanceEnvironment {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z", Locale.ROOT);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT);

    private PerformanceEnvironment() {
    }

    static String now() {
        return ZonedDateTime.now(ZoneId.of("Asia/Seoul")).format(TIME) + " (" + Instant.now().toString() + ")";
    }

    /** 표의 칸에 넣는 짧은 시각(Asia/Seoul). */
    static String clock() {
        return ZonedDateTime.now(ZoneId.of("Asia/Seoul")).format(CLOCK);
    }

    static List<String> describe(JdbcTemplate jdbc) {
        List<String> lines = new ArrayList<>();
        lines.add("시각: " + now());
        lines.add("OS: " + System.getProperty("os.name") + " " + System.getProperty("os.version") + " ("
                + System.getProperty("os.arch") + ")");
        lines.add("CPU: " + cpu() + " · 논리 코어 " + Runtime.getRuntime().availableProcessors());
        lines.add("RAM: " + gib(totalMemory()));
        lines.add("JVM: " + System.getProperty("java.vm.name") + " " + System.getProperty("java.runtime.version")
                + " · 최대 힙 " + Runtime.getRuntime().maxMemory() / (1024 * 1024) + " MiB · 기본 시간대 "
                + ZoneId.systemDefault());
        lines.add("Docker: " + docker());
        lines.add("MariaDB: " + mariaDb(jdbc));
        lines.add("load average(1·5·15분) 시작: " + LoadAverage.read().format());
        return lines;
    }

    private static String cpu() {
        String brand = exec("sysctl", "-n", "machdep.cpu.brand_string");
        if (brand != null && !brand.isBlank()) {
            return brand.strip();
        }
        try {
            return Files.readAllLines(Path.of("/proc/cpuinfo")).stream().filter(line -> line.startsWith("model name"))
                    .findFirst().map(line -> line.substring(line.indexOf(':') + 1).strip()).orElse("알 수 없음");
        } catch (IOException | RuntimeException e) {
            return "알 수 없음";
        }
    }

    private static long totalMemory() {
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
            return os.getTotalMemorySize();
        }
        return -1;
    }

    private static String docker() {
        try {
            Info info = DockerClientFactory.instance().client().infoCmd().exec();
            return info.getOperatingSystem() + " · 서버 " + info.getServerVersion() + " · CPU " + info.getNCPU()
                    + " · 메모리 " + gib(info.getMemTotal() == null ? -1 : info.getMemTotal()) + " · "
                    + info.getArchitecture();
        } catch (RuntimeException e) {
            return "알 수 없음 (" + e.getClass().getSimpleName() + ")";
        }
    }

    private static String mariaDb(JdbcTemplate jdbc) {
        try {
            Map<String, Object> row = jdbc.queryForMap("""
                    SELECT VERSION() AS version, @@innodb_buffer_pool_size AS pool, @@innodb_stats_method AS stats,
                           @@eq_range_index_dive_limit AS dive, @@transaction_isolation AS isolation
                    """);
            return row.get("version") + " · innodb_buffer_pool_size " + gib(((Number) row.get("pool")).longValue())
                    + " · innodb_stats_method " + row.get("stats") + " · eq_range_index_dive_limit " + row.get("dive")
                    + " · 서버 기본 격리 " + row.get("isolation");
        } catch (RuntimeException e) {
            return "알 수 없음 (" + e.getClass().getSimpleName() + ")";
        }
    }

    private static String gib(long bytes) {
        return bytes < 0 ? "알 수 없음" : String.format(Locale.ROOT, "%.2f GiB (%,d B)", bytes / (1024.0 * 1024 * 1024), bytes);
    }

    private static String exec(String... command) {
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            if (!process.waitFor(3, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            return process.exitValue() == 0
                    ? new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8) : null;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
