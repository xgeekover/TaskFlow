package com.taskflow.identity.presentation.rest;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.taskflow.shared.presentation.rest.validation.NotBlankText;
import com.taskflow.shared.presentation.rest.validation.TimeZoneId;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.CodePointLength;

/**
 * 계약 {@code UpdateCurrentUserRequest} — {@code version} 필수 + 바꿀 항목 1개 이상(보낸 항목만 바뀐다, {@code minProperties: 2}).
 *
 * <p>"생략"과 "명시적 null"을 구분해야 해서 record 대신 setter 를 쓴다(Jackson 은 본문에 있는 속성의 setter 만 부른다). 세 항목은
 * nullable 이 아니므로 명시적 null 은 400({@code REQUIRED} — {@code Nulls.FAIL}). 접근자는 bean getter 이름을 쓰지 않는다
 * (보이는 getter 가 있으면 Jackson 이 같은 이름의 private 필드를 setter 처럼 쓸 수 있다 — 본문의 위조 속성 차단).
 */
public final class UpdateCurrentUserRequest {

    @NotNull
    @Min(0)
    private Long version;

    @NotBlankText
    @CodePointLength(max = 50)
    private String displayName;
    private boolean displayNameSent;

    private LocaleCode locale;
    private boolean localeSent;

    @CodePointLength(min = 1, max = 64)
    @TimeZoneId
    private String timeZone;
    private boolean timeZoneSent;

    public void setVersion(Long version) {
        this.version = version;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    public void setDisplayName(String displayName) {
        this.displayName = displayName;
        this.displayNameSent = true;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    public void setLocale(LocaleCode locale) {
        this.locale = locale;
        this.localeSent = true;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    public void setTimeZone(String timeZone) {
        this.timeZone = timeZone;
        this.timeZoneSent = true;
    }

    long version() {
        return version;
    }

    String displayName() {
        return displayName;
    }

    LocaleCode locale() {
        return locale;
    }

    String timeZone() {
        return timeZone;
    }

    /** {@code version} 외에 바꿀 항목이 하나라도 있는가. */
    boolean hasChanges() {
        return displayNameSent || localeSent || timeZoneSent;
    }
}
