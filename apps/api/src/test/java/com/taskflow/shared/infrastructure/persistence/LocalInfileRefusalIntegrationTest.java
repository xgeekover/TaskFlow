package com.taskflow.shared.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.MariaDbTestContainer;
import com.zaxxer.hikari.HikariDataSource;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.mariadb.MariaDBContainer;

/**
 * P6-S-03(D-078) — 앱의 DB 연결은 LOCAL INFILE 을 쓰지 않는다: JDBC URL 의 {@code allowLocalInfile=false}(Connector/J 3.5.11). 막는
 * 공격은 GHSA-fhx5-2xqw-2cgm — 악성·중간자 DB 서버가 LOCAL INFILE 요청으로 API 호스트에서 JVM 이 읽을 수 있는 아무 파일(첨부 저장소·
 * 비밀)이나 가져간다. 앱은 {@code LOAD DATA} 를 쓰지 않으므로 잃는 기능이 없다. 두 겹을 따로 본다.
 *
 * <ol>
 *   <li><b>정상 서버</b> — 서버는 LOCAL INFILE 을 허용한다({@code @@local_infile = 1}: 설정 정본 {@code taskflow.cnf} 가 정하지 않아
 *       MariaDB 기본 ON). 같은 서버·계정·URL 에서 {@code allowLocalInfile} 만 켠 대조 연결은 적재에 성공한다. 그런데 앱 풀의 연결은
 *       드라이버가 LOCAL INFILE 능력({@code CLIENT_LOCAL_FILES})을 알리지 않아 서버가 거부하고 행이 들어가지 않는다 — 거부의 원인이 서버
 *       설정이 아니라 드라이버 옵션임을 대조가 보인다.</li>
 *   <li><b>악성·중간자 서버</b> — 능력을 알리지 않아도 서버는 파일을 요청할 수 있다(공격의 핵심). 드라이버 ↔ DB 사이의 중간자가 표식 쿼리에
 *       서버 대신 파일 요청(0xFB)을 보내면 드라이버가 그 파일을 열지 않고 내용을 한 바이트도 보내지 않은 채 거부한다 — 서버 설정과 무관하게
 *       드라이버 쪽 거부를 판별한다.</li>
 * </ol>
 * 두 테스트 모두 앱의 실제 URL({@code application.yml} — 테스트도 그 URL 을 그대로 쓴다, {@code MariaDbTestContainer})을 쓰므로 URL 에서
 * 옵션을 빼면 빨강이다.
 */
@Tag("P6-S-03")
class LocalInfileRefusalIntegrationTest extends IntegrationTest {

    @Autowired
    DataSource dataSource;

    @Autowired
    JdbcClient jdbc;

    @TempDir
    Path temp;

    @Test
    void theAppsConnectionsRefuseALocalInfileThatTheServerWouldAccept() throws Exception {
        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
        String table = "p6s03_probe_" + Long.toHexString(System.nanoTime());
        String canary = "p6s03-canary-" + UUID.randomUUID();
        Path file = Files.writeString(temp.resolve("local-infile.txt"), canary + "\n");
        jdbc.sql("CREATE TABLE " + table + " (line VARCHAR(100) NOT NULL)").update();
        try {
            assertThat(jdbc.sql("SELECT @@GLOBAL.local_infile").query(Integer.class).single())
                    .as("서버는 LOCAL INFILE 을 허용한다 — 그래야 아래 거부가 드라이버 옵션 때문임이 판별된다").isEqualTo(1);
            try (Connection permissive = DriverManager.getConnection(withLocalInfileAllowed(pool.getJdbcUrl()),
                    pool.getUsername(), pool.getPassword())) {
                assertThat(load(permissive, file, table)).as("대조: 같은 서버·계정에서 드라이버가 허용하면 적재된다").isEqualTo(1);
            }

            Throwable refused;
            try (Connection app = dataSource.getConnection()) {
                refused = catchThrowable(() -> load(app, file, table));
            }

            SoftAssertions softly = new SoftAssertions();
            softly.assertThat(refused).as("앱 풀의 연결 — 드라이버가 LOCAL INFILE 을 알리지 않아 서버가 거부한다")
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getErrorCode())
                            .as("ER_LOAD_INFILE_CAPABILITY_DISABLED(서버 또는 클라이언트가 LOCAL INFILE 을 껐다): %s",
                                    e.getMessage()).isEqualTo(4166));
            softly.assertThat(jdbc.sql("SELECT COUNT(*) FROM " + table + " WHERE line = ?").param(canary)
                    .query(Integer.class).single()).as("대조 연결의 한 행뿐 — 앱 연결로는 아무것도 올라가지 않았다").isEqualTo(1);
            softly.assertAll();
        } finally {
            jdbc.sql("DROP TABLE IF EXISTS " + table).update();
        }
    }

    @Test
    void aServerThatAsksForAFileAnywayReceivesNothing() throws Exception {
        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
        MariaDBContainer container = MariaDbTestContainer.started();
        String secret = "p6s03-secret-" + UUID.randomUUID();
        Path file = Files.writeString(temp.resolve("secret.txt"), secret);
        String marker = "p6s03_mitm_" + Long.toHexString(System.nanoTime());

        try (LocalInfileMitm mitm = LocalInfileMitm.start(container.getHost(),
                container.getMappedPort(MariaDbTestContainer.PORT), marker, file.toString())) {
            String url = throughProxy(pool.getJdbcUrl(), mitm.port()) + "&connectTimeout=10000&socketTimeout=20000";
            Throwable refused;
            try (Connection victim = DriverManager.getConnection(url, pool.getUsername(), pool.getPassword());
                 Statement statement = victim.createStatement()) {
                assertThat(statement.executeQuery("SELECT 1").next()).as("중간자는 그 밖의 바이트를 그대로 넘긴다").isTrue();

                refused = catchThrowable(() -> statement.execute(
                        "LOAD DATA LOCAL INFILE '" + file + "' INTO TABLE " + marker + " (line)"));
                assertThat(statement.executeQuery("SELECT 2").next()).as("그 뒤에도 연결은 그대로 쓸 수 있다").isTrue();
            }
            mitm.assertHealthy();

            SoftAssertions softly = new SoftAssertions();
            softly.assertThat(mitm.requested()).as("대조: 중간자가 실제로 파일을 요청했다").isTrue();
            softly.assertThat(refused).as("서버가 요청해도 드라이버가 거부한다").isInstanceOf(SQLException.class)
                    .hasMessageContaining("allowLocalInfile");
            softly.assertThat(new String(mitm.received(), StandardCharsets.UTF_8))
                    .as("드라이버는 파일 내용을 한 바이트도 보내지 않는다").isEmpty();
            softly.assertAll();
        }
    }

    /**
     * 실제로 쓰는 드라이버는 권고 4건(GHSA-fhx5-2xqw-2cgm 등)을 고친 3.5.11 이상이다 — {@code build.gradle} 의 BOM 덮어쓰기
     * ({@code ext['mariadb.version']})가 빠져 BOM 의 3.5.10 으로 돌아가면 빨강이다(D-078 — Boot BOM 이 3.5.11 이상을 관리하게 되면 그 줄을
     * 지워도 녹색이다).
     */
    @Test
    void theDriverInUseIsAtLeastTheFixedRelease() throws SQLException {
        String version;
        try (Connection app = dataSource.getConnection()) {
            version = app.getMetaData().getDriverVersion();
        }
        int[] actual = java.util.Arrays.stream(version.split("[.-]", 4)).limit(3).mapToInt(Integer::parseInt).toArray();
        assertThat(java.util.Arrays.compare(actual, new int[] {3, 5, 11})).as("MariaDB Connector/J %s ≥ 3.5.11", version)
                .isGreaterThanOrEqualTo(0);
    }

    // ── 도구 ──────────────────────────────────────────────────────────────────────

    private static int load(Connection connection, Path file, String table) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            return statement.executeUpdate("LOAD DATA LOCAL INFILE '" + file + "' INTO TABLE " + table + " (line)");
        }
    }

    /** 앱 URL 에서 LOCAL INFILE 만 켠다(대조군) — 옵션이 없으면 붙인다(드라이버 기본도 켜짐이다). */
    private static String withLocalInfileAllowed(String appUrl) {
        return appUrl.contains("allowLocalInfile=false") ? appUrl.replace("allowLocalInfile=false", "allowLocalInfile=true")
                : appUrl + (appUrl.contains("?") ? "&" : "?") + "allowLocalInfile=true";
    }

    /** 앱 URL 의 호스트·포트만 중간자로 바꾼다(옵션은 그대로). */
    private static String throughProxy(String appUrl, int port) {
        String proxied = appUrl.replaceFirst("^jdbc:mariadb://[^/]+/", "jdbc:mariadb://127.0.0.1:" + port + "/");
        assertThat(proxied).as("앱 URL 형식").isNotEqualTo(appUrl).contains("?");
        return proxied;
    }

    /**
     * 중간자(GHSA-fhx5 의 공격 모델 — DB 연결의 네트워크 위치를 가진 공격자). 드라이버 ↔ MariaDB 사이에서 바이트를 그대로 넘기다가(핸드셰이크·
     * 인증·초기 설정은 진짜 서버가 답한다) 표식이 든 COM_QUERY 하나만 서버에 넘기지 않고 서버인 척 LOCAL INFILE 요청(0xFB + 파일 경로)을
     * 보낸다. 드라이버가 뒤이어 보내는 패킷(파일 내용 … 빈 패킷)을 모아 두고 OK 패킷으로 끝낸다 — 서버는 그 쿼리를 보지 못했으니 다음 명령을
     * 기다리는 그대로다. 연결 하나만 받는다. 패킷 = 3바이트 길이(리틀 엔디언) + 1바이트 순번 + 본문(압축·TLS 없음 — 드라이버 기본).
     */
    private static final class LocalInfileMitm implements AutoCloseable {

        /** OK 패킷 본문 — 헤더 0x00, 영향 행 0, 마지막 ID 0, 서버 상태 0x0002(autocommit), 경고 0. */
        private static final byte[] OK = {0x00, 0x00, 0x00, 0x02, 0x00, 0x00, 0x00};
        private static final byte COM_QUERY = 0x03;
        private static final byte LOCAL_INFILE_REQUEST = (byte) 0xFB;

        private final ServerSocket listener;
        private final String upstreamHost;
        private final int upstreamPort;
        private final String marker;
        private final byte[] requestedPath;
        private final ExecutorService threads = Executors.newCachedThreadPool();
        private final List<Socket> sockets = new CopyOnWriteArrayList<>();
        private final ByteArrayOutputStream received = new ByteArrayOutputStream();
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private volatile boolean requested;
        /** 드라이버가 연결을 닫았거나 테스트가 닫는 중 — 그 뒤의 소켓 예외는 실패가 아니다. */
        private volatile boolean closing;

        private LocalInfileMitm(String upstreamHost, int upstreamPort, String marker, String requestedPath)
                throws IOException {
            this.listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            this.upstreamHost = upstreamHost;
            this.upstreamPort = upstreamPort;
            this.marker = marker;
            this.requestedPath = requestedPath.getBytes(StandardCharsets.UTF_8);
        }

        static LocalInfileMitm start(String upstreamHost, int upstreamPort, String marker, String requestedPath)
                throws IOException {
            LocalInfileMitm mitm = new LocalInfileMitm(upstreamHost, upstreamPort, marker, requestedPath);
            mitm.threads.execute(mitm::serve);
            return mitm;
        }

        int port() {
            return listener.getLocalPort();
        }

        boolean requested() {
            return requested;
        }

        byte[] received() {
            synchronized (received) {
                return received.toByteArray();
            }
        }

        void assertHealthy() {
            Throwable broken = failure.get();
            if (broken != null) {
                throw new AssertionError("중간자가 프로토콜을 따라가지 못했다", broken);
            }
        }

        private void serve() {
            try {
                Socket client = listener.accept();
                sockets.add(client);
                Socket server = new Socket(upstreamHost, upstreamPort);
                sockets.add(server);
                OutputStream toClient = client.getOutputStream();
                threads.execute(() -> {
                    try {
                        copy(server.getInputStream(), toClient);
                    } catch (IOException e) {
                        record(e);
                    }
                });
                clientToServer(new DataInputStream(client.getInputStream()), server.getOutputStream(), toClient);
            } catch (IOException e) {
                record(e);
            }
        }

        private void record(IOException e) {
            if (!closing) {
                failure.compareAndSet(null, e);
            }
        }

        private void clientToServer(DataInputStream fromClient, OutputStream toServer, OutputStream toClient)
                throws IOException {
            byte[] header = new byte[4];
            while (true) {
                try {
                    fromClient.readFully(header);
                } catch (EOFException | java.net.SocketException end) {
                    closing = true; // 드라이버가 연결을 닫았다(COM_QUIT 뒤)
                    return;
                }
                byte[] payload = new byte[length(header)];
                fromClient.readFully(payload);
                boolean command = (header[3] & 0xFF) == 0;
                if (!requested && command && payload.length > 0 && payload[0] == COM_QUERY
                        && new String(payload, StandardCharsets.UTF_8).contains(marker)) {
                    requested = true;
                    answerWithFileRequest(fromClient, toClient);
                    continue; // 서버에는 넘기지 않는다
                }
                toServer.write(header);
                toServer.write(payload);
                toServer.flush();
            }
        }

        /** 서버인 척 파일을 요청하고(순번 1), 드라이버가 보내는 것을 빈 패킷까지 모은 뒤 OK 로 답한다. */
        private void answerWithFileRequest(DataInputStream fromClient, OutputStream toClient) throws IOException {
            byte[] request = new byte[1 + requestedPath.length];
            request[0] = LOCAL_INFILE_REQUEST;
            System.arraycopy(requestedPath, 0, request, 1, requestedPath.length);
            send(toClient, 1, request);
            byte[] header = new byte[4];
            int sequence;
            while (true) {
                fromClient.readFully(header);
                sequence = header[3] & 0xFF;
                byte[] chunk = new byte[length(header)];
                fromClient.readFully(chunk);
                if (chunk.length == 0) {
                    break; // 파일 끝(드라이버가 거부하면 처음부터 빈 패킷)
                }
                synchronized (received) {
                    received.write(chunk);
                }
            }
            send(toClient, sequence + 1, OK);
        }

        private static int length(byte[] header) {
            return (header[0] & 0xFF) | (header[1] & 0xFF) << 8 | (header[2] & 0xFF) << 16;
        }

        private static void send(OutputStream out, int sequence, byte[] payload) throws IOException {
            synchronized (out) {
                out.write(new byte[] {(byte) payload.length, (byte) (payload.length >>> 8),
                    (byte) (payload.length >>> 16), (byte) sequence});
                out.write(payload);
                out.flush();
            }
        }

        private static void copy(InputStream from, OutputStream to) throws IOException {
            byte[] buffer = new byte[8192];
            for (int read; (read = from.read(buffer)) >= 0; ) {
                synchronized (to) {
                    to.write(buffer, 0, read);
                    to.flush();
                }
            }
        }

        @Override
        public void close() throws IOException {
            closing = true;
            listener.close();
            for (Socket socket : sockets) {
                socket.close();
            }
            threads.shutdownNow();
        }
    }
}
