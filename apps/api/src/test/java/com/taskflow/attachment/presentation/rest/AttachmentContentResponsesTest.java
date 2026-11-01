package com.taskflow.attachment.presentation.rest;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** {@code Content-Disposition}(RFC 6266/5987)·{@code Content-Type} 만들기 (ADR-008 §3.5, 테스트 전략 U-07·U-12). */
class AttachmentContentResponsesTest {

    @Test
    void koreanNameIsPercentEncodedAsUtf8() {
        assertThat(AttachmentContentResponses.contentDisposition("attachment", "보고서 최종.pdf"))
                .isEqualTo("attachment; filename*=UTF-8''%EB%B3%B4%EA%B3%A0%EC%84%9C%20%EC%B5%9C%EC%A2%85.pdf");
    }

    @Test
    void headerBreakingCharactersAreEncodedSoTheHeaderCannotBeSplit() {
        // 정규화가 CR·LF 를 이미 지우지만(U-07) 인코딩도 따옴표·세미콜론·공백·제어 문자를 그대로 두지 않는다
        String value = AttachmentContentResponses.encodeRfc5987("a\"b;c d\r\nSet-Cookie: x=y.png");

        assertThat(value).doesNotContain("\"", ";", " ", "\r", "\n", "=").isEqualTo(
                "a%22b%3Bc%20d%0D%0ASet-Cookie%3A%20x%3Dy.png");
        assertThat(URLDecoder.decode(value, StandardCharsets.UTF_8)).isEqualTo("a\"b;c d\r\nSet-Cookie: x=y.png");
    }

    @Test
    void attrCharsStayAsTheyAre() {
        assertThat(AttachmentContentResponses.encodeRfc5987("AZaz09!#$&+-.^_`|~"))
                .isEqualTo("AZaz09!#$&+-.^_`|~");
        assertThat(AttachmentContentResponses.encodeRfc5987("%")).isEqualTo("%25");
        assertThat(AttachmentContentResponses.encodeRfc5987("😀")).isEqualTo("%F0%9F%98%80");
    }

    @Test
    void textGetsUtf8CharsetAndOtherTypesStayAsStored() {
        assertThat(AttachmentContentResponses.mediaType("text/plain").toString()).isEqualTo("text/plain;charset=UTF-8");
        assertThat(AttachmentContentResponses.mediaType("text/csv").getCharset()).isEqualTo(StandardCharsets.UTF_8);
        assertThat(AttachmentContentResponses.mediaType("image/png")).isEqualTo(MediaType.IMAGE_PNG);
        assertThat(AttachmentContentResponses.mediaType("application/pdf").getParameters()).isEmpty();
    }
}
