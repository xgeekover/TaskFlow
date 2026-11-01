package com.taskflow.milestone.domain;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;

/**
 * 마일스톤 규칙 (D-023·D-048 A-23·D-049, 계약 {@code createMilestone}·{@code restoreMilestone}) — 순수 Java(D-029). 집합 규칙(활성
 * 500)은 호출자가 프로젝트 행을 배타 잠금한 뒤 잠근 값으로 판정한다(ADR-011 §3.4 — 생성·복원 경쟁에서도 상한을 넘지 않는다, README
 * §4.1). 문자열 길이·요청 목록 길이(이름 100·설명 2000·{@code taskIds} 100)는 요청만으로 판정되는 400 이라 presentation 의 제약이다.
 */
public final class MilestonePolicies {

    /** 프로젝트당 활성(보관되지 않은) 마일스톤 — 보관된 것은 세지 않는다(D-048 A-23, README §4.1). 넘으면 422 {@code LIMIT_EXCEEDED}. */
    public static final int MAX_ACTIVE_PER_PROJECT = 500;

    private MilestonePolicies() {
    }

    /**
     * 하나 더(생성·복원) 활성으로 둘 수 있는가.
     *
     * @param activeCount 그 프로젝트의 지금 활성 마일스톤 수(잠근 뒤 센 값)
     * @throws DomainException 422 {@code LIMIT_EXCEEDED} — 이미 {@value #MAX_ACTIVE_PER_PROJECT}개일 때
     */
    public static void requireBelowActiveLimit(int activeCount) {
        if (activeCount >= MAX_ACTIVE_PER_PROJECT) {
            throw new DomainException(ErrorCode.LIMIT_EXCEEDED,
                    "The project already has the maximum number of active milestones.");
        }
    }
}
