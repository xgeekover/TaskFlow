package com.taskflow.wiki.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 위키 본문의 노드 유형 — ADR-013 §3.5 의 허용 목록 표(확정 — W10 이 TipTap 3.35.1 의 실제 {@code getJSON()} 과 공유 픽스처의 왕복으로 확인).
 * 유형 이름·허용 부모·내용(최소 자식 수·잎)·속성 이름(정규형의 순서)을 담는다. 속성 값의 형식·범위는 {@link WikiDocumentRules#checkNodeAttribute}.
 *
 * <p><b>블록 용기</b> = {@code doc}·{@code blockquote}·{@code listItem}·{@code tableCell}·{@code tableHeader}. {@code image} 는 두 자리(블록 용기,
 * {@code paragraph}·{@code heading})를 모두 받는다 — 클라이언트 스키마는 블록 이미지만 만들지만(W10 — TipTap Image {@code inline: false}) 서버 허용
 * 목록은 좁히지 않는다(W6 리뷰 R1). 표 안의 표는 부모 규칙과 별도로 조상 판정으로 막는다(셀 → 목록 → 표 같은 우회 포함).
 */
public enum WikiNodeType {
    DOC("doc", 1, List.of()),
    PARAGRAPH("paragraph", 0, List.of()),
    HEADING("heading", 0, List.of("level")),
    BLOCKQUOTE("blockquote", 1, List.of()),
    BULLET_LIST("bulletList", 1, List.of()),
    ORDERED_LIST("orderedList", 1, List.of("start", "type")),
    LIST_ITEM("listItem", 1, List.of()),
    CODE_BLOCK("codeBlock", 0, List.of("language")),
    HORIZONTAL_RULE("horizontalRule", 0, List.of()),
    TABLE("table", 1, List.of()),
    TABLE_ROW("tableRow", 1, List.of()),
    TABLE_CELL("tableCell", 1, List.of("colspan", "rowspan", "colwidth")),
    TABLE_HEADER("tableHeader", 1, List.of("colspan", "rowspan", "colwidth")),
    IMAGE("image", 0, List.of("src", "alt", "title", "width", "height")),
    HARD_BREAK("hardBreak", 0, List.of()),
    TEXT("text", 0, List.of());

    private static final Map<String, WikiNodeType> BY_NAME = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(WikiNodeType::jsonName, Function.identity()));

    private final String jsonName;
    private final int minChildren;
    private final List<String> attributeNames;

    WikiNodeType(String jsonName, int minChildren, List<String> attributeNames) {
        this.jsonName = jsonName;
        this.minChildren = minChildren;
        this.attributeNames = attributeNames;
    }

    /** JSON {@code type} 값 → 유형. 허용 목록 밖(대소문자가 다른 것 포함)이면 empty. */
    public static Optional<WikiNodeType> byJsonName(String name) {
        return Optional.ofNullable(BY_NAME.get(name));
    }

    public String jsonName() {
        return jsonName;
    }

    /** {@code content} 의 최소 자식 수(ADR-013 §3.5 "1개 이상"). */
    public int minChildren() {
        return minChildren;
    }

    /** 허용 속성 — 정규형은 이 순서로 쓴다. 비면 {@code attrs} 키를 받지 않는다. */
    public List<String> attributeNames() {
        return attributeNames;
    }

    /** 자식이 없는 잎 — {@code content} 키를 받지 않는다. */
    public boolean isLeaf() {
        return this == HORIZONTAL_RULE || this == IMAGE || this == HARD_BREAK || this == TEXT;
    }

    /** 블록 용기 — 블록 노드의 부모가 될 수 있다. */
    public boolean isBlockContainer() {
        return this == DOC || this == BLOCKQUOTE || this == LIST_ITEM || this == TABLE_CELL || this == TABLE_HEADER;
    }

    /** {@code text} 만 마크를 가진다(그것도 {@code codeBlock} 밖에서만 — 검증기가 본다). */
    public boolean takesMarks() {
        return this == TEXT;
    }

    /** 이 유형의 노드가 {@code parent} 의 자식일 수 있는가(허용 부모 열). {@code doc} 은 뿌리에만. */
    public boolean allowedIn(WikiNodeType parent) {
        return switch (this) {
            case DOC -> false;
            case PARAGRAPH, HEADING, BLOCKQUOTE, BULLET_LIST, ORDERED_LIST, CODE_BLOCK, HORIZONTAL_RULE -> parent.isBlockContainer();
            case TABLE -> parent == DOC || parent == BLOCKQUOTE || parent == LIST_ITEM;
            case LIST_ITEM -> parent == BULLET_LIST || parent == ORDERED_LIST;
            case TABLE_ROW -> parent == TABLE;
            case TABLE_CELL, TABLE_HEADER -> parent == TABLE_ROW;
            case IMAGE -> parent.isBlockContainer() || parent == PARAGRAPH || parent == HEADING;
            case HARD_BREAK -> parent == PARAGRAPH || parent == HEADING;
            case TEXT -> parent == PARAGRAPH || parent == HEADING || parent == CODE_BLOCK;
        };
    }
}
