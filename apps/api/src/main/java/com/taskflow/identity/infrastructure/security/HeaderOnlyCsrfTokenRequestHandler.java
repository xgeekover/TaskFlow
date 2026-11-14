package com.taskflow.identity.infrastructure.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.function.Supplier;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;

/**
 * CSRF 토큰을 {@code X-XSRF-TOKEN} 헤더에서만 읽는다 (D-012a).
 *
 * <p>Spring Security 7.1 의 기본 해석({@code CsrfTokenRequestHandler#resolveCsrfTokenValue})과 {@code csrf().spa()} 의
 * 핸들러는 헤더가 없으면 {@code _csrf} 요청 파라미터도 읽는다. 쿠키 이중 제출에서는 같은 사이트(같은 호스트 다른 포트,
 * 형제 서브도메인)가 {@code XSRF-TOKEN} 쿠키를 심고(cookie tossing) preflight 없는 폼·multipart POST 의 {@code _csrf}
 * 필드에 같은 값을 넣어 검사를 통과할 수 있다. XOR 마스킹은 이를 막지 못한다 — 쿠키 값을 아는 쪽은 마스킹 값을 직접 만들 수
 * 있다. 헤더는 스크립트만 붙일 수 있고, 교차 출처 스크립트가 커스텀 헤더를 붙이면 CORS preflight 가 필요한데 CORS 는 꺼져 있다.
 *
 * <p>헤더 값은 쿠키 원문과 비교한다(마스킹 없음). BREACH 대응 마스킹은 토큰이 압축된 응답 본문(HTML 폼 등)에 반사 입력과
 * 함께 실릴 때 필요한데, 이 SPA 는 토큰을 쿠키에서 읽고 본문에 싣는 곳은 {@code GET /auth/csrf} 의 작은 JSON 뿐이다
 * (반사 입력 없음). P8-T01(D-106)부터 JSON 응답 압축이 켜져 있지만 이 응답은 선언된 길이(76바이트)가 {@code min-response-size}
 * (2 KB) 아래라서 압축되지 않는다 — {@code ResponseCompressionHttpSecurityTest} 가 고정한다. 요청 속성의 {@code CsrfToken} 도
 * 원문이므로 그 엔드포인트가 그대로 돌려줄 수 있다.
 */
final class HeaderOnlyCsrfTokenRequestHandler implements CsrfTokenRequestHandler {

    private final CsrfTokenRequestAttributeHandler attributeHandler = new CsrfTokenRequestAttributeHandler();

    HeaderOnlyCsrfTokenRequestHandler() {
        // 속성 이름을 null 로 두면 토큰을 요청마다 즉시 로드한다 → 쿠키가 없는 응답이면 XSRF-TOKEN 을 심는다(spa() 와 같은 동작).
        attributeHandler.setCsrfRequestAttributeName(null);
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, Supplier<CsrfToken> csrfToken) {
        attributeHandler.handle(request, response, csrfToken);
    }

    @Override
    public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
        return request.getHeader(csrfToken.getHeaderName());
    }
}
