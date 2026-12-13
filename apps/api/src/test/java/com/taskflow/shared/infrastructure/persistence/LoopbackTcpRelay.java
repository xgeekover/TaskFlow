package com.taskflow.shared.infrastructure.persistence;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * <b>테스트 전용</b> TCP 릴레이 — 이 기계의 IPv4 루프백({@value #LOOPBACK_ADDRESS})에서 듣고, 받은 연결마다 {@code upstreamHost:upstreamPort}
 * 로 새 연결을 열어 바이트를 양쪽으로 그대로 넘긴다(TLS 도 끝까지 그대로 — 릴레이는 내용을 보지 않는다). JDK 소켓만 쓴다.
 *
 * <p>쓰임: P8-T04 의 호스트 이름 검사({@link ProductionDatabaseTlsIntegrationTest}). Testcontainers 의 호스트가 이름({@code localhost} —
 * CI·로컬 Docker)이든 IPv4 리터럴(원격 Docker 호스트)이든, 같은 서버에 <b>인증서가 이름 짓지 않은 주소</b>({@link #addressNotNamedBy})로
 * 닿게 한다 — 환경마다 다른 갈래 없이 한 경로다.
 *
 * <p>연결마다 복사 스레드 둘(데몬). 한쪽 끝(EOF)은 반대쪽 출력만 닫아 넘기고(반쪽 닫기), 두 방향이 모두 끝나거나 오류가 나면 두 소켓을
 * 닫는다. {@link #close()} 는 듣기 소켓과 열린 연결을 모두 닫는다 — 그 뒤 포트는 연결을 거부한다. 위쪽 연결은
 * {@value #UPSTREAM_CONNECT_TIMEOUT_MILLIS} ms 안에 열려야 한다.
 */
final class LoopbackTcpRelay implements AutoCloseable {

    /** 릴레이가 듣는 주소 — IPv4 루프백(아래 주소 선택 규칙의 두 답이 모두 여기에 닿는다). */
    static final String LOOPBACK_ADDRESS = "127.0.0.1";
    /** {@value #LOOPBACK_ADDRESS} 의 이름 — 호스트가 이미 {@value #LOOPBACK_ADDRESS} 일 때 쓰는 다른 이름. */
    static final String LOOPBACK_NAME = "localhost";

    private static final int UPSTREAM_CONNECT_TIMEOUT_MILLIS = 10_000;
    private static final Duration ACCEPT_THREAD_JOIN = Duration.ofSeconds(5);
    private static final int BUFFER_BYTES = 16 * 1024;

    private final ServerSocket listener;
    private final String upstreamHost;
    private final int upstreamPort;
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();
    private final Thread acceptor;
    private volatile boolean closed;

    private LoopbackTcpRelay(String upstreamHost, int upstreamPort) throws IOException {
        this.listener = new ServerSocket(0, 50, InetAddress.getByName(LOOPBACK_ADDRESS));
        this.upstreamHost = upstreamHost;
        this.upstreamPort = upstreamPort;
        this.acceptor = Thread.ofPlatform().daemon().name("loopback-relay-accept-" + listener.getLocalPort())
                .unstarted(this::acceptLoop);
    }

    /** {@value #LOOPBACK_ADDRESS} 의 빈 포트에서 듣기 시작한다 — 연결마다 {@code upstreamHost:upstreamPort} 로 넘긴다. */
    static LoopbackTcpRelay start(String upstreamHost, int upstreamPort) throws IOException {
        LoopbackTcpRelay relay = new LoopbackTcpRelay(upstreamHost, upstreamPort);
        relay.acceptor.start();
        return relay;
    }

    /**
     * 주소 선택 규칙 — 이 릴레이에 닿으면서 {@code host} 와 다른 주소: {@value #LOOPBACK_ADDRESS}, 단 {@code host} 가 이미
     * {@value #LOOPBACK_ADDRESS} 이면 {@value #LOOPBACK_NAME}. 서버 인증서의 SAN 이 {@code host} 하나뿐이면 이 주소는 인증서에 없다:
     * {@code localhost}(DNS SAN) → IP 리터럴, IPv4 리터럴(IP SAN) → 다른 IP 리터럴, {@code 127.0.0.1} → 이름.
     */
    static String addressNotNamedBy(String host) {
        return LOOPBACK_ADDRESS.equals(host) ? LOOPBACK_NAME : LOOPBACK_ADDRESS;
    }

    /** 듣는 포트. */
    int port() {
        return listener.getLocalPort();
    }

    private void acceptLoop() {
        while (!closed) {
            Socket client;
            try {
                client = listener.accept();
            } catch (IOException e) {
                return; // close() 가 듣기 소켓을 닫았다(또는 더 받을 수 없다)
            }
            sockets.add(client);
            Socket upstream = new Socket();
            sockets.add(upstream);
            if (closed) { // close() 가 목록을 비운 뒤에 받은 연결
                closeQuietly(client);
                closeQuietly(upstream);
                return;
            }
            try {
                upstream.connect(new InetSocketAddress(upstreamHost, upstreamPort), UPSTREAM_CONNECT_TIMEOUT_MILLIS);
            } catch (IOException e) {
                closeQuietly(client); // 위쪽에 닿지 못하면 이 연결만 끊는다 — 드라이버가 연결 실패로 본다
                closeQuietly(upstream);
                continue;
            }
            AtomicInteger openDirections = new AtomicInteger(2);
            String name = "loopback-relay-" + port() + "-" + client.getPort();
            Thread.ofPlatform().daemon().name(name + "-up").start(() -> pipe(client, upstream, openDirections));
            Thread.ofPlatform().daemon().name(name + "-down").start(() -> pipe(upstream, client, openDirections));
        }
    }

    /** {@code from} 에서 읽은 바이트를 {@code to} 로 — EOF 면 {@code to} 의 출력만 닫는다, 오류면 둘 다 닫는다. */
    private void pipe(Socket from, Socket to, AtomicInteger openDirections) {
        byte[] buffer = new byte[BUFFER_BYTES];
        try {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            for (int read; (read = in.read(buffer)) >= 0; ) {
                out.write(buffer, 0, read);
                out.flush();
            }
            to.shutdownOutput();
        } catch (IOException e) {
            closeQuietly(from);
            closeQuietly(to);
        } finally {
            if (openDirections.decrementAndGet() == 0) {
                closeQuietly(from);
                closeQuietly(to);
                sockets.remove(from);
                sockets.remove(to);
            }
        }
    }

    /** 듣기 소켓과 열린 연결을 모두 닫는다(여러 번 불러도 된다). */
    @Override
    public void close() {
        closed = true;
        closeQuietly(listener);
        for (Socket socket : sockets) {
            closeQuietly(socket);
        }
        sockets.clear();
        try {
            acceptor.join(ACCEPT_THREAD_JOIN);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void closeQuietly(AutoCloseable closeable) {
        try {
            closeable.close();
        } catch (Exception ignored) {
            // 이미 닫혔거나 정리 중의 실패 — 무시한다(테스트의 판정은 연결 결과가 한다)
        }
    }
}
