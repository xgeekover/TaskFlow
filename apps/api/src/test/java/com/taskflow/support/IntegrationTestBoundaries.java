package com.taskflow.support;

import com.taskflow.support.mail.RecordingEmailSender;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 통합 테스트 공용 경계 가짜 (테스트 전략 E-7 — 컨텍스트 하나 원칙). 모든 통합 테스트가 같은 구성을 쓰므로 Spring 컨텍스트
 * 캐시가 갈라지지 않는다. 지금은 메일 발송 포트 하나다(SMTP 로 나가지 않게 — 개발 실행은 Mailpit).
 */
@TestConfiguration(proxyBeanMethods = false)
public class IntegrationTestBoundaries {

    @Bean
    @Primary
    RecordingEmailSender recordingEmailSender() {
        return new RecordingEmailSender();
    }

    /** 이벤트 리스너가 발행자와 같은 스레드·트랜잭션에서 도는지·발행 시점을 기록한다(관찰만 — 동작을 바꾸지 않는다). */
    @Bean
    EventProbe eventProbe(JdbcClient jdbc) {
        return new EventProbe(jdbc);
    }
}
