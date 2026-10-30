package com.taskflow.task.domain;

/**
 * Task 우선순위 (D-016, 계약 {@code Priority}). 기본 {@code NONE}. 정렬 랭크는 나열 순서다(NONE < LOW < MEDIUM < HIGH < URGENT) —
 * 코드 문자열의 알파벳 순과 다르므로 SQL 정렬은 {@link #rank()} 로 만든 식을 쓴다.
 */
public enum Priority {
    NONE,
    LOW,
    MEDIUM,
    HIGH,
    URGENT;

    public static final Priority DEFAULT = NONE;

    /** 정렬 랭크(0 = NONE … 4 = URGENT). */
    public int rank() {
        return ordinal();
    }
}
