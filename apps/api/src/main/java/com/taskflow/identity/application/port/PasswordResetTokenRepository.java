package com.taskflow.identity.application.port;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** {@code password_reset_tokens} 영속성 포트 — 토큰 원문은 다루지 않고 SHA-256 해시만(D-012). */
public interface PasswordResetTokenRepository {

    void insert(UUID id, UUID userId, byte[] tokenHash, Instant expiresAt, Instant createdAt);

    /** 쓸 수 있는(미사용·미만료) 토큰의 사용자. */
    Optional<UUID> findUsableUserId(byte[] tokenHash, Instant now);

    /**
     * 1회용 소비: {@code UPDATE … SET used_at = now WHERE token_hash = ? AND used_at IS NULL AND expires_at > now} —
     * 영향 행이 1일 때만 true(동시에 두 번 확정해도 한 번만 성공 — 스키마 명세 §2.2).
     */
    boolean consume(byte[] tokenHash, Instant now);

    /** 그 사용자의 남은 미사용 토큰을 모두 무효화({@code used_at} 설정). 바뀐 행 수. */
    int invalidateUsableTokens(UUID userId, Instant now);
}
