package com.taskflow.customfield.application;

import com.taskflow.customfield.domain.CustomFieldOption;
import com.taskflow.customfield.domain.CustomFieldPolicies;
import com.taskflow.customfield.domain.CustomFieldType;
import java.io.Serial;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 활동 이력용 값 스냅샷 (계약 {@code TaskActivity} 의 {@code UPDATED + CUSTOM_FIELD} 행, ADR-004 §6·ADR-011 §3.6):
 * {@code {"fieldKey","name","fieldType","value","display"}} 또는 null(값 없음). {@code value} 는 {@code CustomFieldValue.value} 형식
 * (JSON 으로 그대로 직렬화되는 값 — 문자열·{@link PlainDecimal}·불리언·문자열 목록), {@code display} 는 그때의 표시 문자열(옵션 라벨·
 * 사용자 이름, 없으면 null). 이후 이름이 바뀌거나 대상이 보관돼도 기록된 그대로 보인다. TEXT 값도 그대로 남긴다(D-044 — 값을
 * 남기지 않는 것은 Task 설명뿐).
 */
final class CustomFieldSnapshots {

    /** MULTI_SELECT 의 {@code display} — 옵션 라벨을 옵션 순서대로 잇는다. */
    static final String LABEL_SEPARATOR = ", ";

    private CustomFieldSnapshots() {
    }

    /**
     * 선택형 필드의 옵션 표 — 라벨과 순서(옵션 목록의 고정 순서: 활성 먼저 → {@code position} → {@code id}, 보관된 옵션 포함).
     * MULTI_SELECT 스냅샷의 {@code value}·{@code display} 는 이 순서다(계약 {@code MultiSelectCustomFieldValue.value} — 옵션 순).
     */
    record Options(Map<UUID, String> labels, Map<UUID, Integer> order) {

        static final Options NONE = new Options(Map.of(), Map.of());

        /** 고정 순서로 읽은 옵션 목록에서. */
        static Options of(List<CustomFieldOption> ordered) {
            Map<UUID, String> labels = new HashMap<>();
            Map<UUID, Integer> order = new HashMap<>();
            for (CustomFieldOption option : ordered) {
                labels.put(option.id(), option.label());
                order.put(option.id(), order.size());
            }
            return new Options(Map.copyOf(labels), Map.copyOf(order));
        }

        List<UUID> sorted(List<UUID> optionIds) {
            return optionIds.stream()
                    .sorted(Comparator.<UUID>comparingInt(id -> order.getOrDefault(id, Integer.MAX_VALUE))
                            .thenComparing(Comparator.naturalOrder()))
                    .toList();
        }
    }

    /**
     * @param value     유형별 Java 값(null 이면 스냅샷도 null)
     * @param options   선택형의 옵션 표(라벨·순서 — 보관된 옵션 포함)
     * @param userNames 사용자 ID → 표시 이름(USER)
     */
    static Map<String, Object> of(String fieldKey, String name, CustomFieldType type, Object value, Options options,
            Map<UUID, String> userNames) {
        if (value == null) {
            return null;
        }
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("fieldKey", fieldKey);
        snapshot.put("name", name);
        snapshot.put("fieldType", type.name());
        snapshot.put("value", jsonValue(type, value, options));
        snapshot.put("display", display(type, value, options, userNames));
        return snapshot;
    }

    private static Object jsonValue(CustomFieldType type, Object value, Options options) {
        return switch (type) {
            case TEXT -> (String) value;
            case NUMBER -> new PlainDecimal(CustomFieldPolicies.normalizeNumber((BigDecimal) value));
            case DATE -> ((LocalDate) value).toString();
            case DATETIME -> ((Instant) value).toString();
            case BOOLEAN -> (Boolean) value;
            case SINGLE_SELECT, USER -> value.toString();
            case MULTI_SELECT -> options.sorted(ids(value)).stream().map(UUID::toString).toList();
        };
    }

    private static String display(CustomFieldType type, Object value, Options options, Map<UUID, String> userNames) {
        return switch (type) {
            case SINGLE_SELECT -> options.labels().get((UUID) value);
            case MULTI_SELECT -> {
                List<String> labels = new ArrayList<>();
                for (UUID option : options.sorted(ids(value))) {
                    String label = options.labels().get(option);
                    if (label != null) {
                        labels.add(label);
                    }
                }
                yield labels.isEmpty() ? null : String.join(LABEL_SEPARATOR, labels);
            }
            case USER -> userNames.get((UUID) value);
            default -> null;
        };
    }

    @SuppressWarnings("unchecked")
    private static List<UUID> ids(Object value) {
        return (List<UUID>) value;
    }

    /**
     * 지수 표기 없이 직렬화되는 수 — Jackson 은 처음 보는 {@link Number} 를 {@code toString()} 그대로 숫자로 쓴다(그래서 모듈·애너테이션
     * 없이 어느 매퍼에서도 같다). {@code BigDecimal} 을 그대로 넣으면 {@code -0.000000001} 이 {@code -1E-9} 로 저장된다(계약은 값의 수치만
     * 정하지만 화면·비교에 지수 표기를 남기지 않는다 — AC-175 와 같은 취지).
     */
    static final class PlainDecimal extends Number {

        @Serial
        private static final long serialVersionUID = 1L;

        private final BigDecimal value;

        PlainDecimal(BigDecimal value) {
            this.value = Objects.requireNonNull(value, "value");
        }

        BigDecimal value() {
            return value;
        }

        @Override
        public int intValue() {
            return value.intValue();
        }

        @Override
        public long longValue() {
            return value.longValue();
        }

        @Override
        public float floatValue() {
            return value.floatValue();
        }

        @Override
        public double doubleValue() {
            return value.doubleValue();
        }

        @Override
        public String toString() {
            return value.toPlainString();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof PlainDecimal that && value.compareTo(that.value) == 0;
        }

        @Override
        public int hashCode() {
            return value.stripTrailingZeros().hashCode();
        }
    }
}
