package com.taskflow.shared.domain;

/**
 * 사람이 입력한 텍스트의 앞뒤 공백 처리 — 유니코드 공백까지 (스키마 명세 §2.1 "앱은 유니코드 공백까지 검증").
 *
 * <p>JDK 의 {@code String.trim()} 은 U+0020 이하만, {@code String.strip()} 은 {@link Character#isWhitespace} 만 지운다 —
 * 둘 다 줄바꿈 없는 공백(U+00A0)·좁은 공백(U+202F) 같은 공백 구분자(Zs)를 남긴다. 여기서는 {@code isWhitespace} 와
 * {@code isSpaceChar}(Zs·Zl·Zp) 의 합집합과 BOM(U+FEFF)을 공백으로 본다. 표시 이름·워크스페이스 이름의 "공백뿐 금지"와
 * 저장 전 앞뒤 공백 제거, 이메일 정규화가 같은 정의를 쓴다.
 */
public final class Texts {

    private Texts() {
    }

    /** 공백으로 보는 코드 포인트인가. */
    public static boolean isBlankCodePoint(int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint) || codePoint == 0xFEFF;
    }

    /** 앞뒤의 공백 코드 포인트를 지운다. null 이면 null. */
    public static String strip(String text) {
        if (text == null) {
            return null;
        }
        int start = 0;
        int end = text.length();
        while (start < end) {
            int codePoint = text.codePointAt(start);
            if (!isBlankCodePoint(codePoint)) {
                break;
            }
            start += Character.charCount(codePoint);
        }
        while (end > start) {
            int codePoint = text.codePointBefore(end);
            if (!isBlankCodePoint(codePoint)) {
                break;
            }
            end -= Character.charCount(codePoint);
        }
        return text.substring(start, end);
    }

    /** null 이거나 공백 코드 포인트뿐인가. */
    public static boolean isBlank(String text) {
        return text == null || strip(text).isEmpty();
    }

    /** 앞뒤 공백을 지우고, 남는 것이 없으면 null (선택 입력의 설명 등). */
    public static String stripToNull(String text) {
        String stripped = strip(text);
        return stripped == null || stripped.isEmpty() ? null : stripped;
    }

    /**
     * 짝 없는 서로게이트(U+D800~U+DFFF 가 짝 없이 홀로)가 있는가 — 유니코드 문자가 아니라 UTF-8 로 인코딩할 수 없어, 저장하면 드라이버가
     * {@code ?} 로 바꾼다(D-080 P6-S-06). 짝이 맞는 상위 + 하위 서로게이트(보조 평면 문자 — 이모지 등)는 정상이다. null 이면 false.
     */
    public static boolean hasUnpairedSurrogate(CharSequence text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char unit = text.charAt(i);
            if (Character.isHighSurrogate(unit) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
                i++; // 짝 — 보조 평면 문자 하나
            } else if (Character.isSurrogate(unit)) {
                return true;
            }
        }
        return false;
    }
}
