package com.taskflow.identity.application;

import com.taskflow.identity.application.port.UserRepository;
import com.taskflow.identity.domain.Language;
import com.taskflow.identity.domain.User;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.Texts;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 계정 설정 수정 — 표시 이름·언어·시간대 (계약 {@code updateCurrentUser}, FR-312·FR-322). 보낸 항목만 바뀐다.
 * {@code version} 필수(D-041 C-01): 다른 탭·기기에서 먼저 바꾼 설정을 조용히 덮어쓰지 않는다 → 409 {@code VERSION_CONFLICT}
 * + {@code currentVersion}(D-009).
 */
@Service
public class UserSettingsService {

    /** 바꿀 항목(null = 그대로). 적어도 하나는 있어야 한다(요청 검증이 보장 — 계약 {@code minProperties: 2}). */
    public record ProfileChange(long version, String displayName, Language language, String timeZone) {
    }

    private final UserRepository users;
    private final UserQueryService queries;
    private final Clock clock;

    public UserSettingsService(UserRepository users, UserQueryService queries, Clock clock) {
        this.users = users;
        this.queries = queries;
        this.clock = clock;
    }

    @Transactional
    public CurrentUserView update(UUID userId, ProfileChange change) {
        User user = users.findById(userId).orElseThrow(() -> new DomainException(ErrorCode.AUTHENTICATION_REQUIRED,
                ErrorCode.AUTHENTICATION_REQUIRED.defaultDetail()));
        if (user.version() != change.version()) {
            throw DomainException.versionConflict("The account settings were modified by another request.",
                    user.version());
        }
        User changed = user.withProfile(change.displayName() == null ? null : Texts.strip(change.displayName()),
                change.language(), change.timeZone(), clock.instant());
        if (!users.updateProfile(changed, change.version())) {
            long current = users.findVersion(userId).orElseThrow(() -> new DomainException(
                    ErrorCode.AUTHENTICATION_REQUIRED, ErrorCode.AUTHENTICATION_REQUIRED.defaultDetail()));
            throw DomainException.versionConflict("The account settings were modified by another request.", current);
        }
        return queries.view(users.findById(userId).orElseThrow());
    }
}
