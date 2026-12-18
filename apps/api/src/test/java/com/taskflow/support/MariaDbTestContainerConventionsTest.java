package com.taskflow.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.model.HostConfig;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.mariadb.MariaDBContainer;

/**
 * D-137 백엔드 · testing-strategy E-20 — 백엔드 테스트의 MariaDB 컨테이너({@link MariaDbTestContainer#newContainer})는 함께 쓰는 Docker
 * 호스트의 관례를 지킨다: 라벨 {@code sandbox=claude}, 메모리 상한(스왑 없음)·데몬 CPU 수 안의 CPU 상한, Gradle {@code test} 태스크에서는
 * 크기 상한이 있는 tmpfs 데이터 디렉터리. 서버 설정은 여전히 정본 taskflow.cnf 다(D-035). 시작된 공용 싱글턴을 Docker 의 inspect 와
 * 컨테이너 안 명령으로 직접 본다(Spring 컨텍스트 없음).
 *
 * <p>{@link TestJvmDefaultTimeZoneTest} 와 같이 {@code build.gradle} 의 {@code test} 태스크 설정({@value MariaDbTestContainer#TMPFS_PROPERTY})을
 * 지킨다 — Gradle 을 거치지 않고(IDE) 돌리면 tmpfs 테스트가 실패할 수 있다. 데이터 디렉터리 크기({@code du -sm})는 증거로 테스트 출력에
 * 남긴다(JUnit XML 의 system-out).
 */
class MariaDbTestContainerConventionsTest {

    private static final long NANO_CPUS_PER_CPU = 1_000_000_000L;
    private static final long MIB = 1024L * 1024L;

    @Test
    void theSingletonCarriesTheSandboxLabelAndItsMemoryAndCpuLimits() {
        InspectContainerResponse inspected = MariaDbTestContainer.started().getContainerInfo();
        HostConfig hostConfig = inspected.getHostConfig();
        int daemonCpus = DockerClientFactory.instance().getInfo().getNCPU();

        assertThat(inspected.getConfig().getLabels()).as("함께 쓰는 Docker 호스트의 시험용 표식")
                .containsEntry(MariaDbTestContainer.SANDBOX_LABEL, MariaDbTestContainer.SANDBOX_LABEL_VALUE);
        assertThat(hostConfig.getMemory()).as("메모리 상한 = 싱글턴 상한")
                .isPositive()
                .isEqualTo(MariaDbTestContainer.SINGLETON_LIMITS.memoryBytes());
        assertThat(hostConfig.getMemorySwap()).as("스왑 없음 — MemorySwap = Memory (tmpfs 페이지가 호스트 디스크로 밀려나지 않는다)")
                .isEqualTo(hostConfig.getMemory());
        assertThat(hostConfig.getNanoCPUs()).as("CPU 상한 — 0 보다 크고 데몬 CPU 수(%d) 안", daemonCpus)
                .isPositive()
                .isLessThanOrEqualTo(daemonCpus * NANO_CPUS_PER_CPU)
                .isEqualTo(Math.min(MariaDbTestContainer.SINGLETON_LIMITS.cpus(), daemonCpus) * NANO_CPUS_PER_CPU);
    }

    @Test
    void inTheTestTaskTheDataDirectoryIsASizeCappedTmpfsAndNeverAVolume() throws IOException, InterruptedException {
        assertThat(System.getProperty(MariaDbTestContainer.TMPFS_PROPERTY))
                .as("build.gradle 의 test 태스크가 %s=true 를 넘긴다", MariaDbTestContainer.TMPFS_PROPERTY).isEqualTo("true");
        MariaDBContainer singleton = MariaDbTestContainer.started();
        InspectContainerResponse inspected = singleton.getContainerInfo();

        assertThat(inspected.getHostConfig().getTmpFs()).as("HostConfig.Tmpfs")
                .containsEntry(MariaDbTestContainer.DATA_DIRECTORY, "rw,size=640m");
        assertThat(inspected.getMounts()).as("데이터 디렉터리에 볼륨(익명 볼륨 포함)이 없다 — 데이터가 호스트 디스크에 닿지 않는다")
                .noneMatch(mount -> mount.getDestination() != null
                        && MariaDbTestContainer.DATA_DIRECTORY.equals(mount.getDestination().getPath()));

        ExecResult mounts = singleton.execInContainer("cat", "/proc/mounts");
        assertThat(mounts.getExitCode()).isZero();
        assertThat(mounts.getStdout().lines()).as("컨테이너 안의 마운트 표")
                .anyMatch(line -> line.startsWith("tmpfs " + MariaDbTestContainer.DATA_DIRECTORY + " tmpfs "));

        ExecResult usage = singleton.execInContainer("du", "-sm", MariaDbTestContainer.DATA_DIRECTORY);
        assertThat(usage.getExitCode()).isZero();
        // 증거: 테스트 출력(JUnit XML system-out)에 남는다 — 상한 대비 쓰임을 본다.
        System.out.println("[D-137] singleton data directory du -sm: " + usage.getStdout().strip()
                + " (tmpfs cap " + MariaDbTestContainer.SINGLETON_LIMITS.tmpfsBytes() / MIB + " MiB, memory limit "
                + MariaDbTestContainer.SINGLETON_LIMITS.memoryBytes() / MIB + " MiB)");
    }

    @Test
    void theServerKeepsTheCanonicalCharacterSetAndCollation() throws SQLException {
        MariaDBContainer singleton = MariaDbTestContainer.started();
        try (Connection connection = DriverManager.getConnection(MariaDbTestContainer.serverUrl(), singleton.getUsername(),
                singleton.getPassword());
             Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery("SELECT @@character_set_server, @@collation_server")) {
            assertThat(row.next()).isTrue();
            assertThat(row.getString(1)).as("taskflow.cnf 그대로(D-035)").isEqualTo("utf8mb4");
            assertThat(row.getString(2)).as("taskflow.cnf 그대로(D-035)").isEqualTo("utf8mb4_uca1400_ai_ci");
        }
    }

    /**
     * Docker 없이 — CPU 상한은 데몬 CPU 수로 줄고(넘으면 Docker 가 컨테이너를 만들지 않는다), 스왑은 늘 막히며, 두 상한 모두 tmpfs 크기가
     * 메모리 상한보다 {@link MariaDbTestContainer#MIN_SERVER_MEMORY_BYTES}(256 MiB) 이상 작다. tmpfs 가 넘칠 때 OOM 종료가 아니라
     * "No space left on device"(ENOSPC)가 되는 것은 tmpfs 쓰임 + mysqld 작업 집합이 메모리 상한 아래에 있는 동안뿐이다 — INF-01: 싱글턴
     * 최대 709 MiB·데이터 디렉터리 412 MiB → tmpfs 밖 약 297 MiB, tmpfs 640 MiB 가 다 차면 약 937 / 1024 MiB(추정). 256 MiB 는 측정한 몫
     * 아래의 바닥값이다(설정 실수를 막는다 — OOM 종료를 막는 증명은 아니다).
     */
    @Test
    void theCpuLimitNeverExceedsTheDaemonAndTheTmpfsCapStaysBelowTheMemoryLimit() {
        MariaDbTestContainer.Limits singleton = MariaDbTestContainer.SINGLETON_LIMITS;
        MariaDbTestContainer.Limits perClass = MariaDbTestContainer.PER_CLASS_LIMITS;

        assertThat(MariaDbTestContainer.applyLimits(new HostConfig(), singleton, 1).getNanoCPUs())
                .as("CPU 1 개 데몬 — 싱글턴의 2 CPU 를 1 로 줄인다").isEqualTo(NANO_CPUS_PER_CPU);
        assertThat(MariaDbTestContainer.applyLimits(new HostConfig(), singleton, 4).getNanoCPUs()).isEqualTo(2 * NANO_CPUS_PER_CPU);
        assertThat(MariaDbTestContainer.applyLimits(new HostConfig(), perClass, 4).getNanoCPUs()).isEqualTo(NANO_CPUS_PER_CPU);
        assertThat(MariaDbTestContainer.applyLimits(new HostConfig(), singleton, null).getNanoCPUs())
                .as("데몬 CPU 수를 모르면 1 CPU").isEqualTo(NANO_CPUS_PER_CPU);
        HostConfig limited = MariaDbTestContainer.applyLimits(new HostConfig(), perClass, 4);
        assertThat(limited.getMemory()).isEqualTo(512 * MIB);
        assertThat(limited.getMemorySwap()).as("스왑 없음").isEqualTo(limited.getMemory());

        assertThat(singleton.memoryBytes()).isEqualTo(1024 * MIB);
        assertThat(singleton.tmpfsBytes()).isLessThan(singleton.memoryBytes());
        assertThat(perClass.tmpfsBytes()).isLessThan(perClass.memoryBytes());
        assertThat(MariaDbTestContainer.tmpfsOptions(singleton)).isEqualTo("rw,size=640m");
        assertThat(MariaDbTestContainer.tmpfsOptions(perClass)).isEqualTo("rw,size=256m");
        assertThatThrownBy(() -> new MariaDbTestContainer.Limits(512 * MIB, 1, 512 * MIB))
                .as("tmpfs 가 메모리 상한만큼이면 거부 — mysqld 의 몫이 없다").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MariaDbTestContainer.Limits(512 * MIB, 0, 256 * MIB))
                .as("CPU 0 은 거부").isInstanceOf(IllegalArgumentException.class);

        // FU-02 (F-INF01-7) — mysqld 의 몫(메모리 − tmpfs)의 바닥값 256 MiB.
        assertThat(MariaDbTestContainer.MIN_SERVER_MEMORY_BYTES).isEqualTo(256 * MIB);
        assertThatThrownBy(() -> new MariaDbTestContainer.Limits(1024 * MIB, 2, 800 * MIB))
                .as("메모리 − tmpfs = 224 MiB < 256 MiB — mysqld 의 몫이 바닥값 아래면 거부")
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("256 MiB");
        assertThatThrownBy(() -> new MariaDbTestContainer.Limits(1024 * MIB, 2, 769 * MIB))
                .as("255 MiB — 경계 바로 아래").isInstanceOf(IllegalArgumentException.class);
        assertThatCode(() -> new MariaDbTestContainer.Limits(1024 * MIB, 2, 768 * MIB))
                .as("256 MiB — 경계는 받는다").doesNotThrowAnyException();
        assertThatCode(() -> new MariaDbTestContainer.Limits(512 * MIB, 1, 256 * MIB))
                .as("클래스별 서버의 512 MiB·tmpfs 256 MiB 는 정확히 경계 — 받는다").doesNotThrowAnyException();
        assertThat(singleton).as("싱글턴 상한 그대로 — 1 GiB·2 CPU·tmpfs 640 MiB")
                .isEqualTo(new MariaDbTestContainer.Limits(1024 * MIB, 2, 640 * MIB));
        assertThat(perClass).as("클래스별 서버 상한 그대로 — 512 MiB·1 CPU·tmpfs 256 MiB")
                .isEqualTo(new MariaDbTestContainer.Limits(512 * MIB, 1, 256 * MIB));
    }
}
