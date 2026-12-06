package com.taskflow.shared.domain;

import java.util.Locale;

/**
 * API 오류 코드 목록 (D-010). 정본은 {@code contracts/openapi.yaml} 의 {@code ErrorCode} enum(56개 — 위키 둘 D-127 포함)이며, 이름·순서·HTTP
 * 상태는 그 스키마 설명 표와 같다. 같은지는 계약 드리프트 테스트가 검사한다 (D-028 ④ — 이름 집합과 코드별 HTTP 상태).
 * 코드를 더하거나 바꾸려면 Queen 승인 → 계약 → 이 enum → 프런트 매핑 순서로 함께 바꾼다.
 *
 * <p>각 코드는 HTTP 상태 하나와 고정 제목(RFC 9457 {@code title}, 개발자용 영어 — D-043)을 가진다. 순수 Java 값이라
 * 도메인 계층 규칙(D-029)을 어기지 않는다.
 */
public enum ErrorCode {

    // 400 — 요청 자체의 오류
    VALIDATION_FAILED(400, "Validation failed", "Request validation failed."),
    MALFORMED_REQUEST(400, "Malformed request", "The request could not be read or is malformed."),
    PASSWORD_POLICY_VIOLATION(400, "Password policy violation", "The new password does not satisfy the password policy."),
    PASSWORD_RESET_TOKEN_INVALID(400, "Invalid password reset token",
            "The password reset token is invalid, expired, or already used."),
    CURRENT_PASSWORD_MISMATCH(400, "Current password mismatch", "The current password is incorrect."),
    // 401 / 403 / 404 / 405
    AUTHENTICATION_REQUIRED(401, "Authentication required", "Authentication is required to access this resource."),
    INVALID_CREDENTIALS(401, "Invalid credentials", "The email or password is incorrect."),
    ACCESS_DENIED(403, "Access denied", "You do not have permission to perform this action."),
    CSRF_INVALID(403, "Invalid CSRF token", "The CSRF token is missing or invalid."),
    RESOURCE_NOT_FOUND(404, "Resource not found", "The requested resource was not found."),
    METHOD_NOT_ALLOWED(405, "Method not allowed", "The HTTP method is not supported for this resource."),
    // 409 — 리소스의 현재 상태와 충돌
    VERSION_CONFLICT(409, "Version conflict", "The resource was modified by another request."),
    EMAIL_ALREADY_REGISTERED(409, "Email already registered", "The email address is already registered."),
    MEMBER_ALREADY_EXISTS(409, "Member already exists", "The user is already a member."),
    DEPENDENCY_ALREADY_EXISTS(409, "Dependency already exists", "The task dependency already exists."),
    CUSTOM_FIELD_KEY_DUPLICATE(409, "Custom field key duplicate",
            "A custom field with the same key already exists in the project."),
    TASK_ALREADY_IN_MILESTONE(409, "Task already in milestone", "The task is already linked to another milestone."),
    PROJECT_ARCHIVED(409, "Project archived", "The project is archived and read-only."),
    TASK_ARCHIVED(409, "Task archived", "The task is archived and read-only."),
    PARENT_ARCHIVED(409, "Parent task archived", "The parent task is archived."),
    STATUS_ARCHIVED(409, "Status archived", "The workflow status is archived."),
    MILESTONE_ARCHIVED(409, "Milestone archived", "The milestone is archived."),
    COMMENT_DELETED(409, "Comment deleted", "The comment has been deleted."),
    // 413 / 415
    PAYLOAD_TOO_LARGE(413, "Payload too large", "The request payload is too large."),
    UNSUPPORTED_MEDIA_TYPE(415, "Unsupported media type", "The request content type is not supported."),
    FILE_TYPE_NOT_ALLOWED(415, "File type not allowed", "The file type is not allowed."),
    // 422 — 형식은 맞지만 도메인 규칙 위반
    USER_NOT_REGISTERED(422, "User not registered", "No registered user has the given email address."),
    NOT_WORKSPACE_MEMBER(422, "Not a workspace member", "The user is not a member of the workspace."),
    LAST_OWNER_REQUIRED(422, "Last owner required", "The workspace must keep at least one owner."),
    PROJECT_OWNER_NOT_MANAGER(422, "Project owner must be a manager",
            "The project owner must be an explicit manager of the project."),
    PERSONAL_WORKSPACE_RESTRICTED(422, "Personal workspace restricted",
            "This action is not allowed in a personal workspace."),
    TEAM_NOT_IN_WORKSPACE(422, "Team not in workspace", "The team does not belong to the workspace."),
    LIMIT_EXCEEDED(422, "Limit exceeded", "The maximum number of items has been reached."),
    INVALID_STATUS(422, "Invalid status", "The status is not an active status of this project."),
    INVALID_DEFAULT_STATUS(422, "Invalid default status", "The default status rule is violated."),
    STATUS_REPLACEMENT_REQUIRED(422, "Status replacement required",
            "A replacement status is required because tasks still use this status."),
    LAST_ACTIVE_STATUS(422, "Last active status", "The last active status of a project cannot be archived."),
    TRANSITION_NOT_ALLOWED(422, "Transition not allowed", "The status transition is not allowed."),
    INVALID_PARENT_TASK(422, "Invalid parent task", "The parent task is not valid for this task."),
    ASSIGNEE_NOT_ALLOWED(422, "Assignee not allowed",
            "The assignee must be an explicit manager or member of the project."),
    PARTICIPANT_NOT_ALLOWED(422, "Participant not allowed", "A participant is not a member of the project."),
    INVALID_SCHEDULE(422, "Invalid schedule", "The start date must not be after the due date."),
    SCHEDULE_DERIVED(422, "Schedule derived",
            "The dates of a summary task are derived from its subtasks and cannot be set."),
    DEPENDENCY_CYCLE(422, "Dependency cycle", "The dependency would create a cycle."),
    TASK_NOT_IN_PROJECT(422, "Task not in project", "The task does not belong to the project."),
    CUSTOM_FIELD_NOT_IN_PROJECT(422, "Custom field not in project",
            "The custom field is not an active custom field of the project."),
    CUSTOM_FIELD_TYPE_MISMATCH(422, "Custom field type mismatch",
            "The value or operation does not match the custom field type."),
    CUSTOM_FIELD_OPTION_INVALID(422, "Invalid custom field option",
            "The option is not an active option of the custom field."),
    CUSTOM_FIELD_ARCHIVED(409, "Custom field archived", "The custom field is archived."),
    CUSTOM_FIELD_REQUIRED(422, "Custom field required", "Required custom field values are missing."),
    CUSTOM_FIELD_VALUE_INVALID(422, "Invalid custom field value", "The custom field value is not valid for the project."),
    INVALID_PARENT_COMMENT(422, "Invalid parent comment",
            "The parent comment must be a top-level comment of the same task."),
    PREVIEW_NOT_SUPPORTED(422, "Preview not supported", "Preview is only available for raster images."),
    WIKI_MOVE_INVALID(422, "Invalid wiki page move",
            "A wiki page cannot be moved under itself or one of its descendants."),
    WIKI_FILE_REFERENCE_INVALID(422, "Invalid wiki file reference",
            "The content references a file that is not a wiki file of this workspace."),
    // 429 / 500
    RATE_LIMITED(429, "Too many requests", "Too many requests. Try again later."),
    INTERNAL_ERROR(500, "Internal error", "An unexpected error occurred.");

    private static final String TYPE_PREFIX = "urn:taskflow:problem:";

    private final int httpStatus;
    private final String title;
    private final String defaultDetail;

    ErrorCode(int httpStatus, String title, String defaultDetail) {
        this.httpStatus = httpStatus;
        this.title = title;
        this.defaultDetail = defaultDetail;
    }

    public int httpStatus() {
        return httpStatus;
    }

    /** RFC 9457 {@code title} — 같은 코드에서는 항상 같다. */
    public String title() {
        return title;
    }

    /** 발생 건별 설명이 따로 없을 때 쓰는 일반 문장. 내부 정보(예외 메시지·SQL)를 담지 않는다. */
    public String defaultDetail() {
        return defaultDetail;
    }

    /** RFC 9457 {@code type}: {@code urn:taskflow:problem:<소문자 kebab>} (D-010). */
    public String type() {
        return TYPE_PREFIX + name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
