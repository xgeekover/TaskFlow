package com.taskflow.shared.presentation.web;

/**
 * 쿼리·경로 값 편집기({@link QueryScalarBindingAdvice}·{@link UuidFormatConfiguration})가 단순 형식 오류와 구별해 알리는 거부 사유 (D-086
 * P7-S-02·P7-S-03). Spring 이 {@code TypeMismatchException} 의 원인으로 싣고, 요청 오류 분류기({@code shared.presentation.rest.RequestErrors})가
 * 사유를 코드로 바꾼다 — 다른 {@link IllegalArgumentException} 은 {@code INVALID_FORMAT} 이다. 경로 변수면 사유와 관계없이 404 다(D-045).
 * 거부된 값은 담지 않는다.
 */
public final class RejectedQueryValueException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    /** 거부 사유. */
    public enum Reason {
        /**
         * 값이 빈 문자열({@code ?x=}·이름만 {@code ?x}). 필수(기본값 없음) 파라미터면 {@code REQUIRED} — 보내지 않은 것과 같다(Spring 기본과
         * 같게 둔다). 선택·기본값 있는 파라미터면 {@code INVALID_FORMAT} — "주지 않음"이나 기본값으로 바꿔 읽으면 요청과 다른 뜻이 된다
         * (P7-S-02: 빈 범위 파라미터가 범위를 넓혔다, D-071: 빈 불리언이 기본값이 됐다).
         */
        EMPTY,
        /** 형식은 맞지만 허용 범위 밖이다(날짜 0000~0999 년 — 저장 범위 1000-01-01 ~ 9999-12-31, D-063) → {@code OUT_OF_RANGE}. */
        OUT_OF_RANGE
    }

    private final Reason reason;

    public RejectedQueryValueException(Reason reason) {
        super(reason == Reason.EMPTY ? "empty value" : "value out of the supported range");
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
