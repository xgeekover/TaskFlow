package com.taskflow.identity.application.event;

import com.taskflow.identity.domain.Language;
import com.taskflow.identity.domain.PasswordResetToken;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;

/**
 * 재설정 메일을 보내야 한다 — identity 내부 이벤트. 토큰 해시 INSERT 직후 요청 트랜잭션 안에서 발행되고, identity.infrastructure 의
 * 커밋 뒤 리스너가 별도 실행기로 메일을 보낸다(E7·AR-11c, D-044 — 롤백된 토큰으로 메일이 나가지 않고, 응답 시간으로 계정 존재가
 * 드러나지 않는다).
 *
 * <p>overview §4.3 카탈로그의 {@code (userId, token)} 에 수신자 이메일·언어·유효 시간을 더했다 — 커밋 뒤 다른 스레드에서 DB 를
 * 다시 읽지 않게. 토큰은 {@code toString()} 이 가려지는 {@link PasswordResetToken} 으로, 이메일도 아래 {@link #toString()} 이
 * 가린다.
 */
public record PasswordResetMailRequested(UUID userId, String email, Language language, PasswordResetToken token,
        Duration validity) {

    public PasswordResetMailRequested {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(email, "email");
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(validity, "validity");
    }

    @Override
    public String toString() {
        return "PasswordResetMailRequested[userId=" + userId + ", language=" + language + "]";
    }
}
