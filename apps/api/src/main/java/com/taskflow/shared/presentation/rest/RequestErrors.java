package com.taskflow.shared.presentation.rest;

import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.presentation.web.OutOfRangeValueException;
import com.taskflow.shared.presentation.web.RejectedQueryValueException;
import com.taskflow.shared.presentation.web.UnpairedSurrogateException;
import jakarta.validation.ConstraintViolation;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import org.springframework.beans.TypeMismatchException;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingPathVariableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ValueConstants;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.exc.InvalidNullException;
import tools.jackson.databind.exc.InvalidTypeIdException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.PropertyBindingException;
import tools.jackson.databind.exc.ValueInstantiationException;

/**
 * Spring MVC 의 요청 오류(바인딩·검증·본문 해석·경로)를 계약의 오류 코드와 {@code fieldErrors} 로 분류한다
 * (README §2.2·§3·§17, D-045, 테스트 전략 V-01~V-08).
 *
 * <ul>
 *   <li>경로 변수의 형식·제약 위반(UUID 가 아닌 경로 ID 등) → 404 RESOURCE_NOT_FOUND, {@code fieldErrors} 없음 — 존재
 *       여부와 형식 정보를 드러내지 않는다(D-045).</li>
 *   <li>쿼리 파라미터의 누락·형식·제약 위반 → 400 VALIDATION_FAILED, {@code field} = HTTP 파라미터 이름. 빈 값은 필수(기본값 없음)
 *       파라미터면 REQUIRED, 선택·기본값 있는 파라미터면 INVALID_FORMAT, 범위 밖 날짜는 OUT_OF_RANGE — 편집기가
 *       {@link RejectedQueryValueException} 으로 사유를 알린다(D-086).</li>
 *   <li>본문: 계약에 없는 속성 → UNKNOWN_FIELD, 타입·형식 불일치 → INVALID_FORMAT(enum 은 JSON 문자열이 허용 목록 밖일 때만
 *       INVALID_VALUE — 숫자 서수 등 다른 JSON 유형은 INVALID_FORMAT), 형식은 맞지만 범위 밖({@link OutOfRangeValueException} —
 *       날짜) → OUT_OF_RANGE, 문자열의 짝 없는 서로게이트({@link UnpairedSurrogateException} — D-080) → INVALID_FORMAT, 제약 위반은
 *       {@link FieldErrorCodes} 표. 강제 변환은 전역에서 꺼져 있어 계약과 다른 JSON 유형은 모두
 *       여기서 INVALID_FORMAT 이 된다(D-063 — {@code shared.presentation.web.JsonInputConfiguration}). 본문 자체를 해석할 수
 *       없으면(깨진 JSON, 빈 본문, 뒤에 붙은 토큰, 최상위 타입 불일치) 400 MALFORMED_REQUEST.</li>
 * </ul>
 *
 * <p>요청 DTO 규약: 필수 값은 primitive({@code int}) 대신 wrapper + {@code @NotNull}({@code Integer}) 로 둔다. Jackson 3 은
 * {@code FAIL_ON_NULL_FOR_PRIMITIVES}(기본 켜짐) 때문에 primitive 의 null·누락을 {@link MismatchedInputException} 으로
 * 알리는데, 이는 타입 불일치({@code "count": {}})와 구별되지 않아 REQUIRED 가 아니라 INVALID_FORMAT 이 된다.
 */
final class RequestErrors {

    static final Comparator<ApiFieldError> FIELD_ORDER = Comparator
            .comparing(ApiFieldError::field, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(ApiFieldError::code);

    /** 분류 결과 — 응답 코드와 필드 오류(정렬됨). */
    record Classified(ErrorCode code, List<ApiFieldError> fieldErrors) {

        Classified {
            fieldErrors = fieldErrors.stream().sorted(FIELD_ORDER).toList();
        }

        static Classified of(ErrorCode code) {
            return new Classified(code, List.of());
        }

        static Classified validation(List<ApiFieldError> fieldErrors) {
            return new Classified(ErrorCode.VALIDATION_FAILED, fieldErrors);
        }
    }

    private RequestErrors() {
    }

    static Classified classify(Exception ex, HttpStatusCode statusCode) {
        return switch (ex) {
            case MethodArgumentNotValidException e -> Classified.validation(fromBindingResult(e.getBindingResult()));
            case HandlerMethodValidationException e -> fromMethodValidation(e);
            case MissingServletRequestParameterException e ->
                    Classified.validation(List.of(new ApiFieldError(e.getParameterName(), FieldErrorCode.REQUIRED, null)));
            case MissingServletRequestPartException e ->
                    Classified.validation(List.of(new ApiFieldError(e.getRequestPartName(), FieldErrorCode.REQUIRED, null)));
            // 경로 값이 변환 뒤 null(예: 공백 경로 세그먼트 → UUID 변환기가 null) — 형식이 틀린 경로 ID 와 같다(D-045).
            // 그렇지 않은 MissingPathVariableException 은 매핑 선언 오류(서버 결함)다.
            case MissingPathVariableException e ->
                    Classified.of(e.isMissingAfterConversion() ? ErrorCode.RESOURCE_NOT_FOUND : ErrorCode.INTERNAL_ERROR);
            case MethodArgumentTypeMismatchException e -> isPathVariable(e.getParameter())
                    ? Classified.of(ErrorCode.RESOURCE_NOT_FOUND)
                    : Classified.validation(List.of(new ApiFieldError(e.getName(), parameterValueCode(e.getCause(),
                            isRequiredWithoutDefault(e.getParameter()),
                            targetType(e.getParameter(), e.getRequiredType())), null)));
            case TypeMismatchException e -> Classified.validation(List.of(new ApiFieldError(e.getPropertyName(),
                    parameterValueCode(e.getCause(), false, e.getRequiredType()), null)));
            case HttpMessageNotReadableException e -> fromUnreadableBody(e);
            case HttpRequestMethodNotSupportedException e -> Classified.of(ErrorCode.METHOD_NOT_ALLOWED);
            case HttpMediaTypeNotSupportedException e -> Classified.of(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
            // 406 전용 코드가 계약에 없다 — P1-T01 의 처리(400 MALFORMED_REQUEST)를 유지한다(보고 대상).
            case HttpMediaTypeNotAcceptableException e -> Classified.of(ErrorCode.MALFORMED_REQUEST);
            case NoHandlerFoundException e -> Classified.of(ErrorCode.RESOURCE_NOT_FOUND);
            case NoResourceFoundException e -> Classified.of(ErrorCode.RESOURCE_NOT_FOUND);
            case MaxUploadSizeExceededException e -> Classified.of(ErrorCode.PAYLOAD_TOO_LARGE);
            default -> Classified.of(Problems.codeForStatus(statusCode.value()));
        };
    }

    // ── 본문 (Jackson 3) ─────────────────────────────────────────────────────────

    private static Classified fromUnreadableBody(HttpMessageNotReadableException ex) {
        if (ex.getCause() instanceof DatabindException databind) {
            String field = jsonPath(databind.getPath());
            if (databind instanceof PropertyBindingException) {
                // spring.jackson.deserialization.fail-on-unknown-properties=true (계약 additionalProperties: false)
                return Classified.validation(List.of(new ApiFieldError(field, FieldErrorCode.UNKNOWN_FIELD, null)));
            }
            FieldErrorCode code = switch (databind) {
                case InvalidNullException e -> FieldErrorCode.REQUIRED;
                case InvalidTypeIdException e -> FieldErrorCode.INVALID_VALUE;
                // 형식은 맞지만 범위 밖(날짜 1000-01-01 ~ 9999-12-31 — D-063 P4-S-02)
                case OutOfRangeValueException e -> FieldErrorCode.OUT_OF_RANGE;
                // 문자열에 짝 없는 서로게이트(D-080 P6-S-06) — 대상 타입과 무관하게 형식 오류(enum 대상이어도 허용 목록 밖이 아니다)
                case UnpairedSurrogateException e -> FieldErrorCode.INVALID_FORMAT;
                // 강제 변환을 끈 Jackson 이 다른 JSON 유형을 거부한 것(D-063 P4-S-01)도 여기 — InvalidFormatException 포함
                case MismatchedInputException e -> typeMismatch(e);
                case ValueInstantiationException e -> FieldErrorCode.INVALID_VALUE;
                default -> null;
            };
            // 경로가 없으면 특정 필드의 문제가 아니라 본문 전체를 해석할 수 없는 것이다(최상위 타입 불일치, 뒤에 붙은 토큰).
            if (code != null && field != null) {
                return Classified.validation(List.of(new ApiFieldError(field, code, null)));
            }
        }
        return Classified.of(ErrorCode.MALFORMED_REQUEST);
    }

    /**
     * 본문 값의 타입 불일치. enum 대상은 <b>JSON 문자열인데 허용 목록 밖</b>일 때만 {@code INVALID_VALUE} 이고, 숫자(서수)·불리언 같은
     * 다른 JSON 유형이면 다른 타입과 같게 {@code INVALID_FORMAT} 이다(D-063 — {@code category: 2}). 따옴표 친 서수 {@code "2"} 는
     * 문자열이므로 {@code INVALID_VALUE}.
     */
    private static FieldErrorCode typeMismatch(MismatchedInputException ex) {
        Class<?> target = ex.getTargetType();
        if (target != null && target.isEnum() && ex.getCurrentToken() != JsonToken.VALUE_STRING) {
            return FieldErrorCode.INVALID_FORMAT;
        }
        return FieldErrorCodes.forTypeMismatch(target);
    }

    /** Jackson 참조 경로 → 계약 표기 {@code items[1].name}. 비면 null. */
    static String jsonPath(List<JacksonException.Reference> path) {
        StringBuilder field = new StringBuilder();
        for (JacksonException.Reference reference : path) {
            String name = reference.getPropertyName();
            if (name != null) {
                if (!field.isEmpty()) {
                    field.append('.');
                }
                field.append(name);
            } else if (reference.getIndex() >= 0) {
                field.append('[').append(reference.getIndex()).append(']');
            }
        }
        return field.isEmpty() ? null : field.toString();
    }

    // ── Bean Validation · 바인딩 ──────────────────────────────────────────────────

    private static List<ApiFieldError> fromBindingResult(BindingResult result) {
        List<ApiFieldError> errors = new ArrayList<>();
        for (FieldError error : result.getFieldErrors()) {
            errors.add(fromFieldError(error));
        }
        for (ObjectError error : result.getGlobalErrors()) {
            errors.add(fromObjectError(error));
        }
        return errors;
    }

    private static Classified fromMethodValidation(HandlerMethodValidationException ex) {
        if (ex.isForReturnValue()) {
            return Classified.of(ErrorCode.INTERNAL_ERROR); // 응답 값 검증 실패는 서버 결함
        }
        List<ApiFieldError> errors = new ArrayList<>();
        for (ParameterValidationResult result : ex.getParameterValidationResults()) {
            MethodParameter parameter = result.getMethodParameter();
            if (isPathVariable(parameter)) {
                return Classified.of(ErrorCode.RESOURCE_NOT_FOUND); // D-045 — 경로 값의 형식 정보를 드러내지 않는다
            }
            if (result instanceof ParameterErrors parameterErrors) {
                // @Valid 객체(본문 등) — 필드 경로는 그 객체 기준
                for (FieldError error : parameterErrors.getFieldErrors()) {
                    errors.add(fromFieldError(error));
                }
                for (ObjectError error : parameterErrors.getGlobalErrors()) {
                    errors.add(fromObjectError(error));
                }
            } else {
                // 단순 값(쿼리·헤더 등) — 컨테이너 요소의 위반도 파라미터 이름으로 가리킨다(계약: 쿼리는 이름 그대로)
                String name = parameterName(parameter);
                for (MessageSourceResolvable error : result.getResolvableErrors()) {
                    ConstraintViolation<?> violation = unwrapViolation(result, error);
                    errors.add(new ApiFieldError(name,
                            FieldErrorCodes.forConstraint(constraintName(error), violation), error.getDefaultMessage()));
                }
            }
        }
        for (MessageSourceResolvable error : ex.getCrossParameterValidationResults()) {
            errors.add(new ApiFieldError(null, FieldErrorCodes.forConstraint(constraintName(error), null),
                    error.getDefaultMessage()));
        }
        return Classified.validation(errors);
    }

    private static ApiFieldError fromFieldError(FieldError error) {
        if (error.contains(TypeMismatchException.class)) {
            // 바인딩 실패의 기본 메시지에는 거부된 값이 들어 있다 — 쓰지 않는다.
            Class<?> requiredType = error.unwrap(TypeMismatchException.class).getRequiredType();
            return new ApiFieldError(error.getField(), FieldErrorCodes.forTypeMismatch(requiredType), null);
        }
        if (error.isBindingFailure()) {
            return new ApiFieldError(error.getField(), FieldErrorCodes.forConstraint(error.getCode(), null), null);
        }
        ConstraintViolation<?> violation =
                error.contains(ConstraintViolation.class) ? error.unwrap(ConstraintViolation.class) : null;
        return new ApiFieldError(error.getField(), FieldErrorCodes.forConstraint(error.getCode(), violation),
                error.getDefaultMessage());
    }

    private static ApiFieldError fromObjectError(ObjectError error) {
        ConstraintViolation<?> violation =
                error.contains(ConstraintViolation.class) ? error.unwrap(ConstraintViolation.class) : null;
        return new ApiFieldError(null, FieldErrorCodes.forConstraint(error.getCode(), violation),
                error.getDefaultMessage());
    }

    private static ConstraintViolation<?> unwrapViolation(ParameterValidationResult result,
            MessageSourceResolvable error) {
        try {
            return result.unwrap(error, ConstraintViolation.class);
        } catch (IllegalArgumentException notAViolation) {
            return null;
        }
    }

    /** 메시지 코드 중 가장 일반적인 것(마지막) = 제약 이름(예: "Min"). */
    private static String constraintName(MessageSourceResolvable error) {
        String[] codes = error.getCodes();
        return codes == null || codes.length == 0 ? null : codes[codes.length - 1];
    }

    // ── 파라미터 ─────────────────────────────────────────────────────────────────

    /**
     * 쿼리 값 변환 실패의 코드 (D-086 P7-S-02·03·05). 편집기가 사유를 밝힌 거부({@link RejectedQueryValueException})는 그 사유로 — 빈 값은 필수
     * (기본값 없음) 파라미터면 보내지 않은 것과 같은 {@code REQUIRED}, 그 밖에는 {@code INVALID_FORMAT}, 범위 밖 날짜는 {@code OUT_OF_RANGE}.
     * 그 밖의 변환 실패는 형식 오류(enum 대상이면 허용 값 밖 {@code INVALID_VALUE}).
     */
    private static FieldErrorCode parameterValueCode(Throwable cause, boolean requiredWithoutDefault, Class<?> target) {
        if (cause instanceof RejectedQueryValueException rejected) {
            return switch (rejected.reason()) {
                case EMPTY -> requiredWithoutDefault ? FieldErrorCode.REQUIRED : FieldErrorCode.INVALID_FORMAT;
                case OUT_OF_RANGE -> FieldErrorCode.OUT_OF_RANGE;
            };
        }
        return FieldErrorCodes.forTypeMismatch(target);
    }

    /** {@code @RequestParam} 이 필수이고 기본값이 없는가(예: 댓글 삭제의 {@code version}). */
    private static boolean isRequiredWithoutDefault(MethodParameter parameter) {
        if (parameter == null || !(parameter.getParameterAnnotation(RequestParam.class) instanceof RequestParam param)) {
            return false;
        }
        return param.required() && ValueConstants.DEFAULT_NONE.equals(param.defaultValue()) && !parameter.isOptional();
    }

    private static boolean isPathVariable(MethodParameter parameter) {
        return parameter != null && parameter.hasParameterAnnotation(PathVariable.class);
    }

    /** 응답의 {@code field} 는 Java 이름이 아니라 HTTP 이름이다({@code @RequestParam("q") String query} → "q"). */
    private static String parameterName(MethodParameter parameter) {
        String name = null;
        if (parameter.getParameterAnnotation(RequestParam.class) instanceof RequestParam a) {
            name = a.name().isEmpty() ? a.value() : a.name();
        } else if (parameter.getParameterAnnotation(RequestHeader.class) instanceof RequestHeader a) {
            name = a.name().isEmpty() ? a.value() : a.name();
        } else if (parameter.getParameterAnnotation(RequestPart.class) instanceof RequestPart a) {
            name = a.name().isEmpty() ? a.value() : a.name();
        } else if (parameter.getParameterAnnotation(CookieValue.class) instanceof CookieValue a) {
            name = a.name().isEmpty() ? a.value() : a.name();
        }
        return name == null || name.isEmpty() ? parameter.getParameterName() : name;
    }

    /** 변환 대상 타입 — 컬렉션·배열이면 요소 타입(반복 쿼리 {@code ?priority=A&priority=B} 의 enum 판단용). */
    private static Class<?> targetType(MethodParameter parameter, Class<?> requiredType) {
        if (parameter == null) {
            return requiredType;
        }
        ResolvableType type = ResolvableType.forMethodParameter(parameter.nestedIfOptional());
        if (type.isArray()) {
            return type.getComponentType().resolve(requiredType);
        }
        if (Collection.class.isAssignableFrom(type.toClass())) {
            return type.asCollection().resolveGeneric(0);
        }
        return type.resolve(requiredType);
    }
}
