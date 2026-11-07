package com.taskflow.shared.infrastructure.config;

import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 내장 Tomcat 이 경로를 앱보다 먼저 거부한 요청도 다른 오류와 같은 problem+json 400 {@code MALFORMED_REQUEST} 로 답하게 한다 (P8-T07,
 * D-010·D-049). 앱 컨텍스트의 호스트 파이프라인에 {@link RejectedPathErrorPageValve} 를 붙인다 — Spring Boot 가 같은 호스트에
 * {@code ErrorReportValve} 를 붙이는 방식과 같다. 응답 본문·헤더·traceId 는 앱의 오류 디스패치({@code ProblemErrorController})가 만든다 —
 * 이 설정은 problem 을 직접 쓰지 않는다(problem 형식은 한 곳 — infrastructure 는 presentation 을 부르지 않는다, ArchUnit AR-03).
 */
@Configuration(proxyBeanMethods = false)
public class RejectedPathErrorPageConfiguration {

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> rejectedPathErrorPageCustomizer() {
        return factory -> factory.addContextCustomizers(
                context -> context.getParent().getPipeline().addValve(new RejectedPathErrorPageValve(context)));
    }
}
