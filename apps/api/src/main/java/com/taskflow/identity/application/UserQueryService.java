package com.taskflow.identity.application;

import com.taskflow.identity.application.port.UserRepository;
import com.taskflow.identity.application.spi.PersonalWorkspaceLookup;
import com.taskflow.identity.domain.User;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.EmailAddresses;
import com.taskflow.shared.domain.ErrorCode;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자 조회 — identity 의 공개 application API(다른 모듈은 이것으로만 사용자를 읽는다, D-029). 이메일 인자는 정규화하기 전의
 * 입력이어도 된다(여기서 정규화한다).
 */
@Service
public class UserQueryService {

    private final UserRepository users;
    private final PersonalWorkspaceLookup personalWorkspaces;
    private final SystemAdminPolicy systemAdmins;

    public UserQueryService(UserRepository users, PersonalWorkspaceLookup personalWorkspaces,
            SystemAdminPolicy systemAdmins) {
        this.users = users;
        this.personalWorkspaces = personalWorkspaces;
        this.systemAdmins = systemAdmins;
    }

    @Transactional(readOnly = true)
    public Optional<UserSummary> findById(UUID userId) {
        return users.findById(userId).map(UserQueryService::summary);
    }

    /** 가입된 사용자를 이메일(앞뒤 공백·대소문자 무관)로 찾는다. */
    @Transactional(readOnly = true)
    public Optional<UserSummary> findByEmail(String email) {
        return users.findByEmail(EmailAddresses.normalize(email)).map(UserQueryService::summary);
    }

    /**
     * 그 사용자 행을 {@code FOR UPDATE} 로 잠근다 — 사용자 단위 개수 상한(소속 워크스페이스 100)을 경쟁 없이 세기 위해
     * (ADR-011 §3.4 세부 표, 잠금 순서 workspaces → users). 호출자 트랜잭션 안에서만.
     *
     * @throws DomainException 404 — 사용자가 없을 때
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForUpdate(UUID userId) {
        if (!users.lockById(userId)) {
            throw new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "User was not found.");
        }
    }

    /**
     * 로그인한 사용자 본인의 정보.
     *
     * @throws DomainException 401 — 세션의 사용자가 더는 없을 때(사용자 삭제는 MVP 범위 밖이라 방어용)
     */
    @Transactional(readOnly = true)
    public CurrentUserView getCurrentUser(UUID userId) {
        User user = users.findById(userId).orElseThrow(
                () -> new DomainException(ErrorCode.AUTHENTICATION_REQUIRED, ErrorCode.AUTHENTICATION_REQUIRED.defaultDetail()));
        return view(user);
    }

    /** 계약 {@code CurrentUser} — 유일한 생성 자리. {@code systemAdmin} 은 이미 읽은 이메일로 판정한다(추가 조회 없음 — D-147). */
    CurrentUserView view(User user) {
        UUID personalWorkspaceId = personalWorkspaces.personalWorkspaceIdOf(user.id()).orElse(null);
        return new CurrentUserView(user.id(), user.email(), user.displayName(), user.language(), user.timeZone(),
                personalWorkspaceId, systemAdmins.isListed(user.email()), user.version(), user.createdAt(),
                user.updatedAt());
    }

    private static UserSummary summary(User user) {
        return new UserSummary(user.id(), user.email(), user.displayName(), user.language(), user.timeZone());
    }
}
