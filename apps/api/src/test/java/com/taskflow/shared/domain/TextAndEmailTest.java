package com.taskflow.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 공용 텍스트 규칙(유니코드 공백), 이메일 정규화·형식, 감사 이벤트 목록 = 스키마 명세 §2.5 표. */
class TextAndEmailTest {

    @Test
    void stripRemovesUnicodeSpacesThatTrimKeeps() {
        assertThat(Texts.strip("　  홍길동  ﻿")).isEqualTo("홍길동");
        assertThat(Texts.isBlank("　 \t ")).isTrue();
        assertThat(Texts.isBlank(" a ")).isFalse();
        assertThat(Texts.stripToNull("   ")).isNull();
        assertThat(Texts.strip(null)).isNull();
        assertThat(Texts.strip("😀 ")).isEqualTo("😀");
    }

    /** D-080 P6-S-06 — 짝 없는 서로게이트(상위만·하위만·끝에 남은 상위·뒤집힌 짝·상위가 둘)는 찾고, 짝이 맞는 보조 평면 문자는 정상. */
    @Test
    void unpairedSurrogatesAreFoundAndPairedOnesAreNot() {
        for (String fine : new String[] {null, "", "plain 한글", "😀", "a😀b𝄞", "😀𝄞"}) {
            assertThat(Texts.hasUnpairedSurrogate(fine)).as("%s", fine).isFalse();
        }
        for (String broken : new String[] {"\ud800", "\udfff", "a\ud83d", "\ude00\ud83d", "\ud83d😀",
                "😀\udc00", "a\ud800b"}) {
            assertThat(Texts.hasUnpairedSurrogate(broken)).as("%s", broken.chars().mapToObj(Integer::toHexString)
                    .toList()).isTrue();
        }
    }

    @Test
    void emailNormalizationTrimsAndLowercasesWithTheRootLocale() {
        assertThat(EmailAddresses.normalize("  User@Example.COM 　")).isEqualTo("user@example.com");
        assertThat(EmailAddresses.normalize("TITLE@EXAMPLE.COM")).isEqualTo("title@example.com"); // 터키어 로캘 함정 없음
    }

    @ParameterizedTest
    @ValueSource(strings = {"user@example.com", " User.Name+tag@sub.example.co.kr ", "a@b.test", "x_y-z@example.io"})
    void validEmails(String email) {
        assertThat(EmailAddresses.isValid(email)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "plain", "@example.com", "user@", "user@localhost", "user@@example.com",
        "us er@example.com", "user@exa mple.com", ".user@example.com", "user.@example.com", "user@example.123",
        "홍길동@example.com", "user@-example.com"})
    void invalidEmails(String email) {
        assertThat(EmailAddresses.isValid(email)).isFalse();
    }

    @Test
    void localPartIsAtMost64Characters() {
        assertThat(EmailAddresses.isValid("a".repeat(64) + "@example.com")).isTrue();
        assertThat(EmailAddresses.isValid("a".repeat(65) + "@example.com")).isFalse();
    }

    /** 앱의 감사 이벤트 enum = 스키마 명세 §2.5 의 {@code event_type} 표(정본, D-051 — 위키 W5 의 셋과 W7 의 하나, 첨부 한도 D-148 의 하나를 더해 25개). */
    @Test
    void auditEventTypesMatchTheSchemaSpecificationTable() throws IOException {
        Path spec = Path.of(System.getProperty("taskflow.contract.path", "../../contracts/openapi.yaml"))
                .toAbsolutePath().normalize().getParent().getParent().resolve("docs/database/schema-specification.md");
        String text = Files.readString(spec, StandardCharsets.UTF_8);
        int start = text.indexOf("**`event_type` 허용 목록");
        int end = text.indexOf("### 2.6", start);
        Set<String> documented = new LinkedHashSet<>();
        Matcher row = Pattern.compile("^\\| ([^|]+) \\|", Pattern.MULTILINE).matcher(text.substring(start, end));
        while (row.find()) {
            Matcher code = Pattern.compile("`([A-Z][A-Z0-9_]+)`").matcher(row.group(1));
            while (code.find()) {
                documented.add(code.group(1));
            }
        }
        assertThat(documented).hasSize(25);
        assertThat(java.util.Arrays.stream(AuditEventType.values()).map(Enum::name).toList())
                .containsExactlyInAnyOrderElementsOf(documented);
    }
}
