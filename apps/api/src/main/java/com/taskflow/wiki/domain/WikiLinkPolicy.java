package com.taskflow.wiki.domain;

import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.Texts;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 링크 {@code href}·이미지 {@code src} 규칙 (ADR-013 §3.7, D-124, NFR-224 — 카드 W6). 순수 판정이고 서버는 값을 고쳐 받지 않는다(실패하면 닫힘).
 * 클라이언트({@code features/wiki/url-policy.ts} — W10)와 같은 시험 벡터를 쓴다(AC-363·AC-371).
 *
 * <p><b>공통</b>: null·빈 값 {@code REQUIRED} · 짝 없는 서로게이트 {@code INVALID_FORMAT} · {@value #MAX_URL_CODE_POINTS} 코드 포인트 초과
 * {@code TOO_LONG}(길이 단위는 코드 포인트 — Queen 결정 R16) · 제어 문자(C0·DEL·C1)·공백(유니코드 공백 포함)·서식 문자(Cf — 폭 없는 공백·방향
 * 제어 등)·백슬래시가 하나라도 있으면 {@code INVALID_VALUE}.
 *
 * <p><b>href</b> — 받는 것: {@code http:}·{@code https:}·{@code mailto:} 와 {@code /} 하나로 시작하는 같은 오리진 상대 경로.
 * <ul>
 *   <li>스킴은 WHATWG 의 스킴 모양({@code [A-Za-z][A-Za-z0-9+.-]*:})을 대소문자 구분 없이 읽는다 — 그 밖의 스킴({@code javascript:}·{@code data:}·
 *       {@code vbscript:}·{@code file:} …)은 {@code INVALID_VALUE}. 공백·제어 문자는 위에서 이미 거부되므로 "앞뒤 공백을 걷은 뒤" 읽는 것과 같다.</li>
 *   <li>{@code //} 로 시작(프로토콜 상대) · 스킴도 {@code /} 도 아닌 상대 참조({@code a/b}·{@code #x}·{@code ?q}) 거부.</li>
 *   <li>{@code http(s)} 는 {@code scheme://} 다음에 비지 않은 호스트가 있어야 한다. 그 경로 부분도 아래 점 조각 규칙을 지난다(Queen 결정 R17),
 *       경로가 {@code /api/v1/wiki/files/} 로 시작하면 호스트와 관계없이 거부(위키 파일 링크는 상대 경로로만).</li>
 *   <li>{@code /} 상대 경로: 경로 부분({@code ?}·{@code #} 앞)을 <b>한 번</b> 퍼센트 디코드하고(잘못된 {@code %} 는 {@code INVALID_FORMAT}) {@code /}
 *       로 나눈 조각에 {@code .}·{@code ..} 가 있으면 거부 — 그래서 {@code %2e}·{@code .%2e}·{@code %2e.}·{@code %2e%2e}(대소문자 무관)도 거부.
 *       디코드한 경로가 ASCII 대소문자 무관으로 {@code /api/v1/wiki/files/} 로 시작하면 <b>원래 값</b>이 정확히
 *       {@code /api/v1/wiki/files/{소문자 UUID}/(download|preview)} 여야 한다(쿼리·조각·끝 {@code /}·대문자·퍼센트 인코딩 없이) — 그러면 파일 참조.</li>
 *   <li>점 조각·위키 파일 접두 판정은 디코드한 경로를 <b>비교용으로 정규화한 것</b>({@link #comparablePath})으로 한다(W6 리뷰 R2 — 카드 W7): 디코드된
 *       {@code \}({@code %5C})는 {@code /} 로, 조각의 {@code ;} 경로 매개변수는 떼고, 연속 {@code /} 는 하나로. 서버·프록시가 이 모양들을 같은
 *       경로로 읽을 수 있어서다 — 그래서 {@code /api/v1/wiki//files/…}·{@code /api/v1;x/wiki/files/…}·{@code /api/v1/wiki%5Cfiles/…} 는 위키 파일
 *       경로로 판정되고, 원래 값이 정확한 형식이 아니므로 거부된다({@code StrictHttpFirewall} 기본값에만 기대지 않는다).</li>
 * </ul>
 * <p><b>src</b>: 정확히 {@code /api/v1/wiki/files/{소문자 UUID}/preview} 만 — 그 밖은 {@code INVALID_VALUE}.
 *
 * <p>이 규칙은 무결성 규칙이다 — 파일 참조가 보통 링크로 저장되어 참조 판정을 비켜 가지 않게 한다. 접근 경계는 내려받기·미리보기 때 요청마다 하는
 * 권한 검사다(ADR-013 §3.7·§3.8).
 */
public final class WikiLinkPolicy {

    /** href·src 의 최대 길이(코드 포인트 — FR-355, R16). */
    public static final int MAX_URL_CODE_POINTS = 2_048;

    /** 위키 파일 경로의 앞부분(ASCII 소문자로 비교한다). */
    public static final String WIKI_FILE_PATH_PREFIX = "/api/v1/wiki/files/";

    private static final Pattern WIKI_FILE_PATH = Pattern.compile(
            "/api/v1/wiki/files/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})/(download|preview)");

    private static final Pattern SCHEME = Pattern.compile("([A-Za-z][A-Za-z0-9+.\\-]*):.*", Pattern.DOTALL);

    private WikiLinkPolicy() {
    }

    /** 링크 마크의 {@code href}. */
    public static WikiValueCheck checkHref(String value) {
        WikiValueCheck common = checkCommon(value);
        if (common != null) {
            return common;
        }
        if (value.startsWith("//")) {
            return WikiValueCheck.rejected(FieldErrorCode.INVALID_VALUE);
        }
        if (value.startsWith("/")) {
            return relativePath(value);
        }
        Matcher scheme = SCHEME.matcher(value);
        if (!scheme.matches()) {
            return WikiValueCheck.rejected(FieldErrorCode.INVALID_VALUE);
        }
        String name = asciiLower(scheme.group(1));
        int afterColon = scheme.end(1) + 1;
        return switch (name) {
            case "mailto" -> afterColon < value.length() ? WikiValueCheck.ACCEPTED
                    : WikiValueCheck.rejected(FieldErrorCode.INVALID_VALUE);
            case "http", "https" -> absoluteHttp(value, afterColon);
            default -> WikiValueCheck.rejected(FieldErrorCode.INVALID_VALUE);
        };
    }

    /** 이미지의 {@code src} — 정확히 위키 파일 미리보기 경로만. */
    public static WikiValueCheck checkImageSrc(String value) {
        WikiValueCheck common = checkCommon(value);
        if (common != null) {
            return common;
        }
        Matcher path = WIKI_FILE_PATH.matcher(value);
        if (path.matches() && "preview".equals(path.group(2))) {
            return WikiValueCheck.fileReference(UUID.fromString(path.group(1)));
        }
        return WikiValueCheck.rejected(FieldErrorCode.INVALID_VALUE);
    }

    /** 공통 규칙 — 어기면 판정, 지나면 null. */
    private static WikiValueCheck checkCommon(String value) {
        if (value == null || value.isEmpty()) {
            return WikiValueCheck.rejected(FieldErrorCode.REQUIRED);
        }
        if (Texts.hasUnpairedSurrogate(value)) {
            return WikiValueCheck.rejected(FieldErrorCode.INVALID_FORMAT);
        }
        if (value.codePointCount(0, value.length()) > MAX_URL_CODE_POINTS) {
            return WikiValueCheck.rejected(FieldErrorCode.TOO_LONG);
        }
        if (value.codePoints().anyMatch(WikiLinkPolicy::isForbidden)) {
            return WikiValueCheck.rejected(FieldErrorCode.INVALID_VALUE);
        }
        return null;
    }

    /** 제어 문자·공백·서식 문자·백슬래시. */
    static boolean isForbidden(int codePoint) {
        return codePoint == '\\' || Character.isISOControl(codePoint) || Character.isWhitespace(codePoint)
                || Character.isSpaceChar(codePoint) || Character.getType(codePoint) == Character.FORMAT;
    }

    private static WikiValueCheck absoluteHttp(String value, int afterColon) {
        if (!value.startsWith("//", afterColon)) {
            return WikiValueCheck.rejected(FieldErrorCode.INVALID_VALUE);
        }
        int authorityStart = afterColon + 2;
        int authorityEnd = indexOfAny(value, authorityStart, "/?#");
        if (authorityEnd == authorityStart || authorityStart >= value.length()) {
            return WikiValueCheck.rejected(FieldErrorCode.INVALID_VALUE); // 빈 호스트
        }
        if (authorityEnd < 0 || value.charAt(authorityEnd) != '/') {
            return WikiValueCheck.ACCEPTED; // 경로 없음
        }
        int pathEnd = indexOfAny(value, authorityEnd, "?#");
        String decoded = percentDecodeOnce(value.substring(authorityEnd, pathEnd < 0 ? value.length() : pathEnd));
        if (decoded == null) {
            return WikiValueCheck.rejected(FieldErrorCode.INVALID_FORMAT);
        }
        String comparable = comparablePath(decoded);
        if (hasDotSegment(comparable) || asciiLower(comparable).startsWith(WIKI_FILE_PATH_PREFIX)) {
            return WikiValueCheck.rejected(FieldErrorCode.INVALID_VALUE);
        }
        return WikiValueCheck.ACCEPTED;
    }

    private static WikiValueCheck relativePath(String value) {
        int pathEnd = indexOfAny(value, 0, "?#");
        String decoded = percentDecodeOnce(pathEnd < 0 ? value : value.substring(0, pathEnd));
        if (decoded == null) {
            return WikiValueCheck.rejected(FieldErrorCode.INVALID_FORMAT);
        }
        String comparable = comparablePath(decoded);
        if (hasDotSegment(comparable)) {
            return WikiValueCheck.rejected(FieldErrorCode.INVALID_VALUE);
        }
        if (!asciiLower(comparable).startsWith(WIKI_FILE_PATH_PREFIX)) {
            return WikiValueCheck.ACCEPTED;
        }
        Matcher path = WIKI_FILE_PATH.matcher(value);
        return path.matches() ? WikiValueCheck.fileReference(UUID.fromString(path.group(1)))
                : WikiValueCheck.rejected(FieldErrorCode.INVALID_VALUE);
    }

    /**
     * 비교용 경로(W6 리뷰 R2 — 카드 W7) — 디코드한 경로의 {@code \} 를 {@code /} 로 보고, 조각마다 {@code ;} 부터 다음 {@code /} 앞까지(경로 매개변수)를
     * 떼고, 연속 {@code /} 를 하나로 접는다. 판정에만 쓰고 저장 값은 바꾸지 않는다.
     */
    static String comparablePath(String decodedPath) {
        StringBuilder comparable = new StringBuilder(decodedPath.length());
        boolean inParameters = false;
        for (int i = 0; i < decodedPath.length(); i++) {
            char c = decodedPath.charAt(i) == '\\' ? '/' : decodedPath.charAt(i);
            if (c == '/') {
                inParameters = false;
                if (comparable.isEmpty() || comparable.charAt(comparable.length() - 1) != '/') {
                    comparable.append('/');
                }
            } else if (c == ';') {
                inParameters = true;
            } else if (!inParameters) {
                comparable.append(c);
            }
        }
        return comparable.toString();
    }

    /** {@code /} 로 나눈 조각 중 {@code .}·{@code ..} 가 있는가(비교용 경로). */
    static boolean hasDotSegment(String decodedPath) {
        for (String segment : decodedPath.split("/", -1)) {
            if (segment.equals(".") || segment.equals("..")) {
                return true;
            }
        }
        return false;
    }

    /**
     * {@code %XX} 를 한 번 푼다 — 푼 바이트는 그 값의 문자 하나로 둔다(점·빗금·ASCII 앞부분 판정에는 그것으로 충분하고, UTF-8 이 아닌 바이트도
     * 받는다). {@code %} 다음에 16진수 두 자리가 없으면 null(잘못된 인코딩).
     */
    static String percentDecodeOnce(String path) {
        StringBuilder decoded = new StringBuilder(path.length());
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c != '%') {
                decoded.append(c);
                continue;
            }
            if (i + 2 >= path.length()) {
                return null;
            }
            int high = asciiHex(path.charAt(i + 1));
            int low = asciiHex(path.charAt(i + 2));
            if (high < 0 || low < 0) {
                return null;
            }
            decoded.append((char) (high * 16 + low));
            i += 2;
        }
        return decoded.toString();
    }

    /** ASCII 16진수 한 자리의 값, 아니면 −1({@link Character#digit} 은 전각 숫자 등도 받는다). */
    private static int asciiHex(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f') {
            return c - 'a' + 10;
        }
        if (c >= 'A' && c <= 'F') {
            return c - 'A' + 10;
        }
        return -1;
    }

    private static int indexOfAny(String value, int from, String chars) {
        for (int i = from; i < value.length(); i++) {
            if (chars.indexOf(value.charAt(i)) >= 0) {
                return i;
            }
        }
        return -1;
    }

    private static String asciiLower(String value) {
        StringBuilder lower = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            lower.append(c >= 'A' && c <= 'Z' ? (char) (c + 32) : c);
        }
        return lower.toString();
    }
}
