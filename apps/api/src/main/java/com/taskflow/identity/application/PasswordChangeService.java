package com.taskflow.identity.application;

import com.taskflow.identity.application.port.PasswordResetTokenRepository;
import com.taskflow.identity.application.port.SessionStore;
import com.taskflow.identity.application.port.UserRepository;
import com.taskflow.identity.domain.PasswordPolicy;
import com.taskflow.identity.domain.User;
import com.taskflow.shared.application.AuditEntry;
import com.taskflow.shared.application.AuditLogService;
import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.domain.AuditEventType;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 로그인 상태의 비밀번호 변경 (계약 {@code changePassword}, FR-311, ADR-005 §3.5).
 *
 * <ol>
 *   <li>레이트 리밋 {@code password-change:account}(그 사용자 — 다른 세션에서 보내도 같은 카운터, 모든 시도를 센다).</li>
 *   <li>현재 비밀번호 확인 — 틀리면 400 {@code CURRENT_PASSWORD_MISMATCH}, {@code fieldErrors[].field = currentPassword}
 *       (401 이 아니다 — 세션은 유효하다. E-2, D-049).</li>
 *   <li>새 비밀번호 정책(가입과 같음) → BCrypt(트랜잭션 밖).</li>
 *   <li>한 트랜잭션: 비밀번호 해시 저장 + 남은 재설정 토큰 무효화 + <b>현재 세션을 뺀</b> 그 사용자의 모든 세션 삭제 +
 *       감사 {@code PASSWORD_CHANGED}.</li>
 * </ol>
 * 현재 세션의 ID 교체·CSRF 토큰 교체는 presentation 이 한다.
 */
@Service
public class PasswordChangeService {

    private final UserRepository users;
    private final PasswordResetTokenRepository resetTokens;
    private final SessionStore sessions;
    private final PasswordEncoder passwordEncoder;
    private final RateLimiter rateLimiter;
    private final AuditLogService audit;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public PasswordChangeService(UserRepository users, PasswordResetTokenRepository resetTokens, SessionStore sessions,
            PasswordEncoder passwordEncoder, RateLimiter rateLimiter, AuditLogService audit,
            TransactionTemplate transactionTemplate, Clock clock) {
        this.users = users;
        this.resetTokens = resetTokens;
        this.sessions = sessions;
        this.passwordEncoder = passwordEncoder;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    /**
     * @param currentSessionId 지금 요청의 세션 ID(유지할 세션) — 없으면 null(그러면 모든 세션을 지운다)
     */
    public void change(UUID userId, String currentPassword, String newPassword, String currentSessionId,
            RequestOrigin origin) {
        rateLimiter.acquire(RateLimitKey.PASSWORD_CHANGE_ACCOUNT, userId.toString());
        User user = users.findById(userId).orElseThrow(() -> new DomainException(ErrorCode.AUTHENTICATION_REQUIRED,
                ErrorCode.AUTHENTICATION_REQUIRED.defaultDetail()));
        if (!passwordEncoder.matches(currentPassword, user.passwordHash())) {
            throw new DomainException(ErrorCode.CURRENT_PASSWORD_MISMATCH,
                    ErrorCode.CURRENT_PASSWORD_MISMATCH.defaultDetail(),
                    List.of(new FieldViolation("currentPassword", FieldErrorCode.INVALID_VALUE,
                            "The current password is incorrect.")));
        }
        PasswordPolicy.check(newPassword, user.email(), "newPassword");
        String newHash = passwordEncoder.encode(newPassword);

        transactionTemplate.executeWithoutResult(status -> {
            Instant now = clock.instant();
            users.updatePasswordHash(userId, newHash, now);
            resetTokens.invalidateUsableTokens(userId, now);
            int invalidated = currentSessionId == null
                    ? sessions.deleteAllSessions(userId)
                    : sessions.deleteOtherSessions(userId, currentSessionId);
            audit.record(AuditEntry.of(AuditEventType.PASSWORD_CHANGED, userId)
                    .with("invalidatedSessions", invalidated), origin);
        });
    }
}
