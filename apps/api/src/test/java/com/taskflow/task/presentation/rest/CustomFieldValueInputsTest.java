package com.taskflow.task.presentation.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.customfield.application.CustomFieldValueService.ValueInput;
import com.taskflow.customfield.domain.CustomFieldType;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.task.presentation.rest.TaskRequests.CustomFieldValueInputRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.NullNode;

/**
 * 사용자 정의 필드 값의 형식 검사(400)와 변환 — 계약 {@code *CustomFieldValueInput}·D-021b(NUMBER 정밀도)·D-048 A-19(DATETIME
 * 소수 초)·D-050(오류 위치는 {@code customFieldValues.<fieldId>}).
 */
class CustomFieldValueInputsTest {

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    private static final UUID FIELD = UUID.fromString("0192f1a0-0000-7000-8000-000000000001");

    @Test
    void numbersKeepFifteenSignificantAndNineFractionDigitsWithoutRounding() {
        assertThat(number("999999999999999")).isEqualByComparingTo("999999999999999");
        assertThat(number("-99999999999999.9")).isEqualByComparingTo("-99999999999999.9");
        assertThat(number("0.000000001")).isEqualByComparingTo("0.000000001");
        assertThat(number("1.500000000000")).as("끝의 0 은 자릿수가 아니다").isEqualByComparingTo("1.5");
        assertThat(number("1E+3")).isEqualByComparingTo("1000");
        for (String rejected : List.of("1000000000000000", "-1000000000000000", "1234567890123456",
                "0.0000000001", "12345678.12345678")) {
            assertRejected(input(CustomFieldType.NUMBER, NODES.numberNode(new BigDecimal(rejected))),
                    FieldErrorCode.OUT_OF_RANGE);
        }
    }

    /** JSON 원문 → 요청 DTO 로 읽어도 double 을 거치지 않는다(20자리 소수가 반올림돼 통과하지 않는다). */
    @Test
    void numbersAreParsedExactlyFromJson() {
        JsonMapper mapper = JsonMapper.builder().build();
        CustomFieldValueInputRequest request = mapper.readValue("{\"fieldId\":\"" + FIELD
                + "\",\"fieldType\":\"NUMBER\",\"value\":1.00000000000000000001}", CustomFieldValueInputRequest.class);
        assertThat(request.value().decimalValue()).isEqualByComparingTo("1.00000000000000000001");
        assertRejected(request, FieldErrorCode.OUT_OF_RANGE);
        CustomFieldValueInputRequest nulled = mapper.readValue("{\"fieldId\":\"" + FIELD
                + "\",\"fieldType\":\"TEXT\",\"value\":null}", CustomFieldValueInputRequest.class);
        assertThat(nulled.valueSent()).isTrue();
        assertThat(nulled.value().isNull()).isTrue();
        CustomFieldValueInputRequest absent = mapper.readValue("{\"fieldId\":\"" + FIELD + "\",\"fieldType\":\"TEXT\"}",
                CustomFieldValueInputRequest.class);
        assertThat(absent.valueSent()).isFalse();
    }

    @Test
    void eachTypeConvertsToItsJavaValue() {
        assertThat(single(input(CustomFieldType.TEXT, NODES.stringNode("메모")))).isEqualTo("메모");
        assertThat(single(input(CustomFieldType.DATE, NODES.stringNode("2026-10-25")))).isEqualTo(LocalDate.of(2026, 10, 25));
        assertThat(single(input(CustomFieldType.DATETIME, NODES.stringNode("2026-10-25T08:00:00.123456Z"))))
                .isEqualTo(Instant.parse("2026-10-25T08:00:00.123456Z"));
        assertThat(single(input(CustomFieldType.BOOLEAN, NODES.booleanNode(true)))).isEqualTo(true);
        UUID option = UUID.randomUUID();
        assertThat(single(input(CustomFieldType.SINGLE_SELECT, NODES.stringNode(option.toString())))).isEqualTo(option);
        assertThat(single(input(CustomFieldType.MULTI_SELECT,
                NODES.arrayNode().add(option.toString()).add(UUID.randomUUID().toString())))).asList().hasSize(2);
        assertThat(single(input(CustomFieldType.USER, NullNode.getInstance()))).as("null = 값 없음/삭제").isNull();
    }

    @Test
    void malformedValuesPointAtTheSubmittedFieldId() {
        assertRejected(input(CustomFieldType.TEXT, NODES.stringNode(" ")), FieldErrorCode.REQUIRED);
        assertRejected(input(CustomFieldType.TEXT, NODES.numberNode(5)), FieldErrorCode.INVALID_FORMAT);
        assertRejected(input(CustomFieldType.DATE, NODES.stringNode("2026-02-30")), FieldErrorCode.INVALID_FORMAT);
        assertRejected(input(CustomFieldType.DATETIME, NODES.stringNode("2026-10-25T08:00:00+09:00")),
                FieldErrorCode.INVALID_FORMAT);
        assertRejected(input(CustomFieldType.DATETIME, NODES.stringNode("2026-10-25T08:00:00.1234567Z")),
                FieldErrorCode.INVALID_FORMAT);
        assertRejected(input(CustomFieldType.BOOLEAN, NODES.stringNode("true")), FieldErrorCode.INVALID_FORMAT);
        assertRejected(input(CustomFieldType.USER, NODES.stringNode("1-2-3-4-5")), FieldErrorCode.INVALID_FORMAT);
        String option = UUID.randomUUID().toString();
        assertRejected(input(CustomFieldType.MULTI_SELECT, NODES.arrayNode().add(option).add(option)),
                FieldErrorCode.DUPLICATE);
        assertRejected(input(CustomFieldType.MULTI_SELECT, NODES.arrayNode()), FieldErrorCode.TOO_SHORT);
    }

    private static BigDecimal number(String value) {
        return (BigDecimal) single(input(CustomFieldType.NUMBER, NODES.numberNode(new BigDecimal(value))));
    }

    private static Object single(CustomFieldValueInputRequest request) {
        List<ValueInput> inputs = CustomFieldValueInputs.toInputs(List.of(request));
        assertThat(inputs).singleElement().satisfies(input -> assertThat(input.fieldId()).isEqualTo(FIELD));
        return inputs.getFirst().value();
    }

    private static void assertRejected(CustomFieldValueInputRequest request, FieldErrorCode code) {
        assertThatThrownBy(() -> CustomFieldValueInputs.toInputs(List.of(request)))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.fieldViolations()).singleElement()
                        .satisfies(violation -> {
                            assertThat(violation.field()).isEqualTo("customFieldValues." + FIELD);
                            assertThat(violation.code()).isEqualTo(code);
                        }));
    }

    private static CustomFieldValueInputRequest input(CustomFieldType type, JsonNode value) {
        CustomFieldValueInputRequest request = new CustomFieldValueInputRequest();
        request.setFieldId(FIELD);
        request.setFieldType(type.name());
        request.setValue(value);
        return request;
    }
}
