package com.taskflow.support;

import com.taskflow.support.mail.RecordingEmailSender;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 통합 테스트 공용 경계 가짜 (테스트 전략 E-7 — 컨텍스트 하나 원칙). 모든 통합 테스트가 같은 구성을 쓰므로 Spring 컨텍스트
 * 캐시가 갈라지지 않는다. 메일 발송 포트(SMTP 로 나가지 않게 — 개발 실행은 Mailpit), 이벤트 관찰, SQL 문장 수 카운터(E-19).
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

    /**
     * {@link DataSource} 빈을 {@link SqlStatementCounter} 의 래퍼로 감싼다(E-19 — 클래스별 대체 빈 대신 공용 구성에, E-7). 세는 것은
     * {@code SqlStatementCounter.measure} 안의 스레드뿐이라 다른 테스트의 동작은 바뀌지 않는다. {@code unwrap(HikariDataSource.class)}
     * 는 원래 풀에 닿는다({@code DelegatingDataSource}).
     */
    @Bean
    static BeanPostProcessor sqlStatementCountingDataSource() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                return bean instanceof DataSource dataSource ? SqlStatementCounter.wrap(dataSource) : bean;
            }
        };
    }
}
