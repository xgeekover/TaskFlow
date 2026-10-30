package com.taskflow.identity.application;

import com.taskflow.identity.application.event.UserRegistered;
import com.taskflow.identity.application.port.UserRepository;
import com.taskflow.identity.domain.Language;
import com.taskflow.identity.domain.PasswordPolicy;
import com.taskflow.identity.domain.User;
import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.EmailAddresses;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.domain.Texts;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 회원가입 (D-012, 계약 {@code register}, overview §4.4 T1).
 *
 * <ol>
 *   <li>레이트 리밋 {@code register:ip}(모든 시도를 센다).</li>
 *   <li>이메일 정규화 → 비밀번호 정책(400 {@code PASSWORD_POLICY_VIOLATION}) → 중복(409 {@code EMAIL_ALREADY_REGISTERED} —
 *       BCrypt 를 헛되이 계산하지 않게 미리 본다. 동시 가입 경쟁은 {@code uq_users__email} 이 막고 같은 409 가 된다).</li>
 *   <li>BCrypt 해시는 <b>트랜잭션 밖에서</b> 계산한다(D-044 — 수백 ms 동안 커넥션을 쥐지 않게).</li>
 *   <li>한 트랜잭션: {@code users} INSERT → {@link UserRegistered} 발행(같은 트랜잭션의 동기 리스너 연쇄 — workspace 가 PERSONAL
 *       워크스페이스 + OWNER 멤버십 → project 가 기본 프로젝트("내 할 일"/"My Tasks", 소유자 = 명시적 MANAGER) → workflow 가 기본
 *       상태 4종, D-053). 어느 단계든 실패하면 전부 롤백된다.</li>
 * </ol>
 * 자동 로그인(세션 생성·세션 ID·CSRF 교체)은 커밋 뒤 presentation 이 한다.
 */
@Service
public class RegistrationService {

    /** 가입 요청. {@code language}·{@code timeZone} 이 null 이면 기본값(ko, Asia/Seoul). */
    public record RegisterCommand(String email, String password, String displayName, Language language,
            String timeZone) {

        @Override
        public String toString() {
            return "RegisterCommand[****]";
        }
    }

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final RateLimiter rateLimiter;
    private final TransactionTemplate transactionTemplate;
    private final ApplicationEventPublisher events;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public RegistrationService(UserRepository users, PasswordEncoder passwordEncoder, RateLimiter rateLimiter,
            TransactionTemplate transactionTemplate, ApplicationEventPublisher events, IdGenerator idGenerator,
            Clock clock) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.rateLimiter = rateLimiter;
        this.transactionTemplate = transactionTemplate;
        this.events = events;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    /** @return 새 사용자 ID(가입 트랜잭션이 커밋된 뒤) */
    public UUID register(RegisterCommand command, RequestOrigin origin) {
        rateLimiter.acquire(RateLimitKey.REGISTER_IP, origin.ipAddress());
        String email = EmailAddresses.normalize(command.email());
        PasswordPolicy.check(command.password(), email, "password");
        if (users.existsByEmail(email)) {
            throw new DomainException(ErrorCode.EMAIL_ALREADY_REGISTERED,
                    ErrorCode.EMAIL_ALREADY_REGISTERED.defaultDetail());
        }
        String passwordHash = passwordEncoder.encode(command.password());

        Instant now = clock.instant();
        User user = new User(idGenerator.newId(), email, passwordHash, Texts.strip(command.displayName()),
                command.language() != null ? command.language() : Language.DEFAULT,
                command.timeZone() != null ? command.timeZone() : User.DEFAULT_TIME_ZONE, 0, now, now);
        transactionTemplate.executeWithoutResult(status -> {
            users.insert(user);
            events.publishEvent(new UserRegistered(user.id()));
        });
        return user.id();
    }
}
