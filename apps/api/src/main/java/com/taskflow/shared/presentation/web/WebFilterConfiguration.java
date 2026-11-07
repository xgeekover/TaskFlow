package com.taskflow.shared.presentation.web;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.HandlerExceptionResolver;

@Configuration(proxyBeanMethods = false)
public class WebFilterConfiguration {

    /** Spring Security 필터 체인(order -100)보다 먼저 실행한다. */
    static final int TRACE_ID_FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE + 10;

    /**
     * traceId 다음, Spring Session({@code SessionRepositoryFilter} — {@code Integer.MIN_VALUE + 50})·보안 체인(-100)보다 앞 — 해석할 수
     * 없는 쿼리는 세션 조회·인증·CSRF 판정 전에 400 이다(D-086 P7-S-01). 앞의 {@code CharacterEncodingFilter}(가장 앞)·관측 필터는
     * 파라미터를 읽지 않는다.
     */
    static final int QUERY_DECODING_FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE + 20;

    @Bean
    public FilterRegistrationBean<TraceIdFilter> traceIdFilter() {
        FilterRegistrationBean<TraceIdFilter> registration = new FilterRegistrationBean<>(new TraceIdFilter());
        registration.setOrder(TRACE_ID_FILTER_ORDER);
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ASYNC, DispatcherType.ERROR);
        registration.addUrlPatterns("/*");
        return registration;
    }

    /** 원래 요청에서 한 번(ERROR·ASYNC 디스패치는 같은 쿼리를 이미 통과했다). */
    @Bean
    public FilterRegistrationBean<QueryDecodingFilter> queryDecodingFilter(
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver handlerExceptionResolver) {
        FilterRegistrationBean<QueryDecodingFilter> registration =
                new FilterRegistrationBean<>(new QueryDecodingFilter(handlerExceptionResolver));
        registration.setOrder(QUERY_DECODING_FILTER_ORDER);
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        registration.addUrlPatterns("/*");
        return registration;
    }
}
