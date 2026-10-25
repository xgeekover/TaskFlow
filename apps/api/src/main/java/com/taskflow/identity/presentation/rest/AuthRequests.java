package com.taskflow.identity.presentation.rest;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.taskflow.shared.presentation.rest.validation.EmailAddress;
import com.taskflow.shared.presentation.rest.validation.NotBlankText;
import com.taskflow.shared.presentation.rest.validation.TimeZoneId;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.CodePointLength;

/**
 * identity 요청 본문 — 계약 스키마와 같은 제약(길이는 코드 포인트 — JSON Schema {@code maxLength}). 알 수 없는 속성은 전역 설정이
 * 거부한다({@code additionalProperties: false} → 400 {@code UNKNOWN_FIELD}). 비밀번호·토큰을 담는 record 는 {@code toString()} 을
 * 가린다.
 */
final class AuthRequests {

    private AuthRequests() {
    }

    /**
     * 계약 {@code RegisterRequest}. {@code locale}·{@code timeZone} 은 생략 가능(기본 ko·Asia/Seoul)하지만 nullable 이 아니라
     * 명시적 null 은 400({@code REQUIRED}). record 의 생성자 속성은 "생략"도 null 로 받아 둘을 가를 수 없으므로 setter 를 쓴다
     * (Jackson 은 본문에 있는 속성의 setter 만 부른다). 접근자는 bean getter 이름을 쓰지 않는다(위조 속성 바인딩 차단).
     */
    static final class RegisterRequest {

        @NotNull
        @NotBlankText
        @CodePointLength(max = 254)
        @EmailAddress
        private String email;

        @NotNull
        @CodePointLength(min = 8, max = 64)
        private String password;

        @NotNull
        @NotBlankText
        @CodePointLength(max = 50)
        private String displayName;

        private LocaleCode locale;

        @CodePointLength(min = 1, max = 64)
        @TimeZoneId
        private String timeZone;

        public void setEmail(String email) {
            this.email = email;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public void setDisplayName(String displayName) {
            this.displayName = displayName;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setLocale(LocaleCode locale) {
            this.locale = locale;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setTimeZone(String timeZone) {
            this.timeZone = timeZone;
        }

        String email() {
            return email;
        }

        String password() {
            return password;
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

        @Override
        public String toString() {
            return "RegisterRequest[****]";
        }
    }

    /** 계약 {@code LoginRequest} — 로그인은 비밀번호 정책을 다시 보지 않는다(길이 상한만). */
    record LoginRequest(
            @NotNull @NotBlankText @CodePointLength(max = 254) @EmailAddress String email,
            @NotNull @CodePointLength(min = 1, max = 128) String password) {

        @Override
        public String toString() {
            return "LoginRequest[****]";
        }
    }

    /** 계약 {@code PasswordResetRequest}. */
    record PasswordResetRequest(@NotNull @NotBlankText @CodePointLength(max = 254) @EmailAddress String email) {

        @Override
        public String toString() {
            return "PasswordResetRequest[****]";
        }
    }

    /** 계약 {@code PasswordResetConfirmRequest} — {@code token} 은 링크의 URL fragment 에서 프런트가 읽은 값. */
    record PasswordResetConfirmRequest(
            @NotNull @CodePointLength(min = 1, max = 128) String token,
            @NotNull @CodePointLength(min = 8, max = 64) String newPassword) {

        @Override
        public String toString() {
            return "PasswordResetConfirmRequest[****]";
        }
    }

    /** 계약 {@code ChangePasswordRequest}. */
    record ChangePasswordRequest(
            @NotNull @CodePointLength(min = 1, max = 128) String currentPassword,
            @NotNull @CodePointLength(min = 8, max = 64) String newPassword) {

        @Override
        public String toString() {
            return "ChangePasswordRequest[****]";
        }
    }
}
