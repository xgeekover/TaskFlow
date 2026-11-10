package com.taskflow.shared.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * P8-FIX-B2 ① — {@link TestCertificateAuthority#runBounded} 의 시간 제한이 실제로 멈춘 자식 프로세스를 끝낸다(keytool 이 멈춰도 Gradle 이
 * 끝없이 기다리지 않는다). 자식은 테스트 JVM 의 {@code java} 로 띄운 아래 {@code main} 들이다(외부 명령·새 의존성 없이 macOS·Linux
 * 같은 동작).
 *
 * <p>가드: 수정 전 순서(파이프를 {@code readAllBytes()} 로 끝까지 읽은 뒤 {@code waitFor}, stdin 열린 채)로 되돌리면 두 테스트 모두
 * 아래 {@link Timeout}(별도 스레드 — 막힌 읽기도 끊는다)에 걸려 빨강이다.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class TestCertificateAuthorityTest {

    /** 멈춘 자식이 스스로 끝나는 시간 — 시간 제한(2 s)보다 훨씬 길어, 제한 안에 끝났다면 강제 종료 때문이다. */
    private static final long CHILD_SELF_EXIT_MILLIS = 120_000;

    @TempDir
    Path temp;

    /**
     * P8-FIX-B5 ⑥ (P8-FIX-B2 리뷰 R6) — 실패 뒤의 강제 종료·회수가 다시 실패해도(자식이 끝나지 않음 — 진짜 프로세스로는 만들 수 없어 가짜)
     * 원래 실패가 던져지고 회수 실패는 {@code getSuppressed()} 에 남는다: stdin 닫기 실패(IOException)·인터럽트·시간 초과 모두.
     */
    @Test
    void aReapFailureIsKeptAsSuppressedAndDoesNotHideTheOriginalFailure() {
        UnreapableProcess stdinFails = new UnreapableProcess(new IOException("stdin 닫기 실패(흉내)"), null);
        RuntimeException io = catchThrowableOfType(RuntimeException.class, () -> TestCertificateAuthority.awaitBounded(
                stdinFails, "fake", temp.resolve("io.log"), Duration.ofSeconds(1)));
        assertThat(io).isInstanceOf(UncheckedIOException.class).hasRootCauseMessage("stdin 닫기 실패(흉내)");
        assertReapFailureSuppressed(io, stdinFails);

        UnreapableProcess interrupted = new UnreapableProcess(null, new InterruptedException("흉내"));
        RuntimeException interruption = catchThrowableOfType(RuntimeException.class, () -> TestCertificateAuthority.awaitBounded(
                interrupted, "fake", temp.resolve("interrupt.log"), Duration.ofSeconds(1)));
        assertThat(Thread.interrupted()).as("인터럽트 표시를 되살린다(여기서 지운다)").isTrue();
        assertThat(interruption).isExactlyInstanceOf(IllegalStateException.class).hasCauseInstanceOf(InterruptedException.class);
        assertReapFailureSuppressed(interruption, interrupted);

        UnreapableProcess hung = new UnreapableProcess(null, null);
        RuntimeException timedOut = catchThrowableOfType(RuntimeException.class, () -> TestCertificateAuthority.awaitBounded(
                hung, "fake", temp.resolve("hung.log"), Duration.ofMillis(1)));
        assertThat(timedOut).isInstanceOf(TestCertificateAuthority.TimedOut.class).hasMessageContaining("pid 4242");
        assertReapFailureSuppressed(timedOut, hung);
    }

    private static void assertReapFailureSuppressed(RuntimeException thrown, UnreapableProcess process) {
        assertThat(process.destroyed).as("강제 종료는 시도했다").isTrue();
        assertThat(thrown.getSuppressed()).as("회수 실패는 덧붙는다").singleElement()
                .isInstanceOf(IllegalStateException.class)
                .satisfies(reap -> assertThat(reap).hasMessageContaining("끝나지 않았다").hasMessageContaining("pid 4242"));
    }

    @Test
    void aChildThatNeverExitsIsKilledWithinTheBound() {
        Duration timeout = Duration.ofSeconds(2);
        long started = System.nanoTime();

        TestCertificateAuthority.TimedOut timedOut = catchThrowableOfType(TestCertificateAuthority.TimedOut.class,
                () -> TestCertificateAuthority.runBounded(childCommand(NeverExits.class), temp.resolve("hung.log"), timeout));

        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
        assertThat(timedOut).as("시간 제한을 넘긴 자식 → TimedOut").isNotNull();
        assertThat(timedOut).hasMessageContaining("강제 종료").hasMessageContaining("pid " + timedOut.pid());
        assertThat(elapsed).as("제한(2 s)까지는 기다리고, 자식이 스스로 끝나는 120 s 보다 훨씬 전에 돌아온다")
                .isGreaterThanOrEqualTo(timeout)
                .isLessThan(Duration.ofSeconds(15));
        assertThat(ProcessHandle.of(timedOut.pid()).filter(ProcessHandle::isAlive))
                .as("죽이고 회수했다 — 떠도는 자식이 없다").isEmpty();
    }

    @Test
    void stdinIsClosedSoAChildWaitingForInputFinishesAtOnce() throws IOException {
        Path output = temp.resolve("stdin.log");

        int exitCode = TestCertificateAuthority.runBounded(childCommand(ReadsStdinToEnd.class), output,
                Duration.ofSeconds(30));

        assertThat(exitCode).as("stdin 이 EOF → 입력(프롬프트)을 기다리던 자식이 정상 종료").isZero();
        assertThat(Files.readString(output, StandardCharsets.UTF_8)).as("출력은 파일로 — 종료 뒤 읽는다").contains("stdin-eof");
    }

    private static List<String> childCommand(Class<?> main) {
        try {
            Path classes = Path.of(main.getProtectionDomain().getCodeSource().getLocation().toURI());
            return List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx32m",
                    "-cp", classes.toString(), main.getName());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 멈춘 keytool 의 대역 — 출력을 열어 둔 채 끝나지 않는다(스스로는 {@value #CHILD_SELF_EXIT_MILLIS} ms 뒤에만). */
    static final class NeverExits {

        public static void main(String[] arguments) throws InterruptedException {
            System.out.println("hung-child-started");
            System.out.flush();
            Thread.sleep(CHILD_SELF_EXIT_MILLIS);
        }
    }

    /** 프롬프트에서 입력을 기다리는 keytool 의 대역 — stdin 이 EOF 가 될 때까지 읽고 끝난다. */
    static final class ReadsStdinToEnd {

        public static void main(String[] arguments) throws IOException {
            System.in.readAllBytes();
            System.out.println("stdin-eof");
        }
    }

    /** {@code destroyForcibly} 뒤에도 끝나지 않는 가짜 자식 — stdin 닫기·첫 기다림의 실패를 정할 수 있다. */
    private static final class UnreapableProcess extends Process {

        private final IOException stdinFailure;
        private final InterruptedException firstWaitFailure;
        private int waits;
        boolean destroyed;

        UnreapableProcess(IOException stdinFailure, InterruptedException firstWaitFailure) {
            this.stdinFailure = stdinFailure;
            this.firstWaitFailure = firstWaitFailure;
        }

        @Override
        public OutputStream getOutputStream() {
            return new OutputStream() {
                @Override
                public void write(int b) {
                }

                @Override
                public void close() throws IOException {
                    if (stdinFailure != null) {
                        throw stdinFailure;
                    }
                }
            };
        }

        @Override
        public InputStream getInputStream() {
            return InputStream.nullInputStream();
        }

        @Override
        public InputStream getErrorStream() {
            return InputStream.nullInputStream();
        }

        @Override
        public int waitFor() {
            throw new UnsupportedOperationException("끝나지 않는다");
        }

        @Override
        public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
            waits++;
            if (waits == 1 && firstWaitFailure != null) {
                throw firstWaitFailure;
            }
            return false;
        }

        @Override
        public int exitValue() {
            throw new IllegalThreadStateException("끝나지 않았다");
        }

        @Override
        public void destroy() {
            destroyed = true;
        }

        @Override
        public Process destroyForcibly() {
            destroyed = true;
            return this;
        }

        @Override
        public long pid() {
            return 4242;
        }
    }
}
