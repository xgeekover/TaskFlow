package com.taskflow.support.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 실제 서블릿 컨테이너가 만드는 세션 쿠키(이름·HttpOnly·SameSite·Secure)를 관찰하려고 세션을 하나 만든다.
 * 로그인(Phase 2) 전에는 세션을 만드는 엔드포인트가 없어서 둔 테스트 전용 탐침이다. {@link TestSupportController#PROFILE}
 * 프로필에서만 등록되며, 그 경로 외의 요청은 건드리지 않는다.
 */
@Component
@Profile(TestSupportController.PROFILE)
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class SessionProbeFilter extends OncePerRequestFilter {

    public static final String PATH = "/test-support/session-probe";

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !PATH.equals(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) {
        request.getSession(true);
        response.setStatus(HttpServletResponse.SC_NO_CONTENT);
    }
}
