package com.taskflow.shared.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * D-137 백엔드 — {@link LoopbackTcpRelay}(P8-T04 호스트 이름 검사가 쓰는 테스트 전용 릴레이)를 컨테이너 없이 본다: 바이트가 양쪽으로
 * 그대로 지나가고, 닫으면 포트가 연결을 거부하며, 주소 선택 규칙이 고른 주소는 호스트와 다르고 그 호스트로 발급한 인증서에 없다 —
 * CI(호스트 {@code localhost})·{@code 127.0.0.1}·원격 Docker 호스트(IPv4 리터럴, 여기서는 문서용 주소 {@value #REMOTE_LIKE_HOST}) 모두.
 * 막힌 읽기는 아래 {@link Timeout}(별도 스레드)이 끊는다.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class LoopbackTcpRelayTest {

    /** 원격 Docker 호스트 같은 IPv4 리터럴 — RFC 5737 문서용 주소(어디에도 닿지 않는다, 인증서 발급에만 쓴다). */
    private static final String REMOTE_LIKE_HOST = "192.0.2.10";
    private static final byte[] GREETING = "server-speaks-first\n".getBytes(StandardCharsets.US_ASCII);
    private static final int CONNECT_TIMEOUT_MILLIS = 5_000;
    private static final int READ_TIMEOUT_MILLIS = 10_000;

    @TempDir
    Path temp;

    @Test
    void bytesPassBothWaysThroughTheRelayToALoopbackEchoServer() throws Exception {
        byte[] payload = new byte[256 * 1024]; // 릴레이 버퍼(16 KiB)보다 훨씬 크게 — 여러 번 읽고 쓴다
        new Random(42).nextBytes(payload);

        try (EchoServer echo = EchoServer.start();
             LoopbackTcpRelay relay = LoopbackTcpRelay.start(LoopbackTcpRelay.LOOPBACK_ADDRESS, echo.port())) {
            for (int round = 1; round <= 2; round++) { // 드라이버의 풀처럼 연결이 여럿이어도 각각 넘긴다
                try (Socket client = connect(relay.port())) {
                    DataInputStream in = new DataInputStream(client.getInputStream());
                    byte[] greeting = new byte[GREETING.length];
                    in.readFully(greeting);
                    assertThat(greeting).as("서버 → 클라이언트(MariaDB 핸드셰이크처럼 서버가 먼저 말한다), 연결 %d", round)
                            .isEqualTo(GREETING);

                    AtomicReference<Throwable> writeFailure = new AtomicReference<>();
                    Thread writer = Thread.ofPlatform().daemon().start(() -> {
                        try {
                            OutputStream out = client.getOutputStream();
                            out.write(payload);
                            out.flush();
                            client.shutdownOutput(); // 반쪽 닫기도 지나가야 에코 서버가 끝난다
                        } catch (IOException e) {
                            writeFailure.set(e);
                        }
                    });
                    byte[] echoed = new byte[payload.length];
                    in.readFully(echoed);
                    writer.join(READ_TIMEOUT_MILLIS);

                    assertThat(writeFailure.get()).as("쓰기 실패 없음").isNull();
                    assertThat(echoed).as("클라이언트 → 서버 → 클라이언트, 연결 %d", round).isEqualTo(payload);
                    assertThat(in.read()).as("서버가 닫은 끝(EOF)도 지나온다").isEqualTo(-1);
                }
            }
            assertThat(echo.connections()).as("클라이언트 연결마다 위쪽 연결 하나").isEqualTo(2);
        }
    }

    @Test
    void afterCloseTheRelayPortRefusesConnectionsAndOpenConnectionsEnd() throws Exception {
        try (EchoServer echo = EchoServer.start()) {
            LoopbackTcpRelay relay = LoopbackTcpRelay.start(LoopbackTcpRelay.LOOPBACK_ADDRESS, echo.port());
            int port = relay.port();
            try (Socket open = connect(port)) {
                DataInputStream in = new DataInputStream(open.getInputStream());
                in.readFully(new byte[GREETING.length]);

                relay.close();

                assertThat(readOrEnd(in)).as("닫을 때 열려 있던 연결도 끝난다").isEqualTo(-1);
            }

            Throwable refused = catchThrowable(() -> connect(port).close());
            assertThat(refused).as("닫힌 릴레이 포트 %d 는 연결을 거부한다", port).isInstanceOf(ConnectException.class);
            relay.close(); // 두 번 닫아도 된다
        }
    }

    @Test
    void theChosenAddressDiffersFromTheHostAndIsNotNamedByACertificateForThatHost() throws IOException {
        List<String> hosts = List.of("localhost", "127.0.0.1", REMOTE_LIKE_HOST); // CI · 루프백 리터럴 · 원격 Docker 호스트
        for (int i = 0; i < hosts.size(); i++) {
            String host = hosts.get(i);
            String address = LoopbackTcpRelay.addressNotNamedBy(host);

            assertThat(address).as("호스트 %s 와 다른 주소", host).isNotEqualTo(host);
            assertThat(InetAddress.getByName(address).isLoopbackAddress())
                    .as("%s 는 루프백(릴레이가 듣는 곳)에 닿는다", address).isTrue();
            TestCertificateAuthority authority = TestCertificateAuthority.create(temp, "relay-address-" + i);
            TestCertificateAuthority.ServerCertificate certificate = authority.issueServerCertificate(host);
            assertThat(TestCertificateAuthority.subjectAlternativeNames(certificate.certificatePem()))
                    .as("호스트 %s 로 발급한 인증서의 SAN", host)
                    .containsExactly(host)
                    .doesNotContain(address);
        }
    }

    private static Socket connect(int port) throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(LoopbackTcpRelay.LOOPBACK_ADDRESS, port), CONNECT_TIMEOUT_MILLIS);
            socket.setSoTimeout(READ_TIMEOUT_MILLIS);
            return socket;
        } catch (IOException e) {
            socket.close();
            throw e;
        }
    }

    /** 한 바이트 읽기 — 끊긴 연결(EOF 또는 재설정)이면 -1. */
    private static int readOrEnd(InputStream in) throws IOException {
        try {
            return in.read();
        } catch (SocketException reset) {
            return -1;
        }
    }

    /** 루프백 에코 서버 — 연결마다 먼저 {@link #GREETING} 을 보내고, 받은 바이트를 EOF 까지 되돌려 보낸 뒤 닫는다. */
    private static final class EchoServer implements AutoCloseable {

        private final ServerSocket listener;
        private final AtomicInteger connections = new AtomicInteger();

        private EchoServer() throws IOException {
            this.listener = new ServerSocket(0, 50, InetAddress.getByName(LoopbackTcpRelay.LOOPBACK_ADDRESS));
        }

        static EchoServer start() throws IOException {
            EchoServer server = new EchoServer();
            Thread.ofPlatform().daemon().name("echo-accept").start(server::acceptLoop);
            return server;
        }

        int port() {
            return listener.getLocalPort();
        }

        int connections() {
            return connections.get();
        }

        private void acceptLoop() {
            while (true) {
                Socket socket;
                try {
                    socket = listener.accept();
                } catch (IOException closed) {
                    return;
                }
                connections.incrementAndGet();
                Thread.ofPlatform().daemon().name("echo-" + socket.getPort()).start(() -> echo(socket));
            }
        }

        private static void echo(Socket socket) {
            try (socket) {
                OutputStream out = socket.getOutputStream();
                out.write(GREETING);
                out.flush();
                InputStream in = socket.getInputStream();
                byte[] buffer = new byte[8192];
                for (int read; (read = in.read(buffer)) >= 0; ) {
                    out.write(buffer, 0, read);
                    out.flush();
                }
                socket.shutdownOutput();
            } catch (IOException ignored) {
                // 릴레이가 끊었다 — 테스트의 판정은 클라이언트 쪽이 한다
            }
        }

        @Override
        public void close() throws IOException {
            listener.close();
        }
    }
}
