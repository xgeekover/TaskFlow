package com.taskflow.shared.presentation.rest;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * 반복 쿼리 파라미터로 받는 enum 목록 읽기 (계약 {@code style: form, explode: true} — {@code ?status=A&status=B}, 반복하면 OR).
 *
 * <p>{@link SortParameters} 와 같은 이유로 원래 값({@link HttpServletRequest#getParameterValues})을 그대로 읽는다: Spring 의
 * 문자열 → 컬렉션 변환은 값이 하나일 때 쉼표로 나누고, 빈 값을 null 요소로 만든다. 계약 스키마대로 검사한다 — 허용 목록 밖 값(빈 값
 * 포함)은 {@code INVALID_VALUE}, 항목 수 초과는 {@code TOO_LONG}({@code maxItems}), 같은 값의 반복은 {@code DUPLICATE}
 * ({@code uniqueItems}). 모두 400 {@code VALIDATION_FAILED}, {@code field} = 파라미터 이름.
 */
public final class EnumListParameters {

    private EnumListParameters() {
    }

    /**
     * @return 검사를 통과한 값(요청 순서) — 파라미터가 없으면 빈 목록
     * @throws DomainException 400 {@code VALIDATION_FAILED}
     */
    public static <E extends Enum<E>> List<E> read(HttpServletRequest request, String name, Class<E> type,
            int maxItems) {
        String[] values = request.getParameterValues(name);
        List<E> items = new ArrayList<>();
        if (values == null) {
            return items;
        }
        List<FieldViolation> violations = new ArrayList<>();
        if (values.length > maxItems) {
            violations.add(new FieldViolation(name, FieldErrorCode.TOO_LONG, "At most " + maxItems + " values."));
        }
        Set<E> seen = EnumSet.noneOf(type);
        for (String value : values) {
            E item = parse(type, value);
            if (item == null) {
                violations.add(new FieldViolation(name, FieldErrorCode.INVALID_VALUE, "Value is not allowed."));
                break;
            }
            if (!seen.add(item)) {
                violations.add(new FieldViolation(name, FieldErrorCode.DUPLICATE, "Values must be unique."));
                break;
            }
            items.add(item);
        }
        if (!violations.isEmpty()) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(), violations);
        }
        return items;
    }

    /** 대소문자까지 정확히 같은 상수 이름만(계약 enum 은 UPPER_SNAKE). 아니면 null. */
    static <E extends Enum<E>> E parse(Class<E> type, String value) {
        for (E constant : type.getEnumConstants()) {
            if (constant.name().equals(value)) {
                return constant;
            }
        }
        return null;
    }
}
