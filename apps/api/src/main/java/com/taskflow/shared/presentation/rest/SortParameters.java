package com.taskflow.shared.presentation.rest;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 정렬 쿼리 파라미터 읽기 (D-011, 계약 {@code *Sort} — {@code style: form, explode: true}: {@code ?sort=a,desc&sort=b}).
 *
 * <p>{@code @RequestParam List<String> sort} 로 받으면 안 된다: 값이 하나일 때 Spring 의 문자열 → 컬렉션 변환이 쉼표로 나눠
 * {@code sort=email,desc} 를 {@code ["email", "desc"]} 두 항목으로 만든다(값이 여럿이면 나누지 않아 동작이 달라진다 — P2-T01 실측).
 * 그래서 원래 값({@link HttpServletRequest#getParameterValues})을 그대로 읽고 여기서 검사한다:
 * 항목 수 초과는 {@code TOO_LONG}, 허용 목록 밖 필드·형식 밖은 {@code INVALID_VALUE}(테스트 전략 V-03) — 둘 다 400
 * {@code VALIDATION_FAILED}, {@code field = sort}. 통과한 값만 SQL 정렬로 바뀐다(열 이름은 각 저장소의 허용 목록).
 */
public final class SortParameters {

    private SortParameters() {
    }

    /**
     * @return 검사를 통과한 {@code field} 또는 {@code field,asc|desc} 항목들(요청 순서) — 없으면 빈 목록
     * @throws DomainException 400 {@code VALIDATION_FAILED}
     */
    public static List<String> read(HttpServletRequest request, String name, Set<String> allowedFields, int maxItems) {
        String[] values = request.getParameterValues(name);
        List<String> items = new ArrayList<>();
        if (values == null) {
            return items;
        }
        List<FieldViolation> violations = new ArrayList<>();
        if (values.length > maxItems) {
            violations.add(new FieldViolation(name, FieldErrorCode.TOO_LONG, "At most " + maxItems + " sort keys."));
        }
        for (String value : values) {
            if (!isAllowed(value, allowedFields)) {
                violations.add(new FieldViolation(name, FieldErrorCode.INVALID_VALUE, "Sort field is not allowed."));
                break;
            }
            items.add(value);
        }
        if (!violations.isEmpty()) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(), violations);
        }
        return items;
    }

    static boolean isAllowed(String value, Set<String> allowedFields) {
        String[] parts = value.split(",", -1);
        if (parts.length > 2 || !allowedFields.contains(parts[0])) {
            return false;
        }
        return parts.length == 1 || parts[1].equals("asc") || parts[1].equals("desc");
    }
}
