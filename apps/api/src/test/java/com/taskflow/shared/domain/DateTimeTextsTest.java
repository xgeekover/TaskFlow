package com.taskflow.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 날짜·시각 텍스트의 형식·범위(D-063 P4-S-02, D-048 A-19) — 값을 조용히 바꾸지 않는다: 받는 값은 원문과 같은 값으로, 받을 수 없는 값은
 * 위반 코드로. 범위는 MariaDB 의 1000-01-01 ~ 9999-12-31(시각 {@code 23:59:59.999999Z} 까지).
 */
class DateTimeTextsTest {

    @ParameterizedTest
    @ValueSource(strings = {"1000-01-01", "9999-12-31", "2026-10-31", "2028-02-29", "2000-02-29"})
    void datesInsideTheRangeAreAcceptedAsWritten(String text) {
        DateTimeTexts.Parsed<LocalDate> parsed = DateTimeTexts.date(text);
        assertThat(parsed.isAccepted()).isTrue();
        assertThat(parsed.violation()).isNull();
        assertThat(parsed.value()).isEqualTo(LocalDate.parse(text));
        assertThat(parsed.value().toString()).as("왕복 동일").isEqualTo(text);
    }

    /** 형식은 맞지만 1000 년보다 이르다 — 연 4자리라 위쪽(10000 년)은 형식이 먼저 막는다. */
    @ParameterizedTest
    @ValueSource(strings = {"0999-12-31", "0000-01-01", "0001-01-01", "0500-06-15"})
    void datesBeforeTheYear1000AreOutOfRange(String text) {
        assertRejected(DateTimeTexts.date(text), FieldErrorCode.OUT_OF_RANGE);
    }

    /**
     * 계약 {@code format: date}({@code YYYY-MM-DD}) 이 아닌 것 — 5자리·부호 있는 확장 연도(DB 가 거부해 500 이 되던 값), 달력에 없는
     * 날짜(STRICT), 시각이 붙은 문자열(Jackson 기본은 시각을 버리고 받았다), 다른 구분자·자릿수, 공백.
     */
    @ParameterizedTest
    @ValueSource(strings = {"10000-01-01", "+10000-01-01", "-0001-01-01", "+2026-10-31", "2026-02-30", "2026-02-29",
        "2026-13-01", "2026-00-10", "2026-10-00", "2026-10-31T10:00:00", "2026-10-31T00:00:00Z", "2026/10/31",
        "20261031", "2026-1-1", " 2026-10-31", "2026-10-31 ", "", " ", "２０２６-10-31"})
    void textThatIsNotAContractDateIsInvalidFormat(String text) {
        assertRejected(DateTimeTexts.date(text), FieldErrorCode.INVALID_FORMAT);
    }

    @Test
    void nullTextIsInvalidFormat() {
        assertRejected(DateTimeTexts.date(null), FieldErrorCode.INVALID_FORMAT);
        assertRejected(DateTimeTexts.utcDateTime(null), FieldErrorCode.INVALID_FORMAT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1000-01-01T00:00:00Z", "1000-01-01T00:00:00.000000Z", "9999-12-31T23:59:59Z",
        "9999-12-31T23:59:59.999999Z", "2026-10-31T08:00:00.123456Z", "2026-10-31T08:00:00.1Z", "2026-12-31T23:59:59Z",
        "2028-02-29T12:00:00Z"})
    void dateTimesInsideTheRangeAreAcceptedAsWritten(String text) {
        DateTimeTexts.Parsed<Instant> parsed = DateTimeTexts.utcDateTime(text);
        assertThat(parsed.isAccepted()).isTrue();
        assertThat(parsed.value()).isEqualTo(Instant.parse(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0999-12-31T23:59:59.999999Z", "0000-01-01T00:00:00Z", "0001-01-01T00:00:00Z"})
    void dateTimesBeforeTheYear1000AreOutOfRange(String text) {
        assertRejected(DateTimeTexts.utcDateTime(text), FieldErrorCode.OUT_OF_RANGE);
    }

    /**
     * 실재하지 않는 시각은 형식 위반이다 — JDK {@code Instant.parse} 는 왼쪽 값을 오른쪽 값으로 <b>오류 없이</b> 바꾼다(그래서 쓰지
     * 않는다). 이 표가 그 동작을 함께 고정한다: JDK 가 바뀌어 접지 않게 되면(예외를 던지면) 이 근거 설명을 고친다.
     */
    @ParameterizedTest
    @CsvSource({
        "2026-12-31T23:59:60Z, 2026-12-31T23:59:59Z",
        "2026-06-30T23:59:60.5Z, 2026-06-30T23:59:59.500Z",
        "2026-12-31T24:00:00Z, 2027-01-01T00:00:00Z",
        "9999-12-31T23:59:60Z, 9999-12-31T23:59:59Z"})
    void leapSecondsAndEndOfDayAreRejectedInsteadOfFolded(String text, String instantParseGives) {
        assertThat(Instant.parse(text)).as("JDK 가 접는 값").isEqualTo(Instant.parse(instantParseGives));
        assertRejected(DateTimeTexts.utcDateTime(text), FieldErrorCode.INVALID_FORMAT);
    }

    /**
     * D-048 A-19(소수 초 최대 6자리)와 범위의 상호작용: 7자리는 범위와 무관하게 형식 위반이 먼저다(범위 밖 연도여도
     * {@code INVALID_FORMAT}). 6자리 최댓값 {@code 9999-12-31T23:59:59.999999Z} 는 받는다(위쪽 경계).
     */
    @ParameterizedTest
    @ValueSource(strings = {"9999-12-31T23:59:59.9999999Z", "0999-12-31T23:59:59.9999999Z", "2026-10-31T08:00:00.Z",
        "2026-10-31T08:00:00.1234567Z", "2026-10-31T08:00:00+09:00", "2026-10-31T08:00:00z", "2026-10-31t08:00:00Z",
        "2026-10-31T08:00Z", "2026-10-31T8:00:00Z", "10000-01-01T00:00:00Z", "+10000-01-01T00:00:00Z",
        "-0001-01-01T00:00:00Z", "2026-02-30T00:00:00Z", "2026-10-31T12:30:60Z", "2026-10-31T12:60:00Z",
        "2026-10-31T25:00:00Z", "2026-10-31", "2026-10-31T08:00:00", ""})
    void dateTimeFormatViolationsComeBeforeTheRange(String text) {
        assertRejected(DateTimeTexts.utcDateTime(text), FieldErrorCode.INVALID_FORMAT);
    }

    @Test
    void boundariesAreTheMariaDbSupportedRange() {
        assertThat(DateTimeTexts.MIN_DATE).isEqualTo(LocalDate.of(1000, 1, 1));
        assertThat(DateTimeTexts.MAX_DATE).isEqualTo(LocalDate.of(9999, 12, 31));
        assertThat(DateTimeTexts.MIN_DATE_TIME).isEqualTo(Instant.parse("1000-01-01T00:00:00Z"));
        assertThat(DateTimeTexts.MAX_DATE_TIME).isEqualTo(Instant.parse("9999-12-31T23:59:59.999999Z"));
    }

    private static void assertRejected(DateTimeTexts.Parsed<?> parsed, FieldErrorCode code) {
        assertThat(parsed.isAccepted()).isFalse();
        assertThat(parsed.value()).isNull();
        assertThat(parsed.violation()).isEqualTo(code);
    }
}
