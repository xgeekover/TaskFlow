package com.taskflow.identity.domain;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.shared.domain.Texts;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * 비밀번호 정책 중 서버가 판정하는 부분 (D-012, ADR-005 §3.4) — 위반은 400 {@code PASSWORD_POLICY_VIOLATION}
 * (원칙의 승인된 예외 E-2, D-049). 길이 8~64자는 계약 스키마라 요청 검증(400 {@code VALIDATION_FAILED})이 먼저 판정한다.
 *
 * <ul>
 *   <li>UTF-8 72바이트 이하 — BCrypt 의 입력 한계. 넘는 부분이 조용히 잘려 "다른 비밀번호로도 로그인되는" 일을 막는다.</li>
 *   <li>이메일과 같으면 거부 — 대소문자·앞뒤 공백만 다른 값도 같은 것으로 본다(정규화한 이메일과 비교).</li>
 * </ul>
 * 위반 내용은 {@code fieldErrors} 로 알린다(비밀번호 값은 넣지 않는다).
 */
public final class PasswordPolicy {

    /** BCrypt 가 실제로 쓰는 입력 길이(바이트). */
    public static final int MAX_UTF8_BYTES = 72;

    private PasswordPolicy() {
    }

    /**
     * @param password        새 비밀번호(가공하지 않은 입력)
     * @param normalizedEmail 그 계정의 정규화된 이메일
     * @param field           응답 {@code fieldErrors[].field} 에 쓸 요청 필드 이름({@code password}·{@code newPassword})
     */
    public static void check(String password, String normalizedEmail, String field) {
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_UTF8_BYTES) {
            throw violation(field, FieldErrorCode.TOO_LONG, "Password must be at most 72 bytes in UTF-8.");
        }
        if (normalizedEmail != null && Texts.strip(password).toLowerCase(Locale.ROOT).equals(normalizedEmail)) {
            throw violation(field, FieldErrorCode.INVALID_VALUE, "Password must not be the same as the email address.");
        }
    }

    private static DomainException violation(String field, FieldErrorCode code, String message) {
        return new DomainException(ErrorCode.PASSWORD_POLICY_VIOLATION, ErrorCode.PASSWORD_POLICY_VIOLATION.defaultDetail(),
                List.of(new FieldViolation(field, code, message)));
    }
}
