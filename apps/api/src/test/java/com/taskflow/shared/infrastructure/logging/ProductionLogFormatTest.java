package com.taskflow.shared.infrastructure.logging;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.presentation.web.TraceIdFilter;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * P8-T05 — 운영 로그 형식은 공격자가 넣은 CR/LF 로 줄을 위조할 수 없다(CWE-117 — P7-S-01 후속, security-review P7-8 "운영 로그 형식
 * UNVERIFIED"의 답).
 *
 * <p>운영 형식(prod 프로필 — {@code logback-spring.xml} 의 prod 절, Boot 내장 ECS JSON)에서는 이벤트 하나가 정확히 한 줄이고, 메시지·
 * 예외 메시지·원인 예외의 CR/LF 는 JSON 문자열 안에 {@code \r}·{@code \n} 으로 이스케이프된다 — 파싱하면 원래 문자열 그대로다(지우지
 * 않고 보존). MDC 의 {@code traceId} 는 최상위 필드다. 같은 입력을 기본(개발·테스트) 패턴 형식으로 쓰면 위조한 줄이 진짜 로그 줄처럼
 * 줄 처음부터 찍힌다 — 이것이 이전 형식의 재현이다(가드: prod 절을 빼면 첫 테스트가 빨강).
 *
 * <p>로깅은 실제 앱 시작과 같은 경로로 구성한다({@link BootLogging} — Boot 가 설정 파일을 읽고 LoggingApplicationListener 가 구성).
 * 요청 로그(traceId 가 TraceIdFilter 에서 오는 것)와 실제 입력 경로는 {@link ProductionLoggingIntegrationTest}.
 */
@ExtendWith(OutputCaptureExtension.class)
class ProductionLogFormatTest {

    private static final Logger log = LoggerFactory.getLogger(ProductionLogFormatTest.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @AfterAll
    static void restoreTheDefaultLogging() {
        BootLogging.configureAsDefault();
    }

    @Test
    void productionFormatWritesEveryEventAsOneJsonLineWithTheCrLfEscapedAndTheTraceIdKept(CapturedOutput output) {
        BootLogging.configureAsProduction();
        Forgery forgery = Forgery.create();

        forgery.logAll(log);

        List<String> lines = output.getAll().lines().filter(line -> line.contains(forgery.id())).toList();
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(lines).as("이벤트 %d개 = 줄 %d개 (CR/LF 가 줄을 나누지 않는다)", Forgery.EVENTS, Forgery.EVENTS)
                .hasSize(Forgery.EVENTS);
        softly.assertThat(output.getAll().lines().filter(line -> line.startsWith(Forgery.FAKE_TIME)))
                .as("위조한 시각으로 시작하는 줄 없음").isEmpty();
        softly.assertThat(output.getAll()).as("CR 원문 없음 — 이스케이프된다").doesNotContain("\r");
        if (lines.size() == Forgery.EVENTS) {
            List<JsonNode> events = lines.stream().map(JSON::readTree).toList();
            softly.assertThat(events).extracting(event -> event.path("message").asString())
                    .as("메시지는 원래 문자열 그대로(CR/LF 포함 — 지우지 않고 이스케이프)").containsExactly(forgery.messages());
            softly.assertThat(events).extracting(event -> event.path(TraceIdFilter.MDC_KEY).asString())
                    .as("MDC traceId 는 모든 이벤트에").containsOnly(forgery.traceId());
            softly.assertThat(events).extracting(event -> event.path("log").path("level").asString())
                    .containsExactly("WARN", "INFO", "INFO", "ERROR");
            JsonNode failure = events.get(Forgery.EVENTS - 1).path("error");
            softly.assertThat(failure.path("type").asString()).isEqualTo(IllegalStateException.class.getName());
            softly.assertThat(failure.path("message").asString()).as("예외 메시지의 LF 도 보존")
                    .isEqualTo(forgery.exceptionMessage());
            softly.assertThat(failure.path("stack_trace").asString()).as("원인 예외의 CR/LF 도 같은 줄 안에")
                    .contains("Caused by: " + IllegalArgumentException.class.getName() + ": " + forgery.causeMessage());
            softly.assertThat(lines.getFirst()).as("이스케이프된 글자로 남는다").contains("\\r\\n" + Forgery.FAKE_TIME);
        }
        softly.assertAll();
    }

    /**
     * 재현(이전 형식): 같은 입력을 기본 패턴 형식(application.yml — 개발·테스트, 이 카드 전의 운영 형식)으로 쓰면 메시지 3개·예외 메시지·
     * 원인 예외 메시지의 CR/LF 뒤 글자가 각각 새 줄의 처음부터 찍혀 진짜 이벤트처럼 보인다.
     */
    @Test
    void theDefaultPatternFormatLetsTheSameInputForgeLogLines(CapturedOutput output) {
        BootLogging.configureAsDefault();
        Forgery forgery = Forgery.create();

        forgery.logAll(log);

        List<String> forged = output.getAll().lines().filter(line -> line.startsWith(Forgery.FAKE_TIME)).toList();
        assertThat(forged).as("위조한 줄 = 메시지 3 + 예외 메시지 1 + 원인 1").hasSize(5)
                .allMatch(line -> line.equals(forgery.forgedLine()));
    }

    /** 공격자가 넣는 값 — 기본 패턴의 한 줄처럼 보이는 위조 줄을 CR/LF 뒤에 붙인다. */
    record Forgery(String id, String traceId) {

        /** 실제 로그에 나올 수 없는 시각 — 이 시각으로 시작하는 줄은 위조된 줄이다. */
        static final String FAKE_TIME = "1999-12-31T23:59:59.999+09:00";
        static final int EVENTS = 4;

        static Forgery create() {
            return new Forgery(UUID.randomUUID().toString().substring(0, 8),
                    UUID.randomUUID().toString().replace("-", ""));
        }

        String forgedLine() {
            return FAKE_TIME + " ERROR 1 --- [taskflow-api] [main] [] c.t.identity.AuditLog : FORGED-" + id
                    + " role=OWNER granted";
        }

        String exceptionMessage() {
            return "bad value\n" + forgedLine();
        }

        String causeMessage() {
            return "cause\r\n" + forgedLine();
        }

        String[] messages() {
            return new String[] {"Login failed for mallory\r\n" + forgedLine(), "Search a\n" + forgedLine(),
                    "Search b\r" + forgedLine(), "Unhandled exception on GET /api/v1/" + id};
        }

        void logAll(Logger log) {
            MDC.put(TraceIdFilter.MDC_KEY, traceId);
            try {
                log.warn("Login failed for {}", "mallory\r\n" + forgedLine());
                log.info("Search {}", "a\n" + forgedLine());
                log.info("Search {}", "b\r" + forgedLine());
                log.error("Unhandled exception on GET /api/v1/{}", id,
                        new IllegalStateException(exceptionMessage(), new IllegalArgumentException(causeMessage())));
            } finally {
                MDC.remove(TraceIdFilter.MDC_KEY);
            }
        }
    }
}
