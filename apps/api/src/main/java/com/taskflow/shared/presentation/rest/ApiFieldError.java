package com.taskflow.shared.presentation.rest;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import java.util.Objects;

/**
 * problem 응답의 {@code fieldErrors} 항목 — 계약 {@code FieldError} 스키마 그대로(세 필드 모두 항상 존재).
 *
 * @param field   요청 필드 위치. 본문은 점·대괄호 경로({@code title}, {@code participantIds[2]}, {@code nested.label}),
 *                쿼리·경로 파라미터는 HTTP 이름 그대로({@code size}, {@code sort}). 객체 전체 오류면 null.
 *                계약 길이(1~200자)를 넘지 않게 자른다(알 수 없는 속성 이름은 클라이언트 입력이다).
 * @param code    계약 {@link FieldErrorCode} — Bean Validation 제약 이름이 아니다({@link FieldErrorCodes} 매핑 표).
 * @param message 사람이 읽는 보조 설명(언어 보장 없음, 최대 500자). 거부된 값은 넣지 않는다. 비면 코드별 기본 문장.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@JsonPropertyOrder({"field", "code", "message"})
public record ApiFieldError(String field, FieldErrorCode code, String message) {

    static final int MAX_FIELD_LENGTH = 200;
    static final int MAX_MESSAGE_LENGTH = 500;

    public ApiFieldError {
        Objects.requireNonNull(code, "code");
        field = field == null || field.isEmpty() ? null : Problems.truncate(field, MAX_FIELD_LENGTH);
        message = message == null || message.isBlank()
                ? FieldErrorCodes.defaultMessage(code)
                : Problems.truncate(message, MAX_MESSAGE_LENGTH);
    }

    static ApiFieldError from(FieldViolation violation) {
        return new ApiFieldError(violation.field(), violation.code(), violation.message());
    }
}
