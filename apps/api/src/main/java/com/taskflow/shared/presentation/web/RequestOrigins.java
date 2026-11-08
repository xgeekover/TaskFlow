package com.taskflow.shared.presentation.web;

import com.taskflow.shared.application.RequestOrigin;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;

/**
 * HTTP 요청 → {@link RequestOrigin}. IP 는 {@link HttpServletRequest#getRemoteAddr()} — 서블릿 컨테이너가 정한 클라이언트 주소다.
 *
 * <p>{@code X-Forwarded-For}·{@code Forwarded} 를 앱이 직접 읽지 않는다: 그대로 믿으면 요청마다 헤더를 바꿔 IP 기준
 * 레이트 리밋을 무력화할 수 있다(ADR-005 §3.6, 테스트 전략 R-04).
 * <ul>
 *   <li>개발·테스트(기본 프로필): Spring Boot 는 클라우드 플랫폼이 아니면 {@code server.forward-headers-strategy} 기본값이 NONE 이라
 *       컨테이너도 이 헤더를 반영하지 않는다 — {@code getRemoteAddr()} 는 소켓 상대 주소다.</li>
 *   <li>운영(prod — nginx 뒤, P8-T25): {@code application-prod.yml} 의 {@code server.forward-headers-strategy=native} +
 *       {@code server.tomcat.remoteip.internal-proxies=${TASKFLOW_TRUSTED_PROXIES}} 로 Tomcat {@code RemoteIpValve} 가
 *       {@code getRemoteAddr()} 를 바로잡는다 — TCP 상대 주소가 신뢰 프록시 대역일 때만 {@code X-Forwarded-For}(오른쪽부터 신뢰 밖의 첫
 *       주소)를 쓰고, 대역 밖에서 온 위조 헤더와 {@code Forwarded} 는 무시한다({@code ForwardedClientIpHttpSecurityTest}). nginx 는
 *       {@code X-Forwarded-For} 를 자기가 본 주소 하나로 덮어쓴다. {@code framework} 전략은 쓰지 않는다(상대 주소를 가리지 않고 믿는다).</li>
 * </ul>
 */
public final class RequestOrigins {

    private RequestOrigins() {
    }

    public static RequestOrigin of(HttpServletRequest request) {
        return new RequestOrigin(request.getRemoteAddr(), request.getHeader(HttpHeaders.USER_AGENT),
                TraceIdFilter.currentOrNewTraceId(request));
    }
}
