package com.taskflow.performance;

import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Info;
import com.taskflow.support.MariaDbTestContainer;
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
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.DockerClientFactory;

/**
 * 측정 환경 기록(테스트 전략 §12 "수치·하드웨어·Docker 자원·실행 시각") — 수치는 기계에 따라 달라지므로 함께 남긴다. 읽지 못한 항목은
 * "알 수 없음" 으로 적는다(측정을 막지 않는다).
 *
 * <p>"Docker" 줄은 데몬 전체의 CPU·메모리이고, "MariaDB 컨테이너 상한" 줄은 측정 DB 컨테이너가 실제로 받은 상한이다(D-137 의 메모리·스왑·CPU
 * 상한과 데이터 디렉터리 — 시작된 싱글턴의 Docker inspect 에서 읽는다. 상수가 아니라 데몬이 적용한 값이다 — CPU 는 데몬 CPU 수로 줄어든다).
 * load average 는 이 JVM 이 도는 기계의 값이다(Docker 호스트가 다른 기계면 그 호스트의 부하가 아니다). 호스트 이름은 적지 않는다.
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
        lines.add("MariaDB 컨테이너 상한(Docker inspect): " + startedContainerLimits());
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

    /** 시작된 공용 싱글턴(측정 DB)의 inspect 에서 읽은 상한 — 읽지 못하면 "알 수 없음"(측정을 막지 않는다). */
    private static String startedContainerLimits() {
        try {
            return containerLimits(MariaDbTestContainer.started().getContainerInfo().getHostConfig());
        } catch (RuntimeException e) {
            return "알 수 없음 (" + e.getClass().getSimpleName() + ")";
        }
    }

    /**
     * 컨테이너 HostConfig 의 상한을 한 줄로 — 메모리(MiB), 스왑({@code MemorySwap = Memory} 면 "없음"), CPU({@code NanoCPUs}),
     * 데이터 디렉터리({@value MariaDbTestContainer#DATA_DIRECTORY} 의 tmpfs 와 그 크기, 없으면 디스크). Docker 는 상한이 없을 때 0 을
     * 돌려준다("상한 없음"), 값이 비어 있으면 "알 수 없음". 예외를 던지지 않는다.
     */
    static String containerLimits(HostConfig hostConfig) {
        if (hostConfig == null) {
            return "알 수 없음";
        }
        Long memory = hostConfig.getMemory();
        return "메모리 " + memory(memory) + " · 스왑 " + swap(memory, hostConfig.getMemorySwap()) + " · CPU "
                + cpus(hostConfig.getNanoCPUs()) + " · 데이터 디렉터리 " + dataDirectory(hostConfig.getTmpFs());
    }

    private static String memory(Long bytes) {
        if (bytes == null || bytes < 0) {
            return "알 수 없음";
        }
        return bytes == 0 ? "상한 없음" : mib(bytes);
    }

    private static String swap(Long memory, Long memorySwap) {
        if (memorySwap == null) {
            return "알 수 없음";
        }
        if (memorySwap == -1) {
            return "상한 없음";
        }
        if (memory == null || memory <= 0) {
            return memorySwap == 0 ? "상한 없음" : "메모리+스왑 " + mib(memorySwap);
        }
        if (memorySwap == 0) {
            return "Docker 기본값(MemorySwap 미설정 — 메모리만큼 더)";
        }
        return memorySwap.equals(memory) ? "없음 (MemorySwap = Memory)" : mib(memorySwap - memory);
    }

    private static String cpus(Long nanoCpus) {
        if (nanoCpus == null || nanoCpus < 0) {
            return "알 수 없음";
        }
        if (nanoCpus == 0) {
            return "상한 없음";
        }
        return nanoCpus % 1_000_000_000L == 0 ? String.valueOf(nanoCpus / 1_000_000_000L)
                : String.format(Locale.ROOT, "%.2f", nanoCpus / 1_000_000_000.0);
    }

    private static String dataDirectory(Map<String, String> tmpfs) {
        String options = tmpfs == null ? null : tmpfs.get(MariaDbTestContainer.DATA_DIRECTORY);
        if (options == null) {
            return "디스크 (tmpfs 없음)";
        }
        String size = options.isBlank() ? null : Arrays.stream(options.split(","))
                .map(String::strip).filter(option -> option.startsWith("size=")).findFirst()
                .map(option -> option.substring("size=".length())).orElse(null);
        return "tmpfs " + (size == null ? "(크기 상한 없음)" : "size=" + size) + " (" + options + ")";
    }

    private static String mib(long bytes) {
        return bytes % (1024 * 1024) == 0 ? bytes / (1024 * 1024) + " MiB"
                : String.format(Locale.ROOT, "%.1f MiB", bytes / (1024.0 * 1024));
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
