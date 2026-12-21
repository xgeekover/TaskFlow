package com.taskflow.identity.infrastructure.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * 보안 필터 체인의 401/403(CSRF 포함)과 관리 영역의 404(D-147)를 MVC 예외 처리기({@code @RestControllerAdvice})로 넘겨 다른 오류와 같은
 * problem+json 으로 응답한다. 응답 형식은 한 곳(shared 의 전역 예외 처리기)에서만 만든다.
 */
@Component
public class ProblemSecurityHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final HandlerExceptionResolver handlerExceptionResolver;

    public ProblemSecurityHandler(
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver handlerExceptionResolver) {
        this.handlerExceptionResolver = handlerExceptionResolver;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException authException) throws IOException {
        resolve(request, response, authException, HttpServletResponse.SC_UNAUTHORIZED);
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
            AccessDeniedException accessDeniedException) throws IOException {
        resolve(request, response, accessDeniedException, HttpServletResponse.SC_FORBIDDEN);
    }

    /**
     * 예외를 MVC 예외 처리기로 problem 응답으로 바꾼다. 처리기가 답하지 않으면 {@code fallbackStatus}. 관리 영역 필터의 404 도 이것을 쓴다
     * ({@link SystemAdminAreaFilter} — D-147).
     */
    void resolve(HttpServletRequest request, HttpServletResponse response, Exception exception,
            int fallbackStatus) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        if (handlerExceptionResolver.resolveException(request, response, null, exception) == null) {
            response.sendError(fallbackStatus);
        }
    }
}
