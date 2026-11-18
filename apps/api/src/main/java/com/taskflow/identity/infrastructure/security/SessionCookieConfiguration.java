package com.taskflow.identity.infrastructure.security;

import jakarta.servlet.DispatcherType;
import java.util.EnumSet;
import com.taskflow.shared.infrastructure.config.ProductionSettingsInitializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.session.SessionRepository;
import org.springframework.session.web.http.DefaultCookieSerializer;

/**
 * Spring Session 세션 쿠키 (D-012, ADR-005 §3.1): 이름은 {@code server.servlet.session.cookie.name} — 개발·테스트 {@code TASKFLOW_SESSION},
 * 운영 {@code __Host-TASKFLOW_SESSION}(application-prod.yml — D-100, P8-T26; 운영은 {@code ProductionSettingsInitializer} 가 그 이름과
 * {@code Secure} 만 받는다), {@code Path=/}, {@code HttpOnly},
 * {@code SameSite=Lax}, {@code Secure} 는 설정값(개발 {@code TASKFLOW_COOKIE_SECURE=false}, 운영 프로필은 항상 true).
 *
 * <p>Spring Boot 도 {@code server.servlet.session.cookie.*} 로 이 쿠키를 만들어 주지만 <b>내장 서버로 뜰 때만</b>이다 — 서블릿
 * 컨텍스트가 미리 있는 환경(WAR 배포, 그리고 MockMvc 통합 테스트)에서는 그 컨텍스트의 세션 쿠키 설정을 읽어 이름이 기본값
 * {@code SESSION} 이 되고 HttpOnly·SameSite 가 빠진다(P2-T01 실측). 그래서 직렬화기를 직접 만들어 환경과 무관하게 같은 쿠키를
 * 쓴다. HttpOnly·SameSite 는 보안 정책이라 설정으로 끌 수 없게 고정한다. 쿠키 값은 세션 ID 의 base64(Spring Session 기본).
 *
 * <p>Domain 은 두지 않는다(host-only) — 세션·CSRF 쿠키의 이 좌표(host-only·{@code Path=/})가 {@link DuplicateCookieFilter} 가 지우지 않는
 * "정본"이다(P8-T06).
 */
@Configuration(proxyBeanMethods = false)
public class SessionCookieConfiguration {

    /** prod 에서 받은 이름·Secure 가 고정 값이 아니면 빈 생성을 거부한다(P8-FIX-B2 ⑫ — 서블릿 컨텍스트 매개변수는 기동 전 검사를 비켜간다). */
    @Bean
    DefaultCookieSerializer cookieSerializer(@Value("${server.servlet.session.cookie.name}") String cookieName,
            @Value("${server.servlet.session.cookie.secure:false}") boolean secure, Environment environment) {
        ProductionSettingsInitializer.requireInProduction(environment, ProductionSettingsInitializer.SESSION_COOKIE_NAME_PROPERTY,
                cookieName, ProductionSettingsInitializer.PRODUCTION_SESSION_COOKIE_NAME);
        ProductionSettingsInitializer.requireInProduction(environment, ProductionSettingsInitializer.SESSION_COOKIE_SECURE_PROPERTY,
                secure, Boolean.TRUE);
        DefaultCookieSerializer serializer = new DefaultCookieSerializer();
        serializer.setCookieName(cookieName);
        serializer.setCookiePath("/");
        serializer.setUseHttpOnlyCookie(true);
        serializer.setSameSite("Lax");
        serializer.setUseSecureCookie(secure);
        return serializer;
    }

    /**
     * 같은 이름의 세션·CSRF 쿠키가 한 요청에 여럿이면 어느 값도 쓰지 않는다(P8-T06 — 쿠키 심기 방어). 세션 필터보다 앞이어야 하고
     * ({@link DuplicateCookieFilter#ORDER}), 모든 디스패치에 건다(컨테이너 ERROR 디스패치도 원래 요청의 쿠키로 세션을 다시 찾는다).
     */
    @Bean
    FilterRegistrationBean<DuplicateCookieFilter> duplicateCookieFilter(DefaultCookieSerializer cookieSerializer,
            SessionRepository<?> sessionRepository,
            @Value("${server.servlet.session.cookie.name}") String cookieName,
            @Value("${" + SecurityConfiguration.CSRF_COOKIE_NAME_PROPERTY + "}") String csrfCookieName,
            @Value("${server.servlet.session.cookie.secure:false}") boolean secure) {
        FilterRegistrationBean<DuplicateCookieFilter> registration = new FilterRegistrationBean<>(
                new DuplicateCookieFilter(cookieName, csrfCookieName, cookieSerializer, sessionRepository, secure));
        registration.setOrder(DuplicateCookieFilter.ORDER);
        registration.setDispatcherTypes(EnumSet.allOf(DispatcherType.class));
        registration.addUrlPatterns("/*");
        return registration;
    }
}
