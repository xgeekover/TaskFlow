package com.taskflow.identity.presentation.rest;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.taskflow.identity.domain.Language;

/**
 * 계약 {@code Locale}({@code ko}·{@code en} — 표준 언어 태그라 소문자) 요청 값. 목록 밖 값은 Jackson 이 enum 변환 실패로 알려
 * 400 {@code VALIDATION_FAILED}({@code INVALID_VALUE})가 된다. 도메인 {@link Language} 는 Jackson 을 모르므로 여기서 바꾼다.
 */
public enum LocaleCode {
    @JsonProperty("ko") KO(Language.KO),
    @JsonProperty("en") EN(Language.EN);

    private final Language language;

    LocaleCode(Language language) {
        this.language = language;
    }

    public Language toLanguage() {
        return language;
    }

    public static Language toLanguageOrNull(LocaleCode code) {
        return code == null ? null : code.language;
    }
}
