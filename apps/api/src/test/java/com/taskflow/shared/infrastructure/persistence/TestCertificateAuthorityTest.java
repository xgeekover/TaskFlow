package com.taskflow.shared.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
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
}
