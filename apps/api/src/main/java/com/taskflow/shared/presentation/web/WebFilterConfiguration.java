package com.taskflow.shared.presentation.web;

import com.taskflow.identity.infrastructure.security.SecurityConfiguration;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.security.web.header.HeaderWriter;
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

    /**
     * 보안 체인({@code FilterChainProxy} — {@link SecurityFilterProperties#DEFAULT_FILTER_ORDER} = -100, 이 앱은 {@code spring.security.filter.order}
     * 를 바꾸지 않는다) <b>뒤</b>, DispatcherServlet 앞 — 방화벽 400·인증 401·CSRF 403 이 multipart 415 보다 먼저다(P8-FIX-B12).
     */
    static final int MULTIPART_GATE_FILTER_ORDER = SecurityFilterProperties.DEFAULT_FILTER_ORDER + 10;

    @Bean
    public FilterRegistrationBean<TraceIdFilter> traceIdFilter() {
        FilterRegistrationBean<TraceIdFilter> registration = new FilterRegistrationBean<>(new TraceIdFilter());
        registration.setOrder(TRACE_ID_FILTER_ORDER);
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ASYNC, DispatcherType.ERROR);
        registration.addUrlPatterns("/*");
        return registration;
    }

    /**
     * REQUEST 디스패치에서 한 번 — 그 요청의 뒤따르는 ERROR·ASYNC 디스패치는 같은 쿼리로 이 필터를 이미 통과했다. 예외: 컨테이너가 경로를
     * 앱보다 먼저 거부해 {@code shared.infrastructure.config.RejectedPathErrorPageValve} 가 앱의 오류 페이지로 보낸 요청은 ERROR 디스패치만
     * 타고 REQUEST 디스패치 필터를 한 번도 지나지 않는다 — 이 필터의 쿼리 판정도 받지 않는다. 오류 페이지는 파라미터를 읽지 않으므로
     * 해석할 수 없는 쿼리가 붙어도 같은 400 {@code MALFORMED_REQUEST} problem 이다({@code ContainerPathRejectionHttpSecurityTest}).
     *
     * <p>거부 응답의 보안 헤더는 보안 체인과 같은 작성기다 — 빈 {@link SecurityConfiguration#SECURITY_HEADER_WRITER}
     * ({@code identity.infrastructure.security.SecurityConfiguration} — 정본 목록을 묶은 것, P8-FIX-B5 ①). 클래스·메서드를 부르지 않고 빈으로
     * 받는다(AR-03·AR-07). 이름은 그 상수 하나를 그대로 쓴다(P8-FIX-B6 ②) — 이 한정자가 {@code shared → identity.infrastructure} 의 문서화된
     * 예외다(소스는 상수, 실행 시에는 빈 — {@code ArchitectureRulesTest} 머리 주석).
     */
    @Bean
    public FilterRegistrationBean<QueryDecodingFilter> queryDecodingFilter(
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver handlerExceptionResolver,
            @Qualifier(SecurityConfiguration.SECURITY_HEADER_WRITER) HeaderWriter securityHeaderWriter) {
        FilterRegistrationBean<QueryDecodingFilter> registration =
                new FilterRegistrationBean<>(new QueryDecodingFilter(handlerExceptionResolver, securityHeaderWriter));
        registration.setOrder(QUERY_DECODING_FILTER_ORDER);
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        registration.addUrlPatterns("/*");
        return registration;
    }

    /**
     * 업로드 세 경로(POST {@code /api/v1/tasks|comments/{id}/attachments}·{@code /api/v1/wiki/pages/{id}/files} —
     * {@code MultipartGateFilter.UPLOAD_PATH}) 밖의 multipart 를 해석하지 않는다(P8-FIX-B12 — P8-S-07). <b>모든 디스패치 종류</b>에
     * 건다 — REQUEST 디스패치는 415, ERROR·FORWARD·INCLUDE·ASYNC 디스패치는 multipart 를 숨긴 요청을 넘긴다
     * ({@link MultipartGateFilter}). 응답 작성기·보안 헤더는 {@link #queryDecodingFilter} 와 같은 빈이다.
     */
    @Bean
    public FilterRegistrationBean<MultipartGateFilter> multipartGateFilter(
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver handlerExceptionResolver,
            @Qualifier(SecurityConfiguration.SECURITY_HEADER_WRITER) HeaderWriter securityHeaderWriter) {
        FilterRegistrationBean<MultipartGateFilter> registration =
                new FilterRegistrationBean<>(new MultipartGateFilter(handlerExceptionResolver, securityHeaderWriter));
        registration.setOrder(MULTIPART_GATE_FILTER_ORDER);
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.FORWARD, DispatcherType.INCLUDE,
                DispatcherType.ASYNC, DispatcherType.ERROR);
        registration.addUrlPatterns("/*");
        return registration;
    }
}
