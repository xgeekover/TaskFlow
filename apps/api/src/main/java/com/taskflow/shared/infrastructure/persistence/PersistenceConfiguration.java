package com.taskflow.shared.infrastructure.persistence;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.support.SQLExceptionTranslator;

/**
 * 영속성 공용 설정 (D-005, D-042).
 *
 * <p>트랜잭션 격리 수준은 코드가 아니라 설정으로 고정한다({@code application.yml}): Hikari
 * {@code transaction-isolation: TRANSACTION_READ_COMMITTED} + JDBC URL {@code transactionIsolation=READ_COMMITTED}.
 */
@Configuration(proxyBeanMethods = false)
public class PersistenceConfiguration {

    /** 자동 구성된 {@code JdbcTemplate}(과 그 위의 {@code JdbcClient})이 쓰는 예외 번역기 — MariaDB 1020 → 409 방어. */
    @Bean
    public SQLExceptionTranslator sqlExceptionTranslator() {
        return new MariaDbSqlExceptionTranslator();
    }
}
