package com.taskflow.shared.presentation.rest;

import static com.taskflow.shared.domain.FieldErrorCode.DUPLICATE;
import static com.taskflow.shared.domain.FieldErrorCode.INVALID_FORMAT;
import static com.taskflow.shared.domain.FieldErrorCode.INVALID_VALUE;
import static com.taskflow.shared.domain.FieldErrorCode.OUT_OF_RANGE;
import static com.taskflow.shared.domain.FieldErrorCode.REQUIRED;
import static com.taskflow.shared.domain.FieldErrorCode.TOO_LONG;
import static com.taskflow.shared.domain.FieldErrorCode.TOO_SHORT;
import static java.util.Map.entry;

import com.taskflow.shared.domain.FieldErrorCode;
import jakarta.validation.ConstraintViolation;
import java.lang.reflect.Array;
import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;

/**
 * 검증·바인딩 오류 → 계약 {@link FieldErrorCode} 매핑 표 (README §2.1, §17-2). Bean Validation 제약 이름(Spring 오류 코드 =
 * 애너테이션 단순 이름)을 그대로 내보내지 않는다.
 *
 * <table>
 *   <caption>매핑</caption>
 *   <tr><th>입력</th><th>FieldErrorCode</th></tr>
 *   <tr><td>NotNull, NotBlank, NotEmpty, NotBlankText(유니코드 공백뿐), 필수 파라미터·파트 누락, JSON null 금지</td>
 *       <td>REQUIRED</td></tr>
 *   <tr><td>Size, Length, CodePointLength — 값이 min 보다 작음 / 그 밖(max 초과)</td><td>TOO_SHORT / TOO_LONG</td></tr>
 *   <tr><td>Min, Max, DecimalMin, DecimalMax, Positive, PositiveOrZero, Negative, NegativeOrZero, Digits, Range,
 *       Past, PastOrPresent, Future, FutureOrPresent</td><td>OUT_OF_RANGE</td></tr>
 *   <tr><td>Pattern, Email, URL, UUID, EmailAddress, TimeZoneId, 타입 변환 실패(enum 제외)</td><td>INVALID_FORMAT</td></tr>
 *   <tr><td>enum 으로의 변환 실패, 다형 타입 ID 오류</td><td>INVALID_VALUE</td></tr>
 *   <tr><td>UniqueElements</td><td>DUPLICATE</td></tr>
 *   <tr><td>계약에 없는 JSON 속성</td><td>UNKNOWN_FIELD</td></tr>
 *   <tr><td>그 밖의 제약(AssertTrue, 사용자 정의 제약 등)</td><td>INVALID_VALUE</td></tr>
 * </table>
 *
 * 새 사용자 정의 제약이 INVALID_VALUE 가 아닌 코드를 내야 하면 {@link #BY_CONSTRAINT} 에 등록한다(예: 허용 목록 밖 정렬 필드는
 * INVALID_VALUE 그대로 — 계약 V-03).
 */
final class FieldErrorCodes {

    /** 제약 이름 → 코드. Size 계열은 {@link #LENGTH_CONSTRAINTS} 에서 경계로 결정한다. */
    static final Map<String, FieldErrorCode> BY_CONSTRAINT = Map.ofEntries(
            entry("NotNull", REQUIRED),
            entry("NotBlank", REQUIRED),
            entry("NotEmpty", REQUIRED),
            // DataBinder 의 필수 필드 누락 코드
            entry("required", REQUIRED),
            entry("Min", OUT_OF_RANGE),
            entry("Max", OUT_OF_RANGE),
            entry("DecimalMin", OUT_OF_RANGE),
            entry("DecimalMax", OUT_OF_RANGE),
            entry("Positive", OUT_OF_RANGE),
            entry("PositiveOrZero", OUT_OF_RANGE),
            entry("Negative", OUT_OF_RANGE),
            entry("NegativeOrZero", OUT_OF_RANGE),
            // 정수·소수 자릿수 상한 — NUMBER 사용자 정의 필드의 유효 15자리·소수 9자리(D-021b)
            entry("Digits", OUT_OF_RANGE),
            entry("Range", OUT_OF_RANGE),
            entry("Past", OUT_OF_RANGE),
            entry("PastOrPresent", OUT_OF_RANGE),
            entry("Future", OUT_OF_RANGE),
            entry("FutureOrPresent", OUT_OF_RANGE),
            entry("Pattern", INVALID_FORMAT),
            entry("Email", INVALID_FORMAT),
            entry("URL", INVALID_FORMAT),
            entry("UUID", INVALID_FORMAT),
            // DataBinder 의 타입 변환 실패 코드 (enum 대상이면 INVALID_VALUE — forTypeMismatch)
            entry("typeMismatch", INVALID_FORMAT),
            entry("UniqueElements", DUPLICATE),
            // 이 프로젝트의 제약(shared.presentation.rest.validation) — 계약 pattern '\S'·format: email·IANA 시간대
            entry("NotBlankText", REQUIRED),
            entry("EmailAddress", INVALID_FORMAT),
            entry("TimeZoneId", INVALID_FORMAT),
            entry("AttachmentLimitBytes", OUT_OF_RANGE));

    /** 길이·개수 제약 — 위반 값이 {@code min} 보다 작으면 TOO_SHORT, 아니면(= max 초과) TOO_LONG. */
    static final Map<String, LengthMeasure> LENGTH_CONSTRAINTS = Map.of(
            "Size", LengthMeasure.SIZE,
            "Length", LengthMeasure.SIZE,
            "CodePointLength", LengthMeasure.CODE_POINTS);

    private static final Map<FieldErrorCode, String> DEFAULT_MESSAGES = defaultMessages();

    private FieldErrorCodes() {
    }

    /**
     * 제약 위반 하나의 코드.
     *
     * @param constraint 제약 이름(애너테이션 단순 이름). null 이면 INVALID_VALUE.
     * @param violation  원본 위반 — Size 계열의 경계 판단에 쓴다. 없으면 null.
     */
    static FieldErrorCode forConstraint(String constraint, ConstraintViolation<?> violation) {
        if (constraint == null) {
            return INVALID_VALUE;
        }
        LengthMeasure measure = LENGTH_CONSTRAINTS.get(constraint);
        if (measure != null) {
            return lengthCode(measure, violation);
        }
        return BY_CONSTRAINT.getOrDefault(constraint, INVALID_VALUE);
    }

    /** 문자열 → 대상 타입 변환 실패. enum(허용 값 목록)이면 INVALID_VALUE, 그 밖은 INVALID_FORMAT. */
    static FieldErrorCode forTypeMismatch(Class<?> targetType) {
        return targetType != null && targetType.isEnum() ? INVALID_VALUE : INVALID_FORMAT;
    }

    /** 응답 {@code message} 가 비었을 때 쓰는 문장 — 거부된 값을 넣지 않는다. */
    static String defaultMessage(FieldErrorCode code) {
        return DEFAULT_MESSAGES.get(code);
    }

    private static FieldErrorCode lengthCode(LengthMeasure measure, ConstraintViolation<?> violation) {
        if (violation == null || violation.getInvalidValue() == null
                || !(violation.getConstraintDescriptor().getAttributes().get("min") instanceof Integer min)) {
            return INVALID_VALUE; // 경계를 알 수 없다 — Bean Validation 이 만든 위반에서는 일어나지 않는다(테스트로 확인).
        }
        Integer actual = measure.of(violation.getInvalidValue());
        if (actual == null) {
            return INVALID_VALUE;
        }
        return actual < min ? TOO_SHORT : TOO_LONG;
    }

    /** 길이를 세는 방법 — Bean Validation 이 위반을 판단한 방식과 같게 센다. */
    enum LengthMeasure {
        /** {@code @Size}·{@code @Length}: 문자열 UTF-16 길이, 컬렉션·맵·배열 크기. */
        SIZE {
            @Override
            Integer of(Object value) {
                return switch (value) {
                    case CharSequence text -> text.length();
                    case Collection<?> collection -> collection.size();
                    case Map<?, ?> map -> map.size();
                    default -> value.getClass().isArray() ? Array.getLength(value) : null;
                };
            }
        },
        /** {@code @CodePointLength}: 코드 포인트 수. */
        CODE_POINTS {
            @Override
            Integer of(Object value) {
                return value instanceof CharSequence text ? (int) text.codePoints().count() : null;
            }
        };

        abstract Integer of(Object value);
    }

    private static Map<FieldErrorCode, String> defaultMessages() {
        Map<FieldErrorCode, String> messages = new EnumMap<>(FieldErrorCode.class);
        messages.put(FieldErrorCode.REQUIRED, "Value is required.");
        messages.put(FieldErrorCode.INVALID_FORMAT, "Value has an invalid format.");
        messages.put(FieldErrorCode.TOO_SHORT, "Value is too short.");
        messages.put(FieldErrorCode.TOO_LONG, "Value is too long.");
        messages.put(FieldErrorCode.OUT_OF_RANGE, "Value is out of range.");
        messages.put(FieldErrorCode.INVALID_VALUE, "Value is not allowed.");
        messages.put(FieldErrorCode.DUPLICATE, "Value contains duplicates.");
        messages.put(FieldErrorCode.UNKNOWN_FIELD, "Unknown field.");
        return messages;
    }
}
