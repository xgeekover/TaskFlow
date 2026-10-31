package com.taskflow.task.presentation.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.customfield.application.CustomFieldValueService.ValueInput;
import com.taskflow.customfield.domain.CustomFieldType;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.presentation.web.UuidFormatConfiguration;
import com.taskflow.task.presentation.rest.TaskRequests.CustomFieldValueInputRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.NullNode;

/**
 * 사용자 정의 필드 값의 형식 검사(400)와 변환 — 계약 {@code *CustomFieldValueInput}·D-021b(NUMBER 정밀도)·D-048 A-19(DATETIME
 * 소수 초)·D-063(DATE·DATETIME 범위·실재하지 않는 시각)·TS-13 의 400 사례. 오류 위치(D-060): 프로젝트 접근 확인 전의 판정이라
 * {@code customFieldValues.<제출한 fieldId>}, {@code fieldId} 가 없으면 배열 경로 {@code customFieldValues[<i>].fieldId}.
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

    /** TS-13·AC-175: 유효 15자리·소수 9자리 경계 — 안쪽은 그대로, 바깥은 반올림하지 않고 {@code OUT_OF_RANGE}. */
    @Test
    void numberBoundariesFromTheAcceptanceCriteria() {
        for (String accepted : List.of("123456789012345", "-123456789012345", "123456.123456789", "1234567.12345678",
                "-0.000000001", "0.123456789", "999999999999999")) {
            assertThat(number(accepted)).as(accepted).isEqualByComparingTo(accepted);
        }
        for (String rejected : List.of("1234567890123456", "1.1234567891", "123456789.1234567", "1234567.123456789",
                "0.1234567891", "1E+40", "-1000000000000000")) {
            assertRejected(input(CustomFieldType.NUMBER, NODES.numberNode(new BigDecimal(rejected))),
                    FieldErrorCode.OUT_OF_RANGE);
        }
    }

    /** TS-13·AC-172: 길이·개수 경계 — TEXT 는 코드 포인트로 5,000(이모지 1글자 = 1), MULTI_SELECT 50개까지. */
    @Test
    void lengthAndCountBoundaries() {
        String emojiText = "👍".repeat(5_000);
        assertThat(emojiText.length()).as("UTF-16 로는 10,000").isEqualTo(10_000);
        assertThat(single(input(CustomFieldType.TEXT, NODES.stringNode(emojiText)))).isEqualTo(emojiText);
        assertRejected(input(CustomFieldType.TEXT, NODES.stringNode("가".repeat(5_001))), FieldErrorCode.TOO_LONG);
        assertThat(single(input(CustomFieldType.MULTI_SELECT, uuids(50)))).asList().hasSize(50);
        assertRejected(input(CustomFieldType.MULTI_SELECT, uuids(51)), FieldErrorCode.TOO_LONG);
    }

    /** TS-13·AC-168(b·d): 유형별 형식 위반은 모두 {@code INVALID_FORMAT} — 위치는 제출한 fieldId(D-060). */
    @Test
    void typeSpecificFormatViolations() {
        assertRejected(input(CustomFieldType.NUMBER, NODES.stringNode("abc")), FieldErrorCode.INVALID_FORMAT);
        assertRejected(input(CustomFieldType.NUMBER, NODES.stringNode("5")), FieldErrorCode.INVALID_FORMAT);
        assertRejected(input(CustomFieldType.DATE, NODES.stringNode("2026/10/25")), FieldErrorCode.INVALID_FORMAT);
        assertRejected(input(CustomFieldType.DATE, NODES.stringNode("20261025")), FieldErrorCode.INVALID_FORMAT);
        assertRejected(input(CustomFieldType.DATETIME, NODES.stringNode("2026-10-25T15:30:00z")),
                FieldErrorCode.INVALID_FORMAT);
        assertRejected(input(CustomFieldType.DATETIME, NODES.stringNode("2026-10-25")), FieldErrorCode.INVALID_FORMAT);
        assertRejected(input(CustomFieldType.BOOLEAN, NODES.numberNode(1)), FieldErrorCode.INVALID_FORMAT);
        assertRejected(input(CustomFieldType.SINGLE_SELECT, NODES.numberNode(7)), FieldErrorCode.INVALID_FORMAT);
        assertRejected(input(CustomFieldType.MULTI_SELECT, NODES.stringNode(UUID.randomUUID().toString())),
                FieldErrorCode.INVALID_FORMAT);
        assertRejected(input(CustomFieldType.MULTI_SELECT, NODES.arrayNode().add("not-a-uuid")),
                FieldErrorCode.INVALID_FORMAT);
        assertRejected(input(CustomFieldType.MULTI_SELECT, NODES.arrayNode().add(5)), FieldErrorCode.INVALID_FORMAT);
        assertRejected(input(CustomFieldType.USER, NODES.stringNode("")), FieldErrorCode.INVALID_FORMAT);
        assertRejected(input(CustomFieldType.TEXT, NODES.stringNode("　\n")), FieldErrorCode.REQUIRED);
        assertThat(single(input(CustomFieldType.DATETIME, NODES.stringNode("2026-10-25T15:30:00Z"))))
                .isEqualTo(Instant.parse("2026-10-25T15:30:00Z"));
    }

    /**
     * D-063 P4-S-02·TS-13: DATE·DATETIME 은 1000-01-01 ~ 9999-12-31(시각은 {@code 23:59:59.999999Z} 까지) — 밖이면
     * {@code OUT_OF_RANGE}, 실재하지 않는 시각(윤초 {@code :60}·{@code 24:00} — {@code Instant.parse} 가 접던 값)·5자리 연도·7자리 소수
     * 초는 {@code INVALID_FORMAT}(형식이 범위보다 먼저). 받는 경계값은 그대로의 값이다. 위치는 제출한 fieldId(D-060).
     */
    @Test
    void dateAndDateTimeValuesMustBeStorableAsWritten() {
        assertThat(single(input(CustomFieldType.DATE, NODES.stringNode("1000-01-01")))).isEqualTo(LocalDate.of(1000, 1, 1));
        assertThat(single(input(CustomFieldType.DATE, NODES.stringNode("9999-12-31"))))
                .isEqualTo(LocalDate.of(9999, 12, 31));
        assertThat(single(input(CustomFieldType.DATETIME, NODES.stringNode("1000-01-01T00:00:00Z"))))
                .isEqualTo(Instant.parse("1000-01-01T00:00:00Z"));
        assertThat(single(input(CustomFieldType.DATETIME, NODES.stringNode("9999-12-31T23:59:59.999999Z"))))
                .isEqualTo(Instant.parse("9999-12-31T23:59:59.999999Z"));
        for (String date : List.of("0999-12-31", "0000-01-01")) {
            assertRejected(input(CustomFieldType.DATE, NODES.stringNode(date)), FieldErrorCode.OUT_OF_RANGE);
        }
        for (String date : List.of("10000-01-01", "+10000-01-01", "-0001-01-01", "2026-10-31T00:00:00Z")) {
            assertRejected(input(CustomFieldType.DATE, NODES.stringNode(date)), FieldErrorCode.INVALID_FORMAT);
        }
        for (String dateTime : List.of("0999-12-31T23:59:59.999999Z", "0000-01-01T00:00:00Z")) {
            assertRejected(input(CustomFieldType.DATETIME, NODES.stringNode(dateTime)), FieldErrorCode.OUT_OF_RANGE);
        }
        for (String dateTime : List.of("2026-12-31T23:59:60Z", "2026-06-30T23:59:60.5Z", "2026-12-31T24:00:00Z",
                "9999-12-31T23:59:59.9999999Z", "0999-12-31T23:59:59.9999999Z", "10000-01-01T00:00:00Z")) {
            assertRejected(input(CustomFieldType.DATETIME, NODES.stringNode(dateTime)), FieldErrorCode.INVALID_FORMAT);
        }
        assertRejected(input(CustomFieldType.DATE, NODES.numberNode(20261031)), FieldErrorCode.INVALID_FORMAT);
    }

    /**
     * D-060: 한 요청의 위반을 모두 알리고 각자 제출한 fieldId 를 가리킨다. {@code fieldId} 가 없으면 가리킬 ID 가 없어 배열 경로
     * {@code customFieldValues[<i>].fieldId}({@code REQUIRED}), {@code fieldType}·{@code value} 누락과 모르는 유형은 fieldId 경로다.
     */
    @Test
    void everyViolationIsReportedAtItsOwnPath() {
        UUID other = UUID.fromString("0192f1a0-0000-7000-8000-000000000002");
        UUID third = UUID.fromString("0192f1a0-0000-7000-8000-000000000003");
        CustomFieldValueInputRequest noFieldId = new CustomFieldValueInputRequest();
        noFieldId.setFieldType("TEXT");
        noFieldId.setValue(NODES.stringNode("x"));
        CustomFieldValueInputRequest noType = new CustomFieldValueInputRequest();
        noType.setFieldId(other);
        noType.setValue(NODES.stringNode("x"));
        CustomFieldValueInputRequest noValue = new CustomFieldValueInputRequest();
        noValue.setFieldId(third);
        noValue.setFieldType("TEXT");
        assertThatThrownBy(() -> CustomFieldValueInputs.toInputs(List.of(input(CustomFieldType.TEXT,
                NODES.stringNode("가".repeat(5_001))), noFieldId, noType, noValue)))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.fieldViolations())
                        .extracting(violation -> violation.field() + " " + violation.code())
                        .containsExactly("customFieldValues." + FIELD + " TOO_LONG", "customFieldValues[1].fieldId REQUIRED",
                                "customFieldValues." + other + " REQUIRED", "customFieldValues." + third + " REQUIRED"));
        CustomFieldValueInputRequest unknownType = new CustomFieldValueInputRequest();
        unknownType.setFieldId(FIELD);
        unknownType.setFieldType("text");
        unknownType.setValue(NODES.stringNode("x"));
        assertRejected(unknownType, FieldErrorCode.INVALID_VALUE);
        assertThat(CustomFieldValueInputs.toInputs(List.of())).isEmpty();
        assertThat(CustomFieldValueInputs.toInputs(null)).isEmpty();
    }

    /**
     * D-060 보완: {@code fieldId} 는 UUID 타입이라 형식이 아니면 이 검사에 오기 전에 Jackson 이 거부한다 — 위치는 그 항목의
     * {@code fieldId}(전역 처리기가 {@code customFieldValues[<i>].fieldId} + {@code INVALID_FORMAT} 으로 낸다 — 통합 테스트
     * {@code CustomFieldValueIntegrationTest.malformedOrMissingFieldIdsPointAtTheArrayElement}). 제출 문자열이
     * {@code customFieldValues.<값>} 경로가 되지 않는다.
     */
    @Test
    void nonUuidFieldIdsNeverReachTheFieldIdPath() {
        JsonMapper strict = JsonMapper.builder()
                .addModule(new UuidFormatConfiguration().strictUuidJacksonModule()).build();
        for (String fieldId : List.of("\"abc\"", "\"1-2-3-4-5\"", "123")) {
            assertThatThrownBy(() -> strict.readValue("{\"fieldId\":" + fieldId + ",\"fieldType\":\"TEXT\",\"value\":\"x\"}",
                    CustomFieldValueInputRequest.class))
                    .isInstanceOfSatisfying(MismatchedInputException.class, e -> assertThat(e.getPath())
                            .extracting(reference -> reference.getPropertyName()).containsExactly("fieldId"));
        }
    }

    private static JsonNode uuids(int count) {
        var array = NODES.arrayNode();
        for (int i = 0; i < count; i++) {
            array.add(UUID.nameUUIDFromBytes(("option-" + i).getBytes(java.nio.charset.StandardCharsets.UTF_8))
                    .toString());
        }
        return array;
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
