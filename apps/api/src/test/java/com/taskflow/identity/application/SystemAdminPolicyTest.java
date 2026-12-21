package com.taskflow.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.identity.application.SystemAdminPolicy.ConfigurationSummary;
import com.taskflow.identity.application.port.UserRepository;
import com.taskflow.identity.domain.Language;
import com.taskflow.identity.domain.SystemAdminEmails;
import com.taskflow.identity.domain.User;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 시스템 관리자 판정 (D-147, AC4) — 가짜 사용자 저장소로. 저장된 이메일은 정규화된 값이다(포트 계약). */
class SystemAdminPolicyTest {

    private static final Instant NOW = Instant.parse("2026-12-21T00:00:00Z");

    private final FakeUsers users = new FakeUsers();
    private final UUID listed = users.add("admin@example.com");
    private final UUID unlisted = users.add("member@example.com");

    private SystemAdminPolicy policy(String configured) {
        return new SystemAdminPolicy(users, SystemAdminEmails.parse(configured));
    }

    @Test
    void aRegisteredUserWhoseStoredEmailIsListedIsASystemAdministrator() {
        SystemAdminPolicy policy = policy(" Admin@EXAMPLE.com , other@example.com");

        assertThat(policy.isSystemAdmin(listed)).isTrue();
        policy.requireSystemAdmin(listed); // 던지지 않는다
        assertThat(policy.isListed("admin@example.com")).isTrue();
    }

    @Test
    void anUnlistedUserIsNot() {
        SystemAdminPolicy policy = policy("admin@example.com");

        assertThat(policy.isSystemAdmin(unlisted)).isFalse();
        assertThat(policy.isListed("member@example.com")).isFalse();
    }

    @Test
    void anUnknownUserIdOrNullIsNot() {
        SystemAdminPolicy policy = policy("admin@example.com");

        assertThat(policy.isSystemAdmin(UUID.randomUUID())).isFalse();
        assertThat(policy.isSystemAdmin(null)).isFalse();
    }

    @Test
    void anEmptyConfigurationMakesNobodyAnAdministratorWithoutReadingUsers() {
        for (String empty : new String[] {null, "", " , "}) {
            SystemAdminPolicy policy = policy(empty);
            users.reads = 0;

            assertThat(policy.isSystemAdmin(listed)).as("[%s]", empty).isFalse();
            assertThat(policy.isSystemAdmin(unlisted)).as("[%s]", empty).isFalse();
            assertThat(users.reads).as("목록이 비면 DB 를 읽지 않는다").isZero();
        }
    }

    @Test
    void requireSystemAdminThrowsNotFoundForNonAdministrators() {
        SystemAdminPolicy policy = policy("admin@example.com");

        for (UUID nonAdmin : new UUID[] {unlisted, UUID.randomUUID(), null}) {
            assertThatThrownBy(() -> policy.requireSystemAdmin(nonAdmin))
                    .isInstanceOfSatisfying(DomainException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        }
        assertThatThrownBy(() -> policy(null).requireSystemAdmin(listed))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    void theDecisionFollowsTheCurrentlyStoredEmail() {
        SystemAdminPolicy policy = policy("admin@example.com");
        assertThat(policy.isSystemAdmin(listed)).isTrue();

        users.replaceEmail(listed, "renamed@example.com"); // 판정은 요청마다 — 캐시하지 않는다

        assertThat(policy.isSystemAdmin(listed)).isFalse();
    }

    @Test
    void theConfigurationSummaryCountsEntriesAndEntriesWithoutAnAccount() {
        assertThat(policy("admin@example.com, nobody@example.com, NOBODY@example.com, ghost@example.com")
                .configurationSummary()).isEqualTo(new ConfigurationSummary(3, 2));
        assertThat(policy("admin@example.com").configurationSummary()).isEqualTo(new ConfigurationSummary(1, 0));
        assertThat(policy("").configurationSummary()).isEqualTo(new ConfigurationSummary(0, 0));
    }

    /** {@code findById}·{@code existsByEmail} 만 쓰는 가짜 — 나머지는 이 정책이 부르지 않는다. */
    private static final class FakeUsers implements UserRepository {

        private final Map<UUID, User> byId = new HashMap<>();
        int reads;

        UUID add(String normalizedEmail) {
            UUID id = UUID.randomUUID();
            byId.put(id, user(id, normalizedEmail));
            return id;
        }

        void replaceEmail(UUID id, String normalizedEmail) {
            byId.put(id, user(id, normalizedEmail));
        }

        private static User user(UUID id, String email) {
            return new User(id, email, "{bcrypt}hash", "이름", Language.KO, "Asia/Seoul", 0, NOW, NOW);
        }

        @Override
        public Optional<User> findById(UUID id) {
            reads++;
            return Optional.ofNullable(byId.get(id));
        }

        @Override
        public boolean existsByEmail(String normalizedEmail) {
            return byId.values().stream().anyMatch(user -> user.email().equals(normalizedEmail));
        }

        @Override
        public void insert(User user) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<User> findByEmail(String normalizedEmail) {
            throw new UnsupportedOperationException();
        }

        @Override
        public OptionalLong findVersion(UUID id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean lockById(UUID id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean updateProfile(User user, long expectedVersion) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void updatePasswordHash(UUID id, String passwordHash, Instant updatedAt) {
            throw new UnsupportedOperationException();
        }
    }
}
