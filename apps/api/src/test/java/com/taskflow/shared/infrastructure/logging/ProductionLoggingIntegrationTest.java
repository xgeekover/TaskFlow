package com.taskflow.shared.infrastructure.logging;

import com.taskflow.shared.infrastructure.config.ProductionSettingsInitializer;
import com.taskflow.shared.presentation.web.TraceIdFilter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * P8-T05 — <b>실제 prod 프로필</b>로 띄운 앱(application.yml + application-prod.yml + logback-spring.xml 의 prod 절 +
 * ProductionSettingsInitializer, 무작위 포트 Tomcat)의 로그. DB 연결만 공용 테스트 컨테이너로 바꾼다(URL = application.yml 의 개발 URL —
 * 운영 TLS 연결은 {@code ProductionDatabaseTls*IntegrationTest} 가 증명한다). 그 밖의 prod 필수 변수는 쓰이지 않는 자리 값이다.
 *
 * <ul>
 *   <li>요청 로그 이벤트(P7-S-01 재현 요청 — 해석 실패 쿼리의 거부 INFO)는 JSON 한 줄이고 그 {@code traceId} 가 응답의 {@code X-Trace-Id}
 *       와 같다. 모든 CR/LF 입력 경로를 거친 동안의 출력은 <b>줄마다 JSON 객체</b>이고 위조한 줄이 없다.</li>
 *   <li>민감 값(D-033)이 운영 형식의 로그 어디에도 없다.</li>
 * </ul>
 *
 * <p>로깅 구성: 테스트 JVM 의 Logback 은 캐시된 다른 컨텍스트가 이미 구성했다 — 이 클래스가 컨텍스트를 띄우기 전에 "구성됨" 표시를 지워
 * ({@link BootLogging#forgetInitialization()}) 이 prod 컨텍스트의 시작이 실제 앱처럼 로깅을 구성하게 한다. 끝나면 기본 형식으로 되돌린다.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles(ProductionSettingsInitializer.PRODUCTION_PROFILE)
@ExtendWith(OutputCaptureExtension.class)
class ProductionLoggingIntegrationTest extends LogSafetyScenario {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * 컨텍스트가 뜨기 전에 "구성됨" 표시를 지운다(P8-FIX-B2 ⑦ — 정적 초기화 대신, T05 리뷰 R4). 클래스의 {@code @BeforeAll} 은 테스트
     * 인스턴스(PER_METHOD 수명)를 만들기 전이고, SpringExtension 은 인스턴스를 준비할 때 컨텍스트를 띄우므로 순서가 보장된다.
     */
    @BeforeAll
    static void forgetTheLoggingInitialization() {
        BootLogging.forgetInitialization();
    }

    @DynamicPropertySource
    static void production(DynamicPropertyRegistry registry) {
        BootLogging.productionPlaceholders().forEach((name, value) -> {
            // DB 접속 변수는 IntegrationTest 가 공용 컨테이너 값으로 넣는다(TLS 두 변수는 아래 URL 교체로 쓰이지 않는다).
            if (!name.startsWith("TASKFLOW_DB_") || name.startsWith("TASKFLOW_DB_SSL_")) {
                registry.add(name, () -> value);
            }
        });
        registry.add("spring.datasource.url", LogSafetyScenario::developmentDatabaseUrl);
    }

    @AfterAll
    static void restoreTheDefaultLogging() {
        BootLogging.configureAsDefault();
    }

    @Test
    void requestEventsAreOneJsonLineWithTheRequestTraceIdAndNoCrLfInputForgesALine(CapturedOutput output) throws Exception {
        String id = UUID.randomUUID().toString().substring(0, 8);
        int start = output.getAll().length();

        String traceId = sendCrLfInputs(id);

        String logged = output.getAll().substring(start);
        SoftAssertions softly = new SoftAssertions();
        List<JsonNode> events = jsonEvents(softly, logged);
        softly.assertThat(logged.lines().filter(line -> line.startsWith(FAKE_TIME))).as("위조한 줄 없음").isEmpty();
        softly.assertThat(logged).as("CR 원문 없음").doesNotContain("\r");
        List<JsonNode> rejected = events.stream()
                .filter(event -> traceId.equals(event.path(TraceIdFilter.MDC_KEY).asString())).toList();
        softly.assertThat(rejected).as("재현 요청의 이벤트(traceId %s)", traceId).hasSize(1);
        rejected.forEach(event -> {
            softly.assertThat(event.path("message").asString()).isEqualTo(REJECTED);
            softly.assertThat(event.path("log").path("level").asString()).isEqualTo("INFO");
        });
        softly.assertAll();
    }

    @Test
    void sensitiveValuesNeverReachTheProductionLog(CapturedOutput output) {
        int start = output.getAll().length();

        List<String> secrets = driveSensitiveFlows(UUID.randomUUID().toString().substring(0, 8));

        String logged = output.getAll().substring(start);
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(jsonEvents(softly, logged)).as("흐름 동안 로그가 있다(형식 확인의 대상)").isNotEmpty();
        for (String secret : secrets) {
            softly.assertThat(logged).as("운영 로그에 민감 값").doesNotContain(secret);
        }
        softly.assertAll();
    }

    /** 출력의 모든 줄이 JSON 객체여야 한다(이벤트 하나 = 한 줄) — 아니면 실패로 모으고, 읽은 이벤트를 돌려준다. */
    private static List<JsonNode> jsonEvents(SoftAssertions softly, String output) {
        List<JsonNode> events = new ArrayList<>();
        output.lines().filter(line -> !line.isBlank()).forEach(line -> {
            try {
                JsonNode event = JSON.readTree(line);
                softly.assertThat(event.isObject()).as("JSON 객체 한 줄: %s", line).isTrue();
                events.add(event);
            } catch (RuntimeException e) {
                softly.fail("JSON 이 아닌 줄(이벤트가 여러 줄로 나뉘었거나 운영 형식이 아니다): %s", line);
            }
        });
        return events;
    }
}
