package com.taskflow.shared.presentation.web;

/**
 * 요청의 쿼리 문자열을 파라미터로 해석할 수 없다(잘못된 퍼센트 인코딩·UTF-8, 이름 없는 값, 컨테이너의 파라미터 수 상한 등 — D-086
 * P7-S-01). {@link QueryDecodingFilter} 가 보안 체인 앞에서 만들어 MVC 예외 처리기로 넘기고, 처리기가 400 {@code MALFORMED_REQUEST} 로
 * 답한다({@code shared.presentation.rest.GlobalExceptionHandler}). 메시지는 고정 문장이다 — 쿼리의 이름·값(요청자가 보낸 글자, CR/LF 를 담을
 * 수 있다)과 컨테이너 예외의 메시지(손상된 값을 담는다)를 싣지 않는다.
 */
public final class MalformedQueryException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public MalformedQueryException() {
        super("The query string cannot be decoded", null, false, false);
    }
}
