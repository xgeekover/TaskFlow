package com.taskflow.identity.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Objects;
import java.util.random.RandomGenerator;

/**
 * 비밀번호 재설정 토큰 원문 (D-012, ADR-005 §3.5). 256비트 난수의 base64url(패딩 없음, 43자). DB 에는 {@link #sha256()} 만
 * 저장하고 원문은 메일 링크의 URL fragment({@code #token=})로만 나간다(D-044).
 *
 * <p><b>{@link #toString()} 은 값을 가린다</b> — 이 값이 담긴 이벤트·로그·예외 메시지로 토큰이 새지 않게(overview §4.3 —
 * record 기본 {@code toString()} 은 모든 필드를 찍는다).
 */
public record PasswordResetToken(String value) {

    /** 난수 바이트 수 = 256비트. */
    public static final int RANDOM_BYTES = 32;

    private static final Base64.Encoder URL_SAFE = Base64.getUrlEncoder().withoutPadding();

    public PasswordResetToken {
        Objects.requireNonNull(value, "value");
    }

    /** 새 토큰 — {@code random} 은 암호학적 난수원({@code SecureRandom})이어야 한다. */
    public static PasswordResetToken generate(RandomGenerator random) {
        byte[] bytes = new byte[RANDOM_BYTES];
        random.nextBytes(bytes);
        return new PasswordResetToken(URL_SAFE.encodeToString(bytes));
    }

    /** 저장·조회 키: 원문(UTF-8)의 SHA-256 32바이트 — {@code password_reset_tokens.token_hash BINARY(32)}. */
    public byte[] sha256() {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 은 모든 JDK 에 있다", impossible);
        }
    }

    @Override
    public String toString() {
        return "PasswordResetToken[****]";
    }
}
