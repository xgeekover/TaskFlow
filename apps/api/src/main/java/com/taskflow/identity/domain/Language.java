package com.taskflow.identity.domain;

import java.util.Arrays;
import java.util.Optional;

/**
 * UI 언어(계약 {@code Locale} — {@code ko}·{@code en}, DB {@code ck_users__locale}). 기본 {@code ko}(D-043).
 * 메일(비밀번호 재설정)은 수신자의 이 값으로 쓴다(ADR-007 §3.7).
 */
public enum Language {
    KO("ko"),
    EN("en");

    public static final Language DEFAULT = KO;

    private final String code;

    Language(String code) {
        this.code = code;
    }

    /** 계약·DB 의 언어 코드(소문자). */
    public String code() {
        return code;
    }

    public static Optional<Language> fromCode(String code) {
        return Arrays.stream(values()).filter(language -> language.code.equals(code)).findFirst();
    }
}
