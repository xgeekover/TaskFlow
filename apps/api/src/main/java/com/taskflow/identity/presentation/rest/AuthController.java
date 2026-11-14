package com.taskflow.identity.presentation.rest;

import com.taskflow.identity.application.LoginService;
import com.taskflow.identity.application.LogoutService;
import com.taskflow.identity.application.PasswordResetService;
import com.taskflow.identity.application.RegistrationService;
import com.taskflow.identity.application.RegistrationService.RegisterCommand;
import com.taskflow.identity.application.UserQueryService;
import com.taskflow.identity.presentation.rest.AuthRequests.LoginRequest;
import com.taskflow.identity.presentation.rest.AuthRequests.PasswordResetConfirmRequest;
import com.taskflow.identity.presentation.rest.AuthRequests.PasswordResetRequest;
import com.taskflow.identity.presentation.rest.AuthRequests.RegisterRequest;
import com.taskflow.identity.presentation.rest.IdentityResponses.CsrfTokenResponse;
import com.taskflow.identity.presentation.rest.IdentityResponses.CurrentUserResponse;
import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.presentation.web.RequestOrigins;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 인증 없이 호출하는 identity 오퍼레이션 (계약 {@code getCsrfToken}·{@code register}·{@code login}·{@code logout}·
 * {@code requestPasswordReset}·{@code confirmPasswordReset} — 보안 설정의 공개 경로). GET 외에는 CSRF 헤더가 필요하다(D-012).
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final RegistrationService registrationService;
    private final LoginService loginService;
    private final LogoutService logoutService;
    private final PasswordResetService passwordResetService;
    private final UserQueryService userQueryService;
    private final AuthSessionManager sessions;

    public AuthController(RegistrationService registrationService, LoginService loginService,
            LogoutService logoutService, PasswordResetService passwordResetService, UserQueryService userQueryService,
            AuthSessionManager sessions) {
        this.registrationService = registrationService;
        this.loginService = loginService;
        this.logoutService = logoutService;
        this.passwordResetService = passwordResetService;
        this.userQueryService = userQueryService;
        this.sessions = sessions;
    }

    /**
     * CSRF 토큰 — 보안 체인이 요청마다 불러 둔 토큰(쿠키가 없으면 새로 만들어 {@code XSRF-TOKEN} 을 심는다)을 그대로 돌려준다.
     * 본문 {@code token} 은 쿠키와 같은 원문이다(헤더 원문 비교 — D-012a·D-038). 응답 캐시 금지는 보안 기본 헤더가 붙인다.
     *
     * <p>본문 객체를 바로 반환해야 한다(P8-T01, D-106): 그래야 Tomcat 이 길이(76바이트)를 선언하고 {@code min-response-size}(2 KB)
     * 아래라서 토큰이 실린 이 응답을 압축하지 않는다. {@code ResponseEntity} 로 바꾸면(쓴 뒤 flush 로 길이 없이 커밋된다) 또는 본문이
     * 2 KB 이상이 되면 압축 대상이 되고 {@code ResponseCompressionHttpSecurityTest} 가 빨강이 된다.
     */
    @GetMapping("/csrf")
    CsrfTokenResponse csrf(CsrfToken csrfToken) {
        return new CsrfTokenResponse(csrfToken.getHeaderName(), csrfToken.getToken());
    }

    /** 가입 = 자동 로그인(세션 생성·세션 ID·CSRF 교체 — 커밋 뒤). 응답 본문은 {@code GET /auth/me} 와 같다. */
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    CurrentUserResponse register(@Valid @RequestBody RegisterRequest body, HttpServletRequest request,
            HttpServletResponse response) {
        UUID userId = registrationService.register(new RegisterCommand(body.email(), body.password(), body.displayName(),
                LocaleCode.toLanguageOrNull(body.locale()), body.timeZone()), RequestOrigins.of(request));
        sessions.signIn(new AuthenticatedUser(userId), request, response);
        return CurrentUserResponse.from(userQueryService.getCurrentUser(userId));
    }

    /** 로그인 성공 → 세션 ID 새로 발급(고정 공격 방지) + CSRF 교체. 실패는 계정 존재와 무관한 401 하나. */
    @PostMapping("/login")
    CurrentUserResponse login(@Valid @RequestBody LoginRequest body, HttpServletRequest request,
            HttpServletResponse response) {
        AuthenticatedUser user = loginService.login(body.email(), body.password(), RequestOrigins.of(request));
        sessions.signIn(user, request, response);
        return CurrentUserResponse.from(userQueryService.getCurrentUser(user.userId()));
    }

    /**
     * 공개·멱등(D-048 A-03): 세션이 없거나 만료돼도 204. 로그인 상태였을 때만 감사 {@code LOGOUT}(D-027a). 세션 무효화(행 삭제·
     * 쿠키 만료)와 CSRF 토큰 제거 — 클라이언트는 {@code GET /auth/csrf} 로 새 토큰을 받는다.
     */
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest request, HttpServletResponse response) {
        RequestOrigin origin = RequestOrigins.of(request);
        sessions.currentUser().ifPresent(user -> logoutService.recordLogout(user.userId(), origin));
        sessions.signOut(request, response);
    }

    /** 가입 여부와 무관하게 항상 202(계정 열거 방지 — D-012). 메일은 커밋 뒤 비동기. */
    @PostMapping("/password-reset/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void requestPasswordReset(@Valid @RequestBody PasswordResetRequest body, HttpServletRequest request) {
        passwordResetService.request(body.email(), RequestOrigins.of(request));
    }

    /**
     * 재설정 확정 → 그 사용자의 모든 세션이 무효화된다(서비스가 저장소의 행을 지운다). 이 브라우저의 세션이 바로 그 사용자의 것이면
     * 쿠키까지 정리한다. 자동 로그인은 없다.
     */
    @PostMapping("/password-reset/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirmPasswordReset(@Valid @RequestBody PasswordResetConfirmRequest body, HttpServletRequest request,
            HttpServletResponse response) {
        UUID userId = passwordResetService.confirm(body.token(), body.newPassword(), RequestOrigins.of(request));
        if (sessions.currentUser().filter(user -> user.userId().equals(userId)).isPresent()) {
            sessions.signOut(request, response);
        }
    }
}
