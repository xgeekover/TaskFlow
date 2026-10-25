package com.taskflow.identity.application;

import com.taskflow.identity.application.event.PasswordResetMailRequested;
import com.taskflow.identity.application.port.PasswordResetTokenRepository;
import com.taskflow.identity.application.port.SessionStore;
import com.taskflow.identity.application.port.UserRepository;
import com.taskflow.identity.domain.PasswordPolicy;
import com.taskflow.identity.domain.PasswordResetToken;
import com.taskflow.identity.domain.User;
import com.taskflow.shared.application.AuditEntry;
import com.taskflow.shared.application.AuditLogService;
import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.domain.AuditEventType;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.EmailAddresses;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.IdGenerator;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 비밀번호 재설정 요청·확정 (D-012·D-044·D-049, ADR-005 §3.5, 계약 {@code requestPasswordReset}·{@code confirmPasswordReset}).
 *
 * <h2>요청 — 항상 같은 결과(202)</h2>
 * 레이트 리밋 {@code reset:ip}·{@code reset:account}(정규화한 <b>제출</b> 이메일 — 가입 여부와 무관, D-049) → 한 트랜잭션:
 * 가입된 이메일이면 남은 토큰 무효화 + 새 토큰(256비트, SHA-256 해시만 저장, 유효 {@code validity}) + 메일 요청 이벤트, 감사
 * {@code PASSWORD_RESET_REQUESTED}(행위자 = 가입된 사용자 또는 NULL). 메일은 커밋 뒤 별도 실행기로 나간다(D-044 — 응답 시간으로
 * 계정 존재가 드러나지 않게, 롤백된 토큰으로 메일이 나가지 않게).
 *
 * <h2>확정</h2>
 * 토큰 확인(없음·만료·사용됨은 구분 없이 400 {@code PASSWORD_RESET_TOKEN_INVALID}) → 정책 → BCrypt(트랜잭션 밖) → 한 트랜잭션:
 * 토큰 1회 소비(조건부 UPDATE — 동시 확정 중 하나만) + 새 해시 + 남은 토큰 무효화 + <b>그 사용자의 모든 세션 삭제</b> + 감사
 * {@code PASSWORD_RESET_COMPLETED}. 자동 로그인은 없다.
 */
@Service
public class PasswordResetService {

    /** 재설정 토큰 유효 시간(기본 30분 — D-012). 설정은 infrastructure 가 준다. */
    public record Settings(Duration tokenValidity) {

        public Settings {
            if (tokenValidity == null || tokenValidity.isNegative() || tokenValidity.isZero()) {
                throw new IllegalArgumentException("재설정 토큰 유효 시간은 양수여야 한다: " + tokenValidity);
            }
        }
    }

    private final UserRepository users;
    private final PasswordResetTokenRepository tokens;
    private final SessionStore sessions;
    private final PasswordEncoder passwordEncoder;
    private final RateLimiter rateLimiter;
    private final AuditLogService audit;
    private final TransactionTemplate transactionTemplate;
    private final ApplicationEventPublisher events;
    private final IdGenerator idGenerator;
    private final Clock clock;
    private final Settings settings;
    private final SecureRandom random = new SecureRandom();

    public PasswordResetService(UserRepository users, PasswordResetTokenRepository tokens, SessionStore sessions,
            PasswordEncoder passwordEncoder, RateLimiter rateLimiter, AuditLogService audit,
            TransactionTemplate transactionTemplate, ApplicationEventPublisher events, IdGenerator idGenerator,
            Clock clock, Settings settings) {
        this.users = users;
        this.tokens = tokens;
        this.sessions = sessions;
        this.passwordEncoder = passwordEncoder;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.transactionTemplate = transactionTemplate;
        this.events = events;
        this.idGenerator = idGenerator;
        this.clock = clock;
        this.settings = settings;
    }

    public void request(String email, RequestOrigin origin) {
        String normalizedEmail = EmailAddresses.normalize(email);
        rateLimiter.acquire(List.of(
                new RateLimiter.Request(RateLimitKey.RESET_IP, origin.ipAddress()),
                new RateLimiter.Request(RateLimitKey.RESET_ACCOUNT, normalizedEmail)));

        transactionTemplate.executeWithoutResult(status -> {
            Optional<User> user = users.findByEmail(normalizedEmail);
            if (user.isPresent()) {
                Instant now = clock.instant();
                UUID userId = user.get().id();
                tokens.invalidateUsableTokens(userId, now);
                PasswordResetToken token = PasswordResetToken.generate(random);
                tokens.insert(idGenerator.newId(), userId, token.sha256(), now.plus(settings.tokenValidity()), now);
                events.publishEvent(new PasswordResetMailRequested(userId, user.get().email(), user.get().language(),
                        token, settings.tokenValidity()));
            }
            audit.record(AuditEntry.of(AuditEventType.PASSWORD_RESET_REQUESTED, user.map(User::id).orElse(null)),
                    origin);
        });
    }

    /** @return 비밀번호가 바뀐 사용자 */
    public UUID confirm(String rawToken, String newPassword, RequestOrigin origin) {
        byte[] tokenHash = new PasswordResetToken(rawToken).sha256();
        UUID userId = tokens.findUsableUserId(tokenHash, clock.instant()).orElseThrow(PasswordResetService::invalidToken);
        User user = users.findById(userId).orElseThrow(PasswordResetService::invalidToken);
        PasswordPolicy.check(newPassword, user.email(), "newPassword");
        String newHash = passwordEncoder.encode(newPassword);

        transactionTemplate.executeWithoutResult(status -> {
            Instant now = clock.instant();
            if (!tokens.consume(tokenHash, now)) {
                throw invalidToken(); // 확인과 소비 사이에 만료·사용됨 — 같은 응답
            }
            users.updatePasswordHash(userId, newHash, now);
            tokens.invalidateUsableTokens(userId, now);
            int invalidated = sessions.deleteAllSessions(userId);
            audit.record(AuditEntry.of(AuditEventType.PASSWORD_RESET_COMPLETED, userId)
                    .with("invalidatedSessions", invalidated), origin);
        });
        return userId;
    }

    private static DomainException invalidToken() {
        return new DomainException(ErrorCode.PASSWORD_RESET_TOKEN_INVALID,
                ErrorCode.PASSWORD_RESET_TOKEN_INVALID.defaultDetail());
    }
}
