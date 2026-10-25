package com.taskflow.identity.presentation.rest;

import com.taskflow.shared.application.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import java.util.Optional;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Component;

/**
 * 서버 세션(Spring Session JDBC)과 SecurityContext 를 다루는 HTTP 쪽 일 — 인증 판정은 application 이 하고, 그 결과를 세션에
 * 반영하는 것은 여기서 한다(ADR-005 §3.1·§3.4). 쓰는 빈(저장소·전략·로그아웃 처리기)은 {@code identity.infrastructure.security}
 * 의 보안 설정이 만든다 — 이 클래스는 Spring Security 인터페이스에만 의존한다.
 */
@Component
public class AuthSessionManager {

    private final SecurityContextRepository securityContextRepository;
    private final SessionAuthenticationStrategy sessionAuthenticationStrategy;
    private final LogoutHandler logoutHandler;
    private final SecurityContextHolderStrategy contextHolder = SecurityContextHolder.getContextHolderStrategy();

    public AuthSessionManager(SecurityContextRepository securityContextRepository,
            SessionAuthenticationStrategy sessionAuthenticationStrategy, LogoutHandler logoutHandler) {
        this.securityContextRepository = securityContextRepository;
        this.sessionAuthenticationStrategy = sessionAuthenticationStrategy;
        this.logoutHandler = logoutHandler;
    }

    /**
     * 로그인·가입(자동 로그인) 직후: ① 이미 세션이 있으면 그 ID 를 바꾸고(세션 고정 방지) CSRF 토큰을 교체한 뒤 ② 인증 결과를
     * 세션에 <b>명시적으로</b> 저장한다(Spring Security 6+ 는 자동 저장하지 않는다). 세션이 없었으면 저장하면서 새 세션이
     * 생긴다 — 어느 쪽이든 응답의 {@code TASKFLOW_SESSION} 은 요청 전과 다른 ID 다.
     */
    public void signIn(AuthenticatedUser user, HttpServletRequest request, HttpServletResponse response) {
        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(user, null, List.of());
        sessionAuthenticationStrategy.onAuthentication(authentication, request, response);
        SecurityContext context = contextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        contextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);
    }

    /** 비밀번호 변경 직후: 현재 세션은 유지하되 ID 를 바꾸고 CSRF 토큰을 교체한다(ADR-005 §3.5). */
    public void rotate(HttpServletRequest request, HttpServletResponse response) {
        Authentication authentication = contextHolder.getContext().getAuthentication();
        sessionAuthenticationStrategy.onAuthentication(authentication, request, response);
        securityContextRepository.saveContext(contextHolder.getContext(), request, response);
    }

    /** 세션 무효화(Spring Session 행 삭제 + 세션 쿠키 만료) + SecurityContext 비우기 + CSRF 토큰 제거. 세션이 없어도 안전하다. */
    public void signOut(HttpServletRequest request, HttpServletResponse response) {
        logoutHandler.logout(request, response, contextHolder.getContext().getAuthentication());
    }

    /** 이 요청이 로그인한 사용자의 것이면 그 주체. */
    public Optional<AuthenticatedUser> currentUser() {
        Authentication authentication = contextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return Optional.of(user);
        }
        return Optional.empty();
    }

    /** 지금 요청의 세션 ID(세션이 없으면 null). Spring Session 이 감싼 세션이라 {@code SPRING_SESSION.SESSION_ID} 와 같다. */
    public String currentSessionId(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session == null ? null : session.getId();
    }
}
