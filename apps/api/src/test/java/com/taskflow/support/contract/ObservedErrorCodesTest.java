package com.taskflow.support.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * P-21 보고서 경로 (P8-FIX-B4) — 테스트 태스크가 넘긴 경로를 쓰고({@code test} 와 {@code perfTest} 가 다른 파일), 없으면 기본 경로.
 * 실제 두 태스크의 값은 {@code build.gradle} 의 {@code systemProperty} 가 정한다.
 */
class ObservedErrorCodesTest {

    @Test
    void theReportPathComesFromTheTaskPropertyOrFallsBackToTheDefault() {
        assertThat(ObservedErrorCodes.reportPath(null)).isEqualTo(Path.of("build/reports/contract/observed-error-codes.txt"));
        assertThat(ObservedErrorCodes.reportPath(" ")).isEqualTo(ObservedErrorCodes.DEFAULT_REPORT);
        assertThat(ObservedErrorCodes.reportPath("/tmp/reports/observed-error-codes-perfTest.txt"))
                .isEqualTo(Path.of("/tmp/reports/observed-error-codes-perfTest.txt"));
    }

    @Test
    void theGradleTestTaskWritesTheReportTheGateReads() {
        // ./gradlew test 는 이 JVM 에 test 태스크의 경로를 넘긴다 — perfTest 의 파일이 아니다.
        String configured = System.getProperty(ObservedErrorCodes.REPORT_PATH_PROPERTY);
        if (configured != null) {
            assertThat(ObservedErrorCodes.reportPath()).isAbsolute()
                    .endsWithRaw(Path.of("build", "reports", "contract", "observed-error-codes.txt"));
        } else {
            assertThat(ObservedErrorCodes.reportPath()).isEqualTo(ObservedErrorCodes.DEFAULT_REPORT);
        }
    }
}
