package com.taskflow.support;

import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.test.context.DynamicPropertyRegistry;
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
            container = new MariaDBContainer(DockerImageName.parse(IMAGE))
                    .withDatabaseName("taskflow")
                    .withUsername("taskflow")
                    .withPassword("taskflow-test-password")
                    .withCopyFileToContainer(MountableFile.forHostPath(serverConfigFile(), CONFIG_FILE_MODE),
                            CONTAINER_CONFIG_PATH);
        }
        if (!container.isRunning()) {
            container.start();
        }
        return container;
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
}
