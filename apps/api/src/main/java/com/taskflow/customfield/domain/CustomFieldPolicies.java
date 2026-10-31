package com.taskflow.customfield.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 사용자 정의 필드 규칙 (D-021·D-021a·D-021b, D-048 A-23, README §4.1·§5). 상한은 앱이 세고(DB 미강제 — 스키마 명세 §1.13), 넘으면
 * 422 {@code LIMIT_EXCEEDED}.
 */
public final class CustomFieldPolicies {

    /** 프로젝트당 <b>활성</b> 필드 상한(D-021a) — 생성·복원이 센다. 보관된 필드는 세지 않는다. */
    public static final int MAX_ACTIVE_FIELDS_PER_PROJECT = 50;

    /** 필드당 <b>활성</b> 옵션 상한(D-048 A-23). 생성 요청의 처음 옵션도 같은 수(스키마 {@code maxItems: 100}). */
    public static final int MAX_ACTIVE_OPTIONS_PER_FIELD = 100;

    /** {@code fieldKey} 형식(D-021) — 불변, 프로젝트 안에서 보관 포함 유일. */
    public static final String FIELD_KEY_PATTERN = "^[a-z][a-z0-9_]{1,49}$";

    private CustomFieldPolicies() {
    }

    /**
     * 활성 형제(필드 또는 한 필드의 옵션) 사이에 {@code moving} 을 목표 위치에 놓은 새 순서 — 계약 {@code position} 은 "활성 형제
     * 사이의 목표 위치(0부터)"이고 서버가 나머지를 다시 매긴다(형제의 {@code version} 은 그대로 — README §5). 목표가 끝을 넘으면 끝,
     * 생략(null)하면 끝이다.
     *
     * @param ordered 현재 활성 형제 순서({@code position} → {@code id}) — {@code moving} 이 들어 있으면 빼고 다시 넣는다
     * @return 새 순서 — 원소의 인덱스가 새 {@code position} 이다
     */
    public static List<UUID> placeAt(List<UUID> ordered, UUID moving, Integer target) {
        Objects.requireNonNull(moving, "moving");
        List<UUID> result = new ArrayList<>(ordered);
        result.remove(moving);
        int index = target == null ? result.size() : Math.clamp(target, 0, result.size());
        result.add(index, moving);
        return result;
    }

    /**
     * 같은 값인가 — 같은 값으로의 제출은 변경이 아니다(활동 이력·{@code version} 없음, D-055). NUMBER 는 수치로(5 = 5.0), MULTI_SELECT
     * 는 집합으로 비교한다. null 은 "값 없음".
     */
    public static boolean sameValue(CustomFieldType type, Object left, Object right) {
        if (left == null || right == null) {
            return left == right;
        }
        return switch (type) {
            case NUMBER -> ((BigDecimal) left).compareTo((BigDecimal) right) == 0;
            case MULTI_SELECT -> new HashSet<>((Collection<?>) left).equals(new HashSet<>((Collection<?>) right));
            default -> left.equals(right);
        };
    }

    /**
     * NUMBER 값의 표현 — 끝의 0 을 지우고 지수 표기를 쓰지 않는 크기(scale ≥ 0)로. 저장값({@code DECIMAL(38,9)} → 소수 9자리)과
     * 제출값이 같은 수면 같은 표현이 된다({@code 5.000000000} → {@code 5}, {@code 1E+3} → {@code 1000}).
     */
    public static BigDecimal normalizeNumber(BigDecimal value) {
        if (value == null) {
            return null;
        }
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
