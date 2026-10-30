package com.taskflow.task.domain;

/**
 * {@code UPDATED} 활동에서 바뀐 항목 (계약 {@code TaskActivityField}). 한 수정에서 여러 항목이 바뀌면 항목마다 한 건씩, 이 나열 순서로
 * 기록한다.
 */
public enum TaskActivityField {
    TITLE,
    DESCRIPTION,
    STATUS,
    ASSIGNEE,
    PARTICIPANTS,
    PRIORITY,
    START_DATE,
    DUE_DATE,
    PARENT_TASK,
    MILESTONE,
    CUSTOM_FIELD
}
