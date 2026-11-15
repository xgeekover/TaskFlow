package com.taskflow.collaboration.application;

/**
 * 문자열이 JSON 응답에 실리는 바이트 수 — JSON 문자열 이스케이프 뒤의 UTF-8 길이, 따옴표 제외(D-106, 댓글 목록의 대댓글 바이트 응답 상한의
 * 비용). 앱의 JSON 매퍼(jackson-core 3 기본 {@code JsonWriteFeature}: {@code /} 는 이스케이프하지 않고, 비 ASCII 는 UTF-8 그대로, 보조
 * 평면 문자는 4바이트 한 덩어리)가 쓰는 길이와 같아야 한다 — 이 문장이 아니라 매퍼·실제 HTTP 응답과 비교하는 테스트가 고정한다
 * ({@code JsonStringBytesTest}·{@code CommentReplyPreviewBudgetHttpSecurityTest}). Jackson 을 import 하지 않는다(순수 도우미).
 *
 * <ul>
 *   <li>{@code "} · {@code \} · 짧은 이스케이프 {@code \b \t \n \f \r} → 2</li>
 *   <li>그 밖의 제어 문자 U+0000 ~ U+001F → 6(백슬래시 + {@code u00XX})</li>
 *   <li>그 밖의 ASCII({@code /}·U+007F 포함) → 1 · U+0080 ~ U+07FF → 2 · 그 밖의 BMP 문자(U+2028 포함) → 3 · 서로게이트 쌍 → 4</li>
 *   <li>짝 없는 서로게이트 → 6(백슬래시 + {@code uXXXX} — 상한으로 센다). 저장된 본문에는 없다: 입력 계층이 거부한다
 *       ({@code Texts.hasUnpairedSurrogate} — {@code JsonInputConfiguration}).</li>
 * </ul>
 */
public final class JsonStringBytes {

    private JsonStringBytes() {
    }

    /** {@code text} 가 JSON 문자열로 실리는 바이트 수(따옴표 제외). {@code null}(삭제된 댓글의 본문)은 0. */
    public static long of(CharSequence text) {
        if (text == null) {
            return 0;
        }
        long bytes = 0;
        int length = text.length();
        for (int i = 0; i < length; i++) {
            char c = text.charAt(i);
            if (c < 0x80) {
                bytes += asciiBytes(c);
            } else if (c < 0x800) {
                bytes += 2;
            } else if (Character.isHighSurrogate(c) && i + 1 < length && Character.isLowSurrogate(text.charAt(i + 1))) {
                bytes += 4;
                i++;
            } else if (Character.isSurrogate(c)) {
                bytes += 6;
            } else {
                bytes += 3;
            }
        }
        return bytes;
    }

    private static int asciiBytes(char c) {
        return switch (c) {
            case '"', '\\', '\b', '\t', '\n', '\f', '\r' -> 2;
            default -> c < 0x20 ? 6 : 1;
        };
    }
}
