package com.taskflow.shared.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

/**
 * 요청의 날짜·시각 텍스트 — 계약 {@code format: date}({@code YYYY-MM-DD})와 사용자 정의 필드 DATETIME 값
 * ({@code YYYY-MM-DDTHH:MM:SS[.ffffff]Z})의 해석과 저장 가능 범위 (D-007, D-048 A-19, D-063 P4-S-02). 값을 <b>조용히 바꾸지
 * 않는다</b> — 그대로 저장할 수 없는 값은 거부한다.
 *
 * <ul>
 *   <li><b>범위</b>: MariaDB 가 지원하는 {@link #MIN_DATE} ~ {@link #MAX_DATE}(시각은 {@link #MAX_DATE_TIME} =
 *       {@code 9999-12-31T23:59:59.999999Z} 까지). 밖이면 {@link FieldErrorCode#OUT_OF_RANGE}. 연도는 4자리만 받으므로 위쪽 경계는
 *       형식이 먼저 막고, 실제로 범위 밖이 되는 것은 {@code 0000}~{@code 0999} 년이다. 앱이 막지 않으면 드라이버·서버가 값을 바꾸거나
 *       (DATETIME {@code 0000-01-01T00:00:00Z} → {@code 0001-01-01}) 거부한다(부호 있는 연도·5자리 연도 → MariaDB 1292 → 500) —
 *       실측(P4-T05·P4-FIX-B1).</li>
 *   <li><b>형식</b>: 연 4자리·월·일 2자리이고 달력에 있는 날짜(STRICT — {@code 2026-02-30} 거부). 시각은 UTC {@code Z} 만, 소수 초
 *       0~6자리(D-048 A-19). <b>실재하지 않는 시각도 형식 위반</b>이다: JDK {@code Instant.parse}({@code ISO_INSTANT})는 윤초
 *       {@code 23:59:60} 을 {@code 23:59:59} 로, {@code 24:00:00} 을 다음 날 {@code 00:00:00} 으로 접는다 — 여기서는 원문을 STRICT
 *       {@code ISO_LOCAL_DATE_TIME} 으로 읽어 시 0~23·분 0~59·초 0~59 만 받는다. 위반은 {@link FieldErrorCode#INVALID_FORMAT}.</li>
 * </ul>
 * 요청 본문의 모든 {@code LocalDate} 속성(전역 Jackson 역직렬화기 — {@code shared.presentation.web.JsonInputConfiguration})과
 * 사용자 정의 필드 DATE·DATETIME 값({@code task.presentation.rest.CustomFieldValueInputs})이 이 규칙 하나를 쓴다.
 */
public final class DateTimeTexts {

    /** 받는 가장 이른 날짜. */
    public static final LocalDate MIN_DATE = LocalDate.of(1000, 1, 1);
    /** 받는 가장 늦은 날짜. */
    public static final LocalDate MAX_DATE = LocalDate.of(9999, 12, 31);
    /** 받는 가장 이른 시각 {@code 1000-01-01T00:00:00Z}. */
    public static final Instant MIN_DATE_TIME = MIN_DATE.atStartOfDay().toInstant(ZoneOffset.UTC);
    /** 받는 가장 늦은 시각 {@code 9999-12-31T23:59:59.999999Z} — 저장 정밀도는 마이크로초({@code DATETIME(6)}). */
    public static final Instant MAX_DATE_TIME =
            LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_999_000).toInstant(ZoneOffset.UTC);

    private static final Pattern DATE_TEXT = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final Pattern DATE_TIME_TEXT =
            Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,6})?Z");

    private DateTimeTexts() {
    }

    /**
     * 해석 결과 — 값(위반 없음) 또는 위반 코드({@code INVALID_FORMAT}·{@code OUT_OF_RANGE}) 중 하나.
     *
     * @param value     해석한 값. 위반이면 null.
     * @param violation 위반 코드. 받을 수 있으면 null.
     */
    public record Parsed<T>(T value, FieldErrorCode violation) {

        static <T> Parsed<T> accepted(T value) {
            return new Parsed<>(value, null);
        }

        static <T> Parsed<T> rejected(FieldErrorCode violation) {
            return new Parsed<>(null, violation);
        }

        public boolean isAccepted() {
            return violation == null;
        }
    }

    /** {@code YYYY-MM-DD} → 날짜. null 이면 {@code INVALID_FORMAT}. */
    public static Parsed<LocalDate> date(String text) {
        if (text == null || !DATE_TEXT.matcher(text).matches()) {
            return Parsed.rejected(FieldErrorCode.INVALID_FORMAT);
        }
        LocalDate date;
        try {
            date = LocalDate.parse(text); // ISO_LOCAL_DATE — STRICT
        } catch (DateTimeParseException notACalendarDate) {
            return Parsed.rejected(FieldErrorCode.INVALID_FORMAT);
        }
        return date.isBefore(MIN_DATE) || date.isAfter(MAX_DATE)
                ? Parsed.rejected(FieldErrorCode.OUT_OF_RANGE)
                : Parsed.accepted(date);
    }

    /** {@code YYYY-MM-DDTHH:MM:SS[.f{1,6}]Z} → 시각. null 이면 {@code INVALID_FORMAT}. */
    public static Parsed<Instant> utcDateTime(String text) {
        if (text == null || !DATE_TIME_TEXT.matcher(text).matches()) {
            return Parsed.rejected(FieldErrorCode.INVALID_FORMAT);
        }
        Instant instant;
        try {
            // Instant.parse 를 쓰지 않는다 — ISO_INSTANT 는 23:59:60 과 24:00:00 을 오류 없이 다른 시각으로 바꾼다.
            // ISO_LOCAL_DATE_TIME(STRICT)은 시 24·초 60 을 거부한다. 끝의 'Z'(UTC)는 형식 검사에서 확인했다.
            instant = LocalDateTime.parse(text.substring(0, text.length() - 1)).toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException notARealInstant) {
            return Parsed.rejected(FieldErrorCode.INVALID_FORMAT);
        }
        return instant.isBefore(MIN_DATE_TIME) || instant.isAfter(MAX_DATE_TIME)
                ? Parsed.rejected(FieldErrorCode.OUT_OF_RANGE)
                : Parsed.accepted(instant);
    }
}
