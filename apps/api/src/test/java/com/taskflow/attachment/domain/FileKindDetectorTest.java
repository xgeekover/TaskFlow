package com.taskflow.attachment.domain;

import static com.taskflow.support.api.AttachmentApi.Samples.ascii;
import static com.taskflow.support.api.AttachmentApi.Samples.concat;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.api.AttachmentApi.Samples;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** 바이트 기반 형식 판별 — 자체 시그니처 판별기(D-073, ADR-008 §3.4 표). 클라이언트 값은 보지 않는다. */
class FileKindDetectorTest {

    @Test
    void rasterImageSignatures() throws IOException {
        assertThat(detect(Samples.png())).contains(FileKind.PNG);
        assertThat(detect(Samples.jpeg())).contains(FileKind.JPEG);
        assertThat(detect(Samples.gif())).contains(FileKind.GIF);
        assertThat(detect(concat(ascii("GIF87a"), new byte[] {1, 0, 1, 0}))).contains(FileKind.GIF);
        assertThat(detect(Samples.webp())).contains(FileKind.WEBP);
    }

    @Test
    void riffThatIsNotWebpIsNotAnImage() throws IOException {
        byte[] wave = concat(ascii("RIFF"), new byte[] {0x24, 0, 0, 0}, ascii("WAVEfmt "), new byte[] {16, 0, 0, 0});
        assertThat(detect(wave)).isEmpty();
    }

    @Test
    void pdfSignature() throws IOException {
        assertThat(detect(Samples.pdf())).contains(FileKind.PDF);
        assertThat(detect(ascii("% PDF-1.4"))).as("시그니처가 아니면 텍스트일 뿐").contains(FileKind.TEXT);
    }

    @Test
    void polyglotIsJudgedByItsLeadingSignature() throws IOException {
        // U-05: GIF + JS — GIF 로 판별된다(브라우저 보호는 nosniff·CSP sandbox·attachment 가 맡는다)
        byte[] gifJs = concat(Samples.gif(), ascii("*/=1;alert(document.domain)//"));
        assertThat(detect(gifJs)).contains(FileKind.GIF);
    }

    // ── ZIP · OOXML ──────────────────────────────────────────────────────────────

    @Test
    void ooxmlIsRecognisedFromTheCentralDirectoryListing() throws IOException {
        assertThat(detect(Samples.docx())).contains(FileKind.DOCX);
        assertThat(detect(Samples.xlsx())).contains(FileKind.XLSX);
        assertThat(detect(Samples.pptx())).contains(FileKind.PPTX);
    }

    @Test
    void zipThatIsNotOoxmlIsPlainZip() throws IOException {
        assertThat(detect(Samples.zip())).contains(FileKind.ZIP);
        assertThat(detect(Samples.zipOf(Map.of("[Content_Types].xml", "<Types/>", "docs/readme.txt", "x"))))
                .as("[Content_Types].xml 만 있고 word/·xl/·ppt/ 가 없다").contains(FileKind.ZIP);
        assertThat(detect(Samples.zipOf(Map.of("word/document.xml", "<w/>"))))
                .as("word/ 는 있지만 [Content_Types].xml 이 없다").contains(FileKind.ZIP);
        assertThat(detect(Samples.zipOf(Map.of("[Content_Types].xml", "<Types/>", "word/document.xml", "<w/>",
                "xl/workbook.xml", "<x/>")))).as("둘 이상이 섞이면 정할 수 없다 — ZIP").contains(FileKind.ZIP);
        assertThat(detect(Samples.zipOf(Map.of("[content_types].xml", "<Types/>", "word/document.xml", "<w/>"))))
                .as("이름은 정확히 비교한다").contains(FileKind.ZIP);
    }

    @Test
    void jarAndApkBytesAreJustZip() throws IOException {
        byte[] jar = Samples.zipOf(Map.of("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n", "a/Main.class", "x"));
        assertThat(detect(jar)).contains(FileKind.ZIP);
    }

    @Test
    void ooxmlWithAnArchiveCommentIsStillFound() throws IOException {
        byte[] docx = Samples.docx();
        byte[] comment = "trailing archive comment".getBytes(StandardCharsets.US_ASCII);
        byte[] withComment = Arrays.copyOf(docx, docx.length + comment.length);
        int eocd = docx.length - 22;
        withComment[eocd + 20] = (byte) comment.length; // comment length
        System.arraycopy(comment, 0, withComment, docx.length, comment.length);

        assertThat(detect(withComment)).contains(FileKind.DOCX);
    }

    @Test
    void zip64EndOfCentralDirectoryIsFollowed() throws IOException {
        assertThat(detect(asZip64(Samples.xlsx()))).contains(FileKind.XLSX);
    }

    @Test
    void brokenOrTruncatedZipIsStillZipButNeverOoxml() throws IOException {
        byte[] docx = Samples.docx();
        assertThat(detect(Arrays.copyOf(docx, 40))).as("끝(중앙 디렉터리)이 잘렸다").contains(FileKind.ZIP);

        byte[] corrupted = docx.clone();
        ByteBuffer.wrap(corrupted, docx.length - 22 + 16, 4).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(Integer.MAX_VALUE); // 중앙 디렉터리 위치가 파일 밖
        assertThat(detect(corrupted)).contains(FileKind.ZIP);

        byte[] zip64WithoutLocator = asZip64(Samples.docx());
        int locator = zip64WithoutLocator.length - 22 - 20;
        zip64WithoutLocator[locator] = 0; // ZIP64 locator 시그니처를 깨뜨린다
        assertThat(detect(zip64WithoutLocator)).contains(FileKind.ZIP);
    }

    // ── 텍스트 ────────────────────────────────────────────────────────────────────

    @Test
    void validUtf8WithoutNulIsText() throws IOException {
        assertThat(detect(ascii("plain ascii\n"))).contains(FileKind.TEXT);
        assertThat(detect("이름,점수\n홍길동,90\n".getBytes(StandardCharsets.UTF_8))).contains(FileKind.TEXT);
        assertThat(detect(concat(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, ascii("bom")))).contains(FileKind.TEXT);
        assertThat(detect("😀 4바이트".getBytes(StandardCharsets.UTF_8))).contains(FileKind.TEXT);
        assertThat(detect(ascii("<svg onload=alert(1)>")))
                .as("SVG·HTML 은 텍스트로 판별된다 — 확장자 검사가 거부한다(이중 검사)").contains(FileKind.TEXT);
        assertThat(detect(ascii("#!/bin/sh\nrm -rf /\n"))).contains(FileKind.TEXT);
    }

    @Test
    void textSpanningTheReadWindowKeepsMultiByteState() throws IOException {
        byte[] head = new byte[64 * 1024 - 1];
        Arrays.fill(head, (byte) 'a');
        byte[] text = concat(head, "가나다".getBytes(StandardCharsets.UTF_8)); // 첫 한글 3바이트가 창 경계를 걸친다
        assertThat(detect(text)).contains(FileKind.TEXT);

        byte[] broken = concat(head, new byte[] {(byte) 0xEA, (byte) 0xB0}, ascii("x"));
        assertThat(detect(broken)).as("경계를 걸친 끊긴 시퀀스").isEmpty();
    }

    @Test
    void invalidUtf8IsNotText() throws IOException {
        assertThat(detect(new byte[] {'a', (byte) 0x80})).as("짝 없는 연속 바이트").isEmpty();
        assertThat(detect(new byte[] {(byte) 0xC0, (byte) 0xAF})).as("초과 길이 부호화").isEmpty();
        assertThat(detect(new byte[] {(byte) 0xE0, (byte) 0x80, (byte) 0xAF})).as("초과 길이 3바이트").isEmpty();
        assertThat(detect(new byte[] {(byte) 0xED, (byte) 0xA0, (byte) 0x80})).as("서로게이트").isEmpty();
        assertThat(detect(new byte[] {(byte) 0xF4, (byte) 0x90, (byte) 0x80, (byte) 0x80})).as("U+10FFFF 초과").isEmpty();
        assertThat(detect(new byte[] {(byte) 0xF5, (byte) 0x80, (byte) 0x80, (byte) 0x80})).isEmpty();
        assertThat(detect(new byte[] {'a', (byte) 0xE2, (byte) 0x82})).as("끝에서 끊김").isEmpty();
        assertThat(detect("가".getBytes(java.nio.charset.Charset.forName("EUC-KR")))).as("UTF-8 이 아닌 한글").isEmpty();
    }

    @Test
    void nulByteDisqualifiesText() throws IOException {
        assertThat(detect(ascii("abc\0def"))).isEmpty();
    }

    @Test
    void executablesAndUnknownBinariesAreNotAllowed() throws IOException {
        assertThat(detect(concat(ascii("MZ"), new byte[] {(byte) 0x90, 0, 3, 0, 0, 0}))).as("PE").isEmpty();
        assertThat(detect(concat(new byte[] {0x7F}, ascii("ELF"), new byte[] {2, 1, 1, 0}))).as("ELF").isEmpty();
        assertThat(detect(new byte[] {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 0, 0})).as("class").isEmpty();
    }

    private static Optional<FileKind> detect(byte[] bytes) throws IOException {
        return FileKindDetector.detect(ByteSource.of(bytes));
    }

    /** 보통 ZIP 의 EOCD 를 ZIP64 EOCD + locator + 표시값(0xFFFF·0xFFFFFFFF) EOCD 로 바꾼다. */
    private static byte[] asZip64(byte[] zip) {
        ByteBuffer original = ByteBuffer.wrap(zip).order(ByteOrder.LITTLE_ENDIAN);
        int eocd = zip.length - 22;
        int entries = original.getShort(eocd + 10) & 0xFFFF;
        long directorySize = original.getInt(eocd + 12) & 0xFFFFFFFFL;
        long directoryOffset = original.getInt(eocd + 16) & 0xFFFFFFFFL;
        ByteBuffer out = ByteBuffer.allocate(eocd + 56 + 20 + 22).order(ByteOrder.LITTLE_ENDIAN);
        out.put(zip, 0, eocd);
        long zip64Position = out.position();
        out.putInt(0x06064b50).putLong(44).putShort((short) 45).putShort((short) 45).putInt(0).putInt(0)
                .putLong(entries).putLong(entries).putLong(directorySize).putLong(directoryOffset);
        out.putInt(0x07064b50).putInt(0).putLong(zip64Position).putInt(1);
        out.putInt(0x06054b50).putShort((short) 0).putShort((short) 0).putShort((short) 0xFFFF)
                .putShort((short) 0xFFFF).putInt(0xFFFFFFFF).putInt(0xFFFFFFFF).putShort((short) 0);
        return out.array();
    }
}
