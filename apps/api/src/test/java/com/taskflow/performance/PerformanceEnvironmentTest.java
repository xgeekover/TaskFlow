package com.taskflow.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.dockerjava.api.model.HostConfig;
import com.taskflow.support.MariaDbTestContainer;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * FU-02 (F-INF01-6) — 성능 기록의 환경 줄 "MariaDB 컨테이너 상한" 의 서식. Docker 없이 HostConfig 값만으로 본다 — 그래서
 * {@code @Tag("performance")} 가 없고 기본 {@code test} 태스크에서 돈다. 실제 값은 {@code perfTest} 가 시작된 싱글턴의 inspect 에서 읽는다.
 */
class PerformanceEnvironmentTest {

    private static final long MIB = 1024L * 1024L;
    private static final long NANO_CPUS_PER_CPU = 1_000_000_000L;

    @Test
    void theSingletonCapsOnDiskReadAsMibCpusNoSwapAndDisk() {
        HostConfig capped = new HostConfig().withMemory(1024 * MIB).withMemorySwap(1024 * MIB)
                .withNanoCPUs(2 * NANO_CPUS_PER_CPU);

        assertThat(PerformanceEnvironment.containerLimits(capped))
                .isEqualTo("메모리 1024 MiB · 스왑 없음 (MemorySwap = Memory) · CPU 2 · 데이터 디렉터리 디스크 (tmpfs 없음)");
    }

    @Test
    void aDataDirectoryTmpfsReadsAsTmpfsWithItsSize() {
        HostConfig tmpfs = new HostConfig().withMemory(1024 * MIB).withMemorySwap(1024 * MIB)
                .withNanoCPUs(2 * NANO_CPUS_PER_CPU)
                .withTmpFs(Map.of(MariaDbTestContainer.DATA_DIRECTORY, "rw,size=640m"));

        assertThat(PerformanceEnvironment.containerLimits(tmpfs))
                .endsWith("데이터 디렉터리 tmpfs size=640m (rw,size=640m)");
        assertThat(PerformanceEnvironment.containerLimits(new HostConfig()
                .withTmpFs(Map.of(MariaDbTestContainer.DATA_DIRECTORY, "rw"))))
                .as("크기 옵션이 없는 tmpfs").endsWith("데이터 디렉터리 tmpfs (크기 상한 없음) (rw)");
        assertThat(PerformanceEnvironment.containerLimits(new HostConfig()
                .withTmpFs(Map.of("/tmp", "rw,size=64m"))))
                .as("다른 경로의 tmpfs 는 데이터 디렉터리가 아니다").endsWith("데이터 디렉터리 디스크 (tmpfs 없음)");
    }

    @Test
    void emptyOrUnlimitedValuesReadAsUnknownOrUnlimitedWithoutThrowing() {
        assertThat(PerformanceEnvironment.containerLimits(new HostConfig()))
                .as("빈 HostConfig — 값이 없다")
                .isEqualTo("메모리 알 수 없음 · 스왑 알 수 없음 · CPU 알 수 없음 · 데이터 디렉터리 디스크 (tmpfs 없음)");
        assertThat(PerformanceEnvironment.containerLimits(null)).isEqualTo("알 수 없음");
        assertThat(PerformanceEnvironment.containerLimits(new HostConfig().withMemory(0L).withMemorySwap(0L)
                .withNanoCPUs(0L)))
                .as("Docker 는 상한이 없으면 0 을 돌려준다")
                .isEqualTo("메모리 상한 없음 · 스왑 상한 없음 · CPU 상한 없음 · 데이터 디렉터리 디스크 (tmpfs 없음)");
    }

    @Test
    void otherSwapAndFractionalCpuValuesAreWrittenAsTheyAre() {
        assertThat(PerformanceEnvironment.containerLimits(new HostConfig().withMemory(512 * MIB)
                .withMemorySwap(768 * MIB).withNanoCPUs(1_500_000_000L)))
                .startsWith("메모리 512 MiB · 스왑 256 MiB · CPU 1.50 ·");
        assertThat(PerformanceEnvironment.containerLimits(new HostConfig().withMemory(512 * MIB).withMemorySwap(-1L)))
                .contains("· 스왑 상한 없음 ·");
        assertThat(PerformanceEnvironment.containerLimits(new HostConfig().withMemory(512 * MIB).withMemorySwap(0L)))
                .contains("· 스왑 Docker 기본값(MemorySwap 미설정 — 메모리만큼 더) ·");
    }
}
