package com.taskflow.workflow.domain;

import java.util.List;

/**
 * 프로젝트를 만들 때 시드하는 기본 상태 4종 (D-015, FR-141) — 이 순서가 보드 열 순서({@code position} 0..3)다. 기본 상태는 "할 일"
 * 하나(NOT_STARTED). 색은 지정하지 않는다(null = 기본 색). 상태 편집(이름·순서·색·추가·보관)은 Phase 4.
 */
public final class DefaultStatuses {

    /** 시드 한 줄. */
    public record Seed(StatusCategory category, String nameKo, String nameEn, boolean isDefault) {
    }

    public static final List<Seed> SEEDS = List.of(
            new Seed(StatusCategory.NOT_STARTED, "할 일", "To Do", true),
            new Seed(StatusCategory.IN_PROGRESS, "진행 중", "In Progress", false),
            new Seed(StatusCategory.DONE, "완료", "Done", false),
            new Seed(StatusCategory.CANCELLED, "취소", "Cancelled", false));

    private DefaultStatuses() {
    }
}
