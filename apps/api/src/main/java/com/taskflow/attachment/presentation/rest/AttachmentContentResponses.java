package com.taskflow.attachment.presentation.rest;

import com.taskflow.attachment.application.AttachmentViews.AttachmentContent;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * 미리보기·다운로드 응답 (D-025, ADR-008 §3.5, 계약 {@code previewAttachment}·{@code downloadAttachment} 의 응답 헤더).
 *
 * <table>
 *   <caption>헤더</caption>
 *   <tr><td>{@code Content-Disposition}</td><td>{@code inline}(미리보기) · {@code attachment}(다운로드) +
 *       {@code filename*=UTF-8''<퍼센트 인코딩>}(RFC 6266/5987 — 이름은 업로드 때 정규화돼 제어 문자·CR·LF 가 없고, 퍼센트 인코딩이라 따옴표·
 *       세미콜론도 헤더를 깨지 못한다. ASCII {@code filename=} 대체는 붙이지 않는다 — 계약 형식 그대로)</td></tr>
 *   <tr><td>{@code X-Content-Type-Options}</td><td>{@code nosniff}</td></tr>
 *   <tr><td>{@code Content-Security-Policy}</td><td>{@code sandbox; default-src 'none'} — 응답이 문서로 해석돼도 스크립트가 돌지 않는다</td></tr>
 *   <tr><td>{@code Cache-Control}</td><td>{@code private, no-store} — 공유 캐시에 남기지 않는다(권한 회수 즉시 반영). 이 값이 있으면
 *       Spring Security 는 자기 캐시 헤더를 덧붙이지 않는다</td></tr>
 *   <tr><td>{@code Content-Type}</td><td>저장한 판별 형식 그대로. 텍스트({@code text/plain}·{@code text/csv})만 {@code ; charset=utf-8}
 *       을 붙인다 — 업로드 때 전체가 UTF-8 임을 확인했으므로 사실이고(ADR-008 §3.4 표), 저장값에는 매개변수가 없다(D-073)</td></tr>
 *   <tr><td>{@code Content-Length}</td><td>저장된 크기 — 본문은 스트림으로 보낸다(파일 전체를 메모리에 올리지 않는다)</td></tr>
 * </table>
 * 본문은 {@link InputStreamResource} 다 — Spring MVC 는 이 형식에 Range(206) 처리를 하지 않아 계약에 없는 부분 응답이 나가지 않고, 다 쓴 뒤
 * 스트림을 닫는다.
 */
final class AttachmentContentResponses {

    static final String NOSNIFF = "nosniff";
    static final String SANDBOX_POLICY = "sandbox; default-src 'none'";
    static final String NO_STORE = "private, no-store";

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private AttachmentContentResponses() {
    }

    static ResponseEntity<InputStreamResource> inline(AttachmentContent content) {
        return response("inline", content);
    }

    static ResponseEntity<InputStreamResource> attachment(AttachmentContent content) {
        return response("attachment", content);
    }

    private static ResponseEntity<InputStreamResource> response(String disposition, AttachmentContent content) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, contentDisposition(disposition, content.fileName()))
                .header("X-Content-Type-Options", NOSNIFF)
                .header("Content-Security-Policy", SANDBOX_POLICY)
                .header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                .contentType(mediaType(content.contentType()))
                .contentLength(content.sizeBytes())
                .body(new InputStreamResource(content.content()));
    }

    /** {@code <disposition>; filename*=UTF-8''<RFC 5987 퍼센트 인코딩>}. */
    static String contentDisposition(String disposition, String fileName) {
        return disposition + "; filename*=UTF-8''" + encodeRfc5987(fileName);
    }

    /**
     * RFC 5987 {@code value-chars} — {@code attr-char}(ALPHA·DIGIT·{@code !#$&+-.^_`|~})만 그대로, 나머지는 UTF-8 바이트마다
     * {@code %XX}(대문자 16진수).
     */
    static String encodeRfc5987(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        StringBuilder encoded = new StringBuilder(bytes.length * 3);
        for (byte raw : bytes) {
            int b = raw & 0xFF;
            if (isAttrChar(b)) {
                encoded.append((char) b);
            } else {
                encoded.append('%').append(HEX[b >> 4]).append(HEX[b & 0x0F]);
            }
        }
        return encoded.toString();
    }

    private static boolean isAttrChar(int b) {
        return (b >= 'a' && b <= 'z') || (b >= 'A' && b <= 'Z') || (b >= '0' && b <= '9')
                || "!#$&+-.^_`|~".indexOf(b) >= 0;
    }

    /** 저장한 형식 — 텍스트는 {@code ; charset=utf-8} 을 붙인다(클래스 설명). */
    static MediaType mediaType(String contentType) {
        MediaType stored = MediaType.parseMediaType(contentType);
        if ("text".equals(stored.getType().toLowerCase(Locale.ROOT))) {
            return new MediaType(stored, StandardCharsets.UTF_8);
        }
        return stored;
    }
}
