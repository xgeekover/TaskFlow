package com.taskflow.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import org.junit.jupiter.api.Test;

/** 시스템 관리자 이메일 목록의 해석 (D-147, AC3) — 설정 문자열 하나 → 정규화한 주소 집합. */
class SystemAdminEmailsTest {

    @Test
    void nullEmptyAndBlankValuesMeanNoSystemAdministrator() {
        for (String value : new String[] {null, "", "   ", " , ,, ", "\t"}) {
            SystemAdminEmails emails = SystemAdminEmails.parse(value);
            assertThat(emails.isEmpty()).as("[%s]", value).isTrue();
            assertThat(emails.addresses()).as("[%s]", value).isEmpty();
            assertThat(emails.contains("a@example.com")).as("[%s]", value).isFalse();
        }
        assertThat(SystemAdminEmails.none().size()).isZero();
    }

    @Test
    void entriesAreStrippedNormalisedAndEmptyEntriesAreSkipped() {
        SystemAdminEmails emails = SystemAdminEmails.parse(" A@Example.COM , b@x.test ,,");

        assertThat(emails.addresses()).containsExactlyInAnyOrderElementsOf(Set.of("a@example.com", "b@x.test"));
        assertThat(emails.size()).isEqualTo(2);
        assertThat(emails.contains("a@example.com")).isTrue();
        assertThat(emails.contains("  A@EXAMPLE.com ")).as("조회도 정규화한다").isTrue();
        assertThat(emails.contains("c@example.com")).isFalse();
        assertThat(emails.contains(null)).isFalse();
    }

    @Test
    void duplicatesDifferingOnlyInCaseCollapse() {
        SystemAdminEmails emails = SystemAdminEmails.parse("Admin@Example.com,admin@example.com, ADMIN@EXAMPLE.COM ");

        assertThat(emails.addresses()).containsExactly("admin@example.com");
    }

    @Test
    void theAddressSetIsImmutable() {
        SystemAdminEmails emails = SystemAdminEmails.parse("a@example.com");

        assertThatThrownBy(() -> emails.addresses().add("b@example.com"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void aMalformedEntryIsRejectedWithItsPositionButNotItsValue() {
        // 3번째 항목(빈 2번째 항목도 센다)이 형식 위반
        assertThatThrownBy(() -> SystemAdminEmails.parse("ok@example.com,, secret-not-an-address "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("entry 3")
                .satisfies(e -> assertThat(e.getMessage())
                        .doesNotContain("secret-not-an-address")
                        .doesNotContain("ok@example.com")
                        .doesNotContain("@"));
        for (String malformed : new String[] {"no-at-sign", "a@", "@example.com", "a b@example.com", "a@example",
                "a@@example.com"}) {
            assertThatThrownBy(() -> SystemAdminEmails.parse("first@example.com, " + malformed))
                    .as(malformed)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("entry 2")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain(malformed.strip()));
        }
    }

    @Test
    void toStringShowsOnlyTheCount() {
        SystemAdminEmails emails = SystemAdminEmails.parse("a@example.com, b@example.com");

        assertThat(emails.toString()).contains("2").doesNotContain("@");
    }
}
