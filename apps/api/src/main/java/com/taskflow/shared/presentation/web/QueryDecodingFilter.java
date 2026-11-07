package com.taskflow.shared.presentation.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import org.springframework.security.web.header.HeaderWriter;
import org.springframework.security.web.header.writers.CacheControlHeadersWriter;
import org.springframework.security.web.header.writers.HstsHeaderWriter;
import org.springframework.security.web.header.writers.XContentTypeOptionsHeaderWriter;
import org.springframework.security.web.header.writers.XXssProtectionHeaderWriter;
import org.springframework.security.web.header.writers.frameoptions.XFrameOptionsHeaderWriter;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * 쿼리 문자열 해석을 <b>보안 체인 앞</b>에서 강제한다 (D-086 P7-S-01). 해석할 수 없는 쿼리(잘못된 퍼센트 인코딩·UTF-8 — 짝 없는 서로게이트의
 * CESU 꼴 {@code %ED%A0%80} 포함, 이름 없는 값 {@code ?=1}, 컨테이너의 파라미터 수 상한 초과)는 400 {@code MALFORMED_REQUEST} problem 이다
 * — 인증(401)·CSRF(403) 판정, 세션 조회, 핸들러 선택보다 먼저라 어느 경로(비로그인 {@code /actuator/health}·로그인·가입·CSRF 토큰 포함)든
 * 같은 응답이고 존재·권한 정보가 없다.
 *
 * <p>고치기 전에는 Tomcat 11 이 처음 파라미터를 읽는 곳(모든 바인더의 {@code @InitBinder} — {@link QueryBooleanBindingAdvice}, 액추에이터,
 * {@code @RequestParam})에서 {@code InvalidParameterException} 을 던졌고, 처리기가 없어 500 과 ERROR 로그(스택 + 손상된 값 — 값의
 * {@code %0A} 로 로그 줄 위조)가 남았다. Tomcat 은 첫 호출만 던지고 다음 호출부터는 그때까지 읽은 일부 파라미터를 조용히 돌려준다(11.0.27
 * 바이트코드) — 그래서 판정은 앱의 어떤 코드보다 먼저 한 번 해야 한다.
 *
 * <ol>
 *   <li>모든 요청의 원래 쿼리를 {@link QueryStrings} 가 Tomcat 과 같은 규칙으로 판정한다 — 컨테이너가 나쁜 값을 해석하기 전에 걸러,
 *       컨테이너 예외의 메시지(값을 싣는다)도 생기지 않는다.</li>
 *   <li>본문을 컨테이너가 파라미터로 읽지 않는 요청(폼·multipart 가 아님)은 {@code getParameterMap()} 으로 컨테이너 해석도 지금
 *       강제한다(파라미터 수 상한 등 1 이 세지 않는 규칙의 안전망). 폼·multipart 요청은 부르지 않는다 — 부르면 Tomcat 이 인증 전에 본문
 *       (multipart 임시 파일 포함)을 해석해 413·400 이 401·403 보다 먼저가 된다(README §2.2). 그 경로에서 늦게 나는 컨테이너 해석 실패는
 *       전역 예외 처리기가 같은 400 으로 바꾼다.</li>
 * </ol>
 * 응답은 보안 체인의 401·403 처럼 MVC 예외 처리기에 맡긴다({@code identity.infrastructure.security.ProblemSecurityHandler} 와 같은 방식 —
 * problem 형식은 한 곳에서만 만든다, 로그 한 줄도 거기서). 보안 체인을 지나지 않으므로 체인이 붙였을 보안 헤더(캐시 금지·{@code nosniff}·
 * 프레임 금지 등 — Spring Security 기본값과 같은 작성기)를 여기서 붙인다.
 */
public final class QueryDecodingFilter extends OncePerRequestFilter {

    /** 보안 체인의 기본 헤더({@code HeadersConfigurer} 기본값)와 같은 작성기 — HSTS 는 보안 연결에서만 쓴다(작성기 기본 규칙). */
    private static final List<HeaderWriter> SECURITY_HEADERS = List.of(new CacheControlHeadersWriter(),
            new XContentTypeOptionsHeaderWriter(), new XXssProtectionHeaderWriter(), new XFrameOptionsHeaderWriter(),
            new HstsHeaderWriter());

    private final HandlerExceptionResolver handlerExceptionResolver;

    public QueryDecodingFilter(HandlerExceptionResolver handlerExceptionResolver) {
        this.handlerExceptionResolver = handlerExceptionResolver;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (QueryStrings.isDecodable(request.getQueryString()) && containerDecodesTheQuery(request)) {
            chain.doFilter(request, response);
            return;
        }
        reject(request, response);
    }

    /** 본문을 건드리지 않는 요청이면 컨테이너의 파라미터 해석을 지금 강제한다(실패하면 false). */
    private static boolean containerDecodesTheQuery(HttpServletRequest request) {
        if (hasParameterBody(request)) {
            return true;
        }
        try {
            request.getParameterMap();
            return true;
        } catch (RuntimeException undecodable) {
            return false; // Tomcat InvalidParameterException(IllegalStateException) — 메시지에 값이 있어 쓰지 않는다
        }
    }

    /** 컨테이너가 파라미터로 해석할 본문(폼·multipart)일 수 있는가 — 넓게 본다(그러면 안전망만 건너뛴다). */
    static boolean hasParameterBody(HttpServletRequest request) {
        String contentType = request.getContentType();
        if (contentType == null) {
            return false;
        }
        String type = contentType.toLowerCase(Locale.ROOT);
        return type.contains("multipart/") || type.contains("application/x-www-form-urlencoded");
    }

    private void reject(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        for (HeaderWriter writer : SECURITY_HEADERS) {
            writer.writeHeaders(request, response);
        }
        if (handlerExceptionResolver.resolveException(request, response, null, new MalformedQueryException()) == null) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST); // ERROR 디스패치 → ProblemErrorController(400 → MALFORMED_REQUEST)
        }
    }
}
