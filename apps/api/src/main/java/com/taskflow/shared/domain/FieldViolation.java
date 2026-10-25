package com.taskflow.shared.domain;

import java.util.Objects;

/**
 * 도메인·애플리케이션 규칙이 특정 입력 필드를 가리켜 알리는 위반 — problem 응답의 {@code fieldErrors} 한 항목이 된다
 * (예: {@code CUSTOM_FIELD_REQUIRED} 의 빠진 필드, {@code CURRENT_PASSWORD_MISMATCH} 의 {@code currentPassword}).
 *
 * @param field   계약 경로 표기(본문은 점·대괄호 {@code participantIds[2]}, 쿼리·경로 파라미터는 이름, 사용자 정의 필드는
 *                {@code customFieldValues.<fieldKey>}). 객체 전체 위반이면 null.
 * @param code    계약 {@link FieldErrorCode}
 * @param message 사람이 읽는 보조 설명(개발자용). 거부된 값·민감정보를 넣지 않는다. null 이면 코드별 기본 문장을 쓴다.
 */
public record FieldViolation(String field, FieldErrorCode code, String message) {

    public FieldViolation {
        Objects.requireNonNull(code, "code");
    }
}
