package com.taskflow.identity.infrastructure.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.session.web.http.DefaultCookieSerializer;

/**
 * Spring Session 세션 쿠키 (D-012, ADR-005 §3.1): 이름 {@code TASKFLOW_SESSION}, {@code Path=/}, {@code HttpOnly},
 * {@code SameSite=Lax}, {@code Secure} 는 설정값(개발 {@code TASKFLOW_COOKIE_SECURE=false}, 운영 프로필은 항상 true).
 *
 * <p>Spring Boot 도 {@code server.servlet.session.cookie.*} 로 이 쿠키를 만들어 주지만 <b>내장 서버로 뜰 때만</b>이다 — 서블릿
 * 컨텍스트가 미리 있는 환경(WAR 배포, 그리고 MockMvc 통합 테스트)에서는 그 컨텍스트의 세션 쿠키 설정을 읽어 이름이 기본값
 * {@code SESSION} 이 되고 HttpOnly·SameSite 가 빠진다(P2-T01 실측). 그래서 직렬화기를 직접 만들어 환경과 무관하게 같은 쿠키를
 * 쓴다. HttpOnly·SameSite 는 보안 정책이라 설정으로 끌 수 없게 고정한다. 쿠키 값은 세션 ID 의 base64(Spring Session 기본).
 */
@Configuration(proxyBeanMethods = false)
public class SessionCookieConfiguration {

    @Bean
    DefaultCookieSerializer cookieSerializer(@Value("${server.servlet.session.cookie.name}") String cookieName,
            @Value("${server.servlet.session.cookie.secure:false}") boolean secure) {
        DefaultCookieSerializer serializer = new DefaultCookieSerializer();
        serializer.setCookieName(cookieName);
        serializer.setCookiePath("/");
        serializer.setUseHttpOnlyCookie(true);
        serializer.setSameSite("Lax");
        serializer.setUseSecureCookie(secure);
        return serializer;
    }
}
