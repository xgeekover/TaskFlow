package com.taskflow.shared.presentation.web;

import com.taskflow.shared.domain.DateTimeTexts;
import com.taskflow.shared.domain.FieldErrorCode;
import java.time.LocalDate;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.deser.std.StdScalarDeserializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.type.LogicalType;

/**
 * 요청 본문(JSON)은 <b>계약의 JSON 유형 그대로만</b> 받는다 — 스칼라 강제 변환을 전역에서 끈다 (D-063 P4-S-01, 테스트 전략 TS-09).
 * Jackson 3 기본값은 다른 유형을 조용히 바꿔 받는다(P4-T05 실측 — {@code version: "0"}, {@code version: 0.9} → 0,
 * {@code category: 2} → DONE, {@code required: 1}, {@code name: 123} → "123"). 위반은 Jackson 예외 → 400
 * {@code VALIDATION_FAILED}({@code INVALID_FORMAT}, 위치 = 그 속성의 Jackson 경로 — {@code shared.presentation.rest.RequestErrors}).
 *
 * <p>Boot 속성으로 되는 것은 {@code application.yml} 의 {@code spring.jackson.*} 에 있다(Jackson 3.1.7 · Boot 4.1.2 실측):
 * <ul>
 *   <li>{@code mapper.allow-coercion-of-scalars: false}({@code MapperFeature.ALLOW_COERCION_OF_SCALARS}) — 문자열 → 숫자·불리언·
 *       날짜({@code "0"}·{@code "true"}), 정수 → 불리언({@code 1}), 빈 문자열 → null. 정수 → 소수({@code 5} → {@code BigDecimal})는
 *       계속 받는다 — JSON 정수는 소수 자리에 유효한 값이고 Jackson 도 이 기능과 무관하게 허용한다(databind#3624).</li>
 *   <li>{@code deserialization.accept-float-as-int: false}({@code DeserializationFeature.ACCEPT_FLOAT_AS_INT}) — 소수 → 정수
 *       ({@code 0.9} → 0 버림). 정수 값인 소수 표기({@code 1.0}·{@code 1e2})도 JSON 정수 토큰이 아니라 거부된다.</li>
 *   <li>{@code datatype.enum.fail-on-numbers-for-enums: true}({@code EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS}) — 숫자 서수 → enum
 *       ({@code 2} → DONE)과 따옴표 친 서수({@code "2"}). 서수는 Java 선언 순서에 묶여 리팩터링이 의미를 바꾼다.</li>
 * </ul>
 * 속성이 없는 것을 여기서 정한다(Jackson {@code CoercionConfig}):
 * <ul>
 *   <li>숫자·불리언 → 문자열({@code name: 123} → "123") — {@code ALLOW_COERCION_OF_SCALARS} 는 문자열 대상을 다루지 않는다.</li>
 *   <li>공백뿐인 문자열({@code " "}) → null — {@code ALLOW_COERCION_OF_SCALARS} 를 꺼도 Jackson 3.1 은 숫자·불리언·날짜 대상의 공백
 *       문자열을 null 로 받는다({@code CoercionConfigs.findCoercionFromBlankString} — {@code acceptBlankAsEmpty} 가 명시적으로
 *       false 일 때만 거부). 문자열 대상의 공백은 문자열 그대로라 영향이 없다(공백뿐 금지는 Bean Validation 이 {@code REQUIRED}).</li>
 *   <li>{@code LocalDate}: 계약 {@code format: date}({@code YYYY-MM-DD}) 문자열만, 범위 1000-01-01 ~ 9999-12-31
 *       ({@link DateTimeTexts}). Jackson 기본 역직렬화기는 배열({@code [2026,10,31]}, 빈 배열 → null), 에포크 일 정수, 시각이 붙은
 *       문자열({@code 2026-10-31T10:00:00} → 시각을 버림), 부호 있는 확장 연도({@code +10000-01-01} → DB 오류 500)를 받는다(실측).
 *       형식 위반은 {@code INVALID_FORMAT}, 범위 밖은 {@code OUT_OF_RANGE}({@link OutOfRangeValueException}).</li>
 * </ul>
 * 사용자 정의 필드 값({@code customFieldValues[].value})은 원래 JSON 트리로 받아 유형별로 검사하므로 이 설정과 무관하게 엄격하다.
 */
@Configuration(proxyBeanMethods = false)
public class JsonInputConfiguration {

    /** Boot 가 자동 구성된 JsonMapper 를 만들 때 {@code spring.jackson.*} 속성 다음에 적용한다. */
    @Bean
    public JsonMapperBuilderCustomizer strictJsonScalarCustomizer() {
        return builder -> builder
                .withCoercionConfig(LogicalType.Textual, config -> config
                        .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
                .withCoercionConfigDefaults(config -> config.setAcceptBlankAsEmpty(Boolean.FALSE));
    }

    /** Boot 가 {@code JacksonModule} 빈을 자동 구성된 JsonMapper 에 등록한다. */
    @Bean
    public JacksonModule strictDateJacksonModule() {
        return new SimpleModule("taskflow-strict-date").addDeserializer(LocalDate.class, new StrictLocalDateDeserializer());
    }

    /** JSON 문자열 {@code YYYY-MM-DD} → {@code LocalDate} ({@link DateTimeTexts#date}). JSON null 은 여기 오기 전에 null 이 된다. */
    static final class StrictLocalDateDeserializer extends StdScalarDeserializer<LocalDate> {

        StrictLocalDateDeserializer() {
            super(LocalDate.class);
        }

        @Override
        public LocalDate deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return (LocalDate) context.handleUnexpectedToken(LocalDate.class, parser);
            }
            String text = parser.getString();
            DateTimeTexts.Parsed<LocalDate> parsed = DateTimeTexts.date(text);
            if (parsed.violation() == FieldErrorCode.OUT_OF_RANGE) {
                throw new OutOfRangeValueException(parser, "date is outside the supported range "
                        + DateTimeTexts.MIN_DATE + " .. " + DateTimeTexts.MAX_DATE, LocalDate.class);
            }
            if (!parsed.isAccepted()) {
                return (LocalDate) context.handleWeirdStringValue(LocalDate.class, text, "not a date in YYYY-MM-DD form");
            }
            return parsed.value();
        }
    }
}
