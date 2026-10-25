package com.taskflow.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 계약의 {@code Problem}·{@code FieldError} 스키마에서 응답 형태 검사에 필요한 사실만 뽑은 것 (D-010·D-028).
 * 응답 스키마 검증기(P-16, Phase 2)가 들어오기 전까지 problem 응답만은 이것으로 계약과 대조한다.
 */
record ProblemContract(Set<String> problemProperties, Set<String> problemRequired, String typePattern,
        Set<String> fieldErrorProperties, Set<String> fieldErrorRequired, Set<String> errorCodes,
        Map<String, Integer> statuses, Set<String> fieldErrorCodes, Map<String, Integer> maxLengths) {

    static ProblemContract of(OpenApiContract contract) {
        Map<String, Object> problem = contract.schema("Problem");
        Map<String, Object> fieldError = contract.schema("FieldError");
        Map<String, Object> problemProps = properties(problem);
        Map<String, Object> fieldErrorProps = properties(fieldError);
        assertThat(problemProps).as("계약에 Problem 스키마가 있어야 한다").isNotEmpty();
        assertThat(fieldErrorProps).as("계약에 FieldError 스키마가 있어야 한다").isNotEmpty();
        return new ProblemContract(new TreeSet<>(problemProps.keySet()), names(problem.get("required")),
                (String) property(problemProps, "type").get("pattern"),
                new TreeSet<>(fieldErrorProps.keySet()), names(fieldError.get("required")),
                contract.errorCodes(), contract.errorCodeStatuses(), contract.fieldErrorCodes(),
                Map.of("title", maxLength(problemProps, "title"),
                        "detail", maxLength(problemProps, "detail"),
                        "traceId", maxLength(problemProps, "traceId"),
                        "field", maxLength(fieldErrorProps, "field"),
                        "message", maxLength(fieldErrorProps, "message")));
    }

    /** problem 응답 본문(JSON → Map)이 계약 스키마를 지키는지 — 필드 집합·필수·nullable·enum·패턴·길이·상태 일치. */
    @SuppressWarnings("unchecked")
    void assertConforms(Map<String, Object> body, int httpStatus) {
        assertThat(body.keySet()).as("Problem 필드 집합 = 계약 properties (항상 존재, 확장 필드 없음)")
                .containsExactlyInAnyOrderElementsOf(problemProperties);
        assertThat(body.keySet()).as("required").containsAll(problemRequired);

        String code = (String) body.get("code");
        assertThat(errorCodes).as("code 는 계약 ErrorCode").contains(code);
        assertThat(body.get("status")).as("status = HTTP 상태 = 계약 표의 %s 상태", code)
                .isEqualTo(httpStatus).isEqualTo(statuses.get(code));
        assertThat((String) body.get("type")).as("type URN").matches(typePattern);
        assertThat((String) body.get("title")).isNotEmpty().hasSizeLessThanOrEqualTo(maxLengths.get("title"));
        if (body.get("detail") != null) {
            assertThat((String) body.get("detail")).hasSizeLessThanOrEqualTo(maxLengths.get("detail"));
        }
        assertThat((String) body.get("instance")).as("instance = 요청 경로").startsWith("/");
        assertThat((String) body.get("traceId")).isNotEmpty().hasSizeLessThanOrEqualTo(maxLengths.get("traceId"));
        if ("VERSION_CONFLICT".equals(code)) {
            assertThat(body.get("currentVersion")).as("VERSION_CONFLICT 의 currentVersion 은 0 이상 정수 또는 null")
                    .satisfiesAnyOf(value -> assertThat(value).isNull(),
                            value -> assertThat(((Number) value).longValue()).isNotNegative());
        } else {
            assertThat(body.get("currentVersion")).as("VERSION_CONFLICT 가 아니면 currentVersion 은 null").isNull();
        }

        assertThat(body.get("fieldErrors")).as("fieldErrors 는 배열(없으면 빈 배열)").isInstanceOf(List.class);
        for (Map<String, Object> error : (List<Map<String, Object>>) body.get("fieldErrors")) {
            assertThat(error.keySet()).as("FieldError 필드 집합 = 계약 properties")
                    .containsExactlyInAnyOrderElementsOf(fieldErrorProperties)
                    .containsAll(fieldErrorRequired);
            assertThat(fieldErrorCodes).as("fieldErrors[].code 는 계약 FieldErrorCode").contains((String) error.get("code"));
            if (error.get("field") != null) {
                assertThat((String) error.get("field")).isNotEmpty().hasSizeLessThanOrEqualTo(maxLengths.get("field"));
            }
            assertThat((String) error.get("message")).isNotNull().hasSizeLessThanOrEqualTo(maxLengths.get("message"));
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> properties(Map<String, Object> schema) {
        return schema.get("properties") instanceof Map<?, ?> properties ? (Map<String, Object>) properties : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> property(Map<String, Object> properties, String name) {
        return properties.get(name) instanceof Map<?, ?> property ? (Map<String, Object>) property : Map.of();
    }

    private static int maxLength(Map<String, Object> properties, String name) {
        return property(properties, name).get("maxLength") instanceof Integer max ? max : Integer.MAX_VALUE;
    }

    private static Set<String> names(Object list) {
        Set<String> names = new TreeSet<>();
        if (list instanceof List<?> values) {
            values.forEach(value -> names.add(String.valueOf(value)));
        }
        return names;
    }
}
