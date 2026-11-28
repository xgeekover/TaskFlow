package com.taskflow.shared.domain;

/** 감사 로그 {@code audit_logs.target_type} — 스키마 명세 §2.5 표의 대상 종류. */
public enum AuditTargetType {
    USER,
    PROJECT,
    TASK,
    CUSTOM_FIELD,
    ATTACHMENT,
    COMMENT,
    WIKI_PAGE,
    WIKI_FILE
}
