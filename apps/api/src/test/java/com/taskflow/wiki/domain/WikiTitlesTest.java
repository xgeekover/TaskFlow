package com.taskflow.wiki.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import org.junit.jupiter.api.Test;

/** 위키 제목 정규화·판정 (FR-350, 계약 {@code WikiPageTitle}) — 순수 Java 단위 테스트. */
class WikiTitlesTest {

    @Test
    void normalizeStripsUnicodeWhitespaceOnBothEnds() {
        assertThat(WikiTitles.normalize("  회의록 ")).isEqualTo("회의록");
        assertThat(WikiTitles.normalize("　 설계 ﻿")).as("전각·줄바꿈 없는 공백·BOM").isEqualTo("설계");
        assertThat(WikiTitles.normalize("안 쪽 공백")).as("안쪽 공백은 그대로").isEqualTo("안 쪽 공백");
        assertThat(WikiTitles.normalize(null)).isNull();
    }

    @Test
    void acceptsOneToTwoHundredCodePoints() {
        assertThat(WikiTitles.violationOf("a")).isEmpty();
        assertThat(WikiTitles.violationOf("가".repeat(200))).isEmpty();
        assertThat(WikiTitles.violationOf("😀".repeat(200))).as("보조 평면 문자 200개 = 400 char 단위").isEmpty();
        assertThat(WikiTitles.requireValid("  Roadmap  ", "title")).isEqualTo("Roadmap");
    }

    @Test
    void rejectsBlankTooLongAndControlCharacters() {
        assertThat(WikiTitles.violationOf(null)).contains(FieldErrorCode.REQUIRED);
        assertThat(WikiTitles.violationOf("")).contains(FieldErrorCode.REQUIRED);
        assertThat(WikiTitles.violationOf(WikiTitles.normalize(" 　 "))).as("공백뿐").contains(FieldErrorCode.REQUIRED);
        assertThat(WikiTitles.violationOf("가".repeat(201))).contains(FieldErrorCode.TOO_LONG);
        assertThat(WikiTitles.violationOf("😀".repeat(201))).contains(FieldErrorCode.TOO_LONG);
        assertThat(WikiTitles.violationOf("두\n줄")).contains(FieldErrorCode.INVALID_FORMAT);
        assertThat(WikiTitles.violationOf("탭\t제목")).contains(FieldErrorCode.INVALID_FORMAT);
        assertThat(WikiTitles.violationOf("널\u0000")).contains(FieldErrorCode.INVALID_FORMAT);
        assertThat(WikiTitles.violationOf("C1\u0085")).as("C1 제어 문자(NEL)").contains(FieldErrorCode.INVALID_FORMAT);
        assertThat(WikiTitles.violationOf("DEL\u007f")).contains(FieldErrorCode.INVALID_FORMAT);
    }

    @Test
    void requireValidThrowsValidationFailedWithTheFieldError() {
        DomainException blank = catchThrowableOfType(DomainException.class, () -> WikiTitles.requireValid("   ", "title"));
        assertThat(blank.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(blank.fieldViolations()).extracting(FieldViolation::field, FieldViolation::code)
                .containsExactly(tuple("title", FieldErrorCode.REQUIRED));

        DomainException tooLong = catchThrowableOfType(DomainException.class, () -> WikiTitles.requireValid(" " + "x".repeat(201) + " ", "title"));
        assertThat(tooLong.fieldViolations()).extracting(FieldViolation::code).containsExactly(FieldErrorCode.TOO_LONG);

        DomainException control = catchThrowableOfType(DomainException.class, () -> WikiTitles.requireValid("a\rb", "title"));
        assertThat(control.fieldViolations()).extracting(FieldViolation::code).containsExactly(FieldErrorCode.INVALID_FORMAT);
    }

    @Test
    void lengthIsJudgedAfterStripping() {
        assertThat(WikiTitles.requireValid("  " + "가".repeat(200) + "　", "title")).hasSize(200);
    }
}
