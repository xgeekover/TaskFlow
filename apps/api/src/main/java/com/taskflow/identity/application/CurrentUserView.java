package com.taskflow.identity.application;

import com.taskflow.identity.domain.Language;
import java.time.Instant;
import java.util.UUID;

/**
 * 계약 {@code CurrentUser} 의 내용 — {@code GET /auth/me}, 가입·로그인·계정 설정 수정의 응답. {@code systemAdmin} 은 {@link SystemAdminPolicy}
 * 의 판정이다(D-147 — 요청마다, 이미 읽은 이메일로).
 */
public record CurrentUserView(UUID id, String email, String displayName, Language language, String timeZone,
        UUID personalWorkspaceId, boolean systemAdmin, long version, Instant createdAt, Instant updatedAt) {
}
