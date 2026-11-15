package com.taskflow.collaboration.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

/**
 * 대댓글 바이트 응답 상한의 비용(D-106 — 요구사항 F4 의 문자 목록): JSON 문자열 이스케이프 뒤의 UTF-8 길이, 따옴표 제외. 기대값은 앱의 매퍼가
 * 쓰는 길이다 — 그것과 같다는 것은 실제 매퍼·실제 HTTP 응답으로 {@code CommentReplyPreviewBudgetHttpSecurityTest} 가 본다(같은 문자 목록).
 */
class JsonStringBytesTest {

    /** 요구사항 F4 의 문자 목록 → 한 글자의 바이트(앱의 매퍼 기준). */
    static Map<String, Integer> f4Characters() {
        Map<String, Integer> characters = new LinkedHashMap<>();
        characters.put("\u0001", 6);
        characters.put("\n", 2);
        characters.put("\t", 2);
        characters.put("\u007f", 1);
        characters.put("\"", 2);
        characters.put("\\", 2);
        characters.put("/", 1);
        characters.put("a", 1);
        characters.put("Z", 1);
        characters.put("한", 3);
        characters.put("😀", 4);
        characters.put(" ", 3);
        return characters;
    }

    @Test
    void eachCharacterOfTheRequirementCostsWhatTheMapperWrites() {
        SoftAssertions softly = new SoftAssertions();
        f4Characters().forEach((text, bytes) -> {
            softly.assertThat(JsonStringBytes.of(text)).as("U+%04X", text.codePointAt(0)).isEqualTo((long) bytes);
            softly.assertThat(JsonStringBytes.of(text.repeat(10_000))).as("U+%04X × 10,000", text.codePointAt(0))
                    .isEqualTo(bytes * 10_000L);
        });
        softly.assertAll();
    }

    @Test
    void shortEscapesControlCharactersAndTwoByteCharacters() {
        SoftAssertions softly = new SoftAssertions();
        for (char c : new char[] {'\b', '\f', '\r'}) {
            softly.assertThat(JsonStringBytes.of(String.valueOf(c))).as("short escape U+%04X", (int) c).isEqualTo(2);
        }
        for (char c : new char[] {'\u0000', '\u000b', '\u001f'}) {
            softly.assertThat(JsonStringBytes.of(String.valueOf(c))).as("\\u00XX U+%04X", (int) c).isEqualTo(6);
        }
        softly.assertThat(JsonStringBytes.of(" ")).as("U+0020 — 이스케이프 아님").isEqualTo(1);
        softly.assertThat(JsonStringBytes.of("é")).as("U+00E9").isEqualTo(2);
        softly.assertThat(JsonStringBytes.of("߿")).as("U+07FF").isEqualTo(2);
        softly.assertThat(JsonStringBytes.of("ࠀ")).as("U+0800").isEqualTo(3);
        softly.assertThat(JsonStringBytes.of("￿")).as("U+FFFF").isEqualTo(3);
        softly.assertAll();
    }

    @Test
    void textWithoutEscapesCostsItsUtf8LengthAndNullCostsNothing() {
        String text = "가나다 abc 😀 / 끝";
        assertThat(JsonStringBytes.of(text)).isEqualTo(text.getBytes(StandardCharsets.UTF_8).length);
        assertThat(JsonStringBytes.of(null)).as("삭제된 댓글의 본문(null)").isZero();
        assertThat(JsonStringBytes.of("")).isZero();
    }

    /** 짝 없는 서로게이트는 저장된 본문에 없다(입력 계층이 거부한다) — 셀 때는 백슬래시-u 이스케이프 6바이트의 상한으로 센다. */
    @Test
    void unpairedSurrogatesAreCountedAsSixByteEscapes() {
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(JsonStringBytes.of("\ud83d")).as("high 끝").isEqualTo(6);
        softly.assertThat(JsonStringBytes.of("\ude00")).as("low 만").isEqualTo(6);
        softly.assertThat(JsonStringBytes.of("\ud83da")).as("high + ASCII").isEqualTo(7);
        softly.assertThat(JsonStringBytes.of("\ude00\ud83d")).as("거꾸로 된 쌍").isEqualTo(12);
        softly.assertThat(JsonStringBytes.of("😀\ud83d")).as("쌍 + high").isEqualTo(10);
        softly.assertAll();
    }
}
