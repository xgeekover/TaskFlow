package com.taskflow.shared.presentation.rest;

import static com.taskflow.support.web.SpaCsrf.validToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.web.TestSupportController;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 전역 JSON 입력 규칙(D-063 P4-S-01·P4-S-02) — 요청 본문은 계약의 JSON 유형 그대로만 받는다. 실제 Boot JsonMapper(application.yml 의
 * {@code spring.jackson.*} + {@code shared.presentation.web.JsonInputConfiguration})와 오류 분류({@code RequestErrors})를 대상 타입마다
 * 확인한다(테스트 전용 {@code POST /api/v1/test-support/scalars}). 업무 오퍼레이션의 대표 사례는
 * {@code security.ScalarCoercionSecurityTest}, 날짜 경계는 {@code security.DateTimeRangeSecurityTest}.
 *
 * <ul>
 *   <li>거부: 400 {@code VALIDATION_FAILED}, {@code fieldErrors} = 그 속성 하나(Jackson 경로 — 목록은 {@code numbers[0]}, 중첩은
 *       {@code nested.label}). 다른 JSON 유형은 {@code INVALID_FORMAT}, enum 은 JSON 문자열이 허용 목록 밖일 때만
 *       {@code INVALID_VALUE}, 날짜가 형식은 맞지만 1000-01-01 보다 이르면 {@code OUT_OF_RANGE}.</li>
 *   <li>받음: 계약 유형의 값은 그대로(정수 → {@code BigDecimal} 포함), 생략·null 은 nullable 그대로.</li>
 * </ul>
 */
@ActiveProfiles(TestSupportController.PROFILE)
class StrictJsonInputTest extends IntegrationTest {

    private static final String PATH = TestSupportController.BASE_PATH + "/scalars";

    @Autowired
    MockMvc mockMvc;

    static Stream<Arguments> rejectedValues() {
        return Stream.of(
                // 정수(Long·Integer) ← 문자열·소수·불리언·공백·배열·객체
                rejected("count", "\"0\"", "INVALID_FORMAT"),
                rejected("count", "0.9", "INVALID_FORMAT"),
                rejected("count", "1.0", "INVALID_FORMAT"),
                rejected("count", "1e2", "INVALID_FORMAT"),
                rejected("count", "\"\"", "INVALID_FORMAT"),
                rejected("count", "\" \"", "INVALID_FORMAT"),
                rejected("count", "true", "INVALID_FORMAT"),
                rejected("count", "[1]", "INVALID_FORMAT"),
                rejected("count", "{}", "INVALID_FORMAT"),
                rejected("position", "1.5", "INVALID_FORMAT"),
                rejected("position", "\"1\"", "INVALID_FORMAT"),
                // 불리언 ← 숫자·문자열
                rejected("flag", "1", "INVALID_FORMAT"),
                rejected("flag", "0", "INVALID_FORMAT"),
                rejected("flag", "\"true\"", "INVALID_FORMAT"),
                rejected("flag", "\"TRUE\"", "INVALID_FORMAT"),
                rejected("flag", "\"\"", "INVALID_FORMAT"),
                rejected("flag", "\" \"", "INVALID_FORMAT"),
                // 문자열 ← 숫자·불리언·구조
                rejected("text", "123", "INVALID_FORMAT"),
                rejected("text", "1.5", "INVALID_FORMAT"),
                rejected("text", "true", "INVALID_FORMAT"),
                rejected("text", "false", "INVALID_FORMAT"),
                rejected("text", "{}", "INVALID_FORMAT"),
                rejected("text", "[\"a\"]", "INVALID_FORMAT"),
                // enum ← 숫자(서수)·불리언은 형식 오류, 허용 목록 밖 문자열(따옴표 친 서수·대소문자·빈 값)은 값 오류
                rejected("color", "0", "INVALID_FORMAT"),
                rejected("color", "1", "INVALID_FORMAT"),
                rejected("color", "1.5", "INVALID_FORMAT"),
                rejected("color", "true", "INVALID_FORMAT"),
                rejected("color", "\"0\"", "INVALID_VALUE"),
                rejected("color", "\"BLUE\"", "INVALID_VALUE"),
                rejected("color", "\"red\"", "INVALID_VALUE"),
                rejected("color", "\"\"", "INVALID_VALUE"),
                rejected("color", "\" \"", "INVALID_VALUE"),
                // 날짜 ← 계약 format: date 가 아닌 것(에포크 일 숫자·배열·빈 배열·시각·확장 연도·달력에 없는 날짜)과 범위 밖
                rejected("day", "20261031", "INVALID_FORMAT"),
                rejected("day", "[2026,10,31]", "INVALID_FORMAT"),
                rejected("day", "[]", "INVALID_FORMAT"),
                rejected("day", "true", "INVALID_FORMAT"),
                rejected("day", "\"\"", "INVALID_FORMAT"),
                rejected("day", "\" \"", "INVALID_FORMAT"),
                rejected("day", "\"2026-10-31T10:00:00\"", "INVALID_FORMAT"),
                rejected("day", "\"2026-10-31T00:00:00Z\"", "INVALID_FORMAT"),
                rejected("day", "\"+10000-01-01\"", "INVALID_FORMAT"),
                rejected("day", "\"10000-01-01\"", "INVALID_FORMAT"),
                rejected("day", "\"-0001-01-01\"", "INVALID_FORMAT"),
                rejected("day", "\"2026-02-30\"", "INVALID_FORMAT"),
                rejected("day", "\"0999-12-31\"", "OUT_OF_RANGE"),
                rejected("day", "\"0000-01-01\"", "OUT_OF_RANGE"),
                // 소수(BigDecimal) ← 문자열·불리언
                rejected("amount", "\"5\"", "INVALID_FORMAT"),
                rejected("amount", "\"\"", "INVALID_FORMAT"),
                rejected("amount", "true", "INVALID_FORMAT"),
                // 목록 요소와 중첩 객체 — 위치는 Jackson 경로
                Arguments.of("numbers", "[\"1\"]", "numbers[0]", "INVALID_FORMAT"),
                Arguments.of("numbers", "[1,1.5]", "numbers[1]", "INVALID_FORMAT"),
                rejected("numbers", "1", "INVALID_FORMAT"),
                Arguments.of("words", "[\"a\",1]", "words[1]", "INVALID_FORMAT"),
                rejected("words", "\"a\"", "INVALID_FORMAT"),
                Arguments.of("nested", "{\"label\":5}", "nested.label", "INVALID_FORMAT"));
    }

    @ParameterizedTest(name = "{0}: {1} → {2} {3}")
    @MethodSource("rejectedValues")
    @WithMockUser
    void valuesOfAnotherJsonTypeAreRejectedAtTheirPath(String property, String json, String field, String code)
            throws Exception {
        MvcResult result = send("{\"" + property + "\":" + json + "}");
        String body = body(result);
        assertThat(result.getResponse().getStatus()).as(body).isEqualTo(400);
        assertThat((String) JsonPath.read(body, "$.code")).isEqualTo("VALIDATION_FAILED");
        List<Map<String, Object>> fieldErrors = JsonPath.read(body, "$.fieldErrors");
        assertThat(fieldErrors).extracting(error -> error.get("field"), error -> error.get("code"))
                .containsExactly(tuple(field, code));
        assertThat(body).as("거부된 값은 응답에 없다").doesNotContain("Cannot").doesNotContain("coerce");
    }

    /** 계약 유형의 값은 그대로 받는다 — 정수는 소수(BigDecimal) 자리에 받는다(정수 → 소수는 강제 변환이 아니다). */
    @Test
    @WithMockUser
    @SuppressWarnings("unchecked")
    void valuesOfTheContractTypeAreAcceptedUnchanged() throws Exception {
        MvcResult result = send("{\"count\":9007199254740993,\"position\":0,\"flag\":false,\"text\":\"123\",\"color\":\"RED\","
                + "\"day\":\"1000-01-01\",\"amount\":5,\"numbers\":[1,2],\"words\":[\"\",\" \"],\"nested\":{\"label\":\"n\"}}");
        String body = body(result);
        assertThat(result.getResponse().getStatus()).as(body).isEqualTo(200);
        assertThat(((Number) JsonPath.read(body, "$.count")).longValue()).isEqualTo(9007199254740993L);
        assertThat((Integer) JsonPath.read(body, "$.position")).isZero();
        assertThat((Boolean) JsonPath.read(body, "$.flag")).isFalse();
        assertThat((String) JsonPath.read(body, "$.text")).isEqualTo("123");
        assertThat((String) JsonPath.read(body, "$.color")).isEqualTo("RED");
        assertThat((String) JsonPath.read(body, "$.day")).isEqualTo("1000-01-01");
        assertThat(JsonPath.read(body, "$.amount").toString()).isEqualTo("5");
        assertThat((List<Integer>) JsonPath.read(body, "$.numbers")).containsExactly(1, 2);
        assertThat((List<String>) JsonPath.read(body, "$.words")).containsExactly("", " ");

        String upper = body(send("{\"day\":\"9999-12-31\",\"amount\":-1.25,\"flag\":true}"));
        assertThat((String) JsonPath.read(upper, "$.day")).isEqualTo("9999-12-31");
        assertThat(JsonPath.read(upper, "$.amount").toString()).isEqualTo("-1.25");
        assertThat((Boolean) JsonPath.read(upper, "$.flag")).isTrue();
    }

    /** nullable 항목의 생략·명시적 null 은 그대로 null(강제 변환 설정과 무관 — {@code Nulls.FAIL} 이 없는 항목). */
    @Test
    @WithMockUser
    void absentAndNullValuesStayNull() throws Exception {
        for (String json : List.of("{}", "{\"count\":null,\"position\":null,\"flag\":null,\"text\":null,\"color\":null,"
                + "\"day\":null,\"amount\":null,\"numbers\":null,\"words\":null,\"nested\":null}")) {
            MvcResult result = send(json);
            String body = body(result);
            assertThat(result.getResponse().getStatus()).as(body).isEqualTo(200);
            Map<String, Object> echoed = JsonPath.read(body, "$");
            assertThat(echoed.values()).as(json).containsOnlyNulls();
        }
    }

    private static Arguments rejected(String property, String json, String code) {
        return Arguments.of(property, json, property, code);
    }

    private MvcResult send(String json) throws Exception {
        return mockMvc.perform(post(PATH).with(validToken()).contentType(MediaType.APPLICATION_JSON).content(json))
                .andReturn();
    }

    private static String body(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
