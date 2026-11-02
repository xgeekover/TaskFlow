package com.taskflow.identity.presentation.rest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.taskflow.identity.application.CurrentUserView;
import java.time.Instant;
import java.util.UUID;

/** identity 응답 본문 — 계약 스키마와 필드명·nullable 이 같다(필드는 항상 존재 — D-028). */
final class IdentityResponses {

    private IdentityResponses() {
    }

    /**
     * 계약 {@code CsrfToken} — {@code token} 은 {@code XSRF-TOKEN} 쿠키와 같은 원문. {@code toString()} 은 토큰을 싣지 않는다(D-080 P6-S-05 —
     * DEBUG 의 응답 로그 "Writing […]" 으로 쿠키 값이 새지 않게, D-033).
     */
    @JsonPropertyOrder({"headerName", "token"})
    record CsrfTokenResponse(String headerName, String token) {

        @Override
        public String toString() {
            return "CsrfTokenResponse[headerName=" + headerName + ", token=****]";
        }
    }

    /** 계약 {@code CurrentUser}. */
    @JsonPropertyOrder({"id", "email", "displayName", "locale", "timeZone", "personalWorkspaceId", "version", "createdAt",
        "updatedAt"})
    record CurrentUserResponse(UUID id, String email, String displayName, String locale, String timeZone,
            UUID personalWorkspaceId, long version, Instant createdAt, Instant updatedAt) {

        static CurrentUserResponse from(CurrentUserView view) {
            return new CurrentUserResponse(view.id(), view.email(), view.displayName(), view.language().code(),
                    view.timeZone(), view.personalWorkspaceId(), view.version(), view.createdAt(), view.updatedAt());
        }
    }
}
