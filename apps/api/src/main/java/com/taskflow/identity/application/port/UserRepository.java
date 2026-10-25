package com.taskflow.identity.application.port;

import com.taskflow.identity.domain.User;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/** {@code users} 영속성 포트. 이메일은 항상 정규화된 값으로 주고받는다. */
public interface UserRepository {

    /** @throws com.taskflow.shared.domain.DomainException 409 {@code EMAIL_ALREADY_REGISTERED} — {@code uq_users__email} 위반 */
    void insert(User user);

    Optional<User> findById(UUID id);

    Optional<User> findByEmail(String normalizedEmail);

    boolean existsByEmail(String normalizedEmail);

    /** 현재 version(없으면 비어 있음) — 버전 조건 UPDATE 가 0행일 때 409/404 판정용. */
    OptionalLong findVersion(UUID id);

    /** {@code SELECT … FOR UPDATE} — 호출자 트랜잭션 안에서. 행이 없으면 false. */
    boolean lockById(UUID id);

    /**
     * 표시 이름·언어·시간대를 {@code version} 조건으로 바꾸고 version 을 1 올린다.
     *
     * @return 바뀌었으면 true, version 이 달라(또는 행이 없어) 0행이면 false
     */
    boolean updateProfile(User user, long expectedVersion);

    /** 비밀번호 해시만 바꾼다(프로필이 아니라 version 은 그대로). */
    void updatePasswordHash(UUID id, String passwordHash, Instant updatedAt);
}
