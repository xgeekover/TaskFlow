package com.taskflow.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** identity 도메인 규칙 — 비밀번호 정책(D-012·E-2)과 재설정 토큰(256비트·SHA-256·가린 toString). */
class IdentityDomainTest {

    @Test
    void passwordPolicyRejectsMoreThan72Utf8Bytes() {
        assertThatCode(() -> PasswordPolicy.check("가".repeat(24), "user@example.com", "password"))
                .as("한글 24자 = 72바이트 — 통과").doesNotThrowAnyException();
        assertThatThrownBy(() -> PasswordPolicy.check("가".repeat(25), "user@example.com", "password"))
                .isInstanceOfSatisfying(DomainException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(ErrorCode.PASSWORD_POLICY_VIOLATION);
                    assertThat(e.fieldViolations()).singleElement().satisfies(v -> {
                        assertThat(v.field()).isEqualTo("password");
                        assertThat(v.code()).isEqualTo(FieldErrorCode.TOO_LONG);
                    });
                });
        assertThatCode(() -> PasswordPolicy.check("a".repeat(64), "user@example.com", "password"))
                .doesNotThrowAnyException();
    }

    @Test
    void passwordPolicyRejectsTheEmailInAnyCase() {
        for (String candidate : new String[] {"user@example.com", "USER@Example.COM", " user@example.com "}) {
            assertThatThrownBy(() -> PasswordPolicy.check(candidate, "user@example.com", "newPassword"))
                    .isInstanceOfSatisfying(DomainException.class, e -> {
                        assertThat(e.errorCode()).isEqualTo(ErrorCode.PASSWORD_POLICY_VIOLATION);
                        assertThat(e.fieldViolations().getFirst().field()).isEqualTo("newPassword");
                        assertThat(e.fieldViolations().getFirst().code()).isEqualTo(FieldErrorCode.INVALID_VALUE);
                        assertThat(e.getMessage()).doesNotContain(candidate.trim());
                    });
        }
        assertThatCode(() -> PasswordPolicy.check("user@example.co", "user@example.com", "password"))
                .doesNotThrowAnyException();
    }

    @Test
    void resetTokensAre256BitUrlSafeAndHashedAndNeverPrinted() {
        SecureRandom random = new SecureRandom();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            PasswordResetToken token = PasswordResetToken.generate(random);
            assertThat(token.value()).hasSize(43).matches("[A-Za-z0-9_-]+");
            assertThat(seen.add(token.value())).isTrue();
            assertThat(token.sha256()).hasSize(32).isEqualTo(new PasswordResetToken(token.value()).sha256());
            assertThat(token.toString()).doesNotContain(token.value()).isEqualTo("PasswordResetToken[****]");
        }
    }

    @Test
    void userToStringHidesTheHashAndEmail() {
        User user = new User(UUID.randomUUID(), "secret@example.com", "{bcrypt}$2a$12$hash", "이름", Language.KO,
                "Asia/Seoul", 0, Instant.EPOCH, Instant.EPOCH);
        assertThat(user.toString()).doesNotContain("bcrypt").doesNotContain("secret@example.com");
    }

    @Test
    void languageCodesMatchTheContract() {
        assertThat(Language.fromCode("ko")).contains(Language.KO);
        assertThat(Language.fromCode("en")).contains(Language.EN);
        assertThat(Language.fromCode("fr")).isEmpty();
        assertThat(Language.DEFAULT).isEqualTo(Language.KO);
    }
}
