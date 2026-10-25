package com.taskflow.shared.presentation.web;

import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;

/**
 * 컨트롤러가 {@code @AuthenticationPrincipal AuthenticatedUser} 로 받은 행위자를 확인한다. 인증이 필요한 경로는 보안 체인이 먼저
 * 401 로 막으므로 null 은 설정 결함일 때뿐이다 — 그래도 500 이 아니라 401 problem 으로 답한다.
 */
public final class Actors {

    private Actors() {
    }

    public static AuthenticatedUser require(AuthenticatedUser actor) {
        if (actor == null) {
            throw new DomainException(ErrorCode.AUTHENTICATION_REQUIRED, ErrorCode.AUTHENTICATION_REQUIRED.defaultDetail());
        }
        return actor;
    }
}
