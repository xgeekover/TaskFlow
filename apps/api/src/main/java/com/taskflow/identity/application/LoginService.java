package com.taskflow.identity.application;

import com.taskflow.identity.application.port.UserRepository;
import com.taskflow.identity.domain.User;
import com.taskflow.shared.application.AuditEntry;
import com.taskflow.shared.application.AuditLogService;
import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.domain.AuditEventType;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.EmailAddresses;
import com.taskflow.shared.domain.ErrorCode;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * 이메일·비밀번호 로그인 판정 (D-012, ADR-005 §3.4·§3.7, 계약 {@code login}). 세션 생성·세션 ID 교체·CSRF 교체·
 * SecurityContext 저장은 presentation 이 이 결과로 한다.
 *
 * <ul>
 *   <li><b>트랜잭션 없음</b> — 조회 1회와 BCrypt 비교를 트랜잭션 밖에서 한다(D-044). 감사 기록은
 *       {@link AuditLogService#recordIndependently}(REQUIRES_NEW)라 401 예외와 무관하게 커밋된다(D-012 "실패 기록이 예외 롤백에
 *       휩쓸리지 않게" — Forge 교훈).</li>
 *   <li>계정 열거 방지: 없는 이메일이어도 더미 해시와 비교해 응답 시간을 맞추고(Spring Security {@code DaoAuthenticationProvider}
 *       와 같은 방식), 응답은 같은 401 {@code INVALID_CREDENTIALS} 다. 감사의 {@code actor_id} 만 계정이 있으면 그 사용자, 없으면
 *       NULL(스키마 명세 §2.5). 입력한 이메일 문자열은 감사 {@code details} 에도 남기지 않는다(ADR-005 §3.9).</li>
 *   <li>레이트 리밋: {@code login:ip}(소켓 IP)·{@code login:account}(정규화한 제출 이메일 — 가입 여부 무관). 시도 전에 세고
 *       <b>성공하면 되돌린다</b> — 실패한 시도만 한도를 채운다(같은 NAT 뒤 여러 사용자·여러 기기 로그인이 막히지 않게,
 *       테스트 전략 R-01 "로그인 실패 — 계정 키").</li>
 * </ul>
 * 로그인은 Spring Security {@code AuthenticationManager} 대신 이 서비스로 판정한다(ADR-005 §3.4 문구와 다름 — 보고서):
 * 세션에 둘 주체를 최소 {@link AuthenticatedUser}(사용자 ID)로 고정하고, 레이트 리밋·감사를 한 유스케이스에 모으기 위해서다.
 */
@Service
public class LoginService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final RateLimiter rateLimiter;
    private final AuditLogService audit;
    /** 없는 계정에 대한 비교용 — 실제 계정 해시와 같은 알고리즘·강도로 시간을 맞춘다. */
    private final String timingEqualizationHash;

    public LoginService(UserRepository users, PasswordEncoder passwordEncoder, RateLimiter rateLimiter,
            AuditLogService audit) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        this.timingEqualizationHash = passwordEncoder.encode(Base64.getEncoder().encodeToString(secret));
    }

    /**
     * @return 세션에 저장할 주체
     * @throws com.taskflow.shared.domain.RateLimitExceededException 429
     * @throws DomainException 401 {@code INVALID_CREDENTIALS}
     */
    public AuthenticatedUser login(String email, String password, RequestOrigin origin) {
        String normalizedEmail = EmailAddresses.normalize(email);
        RateLimiter.Permit permit = rateLimiter.acquire(List.of(
                new RateLimiter.Request(RateLimitKey.LOGIN_IP, origin.ipAddress()),
                new RateLimiter.Request(RateLimitKey.LOGIN_ACCOUNT, normalizedEmail)));

        Optional<User> user = users.findByEmail(normalizedEmail);
        boolean matches;
        if (user.isPresent()) {
            matches = passwordEncoder.matches(password, user.get().passwordHash());
        } else {
            passwordEncoder.matches(password, timingEqualizationHash);
            matches = false;
        }
        if (!matches) {
            audit.recordIndependently(AuditEntry.of(AuditEventType.LOGIN_FAILED, user.map(User::id).orElse(null)),
                    origin);
            throw new DomainException(ErrorCode.INVALID_CREDENTIALS, ErrorCode.INVALID_CREDENTIALS.defaultDetail());
        }
        permit.refund();
        audit.recordIndependently(AuditEntry.of(AuditEventType.LOGIN_SUCCEEDED, user.get().id()), origin);
        return new AuthenticatedUser(user.get().id());
    }
}
