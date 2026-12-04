package com.taskflow.wiki.domain;

import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.Texts;
import java.math.BigInteger;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 위키 본문 허용 목록의 값 규칙과 문서 한도 (ADR-013 §3.5 표 — W10 확정·FR-355, D-124 — 카드 W6). 순수 판정 — 토큰을 읽는 스트리밍 검증기
 * ({@code wiki.infrastructure.content})가 값마다 부른다. 범위 밖 값은 고치지 않고 거부한다(실패하면 닫힘).
 *
 * <p>속성 값의 Java 표현(검증기가 JSON 토큰에서 만든다): JSON null → {@code null}, 문자열 → {@link String}, 정수 → {@link Long}(long 범위 밖은
 * {@link BigInteger}), 소수 → 그 밖의 {@link Number}, 불리언 → {@link Boolean}. 객체·배열 값은 검증기가 먼저 {@code INVALID_FORMAT} 으로 거부한다.
 *
 * <p>W6 이 정한 것(표가 "예상" 으로 남겼던 자리 — W10 이 TipTap 출력으로 확인): {@code orderedList.type} 은 null 또는 HTML {@code <ol type>} 의 다섯 값
 * {@code 1 a A i I} · {@code orderedList.start} 는 생략 가능하지만 null 은 아니다 · 선택 속성이 빠지면 채우지 않는다(정규형은 받은 키만).
 */
public final class WikiDocumentRules {

    /** 노드 깊이 상한 — {@code doc} = 1 부터 {@code text} 까지. */
    public static final int MAX_NODE_DEPTH = 32;
    /** 문서당 노드 수 상한({@code doc}·{@code text} 포함). */
    public static final int MAX_NODES = 100_000;
    /** 표 하나의 행 수 상한. */
    public static final int MAX_TABLE_ROWS = 500;
    /** 표 하나의 열 수(격자 폭 — 병합 포함) 상한. */
    public static final int MAX_TABLE_COLUMNS = 50;
    /** 표 하나의 셀 노드 수 상한. */
    public static final int MAX_TABLE_CELLS = 10_000;
    /** 이미지 {@code alt}·{@code title} 의 최대 길이(코드 포인트 — R16). */
    public static final int MAX_IMAGE_TEXT_CODE_POINTS = 500;
    /** 저장되는 정규형 {@code doc} 의 최대 UTF-8 바이트(DB CHECK {@code ck_wiki_pages__content_size} 와 같다). */
    public static final int MAX_CANONICAL_DOC_BYTES = 1_048_576;
    /** 셀 병합 범위. */
    public static final int MAX_COLSPAN = 50;
    public static final int MAX_ROWSPAN = 500;

    /** 링크 마크 {@code rel} 이 받는 유일한 값(W10 확인 — 클라이언트는 늘 이 값을 쓰고, 읽기 보기는 저장된 값과 상관없이 이 값으로 그린다). */
    public static final String LINK_REL = "noopener noreferrer nofollow";

    private static final Pattern CODE_LANGUAGE = Pattern.compile("[a-z0-9+#-]{0,32}");
    private static final Set<String> ORDERED_LIST_TYPES = Set.of("1", "a", "A", "i", "I");

    private WikiDocumentRules() {
    }

    /** 노드의 필수 속성 — {@code attrs} 가 없거나 키가 빠지면 {@code REQUIRED}. */
    public static List<String> requiredNodeAttributes(WikiNodeType type) {
        return switch (type) {
            case HEADING -> List.of("level");
            case TABLE_CELL, TABLE_HEADER -> List.of("colspan", "rowspan");
            case IMAGE -> List.of("src");
            default -> List.of();
        };
    }

    /** 마크의 필수 속성. */
    public static List<String> requiredMarkAttributes(WikiMarkType type) {
        return type == WikiMarkType.LINK ? List.of("href") : List.of();
    }

    /**
     * 노드 속성 하나 — 이름은 {@link WikiNodeType#attributeNames()} 안이어야 한다(밖이면 검증기가 {@code UNKNOWN_FIELD}).
     */
    public static WikiValueCheck checkNodeAttribute(WikiNodeType type, String name, Object value) {
        return switch (type) {
            case HEADING -> integerIn(value, 1, 6);
            case ORDERED_LIST -> "start".equals(name) ? integerIn(value, 0, Integer.MAX_VALUE)
                    : nullOrOneOf(value, ORDERED_LIST_TYPES);
            case CODE_BLOCK -> codeLanguage(value);
            case TABLE_CELL, TABLE_HEADER -> switch (name) {
                case "colspan" -> integerIn(value, 1, MAX_COLSPAN);
                case "rowspan" -> integerIn(value, 1, MAX_ROWSPAN);
                default -> nullOnly(value);
            };
            case IMAGE -> switch (name) {
                case "src" -> value instanceof String src ? WikiLinkPolicy.checkImageSrc(src) : notAString(value);
                case "alt", "title" -> imageText(value);
                default -> nullOnly(value);
            };
            default -> throw new IllegalArgumentException(type + " has no attribute " + name);
        };
    }

    /** 마크 속성 하나 — 이름은 {@link WikiMarkType#attributeNames()} 안이어야 한다. */
    public static WikiValueCheck checkMarkAttribute(WikiMarkType type, String name, Object value) {
        if (type != WikiMarkType.LINK) {
            throw new IllegalArgumentException(type + " has no attribute " + name);
        }
        return switch (name) {
            case "href" -> value instanceof String href ? WikiLinkPolicy.checkHref(href) : notAString(value);
            case "target" -> nullOrOneOf(value, Set.of("_blank"));
            case "rel" -> nullOrOneOf(value, Set.of(LINK_REL));
            default -> nullOnly(value);
        };
    }

    /** {@code text} 노드의 글 — 1자 이상, 짝 없는 서로게이트 없음. */
    public static WikiValueCheck checkText(String text) {
        if (text.isEmpty()) {
            return WikiValueCheck.rejected(FieldErrorCode.TOO_SHORT);
        }
        return Texts.hasUnpairedSurrogate(text) ? WikiValueCheck.rejected(FieldErrorCode.INVALID_FORMAT)
                : WikiValueCheck.ACCEPTED;
    }

    private static WikiValueCheck integerIn(Object value, long min, long max) {
        if (value == null) {
            return WikiValueCheck.rejected(FieldErrorCode.REQUIRED);
        }
        if (value instanceof BigInteger) {
            return WikiValueCheck.rejected(FieldErrorCode.OUT_OF_RANGE);
        }
        if (!(value instanceof Long number)) {
            return WikiValueCheck.rejected(FieldErrorCode.INVALID_FORMAT);
        }
        return number < min || number > max ? WikiValueCheck.rejected(FieldErrorCode.OUT_OF_RANGE) : WikiValueCheck.ACCEPTED;
    }

    private static WikiValueCheck nullOrOneOf(Object value, Set<String> allowed) {
        if (value == null) {
            return WikiValueCheck.ACCEPTED;
        }
        if (!(value instanceof String text)) {
            return WikiValueCheck.rejected(FieldErrorCode.INVALID_FORMAT);
        }
        return allowed.contains(text) ? WikiValueCheck.ACCEPTED : WikiValueCheck.rejected(FieldErrorCode.INVALID_VALUE);
    }

    private static WikiValueCheck nullOnly(Object value) {
        return value == null ? WikiValueCheck.ACCEPTED : WikiValueCheck.rejected(FieldErrorCode.INVALID_VALUE);
    }

    private static WikiValueCheck codeLanguage(Object value) {
        if (value == null) {
            return WikiValueCheck.ACCEPTED;
        }
        if (!(value instanceof String language)) {
            return WikiValueCheck.rejected(FieldErrorCode.INVALID_FORMAT);
        }
        return CODE_LANGUAGE.matcher(language).matches() ? WikiValueCheck.ACCEPTED
                : WikiValueCheck.rejected(FieldErrorCode.INVALID_VALUE);
    }

    private static WikiValueCheck imageText(Object value) {
        if (value == null) {
            return WikiValueCheck.ACCEPTED;
        }
        if (!(value instanceof String text)) {
            return WikiValueCheck.rejected(FieldErrorCode.INVALID_FORMAT);
        }
        if (Texts.hasUnpairedSurrogate(text)) {
            return WikiValueCheck.rejected(FieldErrorCode.INVALID_FORMAT);
        }
        return text.codePointCount(0, text.length()) > MAX_IMAGE_TEXT_CODE_POINTS
                ? WikiValueCheck.rejected(FieldErrorCode.TOO_LONG) : WikiValueCheck.ACCEPTED;
    }

    private static WikiValueCheck notAString(Object value) {
        return WikiValueCheck.rejected(value == null ? FieldErrorCode.REQUIRED : FieldErrorCode.INVALID_FORMAT);
    }
}
