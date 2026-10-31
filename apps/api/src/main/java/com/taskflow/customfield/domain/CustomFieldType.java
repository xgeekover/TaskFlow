package com.taskflow.customfield.domain;

/**
 * 사용자 정의 필드 유형 (D-021, 계약 {@code CustomFieldType}·{@code CustomFieldValueInput.fieldType}). 필드를 만든 뒤 유형은 바뀌지
 * 않는다(값 손상 방지). 유형마다 값 테이블이 따로 있다(스키마 명세 §2.22~2.29 — {@code customfield} 모듈 소유, D-046).
 *
 * <ul>
 *   <li>{@code TEXT} — 문자열 1~5,000자(공백뿐 금지)</li>
 *   <li>{@code NUMBER} — JSON number, 유효 숫자 15자리 이하·소수점 이하 9자리 이하(D-021b)</li>
 *   <li>{@code DATE} — {@code YYYY-MM-DD}</li>
 *   <li>{@code DATETIME} — UTC {@code Z}, 소수 초 최대 6자리(D-048 A-19)</li>
 *   <li>{@code BOOLEAN}</li>
 *   <li>{@code SINGLE_SELECT} — 그 필드의 활성 옵션 ID 하나</li>
 *   <li>{@code MULTI_SELECT} — 그 필드의 활성 옵션 ID 1~50개(중복 없음)</li>
 *   <li>{@code USER} — 프로젝트의 명시적 구성원 ID 하나</li>
 * </ul>
 */
public enum CustomFieldType {
    TEXT,
    NUMBER,
    DATE,
    DATETIME,
    BOOLEAN,
    SINGLE_SELECT,
    MULTI_SELECT,
    USER;

    /** 옵션을 가지는 선택형인가 — 옵션은 이 두 유형에만 만들 수 있다(계약 {@code createCustomField}·{@code createCustomFieldOption}). */
    public boolean selectable() {
        return this == SINGLE_SELECT || this == MULTI_SELECT;
    }
}
