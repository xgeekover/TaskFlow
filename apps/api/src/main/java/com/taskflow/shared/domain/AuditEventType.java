package com.taskflow.shared.domain;

/**
 * 감사 로그 {@code audit_logs.event_type} 허용 목록 — 정본은 스키마 명세 §2.5 의 표(20개, D-027·D-027a·D-051·D-053 승인).
 * 표와 이 enum 은 같아야 한다(테스트가 개수·이름을 검사한다). 이벤트를 늘리면 명세 표를 먼저 고친다. DB CHECK 는 형식만 본다.
 */
public enum AuditEventType {
    LOGIN_SUCCEEDED,
    LOGIN_FAILED,
    LOGOUT,
    PASSWORD_CHANGED,
    PASSWORD_RESET_REQUESTED,
    PASSWORD_RESET_COMPLETED,
    WORKSPACE_MEMBER_ADDED,
    WORKSPACE_MEMBER_ADD_REJECTED,
    WORKSPACE_MEMBER_ROLE_CHANGED,
    WORKSPACE_MEMBER_REMOVED,
    PROJECT_MEMBER_ADDED,
    PROJECT_MEMBER_ROLE_CHANGED,
    PROJECT_MEMBER_REMOVED,
    PROJECT_ARCHIVED,
    PROJECT_RESTORED,
    TASK_ARCHIVED,
    TASK_RESTORED,
    CUSTOM_FIELD_ARCHIVED,
    ATTACHMENT_DELETED,
    COMMENT_DELETED
}
