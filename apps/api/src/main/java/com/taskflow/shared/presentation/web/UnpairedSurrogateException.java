package com.taskflow.shared.presentation.web;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.exc.InvalidFormatException;

/**
 * 요청 본문(JSON)의 문자열 값·키에 짝 없는 서로게이트(U+D800~U+DFFF 단독 — JSON 이스케이프 {@code \ud800} 등)가 있다(D-080 P6-S-06).
 * 그대로 받으면 검증(길이·공백)은 통과하고 저장할 때 드라이버가 {@code ?} 로 바꿔 조용히 다른 값이 된다. 요청 오류 분류기
 * ({@code shared.presentation.rest.RequestErrors})가 대상 타입과 무관하게 400 {@code VALIDATION_FAILED}({@code INVALID_FORMAT})로 알린다 —
 * 위치는 다른 역직렬화 오류처럼 Jackson 경로. 거부된 값은 담지 않는다(비밀번호일 수 있다 — 메시지·{@link #getValue()} 모두).
 */
public final class UnpairedSurrogateException extends InvalidFormatException {

    private static final long serialVersionUID = 1L;

    UnpairedSurrogateException(JsonParser parser, Class<?> targetType) {
        super(parser, "text contains an unpaired UTF-16 surrogate", null, targetType);
    }
}
