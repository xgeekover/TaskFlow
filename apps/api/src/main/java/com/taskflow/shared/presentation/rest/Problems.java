package com.taskflow.shared.presentation.rest;

import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.presentation.web.TraceIdFilter;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** problem+json 응답을 만드는 한 곳. 응답 상태는 항상 {@link ErrorCode#httpStatus()} 와 같다. */
public final class Problems {

    private Problems() {
    }

    /**
     * @param currentVersion VERSION_CONFLICT 일 때 서버의 현재 version(모르면 null), 그 밖에는 반드시 null
     */
    public static ResponseEntity<Object> response(ErrorCode code, String detail, List<ApiFieldError> fieldErrors,
            Long currentVersion, HttpHeaders headers, HttpServletRequest request) {
        ApiProblem body = new ApiProblem(code, detail, instance(request), fieldErrors,
                TraceIdFilter.currentOrNewTraceId(request), currentVersion);
        HttpHeaders responseHeaders = HttpHeaders.copyOf(headers);
        responseHeaders.setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        return new ResponseEntity<>(body, responseHeaders, HttpStatusCode.valueOf(code.httpStatus()));
    }

    public static ResponseEntity<Object> response(ErrorCode code, HttpServletRequest request) {
        return response(code, code.defaultDetail(), List.of(), null, HttpHeaders.EMPTY, request);
    }

    /**
     * 프레임워크·컨테이너가 상태 코드만 준 오류를 코드로 바꾼다. 409 는 일반 충돌을 VERSION_CONFLICT 로 오인하지 않게
     * 매핑하지 않는다. 표에 없는 4xx 는 MALFORMED_REQUEST, 5xx 는 INTERNAL_ERROR.
     */
    public static ErrorCode codeForStatus(int status) {
        return switch (status) {
            case 400 -> ErrorCode.MALFORMED_REQUEST;
            case 401 -> ErrorCode.AUTHENTICATION_REQUIRED;
            case 403 -> ErrorCode.ACCESS_DENIED;
            case 404 -> ErrorCode.RESOURCE_NOT_FOUND;
            case 405 -> ErrorCode.METHOD_NOT_ALLOWED;
            case 413 -> ErrorCode.PAYLOAD_TOO_LARGE;
            case 415 -> ErrorCode.UNSUPPORTED_MEDIA_TYPE;
            case 429 -> ErrorCode.RATE_LIMITED;
            default -> status >= 400 && status < 500 ? ErrorCode.MALFORMED_REQUEST : ErrorCode.INTERNAL_ERROR;
        };
    }

    /** RFC 9457 {@code instance}: 요청 경로(쿼리 제외). ERROR 디스패치면 원래 요청 경로. */
    static String instance(HttpServletRequest request) {
        return request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI) instanceof String original
                ? original
                : request.getRequestURI();
    }

    /**
     * 계약의 문자열 길이 상한(JSON Schema {@code maxLength} = 코드 포인트 수)에 맞게 자른다. 서로게이트 쌍을 가르지 않는다.
     */
    static String truncate(String text, int maxCodePoints) {
        if (text.codePointCount(0, text.length()) <= maxCodePoints) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, maxCodePoints));
    }
}
