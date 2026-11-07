package com.taskflow.shared.presentation.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.apache.tomcat.util.buf.MessageBytes;
import org.apache.tomcat.util.http.Parameters;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 쿼리 문자열 판정({@link QueryStrings} — D-086 P7-S-01)이 Tomcat 11 의 쿼리 해석과 <b>같은 판정</b>을 내린다: 대표 사례와, 같은 입력을 실제
 * Tomcat {@code Parameters}(테스트 클래스패스의 tomcat-embed-core — 운영 코드는 Tomcat 에 컴파일 의존하지 않는다)에 넣은 결과를 비교하는
 * 차분 시험(고정 시드). 컨테이너가 거부할 쿼리를 받아들이면 필터를 지나 500 이 되고, 컨테이너가 받을 쿼리를 거부하면 멀쩡한 요청이 400 이 된다.
 */
class QueryStringsTest {

    @ParameterizedTest(name = "받는다: {0}")
    @ValueSource(strings = {"", "a", "a=", "a=1", "a=1&b=2", "a=1&&b=2", "&", "&&", "a&", "&a", "a==b", "a=b=c",
        "q=%ED%95%9C%EA%B8%80", "q=%F0%9F%98%80", "%F0%9F%98%80=1", "q=a+b", "q=%2B20", "q=%25", "q=%2F%5C", "q=%00",
        "q=%0A%0D", "q=%7F", "q=%C2%80", "q=%EF%BF%BF", "q=%F4%8F%BF%BF", "q=%e2%82%ac", "a%20b=c", "sort=title,desc",
        "x=%41%42", "+=1", "a=%20"})
    void acceptsWhatTheContainerDecodes(String query) {
        assertThat(QueryStrings.isDecodable(query)).as(query).isTrue();
        assertThat(tomcatDecodes(query)).as("Tomcat 도 받는다: %s", query).isTrue();
    }

    @ParameterizedTest(name = "거부: {0}")
    @ValueSource(strings = {"sort=%ED%A0%80", "x=%ED%B0%80", "x=%FF", "x=%C0%AF", "x=%E0%80%AF", "x=%C1%BF", "x=%E2%82",
        "x=%E2", "x=%F4%90%80%80", "x=%F5%80%80%80", "x=%80", "x=%D8%00", "%ED%A0%80=1", "%FF", "a=1&b=%FF", "x=%",
        "x=%E", "x=%ZZ", "x=%u0041", "x=%G0", "x=%0G", "x=a%", "%=1", "=1", "=", "a=1&=2", "&=x", "x=%E2%82%ACok%FF"})
    void rejectsWhatTheContainerRejects(String query) {
        assertThat(QueryStrings.isDecodable(query)).as(query).isFalse();
        assertThat(tomcatDecodes(query)).as("Tomcat 도 거부한다: %s", query).isFalse();
    }

    @Test
    void noQueryIsDecodable() {
        assertThat(QueryStrings.isDecodable(null)).isTrue();
        assertThat(QueryStrings.isDecodable("")).isTrue();
    }

    /** ASCII 밖 문자(실제 Tomcat 의 원래 쿼리에는 없다 — MockMvc 등)는 그 문자의 UTF-8 로 판정한다. */
    @Test
    void nonAsciiCharactersAreJudgedAsTheirUtf8() {
        assertThat(QueryStrings.isDecodable("q=한글")).isTrue();
        assertThat(QueryStrings.isDecodable("q=😀")).isTrue();
    }

    /**
     * 차분 시험 — 퍼센트 인코딩의 경계(16진 아님·끊김·과다 길이·서로게이트·U+10FFFF 초과)와 구분자({@code & = +})를 섞은 무작위 쿼리
     * {@value #FUZZ_CASES}개(고정 시드)에서 판정이 Tomcat 과 하나도 다르지 않다. 받는 쪽·거부하는 쪽이 모두 충분히 나오는지도 본다(시험이
     * 한쪽으로 쏠리면 둔해진다).
     */
    @Test
    void agreesWithTomcatOnRandomQueries() {
        Random random = new Random(20261107L);
        // 온전한 조각(구분자·글자·올바른 1~4바이트 UTF-8)과 깨진 조각(바이트 하나·16진 아님·끊김) — 깨진 조각끼리 이어져 올바른 수열이 되기도 한다
        String[] whole = {"a", "b", "x", "7", "f", "F", "=", "=", "&", "&", "+", "%20", "%41", "%25", "%3D", "%26", "%00",
            "%0A", "%7F", "%C2%80", "%E2%82%AC", "%ED%95%9C", "%EF%BF%BF", "%F0%9F%98%80", "%F4%8F%BF%BF"};
        String[] broken = {"%", "%2", "%ZZ", "%u", "%E", "%ED", "%A0", "%80", "%B0", "%BF", "%C0", "%C1", "%C2", "%AF",
            "%E0", "%E2", "%82", "%AC", "%F0", "%F4", "%F5", "%8F", "%90", "%9F", "%98", "%FF"};
        List<String> disagreements = new ArrayList<>();
        int accepted = 0;
        for (int i = 0; i < FUZZ_CASES; i++) {
            StringBuilder query = new StringBuilder();
            int length = 1 + random.nextInt(10);
            for (int j = 0; j < length; j++) {
                String[] pieces = random.nextInt(10) < 9 ? whole : broken;
                query.append(pieces[random.nextInt(pieces.length)]);
            }
            String candidate = query.toString();
            boolean ours = QueryStrings.isDecodable(candidate);
            if (ours != tomcatDecodes(candidate)) {
                disagreements.add(candidate + " → ours=" + ours);
            }
            accepted += ours ? 1 : 0;
        }
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(disagreements).as("Tomcat 과 판정이 다른 쿼리").isEmpty();
        softly.assertThat(accepted).as("받은 쿼리 수(쏠림 없음)").isBetween(FUZZ_CASES / 10, FUZZ_CASES * 9 / 10);
        softly.assertAll();
    }

    private static final int FUZZ_CASES = 20_000;

    /** 실제 Tomcat 의 쿼리 해석(UTF-8 — 커넥터 기본·{@code server.tomcat.uri-encoding} 기본, 파라미터 수 상한 없음). */
    private static boolean tomcatDecodes(String query) {
        Parameters parameters = new Parameters();
        parameters.setLimit(-1);
        parameters.setQueryStringCharset(StandardCharsets.UTF_8);
        MessageBytes raw = MessageBytes.newInstance();
        byte[] bytes = query.getBytes(StandardCharsets.UTF_8);
        raw.setBytes(bytes, 0, bytes.length);
        parameters.setQuery(raw);
        try {
            parameters.handleQueryParameters();
            return true;
        } catch (IllegalStateException invalid) { // InvalidParameterException
            return false;
        }
    }
}
