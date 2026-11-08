package com.taskflow.shared.infrastructure.config;

import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 내장 Tomcat 이 {@code Accept-Language} 를 해석하지 않게 한다 (P8-FIX-B1, ADR-007) — 엔진 파이프라인에
 * {@link AcceptLanguageRemovalValve} 를 붙인다(Spring Boot 가 {@code RemoteIpValve} 를 붙이는 것과 같은 {@code addEngineValves}).
 * 내장 서버마다 밸브 하나 — 커스터마이저는 팩토리마다 한 번 불린다.
 */
@Configuration(proxyBeanMethods = false)
public class AcceptLanguageRemovalConfiguration {

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> acceptLanguageRemovalCustomizer() {
        return factory -> factory.addEngineValves(new AcceptLanguageRemovalValve());
    }
}
