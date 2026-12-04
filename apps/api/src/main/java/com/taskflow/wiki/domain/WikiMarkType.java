package com.taskflow.wiki.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 위키 본문의 마크 유형 — ADR-013 §3.5 의 마크 표(확정 — W10). {@code text} 에만, 한 {@code text} 에 같은 마크는 한 번, {@code code} 는 다른
 * 마크와 함께 쓰지 않는다(W10 확인 — TipTap Code 의 {@code excludes: "_"}). 속성 값은 {@link WikiDocumentRules#checkMarkAttribute}.
 */
public enum WikiMarkType {
    BOLD("bold", List.of()),
    ITALIC("italic", List.of()),
    UNDERLINE("underline", List.of()),
    STRIKE("strike", List.of()),
    CODE("code", List.of()),
    LINK("link", List.of("href", "target", "rel", "class"));

    private static final Map<String, WikiMarkType> BY_NAME = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(WikiMarkType::jsonName, Function.identity()));

    private final String jsonName;
    private final List<String> attributeNames;

    WikiMarkType(String jsonName, List<String> attributeNames) {
        this.jsonName = jsonName;
        this.attributeNames = attributeNames;
    }

    public static Optional<WikiMarkType> byJsonName(String name) {
        return Optional.ofNullable(BY_NAME.get(name));
    }

    public String jsonName() {
        return jsonName;
    }

    /** 허용 속성 — 정규형은 이 순서로 쓴다. 비면 {@code attrs} 키를 받지 않는다. */
    public List<String> attributeNames() {
        return attributeNames;
    }
}
