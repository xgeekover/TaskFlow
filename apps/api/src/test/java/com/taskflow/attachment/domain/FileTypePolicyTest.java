package com.taskflow.attachment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 형식 이중 검사 ①~③ (D-025·D-050, 계약 {@code uploadTaskAttachment}·README §17.4-20, 테스트 전략 U-01~U-04). */
class FileTypePolicyTest {

    private final FileTypePolicy policy = new FileTypePolicy(List.of());

    @ParameterizedTest
    @CsvSource({
        "PNG, photo.png, image/png",
        "PNG, PHOTO.PNG, image/png",
        "JPEG, photo.jpg, image/jpeg",
        "JPEG, photo.JPEG, image/jpeg",
        "GIF, anim.gif, image/gif",
        "WEBP, pic.webp, image/webp",
        "PDF, 보고서.pdf, application/pdf",
        "DOCX, doc.docx, application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "XLSX, sheet.xlsx, application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "PPTX, deck.pptx, application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "ZIP, bundle.zip, application/zip",
        "TEXT, notes.txt, text/plain",
        "TEXT, data.csv, text/csv",
        "TEXT, DATA.CSV, text/csv",
        "PNG, photo.exe.png, image/png"
    })
    void allowedCombinationsYieldTheStoredContentType(FileKind detected, String fileName, String contentType) {
        assertThat(policy.contentTypeOf(detected, fileName)).contains(contentType);
    }

    @ParameterizedTest
    @CsvSource({
        "TEXT, photo.png",          // U-01 확장자 위조 — HTML 바이트(텍스트)를 .png 로
        "PDF, photo.png",           // U-02 의 다른 쪽 — 바이트가 PDF 면 .png 로 올릴 수 없다
        "PNG, photo.jpg",
        "JPEG, photo.png",
        "PNG, photo",               // 확장자 없음
        "PNG, photo.",              // 마지막 점 뒤가 비었다
        "PNG, .png",                // 맨 앞 점은 확장자가 아니다
        "ZIP, tool.jar",            // ZIP 바이트라도 .zip 만
        "ZIP, app.apk",
        "ZIP, doc.docx",            // OOXML 위장 ZIP — 판별은 ZIP
        "DOCX, doc.zip",            // 판별은 DOCX 인데 .zip
        "XLSX, doc.docx",
        "TEXT, page.html",          // 텍스트 바이트라도 거부 목록 확장자
        "TEXT, image.svg",          // U-03 SVG
        "TEXT, script.js",          // U-04 스크립트
        "TEXT, run.sh",
        "TEXT, readme.md",          // 허용 대응 표 밖
        "PDF, invoice.pdf.exe",     // 이중 확장자 — 확장자는 exe
        "PDF, reportfdp.exe"        // RTLO 를 지운 뒤의 이름(정규화가 먼저 — AttachmentFileNames)
    })
    void anyViolationOfTheDoubleCheckIsRejected(FileKind detected, String fileName) {
        assertThat(policy.contentTypeOf(detected, fileName)).isEmpty();
    }

    @Test
    void bytesOutsideTheAllowListAreRejectedWhateverTheName() {
        assertThat(policy.contentTypeOf(null, "photo.png")).isEmpty();
        assertThat(policy.contentTypeOf(null, "notes.txt")).isEmpty();
    }

    @Test
    void contractMinimumDenyListAlwaysApplies() {
        assertThat(policy.deniedExtensions()).containsAll(FileTypePolicy.MINIMUM_DENIED_EXTENSIONS)
                .contains("exe", "msi", "bat", "cmd", "com", "scr", "ps1", "sh", "js", "mjs", "jar", "apk", "app", "dmg",
                        "pkg", "vbs", "wsf", "html", "htm", "xhtml", "svg");
    }

    @Test
    void configuredDenyListIsAddedAndNormalised() {
        FileTypePolicy configured = new FileTypePolicy(List.of(" .HTA ", "XML", ""));

        assertThat(configured.deniedExtensions()).contains("hta", "xml").containsAll(FileTypePolicy.MINIMUM_DENIED_EXTENSIONS);
    }

    /**
     * ② 거부 목록은 ③ 대응 표와 따로 검사된다 — 지금 대응 표의 확장자는 거부 목록에 없으므로, 대응 표에 있는 확장자를 거부 목록에 넣어
     * ② 만으로 막히는지 본다(가드 깨뜨려 보기 대상 — ② 검사를 빼면 이 테스트가 빨갛다).
     */
    @Test
    void denyListIsCheckedIndependentlyOfTheExtensionMatch() {
        FileTypePolicy denyingText = new FileTypePolicy(List.of("txt"));

        assertThat(denyingText.contentTypeOf(FileKind.TEXT, "notes.txt")).isEmpty();
        assertThat(denyingText.contentTypeOf(FileKind.TEXT, "data.csv")).contains("text/csv");
    }
}
