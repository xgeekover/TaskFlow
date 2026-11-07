package com.taskflow.shared.presentation.rest;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.RateLimitExceededException;
import com.taskflow.shared.presentation.web.MalformedQueryException;
import com.taskflow.shared.presentation.web.QueryDecodingFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.util.WebUtils;

/**
 * 모든 오류를 RFC 9457 problem+json(계약 {@code Problem}) 으로 바꾼다 (D-010).
 *
 * <ul>
 *   <li>Spring MVC 표준 예외: {@link ResponseEntityExceptionHandler} 가 상태·헤더(Allow 등)를 정하고, 코드·필드 오류는
 *       {@link RequestErrors} 가 계약 규칙(README §2.2·§17, D-045)으로 분류한다.</li>
 *   <li>보안 예외(401/403/CSRF): 보안 필터 체인의 진입점·거부 처리기가 이 클래스로 위임한다.</li>
 *   <li>동시 수정 경쟁이 DB 오류로 올라온 것(MariaDB 1020 → {@link OptimisticLockingFailureException}): 409
 *       VERSION_CONFLICT (D-042 방어).</li>
 *   <li>깨진 multipart({@link MultipartException}): 400 MALFORMED_REQUEST, 크기 초과는 413 PAYLOAD_TOO_LARGE (D-049·D-073).</li>
 *   <li>해석할 수 없는 쿼리({@link MalformedQueryException} — 보안 체인 앞의 {@link QueryDecodingFilter} 가 넘긴다)와 그 밖에서 늦게 난
 *       컨테이너의 파라미터 해석 실패(Tomcat {@code InvalidParameterException}): 400 MALFORMED_REQUEST, 로그는 값 없는 INFO 한 줄
 *       (D-086 P7-S-01).</li>
 *   <li>그 밖의 예외: 500 INTERNAL_ERROR. 예외 메시지·스택·SQL 은 응답에 넣지 않고 서버 로그에만 남긴다(traceId 포함).</li>
 * </ul>
 * {@code detail} 은 코드별 고정 문장이거나 {@link DomainException} 이 클라이언트용으로 준 문장뿐이다.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    static final String TOMCAT_INVALID_PARAMETER = "org.apache.tomcat.util.http.InvalidParameterException";
    private static final int MAX_CAUSE_DEPTH = 8;

    @ExceptionHandler(DomainException.class)
    ResponseEntity<Object> handleDomainException(DomainException ex, HttpServletRequest request) {
        if (ex.errorCode().httpStatus() >= 500) {
            log.error("Domain exception {} on {} {}", ex.errorCode(), request.getMethod(), request.getRequestURI(), ex);
        } else {
            log.debug("Domain exception {}: {}", ex.errorCode(), ex.detail());
        }
        List<ApiFieldError> fieldErrors = ex.fieldViolations().stream()
                .map(ApiFieldError::from)
                .sorted(RequestErrors.FIELD_ORDER)
                .toList();
        Long currentVersion = ex.currentVersion().isPresent() ? ex.currentVersion().getAsLong() : null;
        HttpHeaders headers = new HttpHeaders();
        if (ex instanceof RateLimitExceededException rateLimited) {
            // 계약 components.headers.RetryAfter — 다시 시도해도 되는 시점까지 남은 초(1 이상, D-012·D-031)
            headers.set(HttpHeaders.RETRY_AFTER, Long.toString(rateLimited.retryAfterSeconds()));
        }
        return Problems.response(ex.errorCode(), ex.detail(), fieldErrors, currentVersion, headers, request);
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<Object> handleAuthenticationException(AuthenticationException ex, HttpServletRequest request) {
        return Problems.response(ErrorCode.AUTHENTICATION_REQUIRED, request);
    }

    @ExceptionHandler(CsrfException.class)
    ResponseEntity<Object> handleCsrfException(CsrfException ex, HttpServletRequest request) {
        return Problems.response(ErrorCode.CSRF_INVALID, request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Object> handleAccessDeniedException(AccessDeniedException ex, HttpServletRequest request) {
        return Problems.response(ErrorCode.ACCESS_DENIED, request);
    }

    /**
     * D-042 방어: 앱 연결은 READ COMMITTED 라 정상 흐름에서는 생기지 않지만, 누군가 더 높은 격리 수준으로 "읽은 뒤 버전 조건
     * UPDATE" 를 하면 MariaDB 가 1020 을 낸다 — 500 이 아니라 409 VERSION_CONFLICT 로 알린다(DB 메시지는 노출하지 않음).
     * 어느 행인지 모르므로 {@code currentVersion} 은 null 이다. 저장소가 직접 재조회해 알 수 있으면
     * {@link DomainException#versionConflict} 를 던진다.
     */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    ResponseEntity<Object> handleOptimisticLockingFailure(OptimisticLockingFailureException ex,
            HttpServletRequest request) {
        log.warn("Concurrent modification surfaced as a database error on {} {} — answering 409 VERSION_CONFLICT",
                request.getMethod(), request.getRequestURI(), ex);
        return Problems.response(ErrorCode.VERSION_CONFLICT, ErrorCode.VERSION_CONFLICT.defaultDetail(), List.of(), null,
                HttpHeaders.EMPTY, request);
    }

    /**
     * multipart 본문을 해석할 수 없음(경계 없음·끝 경계 없는 끊긴 본문·깨진 파트 헤더 등) → 400 MALFORMED_REQUEST (D-049 — 전에는
     * 아래 처리기로 가서 500 이었다, D-073). 크기 초과({@code MaxUploadSizeExceededException} — 이 예외의 하위 형식)는 더 구체적인
     * {@link ResponseEntityExceptionHandler} 의 처리기가 받아 413 PAYLOAD_TOO_LARGE 다. 예외 메시지(파서의 설명)는 응답에 넣지 않는다.
     */
    @ExceptionHandler(MultipartException.class)
    ResponseEntity<Object> handleMultipartException(MultipartException ex, HttpServletRequest request) {
        log.debug("Malformed multipart request rejected: {}", ex.getClass().getSimpleName());
        return Problems.response(ErrorCode.MALFORMED_REQUEST, request);
    }

    /**
     * 쿼리 문자열을 해석할 수 없음 → 400 MALFORMED_REQUEST (D-086 P7-S-01). 보안 체인 앞의 {@link QueryDecodingFilter} 가 판정해 넘긴다 —
     * 인증·CSRF 판정보다 먼저다.
     */
    @ExceptionHandler(MalformedQueryException.class)
    ResponseEntity<Object> handleMalformedQuery(MalformedQueryException ex, HttpServletRequest request) {
        return undecodableParameters(request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception ex, HttpServletRequest request) {
        if (isContainerParameterFailure(ex)) {
            // 필터가 강제하지 않는 경로(폼·multipart 요청의 본문 파라미터·파라미터 수 상한)에서 늦게 난 컨테이너 해석 실패 — 500 이 아니다.
            return undecodableParameters(request);
        }
        // 쿼리 문자열에는 토큰이 실릴 수 있어 경로만 남긴다.
        log.error("Unhandled exception on {} {}", request.getMethod(), request.getRequestURI(), ex);
        request.setAttribute(WebUtils.ERROR_EXCEPTION_ATTRIBUTE, ex);
        return Problems.response(ErrorCode.INTERNAL_ERROR, request);
    }

    /**
     * 파라미터를 해석할 수 없는 요청의 400 MALFORMED_REQUEST. 로그는 고정 문장 한 줄(INFO) — 이름·값·예외 메시지·스택을 남기지 않는다:
     * 요청자가 보낸 글자라 CR/LF 로 로그 줄을 위조할 수 있고, 컨테이너 예외의 메시지는 손상된 값을 싣는다(P7-S-01). 메서드·경로(쿼리
     * 제외)는 컨테이너가 이미 검사한 글자다(요청 줄의 제어 문자·ASCII 밖 바이트는 앱 전에 거부된다).
     */
    private static ResponseEntity<Object> undecodableParameters(HttpServletRequest request) {
        log.info("Rejected a request whose parameters cannot be decoded: {} {}", request.getMethod(),
                request.getRequestURI());
        return Problems.response(ErrorCode.MALFORMED_REQUEST, request);
    }

    /**
     * Tomcat 의 파라미터 해석 실패({@code org.apache.tomcat.util.http.InvalidParameterException} — {@code IllegalStateException} 의 하위
     * 형식)인가. 클래스 이름으로 본다 — Tomcat 에 컴파일 의존하지 않는다. 원인 사슬을 몇 단계까지 본다(감싼 예외).
     */
    static boolean isContainerParameterFailure(Throwable ex) {
        Throwable current = ex;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (TOMCAT_INVALID_PARAMETER.equals(current.getClass().getName())) {
                return true;
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        return false;
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
            HttpStatusCode statusCode, WebRequest request) {
        ResponseEntity<Object> base = super.handleExceptionInternal(ex, body, headers, statusCode, request);
        if (base == null || !(request instanceof ServletWebRequest servletWebRequest)) {
            return base; // 응답이 이미 커밋됨
        }
        RequestErrors.Classified classified = RequestErrors.classify(ex, statusCode);
        if (classified.code() == ErrorCode.INTERNAL_ERROR) {
            log.error("Request failed with {}", statusCode, ex);
        } else {
            log.debug("Request rejected with {}: {}", classified.code(), ex.getClass().getSimpleName());
        }
        return Problems.response(classified.code(), classified.code().defaultDetail(), classified.fieldErrors(), null,
                base.getHeaders(), servletWebRequest.getRequest());
    }
}
