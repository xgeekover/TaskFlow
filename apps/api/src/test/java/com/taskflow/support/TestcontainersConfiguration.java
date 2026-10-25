package com.taskflow.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/**
 * 개발 실행({@code ./gradlew bootTestRun} → {@code TestTaskflowApplication})용 — 싱글턴 MariaDB 컨테이너의 접속 정보를
 * 등록한다. {@code DynamicPropertyRegistrar} 빈은 spring-boot-testcontainers 자동 구성이 테스트 밖에서도 처리한다.
 * 통합 테스트는 {@link IntegrationTest} 의 {@code @DynamicPropertySource} 로 같은 값을 등록한다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    DynamicPropertyRegistrar mariaDbDataSourceProperties() {
        return MariaDbTestContainer::registerDataSourceProperties;
    }
}
