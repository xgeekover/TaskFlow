package com.taskflow.identity.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 사용자 계정(스키마 명세 §2.1 {@code users}). {@code passwordHash} 는 {@code DelegatingPasswordEncoder} 출력이며 어떤 응답·로그에도
 * 나가지 않는다 — {@link #toString()} 이 가린다(record 기본 {@code toString()} 은 모든 필드를 찍는다).
 *
 * @param email    정규화된(앞뒤 공백 제거·소문자) 이메일
 * @param timeZone IANA 지역 시간대 ID
 * @param version  낙관적 잠금(계정 설정 수정 — D-041 C-01). 비밀번호 변경·재설정은 프로필 수정이 아니라 올리지 않는다
 */
public record User(UUID id, String email, String passwordHash, String displayName, Language language,
        String timeZone, long version, Instant createdAt, Instant updatedAt) {

    /** 가입 기본 시간대(D-007). */
    public static final String DEFAULT_TIME_ZONE = "Asia/Seoul";

    public User {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(email, "email");
        Objects.requireNonNull(passwordHash, "passwordHash");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(timeZone, "timeZone");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }

    /** 프로필(표시 이름·언어·시간대) 변경 결과 — null 인 항목은 그대로 둔다. {@code version} 은 저장소가 올린다. */
    public User withProfile(String newDisplayName, Language newLanguage, String newTimeZone, Instant now) {
        return new User(id, email, passwordHash,
                newDisplayName != null ? newDisplayName : displayName,
                newLanguage != null ? newLanguage : language,
                newTimeZone != null ? newTimeZone : timeZone,
                version, createdAt, now);
    }

    @Override
    public String toString() {
        return "User[id=" + id + ", version=" + version + "]";
    }
}
