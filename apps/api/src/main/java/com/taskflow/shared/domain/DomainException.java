package com.taskflow.shared.domain;

import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * 오류 코드 기반 도메인 예외. 전역 예외 처리기가 {@link ErrorCode} 의 HTTP 상태로 problem+json 응답을 만든다.
 *
 * <p>problem 본문의 필드는 계약 {@code Problem} 스키마로 고정돼 있다(임의 확장 필드 없음 — D-010·D-028). 이 예외가 실어
 * 나를 수 있는 것은 그 스키마의 필드뿐이다:
 * <ul>
 *   <li>{@code detail} — 그대로 응답 본문의 {@code detail} 로 나간다. 비밀번호·토큰·SQL·내부 식별자를 넣지 않는다.</li>
 *   <li>{@code fieldViolations} — 응답의 {@code fieldErrors}.</li>
 *   <li>{@code currentVersion} — {@link ErrorCode#VERSION_CONFLICT} 에만, 그리고 반드시 있다(D-009). {@link #versionConflict}
 *       로만 만든다.</li>
 * </ul>
 */
public class DomainException extends RuntimeException {

    private final ErrorCode errorCode;
    private final List<FieldViolation> fieldViolations;
    private final Long currentVersion;

    public DomainException(ErrorCode errorCode, String detail) {
        this(errorCode, detail, List.of());
    }

    public DomainException(ErrorCode errorCode, String detail, List<FieldViolation> fieldViolations) {
        this(errorCode, detail, fieldViolations, null);
        if (errorCode == ErrorCode.VERSION_CONFLICT) {
            throw new IllegalArgumentException(
                    "VERSION_CONFLICT 는 DomainException.versionConflict(detail, currentVersion) 로 만든다 — currentVersion 필수 (D-009)");
        }
    }

    private DomainException(ErrorCode errorCode, String detail, List<FieldViolation> fieldViolations,
            Long currentVersion) {
        super(Objects.requireNonNull(detail, "detail"));
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
        this.fieldViolations = List.copyOf(fieldViolations);
        this.currentVersion = currentVersion;
    }

    /** 409 VERSION_CONFLICT — 서버에 있는 현재 {@code version} 을 함께 알린다(D-009, 계약 {@code Problem.currentVersion}). */
    public static DomainException versionConflict(String detail, long currentVersion) {
        if (currentVersion < 0) {
            throw new IllegalArgumentException("currentVersion 은 0 이상이다: " + currentVersion);
        }
        return new DomainException(ErrorCode.VERSION_CONFLICT, detail, List.of(), currentVersion);
    }

    public ErrorCode errorCode() {
        return errorCode;
    }

    /** 클라이언트에 보여도 되는 설명. */
    public String detail() {
        return getMessage();
    }

    public List<FieldViolation> fieldViolations() {
        return fieldViolations;
    }

    /** VERSION_CONFLICT 이면 서버의 현재 version, 그 밖에는 비어 있다. */
    public OptionalLong currentVersion() {
        return currentVersion == null ? OptionalLong.empty() : OptionalLong.of(currentVersion);
    }
}
