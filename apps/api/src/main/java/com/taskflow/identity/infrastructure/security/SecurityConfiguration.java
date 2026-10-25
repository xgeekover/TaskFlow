package com.taskflow.identity.infrastructure.security;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;

/**
 * 기본 보안 체인 (D-012, D-033). 인증 엔드포인트 자체는 Phase 2 에서 구현한다.
 *
 * <p>매처는 위에서부터 먼저 맞는 것이 이긴다 — 순서가 곧 인가 규칙이다. 마지막은 {@code denyAll()}:
 * 여기 적지 않은 경로는 열리지 않는다.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {

    /**
     * 인증 없이 호출하는 /api/v1 엔드포인트(D-012) — 계약에서 세션 없이 호출할 수 있는 오퍼레이션과 같은 집합이어야 한다
     * (계약 보안 교차 검사 테스트가 강제). CSRF 토큰은 여전히 필요하다(GET 제외). 로그아웃은 세션이 없거나 만료돼도 204 인
     * 멱등 오퍼레이션이라 공개 경로다(계약 {@code logout} 의 security 에 세션 없는 대안이 있다).
     */
    static final String[] PUBLIC_API_PATTERNS = {
        "/api/v1/auth/csrf",
        "/api/v1/auth/register",
        "/api/v1/auth/login",
        "/api/v1/auth/logout",
        "/api/v1/auth/password-reset/**",
    };

    static final String[] PUBLIC_ACTUATOR_PATTERNS = {"/actuator/health", "/actuator/health/**", "/actuator/info"};

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ProblemSecurityHandler problemSecurityHandler,
            @Value("${server.servlet.session.cookie.secure:false}") boolean secureCookies) throws Exception {
        http
            // SPA CSRF — 쿠키 XSRF-TOKEN(HttpOnly=false, JS 가 읽음) 값을 헤더 X-XSRF-TOKEN 으로 되돌려 보낸다(이중 제출).
            // 토큰은 헤더에서만 읽는다(D-012a). csrf().spa() 는 _csrf 파라미터도 읽어(cookie tossing 우회) 쓰지 않는다.
            .csrf(csrf -> csrf
                .csrfTokenRepository(csrfTokenRepository(secureCookies))
                .csrfTokenRequestHandler(new HeaderOnlyCsrfTokenRequestHandler()))
            // 로그인 시 세션 ID 교체(고정 공격 방지) — Spring Security 기본값을 명시.
            .sessionManagement(session -> session.sessionFixation(fixation -> fixation.changeSessionId()))
            // JSON API 는 인증 실패 요청을 세션에 저장해 리다이렉트할 일이 없다 — 익명 요청이 세션을 만들지 않게 끈다.
            .requestCache(AbstractHttpConfigurer::disable)
            // 기본 /logout 필터를 끈다. 로그아웃은 Phase 2 의 POST /api/v1/auth/logout 으로 구현한다.
            .logout(AbstractHttpConfigurer::disable)
            .exceptionHandling(exceptions -> exceptions
                .authenticationEntryPoint(problemSecurityHandler)
                .accessDeniedHandler(problemSecurityHandler))
            .authorizeHttpRequests(authorize -> authorize
                // 컨테이너 ERROR 디스패치(/error)는 이미 처리 중인 요청의 오류 응답을 만드는 것뿐이다.
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(PUBLIC_ACTUATOR_PATTERNS).permitAll()
                .requestMatchers(PUBLIC_API_PATTERNS).permitAll()
                .requestMatchers("/api/v1/**").authenticated()
                .anyRequest().denyAll());
        return http.build();
    }

    private static CookieCsrfTokenRepository csrfTokenRepository(boolean secureCookies) {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookieCustomizer(cookie -> cookie.secure(secureCookies).sameSite("Lax"));
        return repository;
    }
}
