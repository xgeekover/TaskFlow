package com.taskflow.shared.infrastructure.logging;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.web.TestSupportController;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.ActiveProfiles;

/**
 * P8-T05 — 같은 요청을 <b>기본(개발·테스트) 패턴 형식</b>에서. 이 형식은 CR/LF 를 이스케이프하지 않지만({@link ProductionLogFormatTest}
 * 의 재현), 지금의 실제 입력 경로(D-089 뒤)는 어느 것도 공격자 값을 로그 줄에 싣지 않는다 — 이것이 "살아 있는 경로" 조사의 기록이다.
 * 민감 값(D-033)도 이 형식의 로그에 없다. 컨텍스트는 다른 실제 HTTP 테스트와 같은 구성(RANDOM_PORT + test-support 프로필)이라 공유된다.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(TestSupportController.PROFILE)
@ExtendWith(OutputCaptureExtension.class)
class DefaultLoggingIntegrationTest extends LogSafetyScenario {

    /** 앞선 테스트(운영 프로필을 띄우는 것 포함)가 무엇을 남겼든 기본 형식으로 시작한다. */
    @BeforeAll
    static void defaultLogging() {
        BootLogging.configureAsDefault();
    }

    @Test
    void noLiveInputPathPutsAttackerCrLfIntoALogLine(CapturedOutput output) throws Exception {
        String id = UUID.randomUUID().toString().substring(0, 8);
        int start = output.getAll().length();

        String traceId = sendCrLfInputs(id);

        String logged = output.getAll().substring(start);
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(logged.lines().filter(line -> line.startsWith(FAKE_TIME))).as("위조한 줄 없음").isEmpty();
        List<String> rejected = logged.lines().filter(line -> line.contains(traceId)).toList();
        softly.assertThat(rejected).as("재현 요청의 줄(traceId %s)", traceId).hasSize(1);
        softly.assertThat(rejected).allMatch(line -> line.contains(" INFO ") && line.contains("[" + traceId + "] ")
                && line.endsWith(REJECTED));
        softly.assertAll();
    }

    @Test
    void sensitiveValuesNeverReachTheDefaultLog(CapturedOutput output) {
        int start = output.getAll().length();

        List<String> secrets = driveSensitiveFlows(UUID.randomUUID().toString().substring(0, 8));

        String logged = output.getAll().substring(start);
        // P8-FIX-B2 ⑧(T05 리뷰 R5): 전제 — 흐름 동안 기본 형식의 로그가 실제로 잡혔다(비었으면 "민감 값 없음"이 공허하게 통과한다).
        assertThat(logged.lines().filter(line -> line.contains(" INFO ") || line.contains(" WARN ")))
                .as("전제 — 흐름 동안 기본 형식의 로그 줄이 있다(출력 캡처가 동작한다)").isNotEmpty();
        SoftAssertions softly = new SoftAssertions();
        for (String secret : secrets) {
            softly.assertThat(logged).as("기본 로그에 민감 값").doesNotContain(secret);
        }
        softly.assertAll();
    }
}
