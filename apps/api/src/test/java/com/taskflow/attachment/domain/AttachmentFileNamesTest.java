package com.taskflow.attachment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.text.Normalizer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 파일명 정규화 ①~⑤ (계약 {@code uploadTaskAttachment}, D-048 A-20·D-049·D-050, 테스트 전략 U-06·U-07·U-18). */
class AttachmentFileNamesTest {

    @Test
    void decomposedHangulBecomesNfc() {
        String decomposed = Normalizer.normalize("한글.pdf", Normalizer.Form.NFD);
        assertThat(decomposed).isNotEqualTo("한글.pdf");

        assertThat(AttachmentFileNames.normalize(decomposed)).isEqualTo("한글.pdf");
    }

    @Test
    void pathSeparatorCharactersAreRemovedNotInterpretedAsPaths() {
        // 마지막 경로 요소만 남기는 것이 아니라 구분자 문자만 지운다(U-18, AC-233(d))
        assertThat(AttachmentFileNames.normalize("../../etc/passwd")).isEqualTo("....etcpasswd");
        assertThat(AttachmentFileNames.normalize("..\\..\\notes.txt")).isEqualTo("....notes.txt");
        assertThat(AttachmentFileNames.normalize("C:\\Users\\me\\report.pdf")).isEqualTo("C:Usersmereport.pdf");
        assertThat(AttachmentFileNames.normalize("/abs/path.png")).isEqualTo("abspath.png");
    }

    @Test
    void controlCharactersIncludingCrLfAndC1AreRemoved() {
        assertThat(AttachmentFileNames.normalize("a\u0000b.png")).isEqualTo("ab.png");
        assertThat(AttachmentFileNames.normalize("a\r\nSet-Cookie: x=y.png")).isEqualTo("aSet-Cookie: x=y.png");
        assertThat(AttachmentFileNames.normalize("tab\there.txt")).isEqualTo("tabhere.txt");
        assertThat(AttachmentFileNames.normalize("del\u007F.txt")).isEqualTo("del.txt");
        assertThat(AttachmentFileNames.normalize("c1\u0085\u009F.txt")).isEqualTo("c1.txt");
        assertThat(AttachmentFileNames.normalize("a.png%00.html")).as("퍼센트 표기는 문자 그대로(디코드하지 않는다)")
                .isEqualTo("a.png%00.html");
    }

    @Test
    void formatCharactersAreRemovedSoRtloCannotDisguiseTheExtension() {
        // "report" + RTLO + "fdp.exe" 는 화면에 reportexe.pdf 처럼 보이지만 확장자는 exe 다(D-050) — testing-strategy U-06 의
        // "U+202E 는 지우지 않는다" 는 계약·D-050(서식 문자 Cf 제거)과 어긋나 계약을 따른다.
        String disguised = "report\u202Efdp.exe";
        String normalized = AttachmentFileNames.normalize(disguised);

        assertThat(normalized).isEqualTo("reportfdp.exe");
        assertThat(AttachmentFileNames.extension(normalized)).isEqualTo("exe");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u202A", "\u202B", "\u202C", "\u202D", "\u202E", "\u2066", "\u2067", "\u2068", "\u2069",
        "\u200B", "\u200C", "\u200D", "\u2060", "\uFEFF", "\u00AD", "\u061C", "\u200E", "\u200F", "\uDB40\uDC41"})
    void everyFormatCharacterIsRemoved(String format) {
        assertThat(Character.getType(format.codePointAt(0))).isEqualTo((int) Character.FORMAT);

        assertThat(AttachmentFileNames.normalize("in" + format + "voice.pdf")).isEqualTo("invoice.pdf");
    }

    @Test
    void unpairedSurrogatesAreRemoved() {
        assertThat(AttachmentFileNames.normalize("a\uD800b.txt")).isEqualTo("ab.txt");
        assertThat(AttachmentFileNames.normalize("a\uDC00b.txt")).isEqualTo("ab.txt");
        assertThat(AttachmentFileNames.normalize("😀.txt")).as("짝이 맞으면 그대로").isEqualTo("😀.txt");
    }

    @Test
    void leadingAndTrailingUnicodeWhitespaceIsStripped() {
        assertThat(AttachmentFileNames.normalize("  report.pdf  ")).isEqualTo("report.pdf");
        assertThat(AttachmentFileNames.normalize("\u3000\u00A0report.pdf\u202F")).isEqualTo("report.pdf");
        assertThat(AttachmentFileNames.normalize(" \u202E report.pdf")).as("서식 문자를 지운 뒤 공백을 지운다")
                .isEqualTo("report.pdf");
        assertThat(AttachmentFileNames.normalize("a b.txt")).as("가운데 공백은 남는다").isEqualTo("a b.txt");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "///", "\\\\", "\u0007", "\u202E\u200B", "\u3000", "/ \u0000 \\"})
    void namesThatBecomeEmptyAreReportedAsEmpty(String submitted) {
        assertThat(AttachmentFileNames.normalize(submitted)).isEmpty();
    }

    @Test
    void nullNameIsEmpty() {
        assertThat(AttachmentFileNames.normalize(null)).isEmpty();
    }

    // ── ⑤ 255 코드 포인트 ─────────────────────────────────────────────────────────────

    @Test
    void longNameIsTruncatedToTwoHundredFiftyFiveCodePointsKeepingTheExtension() {
        String normalized = AttachmentFileNames.normalize("a".repeat(300) + ".pdf");

        assertThat(normalized).isEqualTo("a".repeat(251) + ".pdf");
        assertThat(normalized.codePointCount(0, normalized.length())).isEqualTo(255);
    }

    @Test
    void truncationCountsCodePointsNotUtf16Units() {
        String normalized = AttachmentFileNames.normalize("😀".repeat(300) + ".pdf");

        assertThat(normalized.codePointCount(0, normalized.length())).isEqualTo(255);
        assertThat(normalized).isEqualTo("😀".repeat(251) + ".pdf");
        assertThat(normalized.length()).as("서로게이트 쌍을 가르지 않는다").isEqualTo(251 * 2 + 4);
    }

    @Test
    void exactlyTwoHundredFiftyFiveIsKeptAsIs() {
        String name = "가".repeat(251) + ".pdf";
        assertThat(AttachmentFileNames.normalize(name)).isEqualTo(name);
    }

    @Test
    void leadingDotIsNotAnExtensionSoTheNameIsCutFromTheStart() {
        String normalized = AttachmentFileNames.normalize("." + "a".repeat(300));

        assertThat(normalized).isEqualTo("." + "a".repeat(254));
    }

    @Test
    void extensionLongerThanTheLimitIsCutFromTheStart() {
        String normalized = AttachmentFileNames.normalize("x." + "b".repeat(300));

        assertThat(normalized).isEqualTo("x." + "b".repeat(253));
    }

    @Test
    void extensionThatFillsTheWholeLimitLeavesNoBaseName() {
        String extension = "." + "b".repeat(254);
        String normalized = AttachmentFileNames.normalize("a".repeat(10) + extension);

        assertThat(normalized).isEqualTo(extension);
    }

    // ── 확장자 ────────────────────────────────────────────────────────────────────

    @ParameterizedTest
    @CsvSource(value = {"A.PNG|png", "photo.JpEg|jpeg", "archive.tar.gz|gz", "invoice.pdf.exe|exe", ".bashrc|''",
        "noext|''", "trailing.|''", "a..b|b", "가.TXT|txt"}, delimiter = '|')
    void extensionIsAfterTheLastDotLowercasedAndNeverTheLeadingDot(String name, String expected) {
        assertThat(AttachmentFileNames.extension(name)).isEqualTo(expected);
    }
}
