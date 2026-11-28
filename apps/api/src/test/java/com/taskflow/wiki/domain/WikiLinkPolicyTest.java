package com.taskflow.wiki.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.shared.domain.FieldErrorCode;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 링크 href·이미지 src 규칙 (ADR-013 §3.7, AC-363 — 카드 W6). 서버와 클라이언트(W10 {@code url-policy.ts})가 같은 벡터를 쓴다. 가드 깨뜨려 보기는
 * current-status 의 W6 항목에 기록한다.
 */
class WikiLinkPolicyTest {

    private static final String FILE_ID = "0192a3b4-c5d6-7e8f-9a0b-1c2d3e4f5a6b";
    private static final String DOWNLOAD = "/api/v1/wiki/files/" + FILE_ID + "/download";
    private static final String PREVIEW = "/api/v1/wiki/files/" + FILE_ID + "/preview";

    @ParameterizedTest
    @Tag("AC-363")
    @ValueSource(strings = {"https://example.com", "http://example.com/a/b?q=1#x", "HTTPS://Example.com/Path",
            "mailto:someone@example.com", "/", "/api/v1/tasks/abc", "/wiki/a%20b", "https://ko.wikipedia.org/wiki/한국",
            "https://example.com/%252e%252e/x", "/api/v1/wiki/files", "https://example.com/api/v1/wiki/filesX/1",
            "/wiki/a;b", "/a//b", "https://example.com/a;v=1/b"})
    void acceptsAllowedHrefs(String href) {
        WikiValueCheck check = WikiLinkPolicy.checkHref(href);
        assertThat(check.accepted()).as(href).isTrue();
        assertThat(check.fileId()).isNull();
    }

    @ParameterizedTest
    @Tag("AC-363")
    @ValueSource(strings = {"javascript:alert(1)", " JaVaScRiPt:x", "JAVASCRIPT:alert(1)", "java\tscript:x", "java\nscript:x",
            "\u0000javascript:x", "javascript\u0001:x", "data:text/html,x", "DATA:text/html;base64,PHNjcmlwdD4=", "vbscript:x",
            "file:///etc/passwd", "ftp://example.com", "//evil.example", "/\\evil", "\\\\evil", "https:\\\\evil",
            "https://evil.example\\@good", "https:evil.example", "https:/evil.example", "https://", "https:///x",
            "relative/path", "#anchor", "?q=1", "mailto:", "https://exa mple.com", "https://example.com ",
            "https://​example.com", "‮javascript:x", "https://example.com/ ", "\u007fjavascript:x",
            "\u0085https://example.com"})
    void rejectsDangerousOrMalformedHrefs(String href) {
        assertThat(WikiLinkPolicy.checkHref(href).violation()).as(href).isEqualTo(FieldErrorCode.INVALID_VALUE);
    }

    /** 점 조각 — 한 번 퍼센트 디코드한 경로에서(대소문자 무관). R17: 절대 http(s) URL 의 경로에도. */
    @ParameterizedTest
    @Tag("AC-363")
    @ValueSource(strings = {"/a/../b", "/a/./b", "/..", "/.", "/a/%2e%2e/b", "/a/%2E%2E/b", "/a/.%2e/b", "/a/%2e./b", "/a/%2e/b",
            "/api/v1/wiki/x/../files/" + FILE_ID + "/download", "/api/v1/wiki/x/%2e%2e/files/" + FILE_ID + "/download",
            "https://example.com/a/../b", "https://example.com/api/v1/wiki/x/../files/" + FILE_ID + "/download",
            "https://example.com/api/v1/wiki/x/%2e%2e/files/" + FILE_ID + "/download", "http://example.com/%2E%2e",
            "https://example.com/a/.%2E?x=1", "/a/..;x/b", "/a/.;x/b", "/a/..%5Cb", "/a%5C..%5Cb",
            "https://example.com/a/..;x/b"})
    void rejectsDotSegmentsAfterOnePercentDecode(String href) {
        assertThat(WikiLinkPolicy.checkHref(href).violation()).as(href).isEqualTo(FieldErrorCode.INVALID_VALUE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/a%2", "/a%zz", "/a%", "https://example.com/%g0", "/a%００"})
    void rejectsBrokenPercentEncodingAsFormatError(String href) {
        assertThat(WikiLinkPolicy.checkHref(href).violation()).as(href).isEqualTo(FieldErrorCode.INVALID_FORMAT);
    }

    @Test
    @Tag("AC-363")
    void wikiFilePathsInHrefAreFileReferences() {
        assertThat(WikiLinkPolicy.checkHref(DOWNLOAD)).isEqualTo(WikiValueCheck.fileReference(UUID.fromString(FILE_ID)));
        assertThat(WikiLinkPolicy.checkHref(PREVIEW)).isEqualTo(WikiValueCheck.fileReference(UUID.fromString(FILE_ID)));
    }

    /** 위키 파일 경로 규칙 — 정확한 소문자 형식만, 그 경로를 담은 절대 URL 은 호스트와 관계없이 거부. */
    @ParameterizedTest
    @Tag("AC-363")
    @ValueSource(strings = {DOWNLOAD + "?x=1", DOWNLOAD + "#x", DOWNLOAD + "/", "/api/v1/wiki/files/" + FILE_ID + "/raw",
            "/api/v1/wiki/files/0192A3B4-C5D6-7E8F-9A0B-1C2D3E4F5A6B/download", "/API/v1/wiki/files/" + FILE_ID + "/download",
            "/api/v1/wiki/FILES/" + FILE_ID + "/download", "/api/v1/wiki/%66iles/" + FILE_ID + "/download",
            "/api/v1/wiki/files/" + FILE_ID + "%2fdownload", "/api/v1/wiki/files//" + FILE_ID + "/download",
            "/api/v1/wiki/files/not-a-uuid/download", "/api/v1/wiki/files/" + FILE_ID + "/download;x",
            "https://taskflow.example/api/v1/wiki/files/" + FILE_ID + "/download", "http://localhost" + PREVIEW,
            "HTTPS://evil.example/API/V1/WIKI/FILES/" + FILE_ID + "/download", "https://evil.example/api/v1/wiki/%66iles/x",
            // W6 리뷰 R2 (카드 W7): 연속 /·; 경로 매개변수·디코드된 \ 는 접두 판정 전에 정규화된다 — 위키 파일 경로로 판정되고 정확한 형식이 아니라 거부
            "/api/v1/wiki//files/" + FILE_ID + "/download", "/api//v1/wiki/files/" + FILE_ID + "/preview",
            "/api/v1;x/wiki/files/" + FILE_ID + "/download", "/api/v1/wiki;x/files/" + FILE_ID + "/download",
            "/api/v1/wiki/files;x/" + FILE_ID + "/download", "/api/v1/wiki%5Cfiles/" + FILE_ID + "/download",
            "/api/v1/wiki/files%5C" + FILE_ID + "%5Cdownload", "/api%5Cv1%5Cwiki%5Cfiles%5C" + FILE_ID + "%5Cpreview",
            "https://evil.example/api/v1/wiki//files/" + FILE_ID + "/download", "https://evil.example/api/v1;x/wiki/files/x",
            "https://evil.example/api/v1/wiki%5Cfiles/x"})
    void rejectsWikiFilePathsThatAreNotExact(String href) {
        assertThat(WikiLinkPolicy.checkHref(href).violation()).as(href).isEqualTo(FieldErrorCode.INVALID_VALUE);
    }

    /** R16: 길이 단위는 코드 포인트 — 2,048 통과, 2,049 거부, 보조 평면 문자는 하나로 센다. 짝 없는 서로게이트는 형식 오류. */
    @Test
    @Tag("AC-363")
    void lengthIsCountedInCodePoints() {
        String prefix = "https://example.com/";
        String max = prefix + "a".repeat(WikiLinkPolicy.MAX_URL_CODE_POINTS - prefix.length());
        assertThat(WikiLinkPolicy.checkHref(max).accepted()).isTrue();
        assertThat(WikiLinkPolicy.checkHref(max + "a").violation()).isEqualTo(FieldErrorCode.TOO_LONG);
        String astral = prefix + "😀".repeat(WikiLinkPolicy.MAX_URL_CODE_POINTS - prefix.length());
        assertThat(astral.length()).isGreaterThan(WikiLinkPolicy.MAX_URL_CODE_POINTS);
        assertThat(WikiLinkPolicy.checkHref(astral).accepted()).isTrue();
        assertThat(WikiLinkPolicy.checkHref(astral + "😀").violation()).isEqualTo(FieldErrorCode.TOO_LONG);
        assertThat(WikiLinkPolicy.checkHref(prefix + "\ud800").violation()).isEqualTo(FieldErrorCode.INVALID_FORMAT);
        assertThat(WikiLinkPolicy.checkHref(prefix + "\udc00x").violation()).isEqualTo(FieldErrorCode.INVALID_FORMAT);
        assertThat(WikiLinkPolicy.checkHref("").violation()).isEqualTo(FieldErrorCode.REQUIRED);
        assertThat(WikiLinkPolicy.checkHref(null).violation()).isEqualTo(FieldErrorCode.REQUIRED);
    }

    @Test
    @Tag("AC-363")
    void imageSrcIsExactlyAWikiPreviewPath() {
        assertThat(WikiLinkPolicy.checkImageSrc(PREVIEW)).isEqualTo(WikiValueCheck.fileReference(UUID.fromString(FILE_ID)));
        for (String src : new String[] {DOWNLOAD, PREVIEW + "?x", PREVIEW + "/", "https://example.com/a.png",
                "https://taskflow.example" + PREVIEW, "//cdn.example/a.png", "data:image/png;base64,AAAA", "javascript:x",
                "/api/v1/wiki/files/0192A3B4-C5D6-7E8F-9A0B-1C2D3E4F5A6B/preview", "/api/v1/attachments/" + FILE_ID + "/preview",
                "/api/v1/wiki/x/../files/" + FILE_ID + "/preview", " " + PREVIEW}) {
            assertThat(WikiLinkPolicy.checkImageSrc(src).violation()).as(src).isEqualTo(FieldErrorCode.INVALID_VALUE);
        }
        assertThat(WikiLinkPolicy.checkImageSrc("").violation()).isEqualTo(FieldErrorCode.REQUIRED);
    }
}
