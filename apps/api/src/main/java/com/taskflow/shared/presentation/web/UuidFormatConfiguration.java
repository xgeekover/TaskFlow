package com.taskflow.shared.presentation.web;

import java.beans.PropertyEditorSupport;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.deser.std.StdScalarDeserializer;
import tools.jackson.databind.module.SimpleModule;

/**
 * 요청의 UUID 는 계약 형식({@code format: uuid} — 8-4-4-4-12 자리 16진수, 대소문자 무관)만 받는다 (D-006, D-045,
 * 테스트 전략 V-06). 기본 변환은 이보다 느슨하다: JDK {@code UUID.fromString} 은 {@code "1-2-3-4-5"} 같은 짧은 형식을,
 * Jackson 의 기본 역직렬화는 24자 Base64 도 UUID 로 받아들인다.
 *
 * <ul>
 *   <li>경로·쿼리 파라미터: {@link UuidBindingAdvice} 가 모든 컨트롤러의 바인더에 {@link StrictUuidEditor} 를 등록한다 —
 *       형식이 아니면 경로는 404, 쿼리는 400 {@code INVALID_FORMAT}({@code RequestErrors}). 빈 값은 null(= 누락).
 *       변환 서비스(ConversionService)에 변환기를 더하는 것으로는 부족하다: Spring 은 변환 서비스가 실패하면 기본
 *       {@code UUIDEditor}(느슨한 {@code UUID.fromString})로 다시 시도한다.</li>
 *   <li>요청 본문: Jackson UUID 역직렬화기를 바꾼다 — 형식이 아니면 400 {@code INVALID_FORMAT}.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
public class UuidFormatConfiguration {

    private static final Pattern CANONICAL =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final String NOT_CANONICAL = "not a UUID in 8-4-4-4-12 hexadecimal form";

    static boolean isCanonical(String text) {
        return CANONICAL.matcher(text).matches();
    }

    /** Boot 가 {@code JacksonModule} 빈을 자동 구성된 JsonMapper 에 등록한다. */
    @Bean
    public JacksonModule strictUuidJacksonModule() {
        return new SimpleModule("taskflow-strict-uuid").addDeserializer(UUID.class, new StrictUuidDeserializer());
    }

    /** 경로·쿼리 값 → UUID. 빈 값은 null(Spring 기본 UUIDEditor 와 같게 — 필수면 '누락'으로 처리된다). */
    static final class StrictUuidEditor extends PropertyEditorSupport {

        @Override
        public void setAsText(String text) {
            if (!StringUtils.hasText(text)) {
                setValue(null);
            } else if (isCanonical(text)) {
                setValue(UUID.fromString(text));
            } else {
                throw new IllegalArgumentException(NOT_CANONICAL);
            }
        }

        @Override
        public String getAsText() {
            return getValue() instanceof UUID uuid ? uuid.toString() : "";
        }
    }

    /** JSON 문자열 → UUID. */
    static final class StrictUuidDeserializer extends StdScalarDeserializer<UUID> {

        StrictUuidDeserializer() {
            super(UUID.class);
        }

        @Override
        public UUID deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return (UUID) context.handleUnexpectedToken(UUID.class, parser);
            }
            String text = parser.getString();
            if (!isCanonical(text)) {
                return (UUID) context.handleWeirdStringValue(UUID.class, text, NOT_CANONICAL);
            }
            return UUID.fromString(text);
        }
    }
}
