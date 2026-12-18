package com.taskflow.support;

import com.github.dockerjava.api.model.HostConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.mariadb.MariaDBContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * 테스트 JVM 하나에 MariaDB 컨테이너 하나 (D-030 싱글턴). 모든 Spring 테스트 컨텍스트와 개발 실행
 * ({@code TestTaskflowApplication})이 이 컨테이너를 같이 쓴다 — 클래스마다 컨테이너를 띄우면 캐시된 Spring 컨텍스트가
 * 죽은 컨테이너를 가리킨다(Forge 교훈). 종료는 Testcontainers Ryuk 가 JVM 종료 시 처리한다.
 *
 * <p>서버 설정은 compose 와 같은 정본 파일 {@code deploy/docker/mariadb/conf.d/taskflow.cnf} 를 그대로 복사한다
 * (D-035 — 명령행 옵션으로 따로 적지 않는다). Testcontainers 2.x 의 MariaDBContainer 는 자체 기본 my.cnf 를 넣지 않으므로
 * 컨테이너 설정 = 이미지 기본값 + 정본 파일 = compose 와 같다.
 *
 * <p>접속 정보는 {@code spring.datasource.url} 이 아니라 D-036 의 {@code TASKFLOW_DB_*} 값으로 넣는다. 그래야
 * {@code application.yml} 의 실제 JDBC URL(시간대 파라미터 포함)이 테스트에서도 그대로 쓰인다. {@code @ServiceConnection}
 * 은 컨테이너 URL 로 바꿔 버려 그 파라미터를 검증할 수 없으므로 쓰지 않는다.
 *
 * <p><b>컨테이너는 이 클래스만 만든다(D-137 백엔드, testing-strategy E-20)</b> — {@link #newContainer} 가 백엔드 테스트의 유일한
 * MariaDB 컨테이너 생성 자리다(이 싱글턴과 P8-T04 TLS 테스트의 클래스별 서버). 모든 컨테이너는 같은 이미지·같은 정본 설정에 더해
 * <ul>
 *   <li>라벨 {@code sandbox=claude} — 여러 작업이 함께 쓰는 Docker 호스트에서 시험용 컨테이너를 알아보고 정리하는 표식이다. 그 호스트의
 *       관례는 이 라벨이 붙은 컨테이너마다 메모리 상한을 요구한다(E2E 샌드박스 명령도 상한 없는 라벨 컨테이너를 거부한다 — D-137 7).</li>
 *   <li>메모리 상한(스왑 없음 — {@code MemorySwap = Memory})과 CPU 상한({@link Limits}, CPU 는 데몬의 CPU 수를 넘지 않게 줄인다 —
 *       넘으면 Docker 가 컨테이너를 만들지 않는다).</li>
 *   <li>시스템 속성 {@value #TMPFS_PROPERTY}{@code =true} 일 때만(Gradle {@code test} 태스크) 데이터 디렉터리
 *       {@value #DATA_DIRECTORY} 를 크기 상한이 있는 tmpfs 로 — 커밋마다의 fsync 가 호스트 디스크를 기다리지 않는다. 서버 옵션
 *       (내구성 플래그 등)은 더하지 않는다: 정본 설정은 여전히 taskflow.cnf 하나다(D-035). {@code perfTest}(대표 규모 시드 —
 *       기록이 디스크 기준)와 {@code bootTestRun}(개발 실행)은 디스크에 두고 라벨·상한만 받는다.</li>
 * </ul>
 * cgroup v2 에서는 tmpfs 페이지가 그 컨테이너의 메모리 상한에 함께 잡힌다. 그래서 tmpfs 크기 상한을 메모리 상한보다 작게 두고 스왑을
 * 막아(tmpfs 페이지가 호스트 디스크로 밀려나지 않게) 데이터가 넘치면 "No space left on device"(ENOSPC)로 크게 실패하게 한다. 단, OOM
 * 종료가 아니라 ENOSPC 가 되는 것은 <b>tmpfs 쓰임 + mysqld 작업 집합이 메모리 상한 아래에 있는 동안뿐</b>이다 — INF-01 전체 실행의 표본은
 * 싱글턴 최대 709 MiB·데이터 디렉터리 412 MiB 로 tmpfs 밖 몫이 약 297 MiB 였고, 그 몫 그대로 tmpfs 640 MiB 가 다 차면 약 937 / 1024 MiB 로
 * 추정된다(보장이 아니다). {@link Limits} 는 메모리 − tmpfs 가 {@link #MIN_SERVER_MEMORY_BYTES}(256 MiB) 아래인 상한을 거부한다 — 측정한
 * 몫 아래의 바닥값으로, tmpfs 를 늘리다 mysqld 의 몫을 조용히 없애는 설정 실수를 막을 뿐 OOM 종료를 막는 증명은 아니다.
 * {@code ./gradlew test} 의 최대 상한 합은 싱글턴 + 클래스별 서버 하나(테스트 클래스는 포크 하나에서 차례로 돈다)다 — 함께 쓰는
 * 호스트의 메모리 예산 안에서 숫자를 고른다. Testcontainers 의 Ryuk 정리 컨테이너는 API 로 라벨·상한을 줄 수 없다(작다).
 */
public final class MariaDbTestContainer {

    /** compose 와 같은 이미지 (D-002). */
    public static final String IMAGE = "mariadb:12.3";
    public static final int PORT = 3306;

    /**
     * 테스트가 {@code application.yml} 의 URL 을 쓰지 않고 직접 여는 연결(root 관찰·대조군·Flyway)에 붙이는 드라이버 옵션 — 앱 URL 과 같이
     * LOCAL INFILE 을 끈다(D-078 P6-S-03). 앱 연결(풀)은 이 클래스 설명대로 {@code application.yml} 의 URL 을 그대로 쓴다.
     */
    public static final String DRIVER_SAFETY_OPTIONS = "allowLocalInfile=false";

    /** 함께 쓰는 Docker 호스트의 시험용 컨테이너 표식 — 키·값. */
    public static final String SANDBOX_LABEL = "sandbox";
    public static final String SANDBOX_LABEL_VALUE = "claude";

    /** 이 시스템 속성이 {@code true} 일 때만 데이터 디렉터리를 tmpfs 로 — {@code build.gradle} 의 {@code test} 태스크만 넘긴다. */
    public static final String TMPFS_PROPERTY = "taskflow.mariadb.tmpfs";
    /** mariadb 이미지의 데이터 디렉터리(이미지가 VOLUME 으로 선언 — tmpfs 를 얹으면 익명 볼륨이 생기지 않는다). */
    public static final String DATA_DIRECTORY = "/var/lib/mysql";

    private static final long MIB = 1024L * 1024L;
    private static final long NANO_CPUS_PER_CPU = 1_000_000_000L;

    /**
     * 메모리 상한 − tmpfs 크기의 최솟값(mysqld 의 몫) — 256 MiB. INF-01 에서 잰 싱글턴의 tmpfs 밖 몫(약 297 MiB) 아래의 바닥값이다:
     * {@link Limits} 가 이보다 작은 몫을 거부해 설정 실수를 막는다(OOM 종료를 막는 증명은 아니다 — 클래스 설명).
     */
    public static final long MIN_SERVER_MEMORY_BYTES = 256 * MIB;

    /**
     * 공용 싱글턴 — 1 GiB·2 CPU·tmpfs 640 MiB. 시작값(추정: InnoDB 고정 파일 약 150~200 MiB, mysqld 약 300 MiB — 버퍼 풀 128 MiB, 캐시된
     * Hikari 풀의 유휴 연결들)이다. 시험 실행의 표본(메모리·{@code du})을 보고 고친다 — 쓰임이 상한의 80 % 를 넘으면 올린다.
     */
    public static final Limits SINGLETON_LIMITS = new Limits(1024 * MIB, 2, 640 * MIB);
    /** P8-T04 TLS 테스트의 클래스별 서버 — 512 MiB·1 CPU·tmpfs 256 MiB(마이그레이션만 하는 빈 서버). */
    public static final Limits PER_CLASS_LIMITS = new Limits(512 * MIB, 1, 256 * MIB);

    private static final String CONFIG_PROPERTY = "taskflow.mariadb.config";
    private static final String DEFAULT_CONFIG_PATH = "../../deploy/docker/mariadb/conf.d/taskflow.cnf";
    private static final String CONTAINER_CONFIG_PATH = "/etc/mysql/conf.d/taskflow.cnf";
    /** world-writable 이면 MariaDB 가 설정 파일을 무시하므로 0644 로 고정해 복사한다. */
    private static final int CONFIG_FILE_MODE = 0644;

    private static MariaDBContainer container;

    private MariaDbTestContainer() {
    }

    public static synchronized MariaDBContainer started() {
        if (container == null) {
            container = newContainer(SINGLETON_LIMITS)
                    .withDatabaseName("taskflow")
                    .withUsername("taskflow")
                    .withPassword("taskflow-test-password");
        }
        if (!container.isRunning()) {
            container.start();
        }
        return container;
    }

    /**
     * 백엔드 테스트의 유일한 MariaDB 컨테이너 생성 자리(시작은 호출한 쪽이) — 이미지 {@value #IMAGE}, 정본 설정 복사(0644, D-035),
     * 라벨 {@code sandbox=claude}, {@code limits} 의 메모리(스왑 없음)·CPU 상한, 그리고 {@value #TMPFS_PROPERTY}{@code =true} 일 때
     * 크기 상한이 있는 tmpfs 데이터 디렉터리. 데이터베이스·계정·명령행은 호출한 쪽이 더한다.
     */
    public static MariaDBContainer newContainer(Limits limits) {
        MariaDBContainer server = new MariaDBContainer(DockerImageName.parse(IMAGE))
                .withCopyFileToContainer(MountableFile.forHostPath(serverConfigFile(), CONFIG_FILE_MODE),
                        CONTAINER_CONFIG_PATH)
                .withLabel(SANDBOX_LABEL, SANDBOX_LABEL_VALUE)
                // 데몬의 CPU 수는 만들 때 묻는다(시작할 때 — 만들기만 하는 쪽은 Docker 에 닿지 않는다).
                .withCreateContainerCmdModifier(command -> command.withHostConfig(applyLimits(
                        command.getHostConfig() == null ? new HostConfig() : command.getHostConfig(), limits,
                        DockerClientFactory.instance().getInfo().getNCPU())));
        if (tmpfsRequested()) {
            server.withTmpFs(Map.of(DATA_DIRECTORY, tmpfsOptions(limits)));
        }
        return server;
    }

    /** 이 JVM 이 데이터 디렉터리를 tmpfs 로 두는가 — Gradle {@code test} 태스크만 {@value #TMPFS_PROPERTY}{@code =true}. */
    public static boolean tmpfsRequested() {
        return Boolean.getBoolean(TMPFS_PROPERTY);
    }

    /** {@value #DATA_DIRECTORY} tmpfs 의 마운트 옵션 — 예: {@code rw,size=640m}. */
    static String tmpfsOptions(Limits limits) {
        return "rw,size=" + limits.tmpfsBytes() / MIB + "m";
    }

    /**
     * {@code limits} 를 Docker HostConfig 에 넣는다 — 메모리, 스왑 없음({@code MemorySwap = Memory}), CPU = min(상한, 데몬 CPU 수).
     * 데몬 CPU 수를 모르면 1 CPU(어느 데몬도 거부하지 않는 값).
     */
    static HostConfig applyLimits(HostConfig hostConfig, Limits limits, Integer daemonCpus) {
        int available = daemonCpus == null || daemonCpus < 1 ? 1 : daemonCpus;
        long cpus = Math.min(limits.cpus(), available);
        return hostConfig.withMemory(limits.memoryBytes())
                .withMemorySwap(limits.memoryBytes())
                .withNanoCPUs(cpus * NANO_CPUS_PER_CPU);
    }

    /** 데이터베이스를 고르지 않은 서버 URL(root 관찰·관리용 직접 연결) — {@link #DRIVER_SAFETY_OPTIONS} 를 붙인다. */
    public static String serverUrl() {
        return serverUrlWithoutOptions() + "?" + DRIVER_SAFETY_OPTIONS;
    }

    /** {@code jdbc:mariadb://<host>:<port>/} — 데이터베이스 이름·옵션을 직접 붙이는 연결용(옵션에 {@link #DRIVER_SAFETY_OPTIONS} 를 넣는다). */
    public static String serverUrlWithoutOptions() {
        MariaDBContainer started = started();
        return "jdbc:mariadb://" + started.getHost() + ":" + started.getMappedPort(PORT) + "/";
    }

    /** {@code application.yml} 의 D-036 자리표시자에 컨테이너 접속 정보를 넣는다. */
    public static void registerDataSourceProperties(DynamicPropertyRegistry registry) {
        registry.add("TASKFLOW_DB_HOST", () -> started().getHost());
        registry.add("TASKFLOW_DB_PORT", () -> started().getMappedPort(PORT));
        registry.add("TASKFLOW_DB_NAME", () -> started().getDatabaseName());
        registry.add("TASKFLOW_DB_USERNAME", () -> started().getUsername());
        registry.add("TASKFLOW_DB_PASSWORD", () -> started().getPassword());
    }

    static Path serverConfigFile() {
        Path path = Path.of(System.getProperty(CONFIG_PROPERTY, DEFAULT_CONFIG_PATH)).toAbsolutePath().normalize();
        if (!Files.isRegularFile(path)) {
            throw new IllegalStateException("MariaDB 서버 설정 정본이 없습니다 (D-035): " + path);
        }
        return path;
    }

    /**
     * 컨테이너 하나의 상한. tmpfs 크기는 메모리 상한보다 {@link #MIN_SERVER_MEMORY_BYTES}(256 MiB) 이상 작아야 한다(cgroup v2 는 tmpfs
     * 페이지를 메모리 상한에 잡는다 — 남는 몫이 mysqld 의 몫이다). tmpfs 가 넘칠 때 OOM 종료가 아니라 ENOSPC 가 되는 것은 tmpfs 쓰임 +
     * mysqld 작업 집합이 메모리 상한 아래에 있는 동안뿐이다(INF-01: 709 MiB 중 데이터 디렉터리 412 MiB → tmpfs 밖 약 297 MiB, tmpfs 640 MiB
     * 가 다 차면 약 937 / 1024 MiB — 클래스 설명).
     *
     * @param memoryBytes 메모리 상한(바이트, 스왑 없음)
     * @param cpus        CPU 상한(데몬 CPU 수로 줄인다)
     * @param tmpfsBytes  {@value #TMPFS_PROPERTY} 일 때 데이터 디렉터리 tmpfs 의 크기 상한(바이트, MiB 단위)
     */
    public record Limits(long memoryBytes, int cpus, long tmpfsBytes) {

        public Limits {
            if (memoryBytes <= 0 || cpus < 1 || tmpfsBytes <= 0 || tmpfsBytes % MIB != 0
                    || memoryBytes - tmpfsBytes < MIN_SERVER_MEMORY_BYTES) {
                throw new IllegalArgumentException("상한이 맞지 않는다 — 메모리 > tmpfs > 0, 메모리 − tmpfs ≥ "
                        + MIN_SERVER_MEMORY_BYTES / MIB + " MiB(mysqld 의 몫), tmpfs 는 MiB 단위, CPU ≥ 1: memory="
                        + memoryBytes + " cpus=" + cpus + " tmpfs=" + tmpfsBytes);
            }
        }
    }
}
