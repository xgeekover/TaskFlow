package com.taskflow.shared.presentation.rest;

import static com.taskflow.support.web.SpaCsrf.validToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.web.TestSupportController;
import java.io.ByteArrayOutputStream;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 전역 JSON 입력 규칙 — 짝 없는 서로게이트(D-080 P6-S-06): 본문의 <b>모든 문자열</b>(값·목록과 배열의 요소·중첩 객체·enum 값·맵의 키와
 * 값·JSON 트리 안의 문자열과 키)에 짝 없는 서로게이트(U+D800~U+DFFF 단독)가 있으면 400 {@code VALIDATION_FAILED}({@code INVALID_FORMAT}, 위치
 * = Jackson 경로 — 맵 키·트리는 그 속성까지: 거부된 키를 응답에 싣지 않는다). 짝이 맞는 서로게이트(보조 평면 문자)는 그대로 받는다. 실제 Boot
 * JsonMapper({@code shared.presentation.web.JsonInputConfiguration})와 오류 분류({@code RequestErrors})를 테스트 전용 엔드포인트
 * ({@code /test-support/scalars}·{@code /test-support/texts})로 본다. 업무 오퍼레이션의 대표 사례(댓글·Task·이름·비밀번호·사용자 정의 필드)는
 * {@code security.Phase6CommentInputSecurityTest#p6s06UnpairedSurrogatesAreRejectedInEveryTextField}.
 *
 * <p>짝 없는 서로게이트는 JSON 이스케이프 원문({@code \ud800} — 여섯 글자)으로 보낸다 — 테스트 쪽 Java 문자열에 서로게이트 자체를 넣어 UTF-8 로
 * 바꾸면 먼저 {@code ?} 가 되어 서버의 동작을 볼 수 없다(보안 검토 P6-9 의 확인).
 */
@ActiveProfiles(TestSupportController.PROFILE)
class UnpairedSurrogateInputTest extends IntegrationTest {

    private static final String SCALARS = TestSupportController.BASE_PATH + "/scalars";
    private static final String TEXTS = TestSupportController.BASE_PATH + "/texts";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mockMvc;

    static Stream<Arguments> unpaired() {
        return Stream.of(
                Arguments.of(SCALARS, "{\"text\":\"a\\ud800b\"}", "text"),
                Arguments.of(SCALARS, "{\"text\":\"\\udfff\"}", "text"),
                Arguments.of(SCALARS, "{\"text\":\"끝에 남은 상위 \\ud83d\"}", "text"),
                Arguments.of(SCALARS, "{\"text\":\"\\ude00\\ud83d 뒤집힌 짝\"}", "text"),
                Arguments.of(SCALARS, "{\"text\":\"\\ud83d\\ud83d\\ude00 상위가 둘\"}", "text"),
                Arguments.of(SCALARS, "{\"words\":[\"ok\",\"\\ud800\"]}", "words[1]"),
                Arguments.of(SCALARS, "{\"nested\":{\"label\":\"x\\udbff\"}}", "nested.label"),
                // enum — 허용 목록 밖의 문자열(INVALID_VALUE)이 아니라 문자열 자체가 형식 위반
                Arguments.of(SCALARS, "{\"color\":\"RED\\ud800\"}", "color"),
                Arguments.of(TEXTS, "{\"labels\":{\"k\":\"v\\ud800\"}}", "labels.k"),
                Arguments.of(TEXTS, "{\"tags\":[\"ok\",\"\\udc00\"]}", "tags[1]"),
                Arguments.of(TEXTS, "{\"tree\":\"\\ud800\"}", "tree"),
                Arguments.of(TEXTS, "{\"tree\":{\"deep\":[1,{\"x\":\"a\\ud800\"}]}}", "tree"));
    }

    /**
     * 키(맵의 키·트리 안의 객체 키·POJO 속성 이름)에 짝 없는 서로게이트가 있으면: UTF-8 본문(보통의 요청)은 Jackson 의 UTF-8 해석기가 속성 이름을
     * 기호 표에 넣는 단계에서 먼저 거부한다 — 본문을 해석할 수 없는 400 {@code MALFORMED_REQUEST}(위치 없음). UTF-8 이 아닌 본문(UTF-16 —
     * Jackson 이 문자 단위 해석기로 읽는다)에서는 키가 그대로 와서 이 모듈이 거부한다 — 400 {@code INVALID_FORMAT}, 위치는 그 맵·트리 속성까지
     * (거부된 키는 응답에 싣지 않는다). 어느 쪽도 키가 조용히 바뀌지 않는다.
     */
    @Test
    @WithMockUser
    void unpairedSurrogatesInKeysNeverBecomeKeys() throws Exception {
        for (String[] attempt : new String[][] {
                {TEXTS, "{\"labels\":{\"k\\ud800\":\"v\"}}", "labels"},
                {TEXTS, "{\"tree\":{\"k\\udc00\":1}}", "tree"},
                {TEXTS, "{\"tree\":{\"ok\":[{\"\\ud83d\":true}]}}", "tree"}}) {
            MvcResult utf8 = send(attempt[0], attempt[1].getBytes(StandardCharsets.UTF_8));
            assertThat(utf8.getResponse().getStatus()).as("UTF-8 %s", attempt[1]).isEqualTo(400);
            assertThat((String) JsonPath.read(body(utf8), "$.code")).as("UTF-8 %s", attempt[1])
                    .isEqualTo("MALFORMED_REQUEST");

            MvcResult utf16 = mockMvc.perform(post(attempt[0]).with(validToken())
                    .contentType(MediaType.parseMediaType("application/json;charset=UTF-16BE"))
                    .content(attempt[1].getBytes(StandardCharsets.UTF_16BE))).andReturn();
            String body = body(utf16);
            assertThat(utf16.getResponse().getStatus()).as("UTF-16 %s — %s", attempt[1], body).isEqualTo(400);
            List<Map<String, Object>> fieldErrors = JsonPath.read(body, "$.fieldErrors");
            assertThat(fieldErrors).as("UTF-16 %s", attempt[1])
                    .extracting(error -> error.get("field"), error -> error.get("code"))
                    .containsExactly(tuple(attempt[2], "INVALID_FORMAT"));
        }
        MvcResult unknown = send(SCALARS, "{\"te\\ud800xt\":\"a\"}".getBytes(StandardCharsets.UTF_8));
        assertThat((String) JsonPath.read(body(unknown), "$.code")).as("POJO 속성 이름").isEqualTo("MALFORMED_REQUEST");
    }

    /** 값은 UTF-16 본문(문자 단위 해석기)에서도 같은 규칙이다. */
    @Test
    @WithMockUser
    void valuesFollowTheSameRuleInANonUtf8Body() throws Exception {
        MvcResult result = mockMvc.perform(post(SCALARS).with(validToken())
                .contentType(MediaType.parseMediaType("application/json;charset=UTF-16BE"))
                .content("{\"text\":\"a\\ud800b\"}".getBytes(StandardCharsets.UTF_16BE))).andReturn();
        String body = body(result);
        assertThat(result.getResponse().getStatus()).as(body).isEqualTo(400);
        List<Map<String, Object>> fieldErrors = JsonPath.read(body, "$.fieldErrors");
        assertThat(fieldErrors).extracting(error -> error.get("field"), error -> error.get("code"))
                .containsExactly(tuple("text", "INVALID_FORMAT"));
    }

    @ParameterizedTest(name = "{1} → {2}")
    @MethodSource("unpaired")
    @WithMockUser
    void unpairedSurrogatesAreRejectedAtTheirPath(String path, String json, String field) throws Exception {
        MvcResult result = send(path, json.getBytes(StandardCharsets.UTF_8));
        String body = body(result);
        assertThat(result.getResponse().getStatus()).as(body).isEqualTo(400);
        assertThat((String) JsonPath.read(body, "$.code")).isEqualTo("VALIDATION_FAILED");
        List<Map<String, Object>> fieldErrors = JsonPath.read(body, "$.fieldErrors");
        assertThat(fieldErrors).extracting(error -> error.get("field"), error -> error.get("code"))
                .containsExactly(tuple(field, "INVALID_FORMAT"));
        assertThat(body).as("내부 메시지는 응답에 없다").doesNotContain("surrogate").doesNotContain("Cannot");
    }

    /** 짝이 맞는 서로게이트(이모지·음악 기호 — 이스케이프와 UTF-8 원문 모두)는 어디서나 그대로 받아 그대로 돌려준다. */
    @Test
    @WithMockUser
    void pairedSurrogatesAreAcceptedUnchangedEverywhere() throws Exception {
        String scalars = body(send(SCALARS, ("{\"text\":\"a\\ud83d\\ude00b 😀\",\"words\":[\"\\ud834\\udd1e\"],"
                + "\"nested\":{\"label\":\"🎉\"}}").getBytes(StandardCharsets.UTF_8)));
        JsonNode echoed = JSON.readTree(scalars);
        assertThat(echoed.path("text").stringValue()).isEqualTo("a😀b 😀");
        assertThat(echoed.path("words").get(0).stringValue()).isEqualTo("𝄞");
        assertThat(echoed.path("nested").path("label").stringValue()).isEqualTo("🎉");

        String texts = body(send(TEXTS, ("{\"labels\":{\"\\ud83d\\ude00\":\"😀\"},\"tags\":[\"😀\"],"
                + "\"tree\":{\"키😀\":[\"\\ud83d\\ude00\",{\"x\":\"🎉\"}]}}").getBytes(StandardCharsets.UTF_8)));
        JsonNode tree = JSON.readTree(texts);
        assertThat(tree.path("labels").path("😀").stringValue()).isEqualTo("😀");
        assertThat(tree.path("tags").get(0).stringValue()).isEqualTo("😀");
        assertThat(tree.path("tree").path("키😀").get(0).stringValue()).isEqualTo("😀");
        assertThat(tree.path("tree").path("키😀").get(1).path("x").stringValue()).isEqualTo("🎉");
    }

    /**
     * 서로게이트를 UTF-8 바이트로 직접 넣은 본문(CESU-8 식 {@code ED A0 80} — 올바른 UTF-8 이 아니다)은 Jackson 의 UTF-8 해석기가 먼저 거부한다 —
     * 본문을 해석할 수 없는 400 {@code MALFORMED_REQUEST}(값이 조용히 바뀌는 경로가 아니다).
     */
    @Test
    @WithMockUser
    void surrogateBytesWrittenStraightIntoUtf8AreNotUtf8() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.writeBytes("{\"text\":\"a".getBytes(StandardCharsets.UTF_8));
        bytes.writeBytes(new byte[] {(byte) 0xED, (byte) 0xA0, (byte) 0x80});
        bytes.writeBytes("b\"}".getBytes(StandardCharsets.UTF_8));
        MvcResult result = send(SCALARS, bytes.toByteArray());
        assertThat(result.getResponse().getStatus()).as(body(result)).isEqualTo(400);
        assertThat((String) JsonPath.read(body(result), "$.code")).isEqualTo("MALFORMED_REQUEST");
    }

    private MvcResult send(String path, byte[] json) throws Exception {
        return mockMvc.perform(post(path).with(validToken()).contentType(MediaType.APPLICATION_JSON).content(json))
                .andReturn();
    }

    private static String body(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
