package com.taskflow.task.presentation.rest;

import com.taskflow.customfield.application.CustomFieldValueService.ValueInput;
import com.taskflow.customfield.domain.CustomFieldType;
import com.taskflow.shared.domain.DateTimeTexts;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.shared.domain.Texts;
import com.taskflow.task.presentation.rest.TaskRequests.CustomFieldValueInputRequest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * 계약 {@code CustomFieldValueInput} 의 형식 검사(400 — 요청만으로 판정, D-048 A-16 ①)와 유형별 Java 값으로의 변환. 오류 위치는 배열
 * 인덱스가 아니라 {@code customFieldValues.<제출한 fieldId>} 다 — 프로젝트 접근을 확인하기 전의 판정이라 아직 해석 전이므로 제출한
 * ID 그대로다(D-050, 계약 {@code FieldError.field}). {@code fieldId} 자체가 없으면 가리킬 ID 가 없어
 * {@code customFieldValues[i].fieldId}.
 *
 * <p>유형별 규칙(계약 {@code *CustomFieldValueInput}): TEXT 1~5,000자·공백뿐 금지, NUMBER JSON number·{@code |v| < 10^15}·유효 숫자
 * 15자리·소수 9자리 이하(D-021b — 넘으면 {@code OUT_OF_RANGE}, 반올림하지 않는다), DATE {@code YYYY-MM-DD}, DATETIME UTC {@code Z}·소수
 * 초 최대 6자리(D-048 A-19) — 둘 다 1000-01-01 ~ 9999-12-31(시각은 {@code 23:59:59.999999Z} 까지, 밖이면 {@code OUT_OF_RANGE})이고
 * 윤초 {@code :60}·{@code 24:00} 같은 실재하지 않는 시각은 {@code INVALID_FORMAT}(D-063 — 조용히 다른 값으로 저장하지 않는다,
 * {@link DateTimeTexts}), BOOLEAN, SINGLE_SELECT·USER UUID, MULTI_SELECT UUID 1~50개·중복 없음(모두 지우려면 null). 값 null 은
 * 어느 유형이든 "값 없음"(수정에서는 삭제). 같은 {@code fieldId} 를 두 번 보내면 {@code DUPLICATE}.
 *
 * <p>필드가 이 프로젝트의 활성 필드인지·유형이 정의와 같은지·옵션·USER 구성원 여부(422)는 customfield 가 판정한다.
 */
final class CustomFieldValueInputs {

    static final int MAX_TEXT_LENGTH = 5_000;
    static final int MAX_MULTI_SELECT = 50;
    static final int MAX_SIGNIFICANT_DIGITS = 15;
    static final int MAX_FRACTION_DIGITS = 9;
    private static final BigDecimal NUMBER_BOUND = BigDecimal.TEN.pow(15);
    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private CustomFieldValueInputs() {
    }

    /**
     * @return 검사를 통과한 값(요청 순서)
     * @throws DomainException 400 {@code VALIDATION_FAILED} — 위반 전부를 {@code fieldErrors} 로
     */
    static List<ValueInput> toInputs(List<CustomFieldValueInputRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            return List.of();
        }
        List<FieldViolation> violations = new ArrayList<>();
        List<ValueInput> inputs = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (int index = 0; index < requests.size(); index++) {
            CustomFieldValueInputRequest request = requests.get(index);
            if (request.fieldId() == null) {
                violations.add(new FieldViolation("customFieldValues[" + index + "].fieldId", FieldErrorCode.REQUIRED,
                        null));
                continue;
            }
            String path = "customFieldValues." + request.fieldId();
            if (!seen.add(request.fieldId())) {
                violations.add(new FieldViolation(path, FieldErrorCode.DUPLICATE, "The same field is submitted twice."));
                continue;
            }
            CustomFieldType type = type(request.fieldType());
            if (type == null) {
                violations.add(new FieldViolation(path, request.fieldType() == null ? FieldErrorCode.REQUIRED
                        : FieldErrorCode.INVALID_VALUE, "fieldType is missing or not allowed."));
                continue;
            }
            if (!request.valueSent()) {
                violations.add(new FieldViolation(path, FieldErrorCode.REQUIRED, "value is required (null clears it)."));
                continue;
            }
            int before = violations.size();
            Object value = value(type, request.value(), path, violations);
            if (violations.size() == before) {
                inputs.add(new ValueInput(request.fieldId(), type, value));
            }
        }
        if (!violations.isEmpty()) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(), violations);
        }
        return List.copyOf(inputs);
    }

    private static CustomFieldType type(String text) {
        if (text == null) {
            return null;
        }
        for (CustomFieldType type : CustomFieldType.values()) {
            if (type.name().equals(text)) {
                return type;
            }
        }
        return null;
    }

    /** 유형별 JSON 값 → Java 값. 위반이면 {@code violations} 에 더하고 null. */
    private static Object value(CustomFieldType type, JsonNode node, String path, List<FieldViolation> violations) {
        if (node == null || node.isNull()) {
            return null;
        }
        return switch (type) {
            case TEXT -> text(node, path, violations);
            case NUMBER -> number(node, path, violations);
            case DATE -> date(node, path, violations);
            case DATETIME -> dateTime(node, path, violations);
            case BOOLEAN -> {
                if (!node.isBoolean()) {
                    yield invalid(path, FieldErrorCode.INVALID_FORMAT, violations);
                }
                yield node.booleanValue();
            }
            case SINGLE_SELECT, USER -> uuid(node, path, violations);
            case MULTI_SELECT -> uuids(node, path, violations);
        };
    }

    private static Object text(JsonNode node, String path, List<FieldViolation> violations) {
        if (!node.isString()) {
            return invalid(path, FieldErrorCode.INVALID_FORMAT, violations);
        }
        String text = node.stringValue();
        if (Texts.isBlank(text)) {
            return invalid(path, FieldErrorCode.REQUIRED, violations);
        }
        if (text.codePointCount(0, text.length()) > MAX_TEXT_LENGTH) {
            return invalid(path, FieldErrorCode.TOO_LONG, violations);
        }
        return text;
    }

    /**
     * D-021b — {@code |v| < 10^15}, 유효 숫자({@code stripTrailingZeros} 뒤의 정밀도) 15자리 이하, 소수 9자리 이하. 반올림하지 않고
     * 거부한다({@code OUT_OF_RANGE}). 숫자는 {@code double} 을 거치지 않고 읽었다({@link TaskRequests.ExactJsonValueDeserializer}).
     */
    private static Object number(JsonNode node, String path, List<FieldViolation> violations) {
        if (!node.isNumber()) {
            return invalid(path, FieldErrorCode.INVALID_FORMAT, violations);
        }
        BigDecimal number = node.decimalValue();
        BigDecimal stripped = number.stripTrailingZeros();
        if (number.abs().compareTo(NUMBER_BOUND) >= 0 || stripped.precision() > MAX_SIGNIFICANT_DIGITS
                || stripped.scale() > MAX_FRACTION_DIGITS) {
            return invalid(path, FieldErrorCode.OUT_OF_RANGE, violations);
        }
        return number;
    }

    /** DATE — {@code YYYY-MM-DD}, 1000-01-01 ~ 9999-12-31(D-063, {@link DateTimeTexts#date}). */
    private static Object date(JsonNode node, String path, List<FieldViolation> violations) {
        if (!node.isString()) {
            return invalid(path, FieldErrorCode.INVALID_FORMAT, violations);
        }
        return accepted(DateTimeTexts.date(node.stringValue()), path, violations);
    }

    /**
     * DATETIME — UTC {@code Z}·소수 초 최대 6자리(D-048 A-19), 1000-01-01T00:00:00Z ~ 9999-12-31T23:59:59.999999Z, 윤초
     * {@code :60}·{@code 24:00} 처럼 실재하지 않는 시각은 {@code INVALID_FORMAT}(D-063 — {@code Instant.parse} 가 접던 값,
     * {@link DateTimeTexts#utcDateTime}).
     */
    private static Object dateTime(JsonNode node, String path, List<FieldViolation> violations) {
        if (!node.isString()) {
            return invalid(path, FieldErrorCode.INVALID_FORMAT, violations);
        }
        return accepted(DateTimeTexts.utcDateTime(node.stringValue()), path, violations);
    }

    private static Object accepted(DateTimeTexts.Parsed<?> parsed, String path, List<FieldViolation> violations) {
        return parsed.isAccepted() ? parsed.value() : invalid(path, parsed.violation(), violations);
    }

    private static Object uuid(JsonNode node, String path, List<FieldViolation> violations) {
        if (!node.isString() || !UUID_TEXT.matcher(node.stringValue()).matches()) {
            return invalid(path, FieldErrorCode.INVALID_FORMAT, violations);
        }
        return UUID.fromString(node.stringValue());
    }

    private static Object uuids(JsonNode node, String path, List<FieldViolation> violations) {
        if (!node.isArray()) {
            return invalid(path, FieldErrorCode.INVALID_FORMAT, violations);
        }
        if (node.isEmpty()) {
            return invalid(path, FieldErrorCode.TOO_SHORT, violations); // 모두 지우려면 빈 배열이 아니라 null
        }
        if (node.size() > MAX_MULTI_SELECT) {
            return invalid(path, FieldErrorCode.TOO_LONG, violations);
        }
        Set<UUID> options = new LinkedHashSet<>();
        for (JsonNode element : node) {
            if (!element.isString() || !UUID_TEXT.matcher(element.stringValue()).matches()) {
                return invalid(path, FieldErrorCode.INVALID_FORMAT, violations);
            }
            if (!options.add(UUID.fromString(element.stringValue()))) {
                return invalid(path, FieldErrorCode.DUPLICATE, violations);
            }
        }
        return List.copyOf(options);
    }

    private static Object invalid(String path, FieldErrorCode code, List<FieldViolation> violations) {
        violations.add(new FieldViolation(path, code, null));
        return null;
    }
}
