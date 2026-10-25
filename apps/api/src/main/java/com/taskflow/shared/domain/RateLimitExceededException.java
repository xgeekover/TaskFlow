package com.taskflow.shared.domain;

/**
 * 429 {@code RATE_LIMITED} — 응답 헤더 {@code Retry-After}(초, 1 이상)를 함께 알린다(D-012·D-031, 계약
 * {@code components.headers.RetryAfter}). 본문에는 남은 시도 수 같은 내부 정보를 싣지 않는다(테스트 전략 R-08).
 */
public class RateLimitExceededException extends DomainException {

    private final long retryAfterSeconds;

    public RateLimitExceededException(long retryAfterSeconds) {
        super(ErrorCode.RATE_LIMITED, ErrorCode.RATE_LIMITED.defaultDetail());
        if (retryAfterSeconds < 1) {
            throw new IllegalArgumentException("Retry-After 는 1초 이상이다: " + retryAfterSeconds);
        }
        this.retryAfterSeconds = retryAfterSeconds;
    }

    /** 다시 시도해도 되는 시점까지 남은 초(올림, 최소 1). */
    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
