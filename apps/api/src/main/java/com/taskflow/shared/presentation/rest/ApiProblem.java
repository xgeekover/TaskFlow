package com.taskflow.shared.presentation.rest;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.taskflow.shared.domain.ErrorCode;
import java.util.List;
import java.util.Objects;

/**
 * RFC 9457 problem 본문 (D-010) — 계약 {@code Problem} 스키마와 정확히 같은 9개 필드. {@code application/problem+json} 으로
 * 직렬화된다.
 *
 * <p>모든 필드가 항상 존재한다(값이 없으면 null, {@code fieldErrors} 는 빈 배열 — D-028). {@code currentVersion} 은
 * {@code VERSION_CONFLICT} 일 때만 값을 가질 수 있고 그 밖에는 항상 null 로 나간다. 계약에 없는 확장 필드는 두지 않는다.
 * Spring 의 {@code ProblemDetail} 은 Jackson mixin 이 {@code NON_EMPTY} 라 빈 {@code fieldErrors}·null 필드가 빠지므로 쓰지
 * 않는다.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@JsonPropertyOrder({"type", "title", "status", "detail", "instance", "code", "fieldErrors", "traceId", "currentVersion"})
public final class ApiProblem {

    /** 계약 {@code Problem.detail.maxLength}. */
    static final int MAX_DETAIL_LENGTH = 2000;

    private final ErrorCode code;
    private final String detail;
    private final String instance;
    private final List<ApiFieldError> fieldErrors;
    private final String traceId;
    private final Long currentVersion;

    public ApiProblem(ErrorCode code, String detail, String instance, List<ApiFieldError> fieldErrors, String traceId,
            Long currentVersion) {
        this.code = Objects.requireNonNull(code, "code");
        if (currentVersion != null && (code != ErrorCode.VERSION_CONFLICT || currentVersion < 0)) {
            throw new IllegalArgumentException(
                    "currentVersion 은 VERSION_CONFLICT 에만, 0 이상으로 둔다: " + code + " / " + currentVersion);
        }
        this.detail = detail == null ? null : Problems.truncate(detail, MAX_DETAIL_LENGTH);
        this.instance = Objects.requireNonNull(instance, "instance");
        this.fieldErrors = List.copyOf(fieldErrors);
        this.traceId = Objects.requireNonNull(traceId, "traceId");
        this.currentVersion = currentVersion;
    }

    public String getType() {
        return code.type();
    }

    public String getTitle() {
        return code.title();
    }

    public int getStatus() {
        return code.httpStatus();
    }

    public String getDetail() {
        return detail;
    }

    public String getInstance() {
        return instance;
    }

    public String getCode() {
        return code.name();
    }

    public List<ApiFieldError> getFieldErrors() {
        return fieldErrors;
    }

    public String getTraceId() {
        return traceId;
    }

    public Long getCurrentVersion() {
        return currentVersion;
    }
}
