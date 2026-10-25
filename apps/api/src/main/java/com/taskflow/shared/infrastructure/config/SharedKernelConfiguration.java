package com.taskflow.shared.infrastructure.config;

import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.domain.UuidV7Generator;
import java.security.SecureRandom;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class SharedKernelConfiguration {

    /**
     * UTC 시계 (D-007). 마이크로초 단위로 끊어 DATETIME(6) 에 저장한 값과 읽어 온 값이 정확히 같게 한다.
     * 테스트는 이 빈을 고정 시계로 바꿔 "오늘" 판정을 결정적으로 만든다.
     */
    @Bean
    public Clock clock() {
        return new MicrosecondClock(Clock.systemUTC());
    }

    @Bean
    public IdGenerator idGenerator(Clock clock) {
        return new UuidV7Generator(clock, new SecureRandom());
    }
}
