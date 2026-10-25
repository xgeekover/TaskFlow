package com.taskflow.shared.domain;

/**
 * problem 응답 {@code fieldErrors[].code} 의 값 (계약 {@code FieldErrorCode} — 정본은 {@code contracts/openapi.yaml},
 * README §2.1·§17-2). 계약 enum 과 같은지는 계약 드리프트 테스트가 검사한다. Bean Validation 제약 이름은 그대로 내보내지
 * 않고 presentation 의 매핑 표가 이 값으로 바꾼다.
 */
public enum FieldErrorCode {

    /** 필수 값이 없거나 null 이거나 공백뿐임. */
    REQUIRED,
    /** 형식·패턴·타입 불일치(UUID·이메일·날짜·타임스탬프·색상·fieldKey·시간대 등). */
    INVALID_FORMAT,
    /** 문자열이 짧거나 배열 항목이 너무 적음. */
    TOO_SHORT,
    /** 문자열이 길거나(UTF-8 바이트 상한 포함) 배열 항목이 너무 많음. */
    TOO_LONG,
    /** 숫자가 허용 범위 밖. */
    OUT_OF_RANGE,
    /** 허용되지 않은 값(enum 밖, 허용되지 않은 정렬 필드, 자기 자신 지정 등) 또는 정책 위반. */
    INVALID_VALUE,
    /** 같은 요청의 목록 안에서 중복, 또는 DB 유일성 충돌 대상 필드. */
    DUPLICATE,
    /** 계약에 없는 필드(요청 본문은 additionalProperties: false). */
    UNKNOWN_FIELD
}
