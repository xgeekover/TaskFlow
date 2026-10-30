package com.taskflow.task.domain;

/** 활동 이력 종류 (D-027, 계약 {@code TaskActivityType}). DB 는 형식만 검사한다({@code ck_task_activities__type_format}). */
public enum TaskActivityType {
    CREATED,
    UPDATED,
    ARCHIVED,
    RESTORED,
    DEPENDENCY_ADDED,
    DEPENDENCY_REMOVED,
    ATTACHMENT_ADDED,
    ATTACHMENT_DELETED
}
