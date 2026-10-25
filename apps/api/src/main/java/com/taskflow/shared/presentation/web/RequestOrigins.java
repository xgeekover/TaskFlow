package com.taskflow.shared.presentation.web;

import com.taskflow.shared.application.RequestOrigin;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;

/**
 * HTTP 요청 → {@link RequestOrigin}. IP 는 {@link HttpServletRequest#getRemoteAddr()} — 소켓 상대 주소다.
 *
 * <p>{@code X-Forwarded-For}·{@code Forwarded} 를 앱이 직접 읽지 않는다: 그대로 믿으면 요청마다 헤더를 바꿔 IP 기준
 * 레이트 리밋을 무력화할 수 있다(ADR-005 §3.6, 테스트 전략 R-04). Spring Boot 는 클라우드 플랫폼이 아니면
 * {@code server.forward-headers-strategy} 기본값이 NONE 이라 컨테이너도 이 헤더를 반영하지 않는다. 운영에서 nginx 뒤에 둘 때는
 * {@code server.forward-headers-strategy=native} + 신뢰 프록시 대역(Tomcat {@code RemoteIpValve} 의 internal-proxies)으로
 * 컨테이너가 {@code getRemoteAddr()} 를 바로잡게 한다(Phase 8 배포 설계).
 */
public final class RequestOrigins {

    private RequestOrigins() {
    }

    public static RequestOrigin of(HttpServletRequest request) {
        return new RequestOrigin(request.getRemoteAddr(), request.getHeader(HttpHeaders.USER_AGENT),
                TraceIdFilter.currentOrNewTraceId(request));
    }
}
