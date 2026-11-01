package com.taskflow.attachment.domain;

import com.taskflow.shared.domain.Texts;
import java.text.Normalizer;
import java.util.Locale;

/**
 * 첨부 파일명 정규화 (계약 {@code uploadTaskAttachment} ①~⑤, D-048 A-20·D-049·D-050, ADR-008 §3.3.1). 확장자 검사
 * ({@link FileTypePolicy})보다 <b>먼저</b> 한다 — 서식 문자를 지운 뒤라 오른쪽→왼쪽 재정의(RTLO)로 위장한 확장자가 드러난다.
 *
 * <ol>
 *   <li>유니코드 NFC.</li>
 *   <li>경로 구분자({@code /}·{@code \}), 제어 문자(Cc — U+0000–U+001F·U+007F–U+009F), 서식 문자(Cf — 양방향 재정의 U+202A–U+202E·
 *       U+2066–U+2069, 영폭 문자 U+200B–U+200D·U+2060·U+FEFF 등 Cf 전체) 제거. 짝 없는 서로게이트(Cs)도 지운다 — UTF-8 로 표현할 수
 *       없어 저장·{@code Content-Disposition} 인코딩을 깨뜨리고, 정상 디코딩에서는 나오지 않는다(계약 밖의 보강 — 보이는 차이 없음).
 *       경로가 섞인 이름은 구분자 <b>문자만</b> 지운다({@code ..\..\notes.txt} → {@code ....notes.txt}, 마지막 요소만 남기지 않는다).</li>
 *   <li>앞뒤 공백 제거 — 유니코드 공백까지({@link Texts#strip}).</li>
 *   <li>결과가 비면 빈 문자열을 돌려준다 — 호출자가 400 {@code VALIDATION_FAILED}({@code file}, {@code INVALID_VALUE}).</li>
 *   <li>255자(코드 포인트)를 넘으면 <b>확장자를 보존해</b> 기본 이름 쪽을 잘라 255자로 — 확장자 = 마지막 {@code .} 부터 끝까지, 맨 앞의
 *       {@code .} 은 확장자가 아니다. 확장자만으로 255자를 넘으면 앞에서부터 255자. 자르는 것은 오류가 아니다.</li>
 * </ol>
 * 정규화한 이름은 표시·{@code Content-Disposition} 에만 쓰고 저장 키와 무관하다(D-025 — {@link StorageKeys}).
 */
public final class AttachmentFileNames {

    /** {@code attachments.file_name} 길이 = 계약 {@code Attachment.fileName} {@code maxLength}(코드 포인트). */
    public static final int MAX_CODE_POINTS = 255;

    private AttachmentFileNames() {
    }

    /**
     * 제출된 파일명을 정규화한다.
     *
     * @param submitted multipart 파트의 파일명(없으면 null)
     * @return 정규화한 이름 — 남는 것이 없으면 빈 문자열
     */
    public static String normalize(String submitted) {
        if (submitted == null) {
            return "";
        }
        String composed = Normalizer.normalize(submitted, Normalizer.Form.NFC);
        StringBuilder kept = new StringBuilder(composed.length());
        composed.codePoints().filter(codePoint -> !isRemoved(codePoint)).forEach(kept::appendCodePoint);
        return truncate(Texts.strip(kept.toString()));
    }

    /** 정규화 ② 에서 지우는 코드 포인트인가 — 경로 구분자, Cc, Cf, 짝 없는 서로게이트. */
    static boolean isRemoved(int codePoint) {
        if (codePoint == '/' || codePoint == '\\') {
            return true;
        }
        int type = Character.getType(codePoint);
        return type == Character.CONTROL || type == Character.FORMAT || type == Character.SURROGATE;
    }

    /**
     * 확장자(점 없이, 소문자 — {@link Locale#ROOT}). 마지막 {@code .} 뒤의 문자열이고, 맨 앞의 {@code .} 은 확장자가 아니다. 확장자가
     * 없거나 마지막 {@code .} 뒤가 비면 빈 문자열(계약 — "확장자가 없으면 맞지 않는 것으로 본다").
     */
    public static String extension(String fileName) {
        String withDot = extensionWithDot(fileName);
        return withDot.isEmpty() ? "" : withDot.substring(1).toLowerCase(Locale.ROOT);
    }

    /** 마지막 {@code .} 부터 끝까지(점 포함) — 맨 앞의 {@code .} 이면 확장자가 아니라 빈 문자열. */
    static String extensionWithDot(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot <= 0 ? "" : fileName.substring(dot);
    }

    private static String truncate(String name) {
        if (name.codePointCount(0, name.length()) <= MAX_CODE_POINTS) {
            return name;
        }
        String extension = extensionWithDot(name);
        int extensionLength = extension.codePointCount(0, extension.length());
        if (extensionLength > MAX_CODE_POINTS) {
            return prefix(name, MAX_CODE_POINTS);
        }
        String base = name.substring(0, name.length() - extension.length());
        return prefix(base, MAX_CODE_POINTS - extensionLength) + extension;
    }

    /** 앞에서부터 {@code codePoints} 개 — 서로게이트 쌍을 가르지 않는다. */
    private static String prefix(String text, int codePoints) {
        if (text.codePointCount(0, text.length()) <= codePoints) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, codePoints));
    }
}
