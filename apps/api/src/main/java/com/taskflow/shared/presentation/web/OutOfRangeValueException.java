package com.taskflow.shared.presentation.web;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.exc.InvalidFormatException;

/**
 * 요청 본문의 값이 JSON 유형·형식은 맞지만 허용 범위 밖이다(예: 날짜 {@code 0999-12-31} — D-063 P4-S-02). 요청 오류 분류기
 * ({@code shared.presentation.rest.RequestErrors})가 {@code INVALID_FORMAT} 이 아니라 400 {@code VALIDATION_FAILED}
 * ({@code OUT_OF_RANGE}) 로 알린다 — 위치는 다른 역직렬화 오류처럼 Jackson 경로({@code startDate}). 거부된 값은 담지 않는다.
 */
public final class OutOfRangeValueException extends InvalidFormatException {

    private static final long serialVersionUID = 1L;

    OutOfRangeValueException(JsonParser parser, String message, Class<?> targetType) {
        super(parser, message, null, targetType);
    }
}
