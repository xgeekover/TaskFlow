package com.taskflow.identity.infrastructure.persistence;

import com.taskflow.identity.application.port.PasswordResetTokenRepository;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@code password_reset_tokens} JDBC 어댑터 (스키마 명세 §2.2) — 원문 토큰은 받지 않는다(해시만). */
@Repository
public class JdbcPasswordResetTokenRepository implements PasswordResetTokenRepository {

    private final JdbcClient jdbc;

    public JdbcPasswordResetTokenRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(UUID id, UUID userId, byte[] tokenHash, Instant expiresAt, Instant createdAt) {
        jdbc.sql("""
                INSERT INTO password_reset_tokens (id, user_id, token_hash, expires_at, used_at, created_at)
                VALUES (:id, :userId, :tokenHash, :expiresAt, NULL, :createdAt)
                """)
                .param("id", id)
                .param("userId", userId)
                .param("tokenHash", tokenHash)
                .param("expiresAt", JdbcValues.utc(expiresAt))
                .param("createdAt", JdbcValues.utc(createdAt))
                .update();
    }

    @Override
    public Optional<UUID> findUsableUserId(byte[] tokenHash, Instant now) {
        return jdbc.sql("""
                SELECT user_id FROM password_reset_tokens
                 WHERE token_hash = :tokenHash AND used_at IS NULL AND expires_at > :now
                """)
                .param("tokenHash", tokenHash)
                .param("now", JdbcValues.utc(now))
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "user_id"))
                .optional();
    }

    @Override
    public boolean consume(byte[] tokenHash, Instant now) {
        return jdbc.sql("""
                UPDATE password_reset_tokens SET used_at = :now
                 WHERE token_hash = :tokenHash AND used_at IS NULL AND expires_at > :now
                """)
                .param("now", JdbcValues.utc(now))
                .param("tokenHash", tokenHash)
                .update() == 1;
    }

    @Override
    public int invalidateUsableTokens(UUID userId, Instant now) {
        return jdbc.sql("UPDATE password_reset_tokens SET used_at = :now WHERE user_id = :userId AND used_at IS NULL")
                .param("now", JdbcValues.utc(now))
                .param("userId", userId)
                .update();
    }
}
