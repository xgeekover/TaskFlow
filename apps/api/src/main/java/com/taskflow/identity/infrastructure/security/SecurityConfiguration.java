package com.taskflow.identity.infrastructure.security;

import jakarta.servlet.DispatcherType;
import java.util.List;
import com.taskflow.identity.application.SystemAdminPolicy;
import com.taskflow.shared.infrastructure.config.ProductionSettingsInitializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.logout.CompositeLogoutHandler;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.DelegatingSecurityContextRepository;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfLogoutHandler;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.header.HeaderWriter;
import org.springframework.security.web.header.HeaderWriterFilter;
import org.springframework.security.web.header.writers.CacheControlHeadersWriter;
import org.springframework.security.web.header.writers.CompositeHeaderWriter;
import org.springframework.security.web.header.writers.CrossOriginResourcePolicyHeaderWriter;
import org.springframework.security.web.header.writers.CrossOriginResourcePolicyHeaderWriter.CrossOriginResourcePolicy;
import org.springframework.security.web.header.writers.HstsHeaderWriter;
import org.springframework.security.web.header.writers.XContentTypeOptionsHeaderWriter;
import org.springframework.security.web.header.writers.XXssProtectionHeaderWriter;
import org.springframework.security.web.header.writers.frameoptions.XFrameOptionsHeaderWriter;
import org.springframework.security.web.header.writers.frameoptions.XFrameOptionsHeaderWriter.XFrameOptionsMode;

/**
 * 보안 체인 (D-012, D-012a, D-033, ADR-005). 세션은 Spring Session JDBC(쿠키 {@code TASKFLOW_SESSION} — 이름·HttpOnly·SameSite·
 * Secure·유휴 만료는 {@code server.servlet.session.*} 를 Spring Boot 가 Spring Session 쿠키에 그대로 적용한다).
 *
 * <p>매처는 위에서부터 먼저 맞는 것이 이긴다 — 순서가 곧 인가 규칙이다. 마지막은 {@code denyAll()}: 여기 적지 않은 경로는 열리지
 * 않는다.
 *
 * <p>로그인·가입·로그아웃·비밀번호 변경은 컨트롤러가 처리하므로(JSON API), Spring Security 의 인증 필터가 해 주던 일을 아래 빈으로
 * 명시적으로 한다(Spring Security 6+ 는 SecurityContext 를 자동 저장하지 않는다):
 * <ul>
 *   <li>{@link #sessionAuthenticationStrategy} — 로그인·가입·비밀번호 변경 때 세션 ID 교체(고정 공격 방지) + CSRF 토큰 교체.</li>
 *   <li>{@link #securityContextRepository} — 인증 결과를 세션에 저장한다. 체인이 다음 요청에서 읽는 저장소와 같은 빈이다.</li>
 *   <li>{@link #logoutHandler} — 세션 무효화(Spring Session 행 삭제 + 쿠키 만료), SecurityContext 비우기, CSRF 토큰 제거.</li>
 * </ul>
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

    /**
     * CSRF 쿠키 이름의 설정 속성(D-012, P8-T26). 값은 프로필별이다 — 개발·테스트 {@code XSRF-TOKEN}(application.yml), 운영
     * {@code __Host-XSRF-TOKEN}(application-prod.yml — D-100, 운영은 {@code ProductionSettingsInitializer} 가 그 값만 받는다). 저장소와
     * {@link DuplicateCookieFilter} 가 같은 속성을 읽어 이름이 갈라지지 않는다(P8-T06). 코드에는 쿠키 이름 문자열을 두지 않는다. 속성 이름의 정본은
     * 운영 고정의 상수다(P8-FIX-B11 ⑤ — identity → shared 의존, 고정과 소비자가 다른 속성을 볼 수 없다).
     */
    static final String CSRF_COOKIE_NAME_PROPERTY = ProductionSettingsInitializer.CSRF_COOKIE_NAME_PROPERTY;

    /**
     * {@link #securityHeaderWriter()} 빈 이름 — 체인 밖의 응답(체인 앞 이른 400)이 같은 보안 헤더를 쓰게 주입받는 이름(P8-FIX-B5 ①). 이름의 정본은
     * 이 상수 하나다(P8-FIX-B6 ② — P8-FIX-B5 리뷰 R3): 소비자 {@code shared.presentation.web.WebFilterConfiguration#queryDecodingFilter} 가
     * {@code @Qualifier(SecurityConfiguration.SECURITY_HEADER_WRITER)} 로 이 상수를 그대로 쓴다(그래서 {@code public}) — 한쪽만 이름을 바꿀 수 없다.
     * 이것이 {@code shared → identity.infrastructure} 의존이다: 소스는 이 상수를, 실행 시에는 이 빈을 기댄다(없으면 기동 실패
     * {@code NoSuchBeanDefinitionException}). 컴파일 시간 상수라 javac 가 값을 애너테이션에 복사해 바이트코드에 이 클래스 참조가 남지 않으므로
     * ArchUnit(AR-03·AR-07)은 이 의존을 보지 못한다 — 문서화된 예외는 {@code architecture.ArchitectureRulesTest} 머리 주석.
     */
    public static final String SECURITY_HEADER_WRITER = "securityHeaderWriter";

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ProblemSecurityHandler problemSecurityHandler,
            CsrfTokenRepository csrfTokenRepository, SecurityContextRepository securityContextRepository,
            SystemAdminPolicy systemAdminPolicy) throws Exception {
        http
            // SPA CSRF — 쿠키 XSRF-TOKEN(HttpOnly=false, JS 가 읽음) 값을 헤더 X-XSRF-TOKEN 으로 되돌려 보낸다(이중 제출).
            // 토큰은 헤더에서만 읽는다(D-012a). csrf().spa() 는 _csrf 파라미터도 읽어(cookie tossing 우회) 쓰지 않는다.
            .csrf(csrf -> csrf
                .csrfTokenRepository(csrfTokenRepository)
                .csrfTokenRequestHandler(new HeaderOnlyCsrfTokenRequestHandler()))
            // 보안 헤더(P8-T21 ②·⑤): 기본 헤더 + CORP same-origin 을 ERROR 디스패치까지 모든 응답에 — securityHeaderWriters().
            .headers(AbstractHttpConfigurer::disable)
            .addFilterAt(new AllDispatchHeaderWriterFilter(securityHeaderWriters()), HeaderWriterFilter.class)
            // 컨트롤러가 저장한 인증을 다음 요청에서 같은 저장소로 읽는다.
            .securityContext(context -> context.securityContextRepository(securityContextRepository))
            // 로그인 시 세션 ID 교체(고정 공격 방지) — Spring Security 기본값을 명시. 컨트롤러 로그인은 아래
            // sessionAuthenticationStrategy 빈이 같은 일을 한다.
            .sessionManagement(session -> session.sessionFixation(fixation -> fixation.changeSessionId()))
            // JSON API 는 인증 실패 요청을 세션에 저장해 리다이렉트할 일이 없다 — 익명 요청이 세션을 만들지 않게 끈다.
            .requestCache(AbstractHttpConfigurer::disable)
            // 기본 /logout 필터를 끈다. 로그아웃은 POST /api/v1/auth/logout 컨트롤러가 처리한다(D-048 A-03 — 공개·멱등 204).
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
                .anyRequest().denyAll())
            // 시스템 관리 영역 /api/v1/admin/** (D-147): 인가(401) 바로 뒤, 핸들러가 경로·쿼리·본문을 해석하기 전에 관리자가 아니면 404.
            // 빈이 아니라 여기서 만든다 — 빈이면 서블릿 필터로도 등록돼 체인 밖에서 한 번 더 돈다.
            .addFilterAfter(new SystemAdminAreaFilter(systemAdminPolicy, problemSecurityHandler), AuthorizationFilter.class);
        return http.build();
    }

    /**
     * 보안 헤더 작성기(P8-T21 ②·⑤) — Spring Security 7.1.2 {@code HeadersConfigurer} 의 기본 작성기 다섯(같은 순서·같은 설정 — 각 설정
     * 클래스가 이 생성자를 부른다: {@code nosniff}, {@code X-XSS-Protection: 0}, 캐시 금지 3종, HSTS(보안 연결에서만 — 1년·하위 도메인),
     * {@code X-Frame-Options: DENY}) + {@code Cross-Origin-Resource-Policy: same-origin}(P8-S-04 — SPA 와 API 는 같은 출처: 개발 Vite 프록시·
     * E2E·풀스택 nginx, 프런트는 상대 경로 {@code /api/v1} 만 — 다른 출처는 응답을 하위 리소스로 끌어 쓰지 못한다). 작성기마다 응답에 이미
     * 있는 헤더는 쓰지 않는다(첨부 응답이 직접 쓰는 헤더 — {@code AttachmentContentResponses}). 이 목록이 하나뿐인 정본이다 — 보안 체인의
     * 필터({@link AllDispatchHeaderWriterFilter})와 체인 앞의 이른 400(쿼리 해석 실패 — {@link #securityHeaderWriter()} 빈을 받는
     * {@code shared.presentation.web.QueryDecodingFilter}) 이 함께 쓴다(P8-FIX-B5 ① — P8-T21 리뷰 R1·R2: 그 필터의 작성기 사본에는 CORP 가
     * 없었다).
     */
    public static List<HeaderWriter> securityHeaderWriters() {
        CrossOriginResourcePolicyHeaderWriter crossOriginResourcePolicy = new CrossOriginResourcePolicyHeaderWriter();
        crossOriginResourcePolicy.setPolicy(CrossOriginResourcePolicy.SAME_ORIGIN);
        return List.of(new XContentTypeOptionsHeaderWriter(), new XXssProtectionHeaderWriter(), new CacheControlHeadersWriter(),
                new HstsHeaderWriter(), new XFrameOptionsHeaderWriter(XFrameOptionsMode.DENY), crossOriginResourcePolicy);
    }

    /**
     * 보안 체인을 지나지 않고 끝나는 응답의 보안 헤더(P8-FIX-B5 ①) — {@link #securityHeaderWriters()} 를 그대로 묶은 작성기 하나. 체인 앞에서
     * 400 을 내는 {@code shared.presentation.web.QueryDecodingFilter} 가 받는다({@code WebFilterConfiguration} 이 이 빈 이름
     * {@link #SECURITY_HEADER_WRITER} 로 주입). 메서드를 직접 부르지 않고 Spring Security 형식({@link HeaderWriter})의 빈으로 넘기는 것은 모듈·계층
     * 규칙 때문이다 — shared 는 identity 의 클래스·메서드를 부르지 않고(AR-07 — 쓰는 것은 빈 이름 상수 하나, 위 상수의 주석), presentation 은
     * infrastructure 를 부르지 않는다(AR-03). problem 응답을 {@code HandlerExceptionResolver} 로 넘기는 것과 같은 방식이다.
     */
    @Bean(SECURITY_HEADER_WRITER)
    HeaderWriter securityHeaderWriter() {
        return new CompositeHeaderWriter(securityHeaderWriters());
    }

    /**
     * ERROR 디스패치에서도 일하는 {@link HeaderWriterFilter}(P8-T21 ⑤ — P8-S-05). Spring Security 의 것은 {@code OncePerRequestFilter} 의
     * 기본값({@code shouldNotFilterErrorDispatch()} = true — 7.1.2 바이트코드)대로 컨테이너 ERROR 디스패치를 건너뛴다 — 그래서 방화벽 거부
     * ({@code FilterChainProxy} 가 이 필터보다 먼저 {@code sendError(400)})와 컨테이너 경로 거부({@code RejectedPathErrorPageValve})의
     * {@code /error} 응답에는 보안 헤더가 하나도 없었다. 보안 체인은 ERROR 디스패치에도 돈다({@code dispatcherTypeMatchers(ERROR)}). REQUEST
     * 디스패치에서 이미 쓴 헤더는 작성기가 다시 쓰지 않는다. 비동기 디스패치는 기본값 그대로 건너뛴다(첫 디스패치가 응답을 감쌌다).
     */
    static final class AllDispatchHeaderWriterFilter extends HeaderWriterFilter {

        AllDispatchHeaderWriterFilter(List<HeaderWriter> headerWriters) {
            super(headerWriters);
        }

        @Override
        protected boolean shouldNotFilterErrorDispatch() {
            return false;
        }
    }

    /**
     * CSRF 토큰 저장소 — 쿠키 이름은 {@link #CSRF_COOKIE_NAME_PROPERTY}(개발 {@code XSRF-TOKEN}·운영 {@code __Host-XSRF-TOKEN}, JS 가 읽음 —
     * HttpOnly 아님), 헤더 {@code X-XSRF-TOKEN}, {@code Path=/}(컨텍스트 경로 없음), Domain 없음, SameSite=Lax, 운영 Secure.
     * prod 에서 받은 이름·Secure 가 고정 값이 아니면 빈 생성을 거부한다(P8-FIX-B2 ⑫ — 서블릿 컨텍스트 매개변수는 기동 전 검사를 비켜간다).
     */
    @Bean
    CsrfTokenRepository csrfTokenRepository(@Value("${" + CSRF_COOKIE_NAME_PROPERTY + "}") String csrfCookieName,
            @Value("${server.servlet.session.cookie.secure:false}") boolean secureCookies, Environment environment) {
        ProductionSettingsInitializer.requireProductionCookieSetting(environment, CSRF_COOKIE_NAME_PROPERTY, csrfCookieName,
                ProductionSettingsInitializer.PRODUCTION_CSRF_COOKIE_NAME);
        ProductionSettingsInitializer.requireProductionCookieSetting(environment, ProductionSettingsInitializer.SESSION_COOKIE_SECURE_PROPERTY,
                secureCookies, Boolean.TRUE);
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookieName(csrfCookieName);
        repository.setCookieCustomizer(cookie -> cookie.secure(secureCookies).sameSite("Lax"));
        return repository;
    }

    /** 체인과 컨트롤러가 함께 쓰는 SecurityContext 저장소(요청 속성 + 서블릿 세션 = Spring Session). */
    @Bean
    SecurityContextRepository securityContextRepository() {
        return new DelegatingSecurityContextRepository(new RequestAttributeSecurityContextRepository(),
                new HttpSessionSecurityContextRepository());
    }

    /**
     * 인증(로그인·가입)과 비밀번호 변경 직후에 부른다: ① 이미 세션이 있으면 그 ID 를 바꾸고(세션 고정 방지 — Spring Session 이
     * 저장소의 SESSION_ID 를 바꾼다) ② CSRF 토큰을 지우고 새 토큰을 같은 응답의 쿠키로 심는다(헤더 전용 처리기로 — 새 토큰을
     * 바로 만든다). 클라이언트는 그 뒤 {@code GET /auth/csrf} 로 새 토큰을 받는다(계약).
     */
    @Bean
    SessionAuthenticationStrategy sessionAuthenticationStrategy(CsrfTokenRepository csrfTokenRepository) {
        CsrfAuthenticationStrategy csrfRotation = new CsrfAuthenticationStrategy(csrfTokenRepository);
        csrfRotation.setRequestHandler(new HeaderOnlyCsrfTokenRequestHandler());
        return new CompositeSessionAuthenticationStrategy(
                List.of(new ChangeSessionIdAuthenticationStrategy(), csrfRotation));
    }

    /** 로그아웃·재설정 확정 후 정리: 세션 무효화(행 삭제 + 쿠키 만료) → 빈 SecurityContext 저장 → CSRF 토큰 제거. */
    @Bean
    LogoutHandler logoutHandler(CsrfTokenRepository csrfTokenRepository,
            SecurityContextRepository securityContextRepository) {
        SecurityContextLogoutHandler sessionLogout = new SecurityContextLogoutHandler();
        sessionLogout.setSecurityContextRepository(securityContextRepository);
        return new CompositeLogoutHandler(sessionLogout, new CsrfLogoutHandler(csrfTokenRepository));
    }
}
