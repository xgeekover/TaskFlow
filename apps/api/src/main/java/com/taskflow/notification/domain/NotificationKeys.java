package com.taskflow.notification.domain;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * 알림 dedupe 키 (D-073 — ADR-012 §3.4 의 Proposed 확정, D-026·D-052, 계약 README §17.4-12). 키는 <b>사건마다</b> 하나라 같은 사건을
 * 두 번 처리해도 수신자당 한 건이다({@code UNIQUE(recipient_id, dedupe_key)}). 컬럼은 {@code utf8mb4_nopad_bin}(D-035 — 대소문자·끝 공백
 * 차이를 다른 키로 본다), UUID 는 소문자 하이픈 형식, 날짜는 {@code YYYY-MM-DD}.
 *
 * <table>
 *   <caption>키</caption>
 *   <tr><th>유형</th><th>키</th><th>의미</th></tr>
 *   <tr><td>{@code TASK_ASSIGNED}</td><td>{@code task_assigned:<taskId>:<activityId>}</td><td>배정 활동 행이 사건의 원천 — 해제 뒤
 *       재배정은 새 알림</td></tr>
 *   <tr><td>{@code TASK_COMMENTED}</td><td>{@code commented:<commentId>}</td><td>댓글 하나에 수신자당 하나</td></tr>
 *   <tr><td>{@code COMMENT_REPLIED}</td><td>{@code replied:<commentId>}</td><td>대댓글 하나에 하나</td></tr>
 *   <tr><td>{@code TASK_DUE_SOON}</td><td>{@code due_soon:<taskId>:<dueDate>}</td><td>마감일당 한 번 — 마감일이 바뀌면 새로</td></tr>
 *   <tr><td>{@code TASK_OVERDUE}</td><td>{@code overdue:<taskId>:<dueDate>}</td><td>상동</td></tr>
 * </table>
 */
public final class NotificationKeys {

    /** 컬럼 길이 {@code VARCHAR(200)}. */
    public static final int MAX_LENGTH = 200;

    private NotificationKeys() {
    }

    public static String taskAssigned(UUID taskId, UUID activityId) {
        return "task_assigned:" + id(taskId) + ":" + id(activityId);
    }

    public static String commented(UUID commentId) {
        return "commented:" + id(commentId);
    }

    public static String replied(UUID commentId) {
        return "replied:" + id(commentId);
    }

    public static String dueSoon(UUID taskId, LocalDate dueDate) {
        return "due_soon:" + id(taskId) + ":" + Objects.requireNonNull(dueDate, "dueDate");
    }

    public static String overdue(UUID taskId, LocalDate dueDate) {
        return "overdue:" + id(taskId) + ":" + Objects.requireNonNull(dueDate, "dueDate");
    }

    /** {@link UUID#toString()} 은 소문자 하이픈 형식이다(D-006 — 응답의 ID 와 같다). */
    private static String id(UUID id) {
        return Objects.requireNonNull(id, "id").toString();
    }
}
