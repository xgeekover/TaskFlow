package com.taskflow.shared.presentation.web;

import com.taskflow.shared.domain.DateTimeTexts;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.Texts;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import org.springframework.boot.jackson.autoconfigure.JsonFactoryBuilderCustomizer;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JsonParser;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.KeyDeserializer;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.deser.ContextualKeyDeserializer;
import tools.jackson.databind.deser.ValueDeserializerModifier;
import tools.jackson.databind.deser.jackson.JsonNodeDeserializer;
import tools.jackson.databind.deser.std.DelegatingDeserializer;
import tools.jackson.databind.deser.std.StdScalarDeserializer;
import tools.jackson.databind.jsontype.TypeDeserializer;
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
 *
 * <p><b>짝 없는 서로게이트</b>(D-080 P6-S-06): 본문의 <b>모든 문자열</b>에서 짝 없는 서로게이트(U+D800~U+DFFF 단독 — JSON 이스케이프
 * {@code \ud800} 같은 것)를 400 {@code VALIDATION_FAILED}({@code INVALID_FORMAT}, 위치 = Jackson 경로)로 거부한다 — 받아 두면 검증(길이·
 * 공백)은 통과하고 저장할 때 드라이버가 {@code ?} 로 바꿔 조용히 다른 값이 됐다(댓글·제목·이름·비밀번호 — 비밀번호는 {@code \ud800}·
 * {@code ?}·{@code \udfff} 가 같은 값). 이 모듈 하나가 덮는다({@link #unpairedSurrogateJacksonModule}): 문자열 값(POJO·record 의 필드, 목록·
 * 배열의 요소, setter), enum 값(허용 목록 밖과 구별해 형식 오류로), 맵 키(모든 키 타입), JSON 트리로 받는 값(사용자 정의 필드 값 — 깊이와
 * 무관하게 문자열 값과 객체 키). UUID·날짜처럼 형식이 정해진 문자열은 그 형식 검사가 이미 {@code INVALID_FORMAT} 으로 거부한다. 짝이 맞는
 * 서로게이트(이모지 등 보조 평면 문자)는 그대로 받는다. 같은 JsonMapper 로 읽는 저장된 JSON(사용자 정의 필드 설정)은 앱이 쓴 값이라
 * 짝 없는 서로게이트가 있을 수 없다(DB 가 담지 못한다).
 *
 * <p><b>읽기 상한</b>(P8-FIX-B3, P8-S-01 HIGH): Jackson 3.1.7 기본값은 문서 길이·토큰 수 무제한, 문자열 1억 자라 비로그인 요청 하나가
 * 본문 전체를 문자열로 만든 뒤에야 Bean Validation 이 길이를 거부했다(8 MiB 본문 → 요청 스레드 160 MB 할당, 16 MiB × 8 동시 →
 * {@code OutOfMemoryError} — P8-T20 실측). JSON 팩토리의 {@link StreamReadConstraints}({@link #requestBodyReadLimitsCustomizer})가
 * 상한에서 읽기를 멈추고, 그 {@code StreamConstraintsException}(Databind 예외가 아니다)은 {@code RequestErrors} 의 기본 분기로 계약의 400
 * {@code MALFORMED_REQUEST} 가 된다(로그는 DEBUG 에 예외 이름만). 값은 계약에서 도출한다 — 계약이 받는 가장 큰 요청이 여유 있게 지나간다:
 * <ul>
 *   <li>문서 {@value #MAX_DOCUMENT_BYTES} B(2 MiB): 가장 큰 JSON 문서는 Task 생성·수정 — 제목 200 + 설명 20,000 + TEXT 사용자 정의
 *       필드 값 50개(프로젝트당 활성 필드 최대 50 — D-021a) × 5,000 = 270,200 코드 포인트(길이는 코드 포인트로 센다). UTF-8 최악
 *       4 B/코드 포인트 → 1,080,800 B + 봉투(필드 ID·참여자 50명 등 약 8 KB) ≈ 1.09 MB. 비ASCII 를 6바이트 유니코드 이스케이프로 보내는
 *       클라이언트의 BMP 글자 최악도 약 1.63 MB 라 2 MiB 안이다. 전환 규칙 1,000개(가장 큰 배열)는 약 95 KB.</li>
 *   <li>문자열 {@value #MAX_STRING_CHARS} 자(UTF-16): 가장 긴 문자열은 설명 20,000 코드 포인트 = 최대 40,000 자(보조 평면 문자는
 *       2자). 그 위 ~ 상한까지는 지금처럼 필드의 {@code TOO_LONG}, 상한을 넘으면 읽지 않는다.</li>
 *   <li>중첩 깊이 {@value #MAX_NESTING_DEPTH}: 가장 깊은 요청은 4단(Task → {@code customFieldValues} → 항목 → {@code MULTI_SELECT}
 *       값 배열). Jackson 기본 500.</li>
 *   <li>토큰 {@value #MAX_TOKENS} 개(P8-T21 ⑦ — 100,000 에서 낮춤, D-099): Jackson 은 속성 이름·객체/배열의 시작과 끝·값을 각각 한
 *       토큰으로 센다(jackson-core 3.1.7 {@code ParserMinimalBase._updateToken} — 상한을 넘는 토큰에서 거부). 토큰이 가장 많은 정상 요청은
 *       전환 규칙 교체 1,000개(계약 {@code maxItems}) = 봉투 9 + 1,000 × 6 = <b>6,009</b>, 그다음 Task 생성 — 참여자 50 + MULTI_SELECT 필드
 *       50개 × 옵션 50 + 나머지 속성 전부 = 3,024(수정 2,973), 사용자 정의 필드 생성 — 옵션 100 = 822(모두 실측). 20,000 은 가장 큰 정상
 *       요청의 3.3배다. 이 상한은 JSON 트리로 받는 값(사용자 정의 필드 값)에 작은 값을 채워 노드를 만드는 것을 묶는다 — 요청 하나가 붙잡는
 *       힙이 100,000 에서 최대 8.43 MB, 20,000 에서 1.68 MB(P8-T09 실측 — testing-strategy §12). 운영 힙(컨테이너 {@code mem_limit} 1536m
 *       × {@code MaxRAMPercentage} 75 = 1,152 MiB)에서 Tomcat 요청 스레드 200개가 모두 최대 요청을 붙잡으면 100,000 은 200 × 8.43 =
 *       1,686 MB(힙보다 크다 — 동시 약 137개면 찬다), 20,000 은 200 × 1.68 = 336 MB(힙의 29%)다.</li>
 * </ul>
 * 숫자 길이(1,000자)·속성 이름(50,000자)은 Jackson 기본값 그대로다. 이 빈은 순서가 없어 Boot 의 표준 팩토리 customizer(순서 0 —
 * {@code spring.jackson.factory.constraints.read.*})보다 뒤에 적용되고 읽기 제약 전체를 정한다({@code application.yml} 은 그 속성을
 * 쓰지 않는다). 같은 JsonMapper 로 읽는 저장된 JSON(사용자 정의 필드 설정·활동 이력)은 앱이 쓴 작은 값이다.
 *
 * <p><b>중복 키</b>(P8-T21 ③ — P8-S-03, D-063 엄격 JSON 계열): 같은 JSON 객체 안에 같은 키가 두 번 오면 파서가 그 자리에서 거부한다
 * ({@code StreamReadFeature.STRICT_DUPLICATE_DETECTION} — 같은 팩토리 customizer). Jackson 기본값은 마지막 값을 썼다 — 앱 안의 판정·사용은
 * 같은 해석 결과라 우회는 없었지만, 앞단(감사·WAF)이 첫 값을 보면 어긋난다. 요청 DTO 의 모든 깊이와 JSON 트리로 받는 값 안의 객체까지
 * 덮는다. 그 {@code StreamReadException}(특정 필드의 Databind 오류가 아니다)은 {@code RequestErrors} 의 기본 분기로 계약의 400
 * {@code MALFORMED_REQUEST} 다. 같은 JsonMapper 로 읽는 저장된 JSON 은 앱이 쓴 값이라 중복 키가 없다.
 */
@Configuration(proxyBeanMethods = false)
public class JsonInputConfiguration {

    /** 요청 본문 JSON 문서의 최대 바이트(2 MiB) — 근거는 클래스 설명. */
    static final long MAX_DOCUMENT_BYTES = 2L * 1024 * 1024;
    /** 문자열 값 하나의 최대 문자 수(UTF-16, 64 Ki) — 근거는 클래스 설명. */
    static final int MAX_STRING_CHARS = 64 * 1024;
    /** 최대 중첩 깊이(최상위 객체 = 1) — 근거는 클래스 설명. */
    static final int MAX_NESTING_DEPTH = 32;
    /** 문서 하나의 최대 토큰 수(속성 이름 포함) — 근거는 클래스 설명. */
    static final long MAX_TOKENS = 20_000;

    /**
     * Boot 가 자동 구성된 JsonMapper(Spring MVC 의 JSON 변환기가 쓰는 것)의 {@code JsonFactory} 를 만들 때 읽기 상한을 걸고(P8-FIX-B3)
     * 중복 키를 거부한다(P8-T21 ③). JsonMapper 빌더는 팩토리의 스트림 읽기 기능을 물려받는다(jackson-databind 3.1.7 {@code MapperBuilder}
     * 생성자).
     */
    @Bean
    public JsonFactoryBuilderCustomizer requestBodyReadLimitsCustomizer() {
        return builder -> builder.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .streamReadConstraints(StreamReadConstraints.builder()
                .maxDocumentLength(MAX_DOCUMENT_BYTES)
                .maxStringLength(MAX_STRING_CHARS)
                .maxNestingDepth(MAX_NESTING_DEPTH)
                .maxTokenCount(MAX_TOKENS)
                .build());
    }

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

    /**
     * 짝 없는 서로게이트 거부(D-080 P6-S-06) — 문자열·enum 값과 맵 키는 Jackson 이 고른 역직렬화기를 감싸 입력 문자열을 먼저 보고(그 뒤의
     * 동작 — 강제 변환 거부·{@code Nulls.FAIL} 등 — 은 그대로), JSON 트리는 다 읽은 뒤 문자열 값·객체 키를 훑는다. Boot 가
     * {@code JacksonModule} 빈을 자동 구성된 JsonMapper 에 등록한다.
     */
    @Bean
    public JacksonModule unpairedSurrogateJacksonModule() {
        @SuppressWarnings("unchecked") // DelegatingDeserializer 는 Object 로 선언돼 있다 — 실제로는 원래 트리 역직렬화기의 JsonNode 를 돌려준다
        ValueDeserializer<JsonNode> tree = (ValueDeserializer<JsonNode>) (ValueDeserializer<?>)
                new SurrogateCheckedTreeDeserializer(JsonNodeDeserializer.getDeserializer(JsonNode.class));
        return new SimpleModule("taskflow-unpaired-surrogates")
                .setDeserializerModifier(new UnpairedSurrogateRejection())
                .addDeserializer(JsonNode.class, tree);
    }

    /** 문자열을 받는 역직렬화기(String·enum)와 모든 키 역직렬화기를 감싼다. */
    static final class UnpairedSurrogateRejection extends ValueDeserializerModifier {

        private static final long serialVersionUID = 1L;

        @Override
        public ValueDeserializer<?> modifyDeserializer(DeserializationConfig config, BeanDescription.Supplier beanDesc,
                ValueDeserializer<?> deserializer) {
            return beanDesc.getBeanClass() == String.class
                    ? new SurrogateCheckedTextDeserializer(deserializer, String.class) : deserializer;
        }

        @Override
        public ValueDeserializer<?> modifyEnumDeserializer(DeserializationConfig config, JavaType type,
                BeanDescription.Supplier beanDesc, ValueDeserializer<?> deserializer) {
            return new SurrogateCheckedTextDeserializer(deserializer, type.getRawClass());
        }

        @Override
        public KeyDeserializer modifyKeyDeserializer(DeserializationConfig config, JavaType type,
                KeyDeserializer deserializer) {
            return new SurrogateCheckedKeyDeserializer(deserializer, type.getRawClass());
        }
    }

    /**
     * 현재 토큰이 JSON 문자열이면 그 값에 짝 없는 서로게이트가 없는지 먼저 보고 원래 역직렬화기에 넘긴다. 원래 역직렬화기의 문맥화
     * ({@code createContextual})·null·빈 값 처리는 {@link DelegatingDeserializer} 가 그대로 위임한다. 원래 것이 아니라서
     * ({@code @JacksonStdImpl} 아님) 문자열 목록·배열도 요소마다 이 역직렬화기를 거친다.
     */
    static final class SurrogateCheckedTextDeserializer extends DelegatingDeserializer {

        private final Class<?> target;

        SurrogateCheckedTextDeserializer(ValueDeserializer<?> delegatee, Class<?> target) {
            super(delegatee);
            this.target = target;
        }

        @Override
        protected ValueDeserializer<?> newDelegatingInstance(ValueDeserializer<?> newDelegatee) {
            return new SurrogateCheckedTextDeserializer(newDelegatee, target);
        }

        @Override
        public Object deserialize(JsonParser parser, DeserializationContext context) {
            rejectUnpairedSurrogates(parser);
            return super.deserialize(parser, context);
        }

        @Override
        public Object deserialize(JsonParser parser, DeserializationContext context, Object intoValue) {
            rejectUnpairedSurrogates(parser);
            return super.deserialize(parser, context, intoValue);
        }

        @Override
        public Object deserializeWithType(JsonParser parser, DeserializationContext context,
                TypeDeserializer typeDeserializer) {
            rejectUnpairedSurrogates(parser);
            return super.deserializeWithType(parser, context, typeDeserializer);
        }

        private void rejectUnpairedSurrogates(JsonParser parser) {
            if (parser.hasToken(JsonToken.VALUE_STRING) && Texts.hasUnpairedSurrogate(parser.getString())) {
                throw new UnpairedSurrogateException(parser, target);
            }
        }
    }

    /** 맵 키(모든 키 타입)의 원문을 먼저 본다. 원래 키 역직렬화기의 문맥화도 위임한다. */
    static final class SurrogateCheckedKeyDeserializer extends KeyDeserializer implements ContextualKeyDeserializer {

        private final KeyDeserializer delegate;
        private final Class<?> target;

        SurrogateCheckedKeyDeserializer(KeyDeserializer delegate, Class<?> target) {
            this.delegate = delegate;
            this.target = target;
        }

        @Override
        public void resolve(DeserializationContext context) {
            delegate.resolve(context);
        }

        @Override
        public KeyDeserializer createContextual(DeserializationContext context, BeanProperty property) {
            if (delegate instanceof ContextualKeyDeserializer contextual) {
                KeyDeserializer contextualized = contextual.createContextual(context, property);
                return contextualized == delegate ? this : new SurrogateCheckedKeyDeserializer(contextualized, target);
            }
            return this;
        }

        @Override
        public Object deserializeKey(String key, DeserializationContext context) {
            if (Texts.hasUnpairedSurrogate(key)) {
                throw new UnpairedSurrogateException(context.getParser(), target);
            }
            return delegate.deserializeKey(key, context);
        }
    }

    /**
     * JSON 트리(사용자 정의 필드 값 등 — {@code JsonNode} 로 받는 값)는 원래 트리 역직렬화기로 다 읽은 뒤 문자열 값과 객체 키를 깊이와
     * 무관하게(되부름 없이) 훑는다. 위치는 그 트리를 받는 속성의 경로다(트리 안의 위치는 경로에 넣지 않는다 — 거부된 키를 응답에 싣지
     * 않는다).
     */
    static final class SurrogateCheckedTreeDeserializer extends DelegatingDeserializer {

        SurrogateCheckedTreeDeserializer(ValueDeserializer<?> delegatee) {
            super(delegatee);
        }

        @Override
        protected ValueDeserializer<?> newDelegatingInstance(ValueDeserializer<?> newDelegatee) {
            return new SurrogateCheckedTreeDeserializer(newDelegatee);
        }

        @Override
        public Object deserialize(JsonParser parser, DeserializationContext context) {
            return checked(parser, super.deserialize(parser, context));
        }

        @Override
        public Object deserialize(JsonParser parser, DeserializationContext context, Object intoValue) {
            return checked(parser, super.deserialize(parser, context, intoValue));
        }

        @Override
        public Object deserializeWithType(JsonParser parser, DeserializationContext context,
                TypeDeserializer typeDeserializer) {
            return checked(parser, super.deserializeWithType(parser, context, typeDeserializer));
        }

        private static Object checked(JsonParser parser, Object tree) {
            Deque<JsonNode> pending = new ArrayDeque<>();
            if (tree instanceof JsonNode root) {
                pending.push(root);
            }
            while (!pending.isEmpty()) {
                JsonNode node = pending.pop();
                if (node.isString() && Texts.hasUnpairedSurrogate(node.stringValue())) {
                    throw new UnpairedSurrogateException(parser, JsonNode.class);
                }
                if (node.isObject()) {
                    for (Map.Entry<String, JsonNode> property : node.properties()) {
                        if (Texts.hasUnpairedSurrogate(property.getKey())) {
                            throw new UnpairedSurrogateException(parser, JsonNode.class);
                        }
                        pending.push(property.getValue());
                    }
                } else if (node.isArray()) {
                    node.forEach(pending::push);
                }
            }
            return tree;
        }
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
