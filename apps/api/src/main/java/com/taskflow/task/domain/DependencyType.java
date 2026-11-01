package com.taskflow.task.domain;

/**
 * 의존성 유형 (D-022, 계약 {@code DependencyType}). MVP 는 Finish-to-Start 만 — 선행이 끝나야 후행을 시작한다. DB 는
 * {@code ck_task_dependencies__type} 고정값으로 같은 목록을 강제한다(유형을 늘리면 CHECK 목록을 바꾸는 마이그레이션 — ADR-009 §7).
 */
public enum DependencyType {
    FINISH_TO_START;

    /** 요청에서 생략하면 이 유형(계약 {@code AddTaskDependencyRequest.type}). */
    public static final DependencyType DEFAULT = FINISH_TO_START;
}
