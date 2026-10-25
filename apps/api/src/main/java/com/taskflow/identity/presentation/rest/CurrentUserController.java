package com.taskflow.identity.presentation.rest;

import com.taskflow.identity.application.PasswordChangeService;
import com.taskflow.identity.application.UserQueryService;
import com.taskflow.identity.application.UserSettingsService;
import com.taskflow.identity.application.UserSettingsService.ProfileChange;
import com.taskflow.identity.presentation.rest.AuthRequests.ChangePasswordRequest;
import com.taskflow.identity.presentation.rest.IdentityResponses.CurrentUserResponse;
import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.shared.presentation.web.RequestOrigins;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 로그인한 사용자 본인 (계약 {@code getCurrentUser}·{@code updateCurrentUser}·{@code changePassword}). */
@RestController
@RequestMapping("/api/v1/auth/me")
public class CurrentUserController {

    private final UserQueryService userQueryService;
    private final UserSettingsService userSettingsService;
    private final PasswordChangeService passwordChangeService;
    private final AuthSessionManager sessions;

    public CurrentUserController(UserQueryService userQueryService, UserSettingsService userSettingsService,
            PasswordChangeService passwordChangeService, AuthSessionManager sessions) {
        this.userQueryService = userQueryService;
        this.userSettingsService = userSettingsService;
        this.passwordChangeService = passwordChangeService;
        this.sessions = sessions;
    }

    @GetMapping
    CurrentUserResponse getCurrentUser(@AuthenticationPrincipal AuthenticatedUser actor) {
        return CurrentUserResponse.from(userQueryService.getCurrentUser(Actors.require(actor).userId()));
    }

    /** 표시 이름·언어·시간대. {@code version} 만 보내면(바꿀 항목 없음) 400 — 객체 전체 오류({@code field = null}). */
    @PatchMapping
    CurrentUserResponse updateCurrentUser(@AuthenticationPrincipal AuthenticatedUser actor,
            @Valid @RequestBody UpdateCurrentUserRequest body) {
        if (!body.hasChanges()) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(),
                    List.of(new FieldViolation(null, FieldErrorCode.REQUIRED,
                            "At least one of displayName, locale, timeZone is required.")));
        }
        ProfileChange change = new ProfileChange(body.version(), body.displayName(),
                LocaleCode.toLanguageOrNull(body.locale()), body.timeZone());
        return CurrentUserResponse.from(userSettingsService.update(Actors.require(actor).userId(), change));
    }

    /**
     * 현재 비밀번호 확인 뒤 변경 → <b>현재 세션을 뺀</b> 모든 세션 무효화, 현재 세션은 ID 를 바꿔 유지하고 CSRF 토큰을 교체한다
     * (클라이언트는 {@code GET /auth/csrf} 를 다시 부른다).
     */
    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(@AuthenticationPrincipal AuthenticatedUser actor, @Valid @RequestBody ChangePasswordRequest body,
            HttpServletRequest request, HttpServletResponse response) {
        passwordChangeService.change(Actors.require(actor).userId(), body.currentPassword(), body.newPassword(),
                sessions.currentSessionId(request), RequestOrigins.of(request));
        sessions.rotate(request, response);
    }
}
