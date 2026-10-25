package com.taskflow.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 통합 테스트 베이스 — 실제 MariaDB(Testcontainers 싱글턴, H2 금지) + 전체 Spring 컨텍스트 + MockMvc (D-030).
 * 같은 설정을 쓰는 테스트 클래스는 Spring 컨텍스트 캐시를 공유한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
public abstract class IntegrationTest {

    @DynamicPropertySource
    static void mariaDb(DynamicPropertyRegistry registry) {
        MariaDbTestContainer.registerDataSourceProperties(registry);
    }
}
