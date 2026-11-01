package com.taskflow.support.api;

import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.List;
import java.util.Map;

/**
 * 알림 오퍼레이션과 Task 활동 이력을 <b>실제 API 로</b> 부르는 테스트 단계(P6-T03) — 응답은 {@link Client} 가 계약으로 검증한다. 성공을
 * 기대하는 단계만 상태를 단언하고, 오류를 보려는 테스트는 {@code browser()} 로 직접 부른다.
 */
public final class NotificationApi {

    public static final String NOTIFICATIONS = "/api/v1/notifications";
    public static final String UNREAD_COUNT = NOTIFICATIONS + "/unread-count";
    public static final String READ_ALL = NOTIFICATIONS + "/read-all";

    private NotificationApi() {
    }

    public static String readPath(String notificationId) {
        return NOTIFICATIONS + "/" + notificationId + "/read";
    }

    public static String activitiesPath(String taskId) {
        return TaskApi.taskPath(taskId) + "/activities";
    }

    /** 내 알림 첫 페이지(최대 100건 — 200 단언). */
    public static List<Map<String, Object>> notifications(RegisteredUser recipient) {
        return recipient.browser().get(NOTIFICATIONS + "?size=100").expectStatus(200).json("$.items");
    }

    /** 내 알림 중 그 Task 의 것(최신순). */
    public static List<Map<String, Object>> notificationsFor(RegisteredUser recipient, String taskId) {
        return notifications(recipient).stream().filter(item -> taskId.equals(taskIdOf(item))).toList();
    }

    /** 미읽음 수(200 단언). */
    public static int unreadCount(RegisteredUser recipient) {
        return recipient.browser().get(UNREAD_COUNT).expectStatus(200).json("$.count");
    }

    /** 하나 읽음(응답은 단언하지 않는다). */
    public static ApiResponse markRead(RegisteredUser recipient, String notificationId) {
        return recipient.browser().post(readPath(notificationId));
    }

    /** 모두 읽음(응답은 단언하지 않는다). */
    public static ApiResponse markAllRead(RegisteredUser recipient) {
        return recipient.browser().post(READ_ALL);
    }

    /** 활동 이력 첫 페이지(최대 100건, 기본 최신순 — 200 단언). */
    public static List<Map<String, Object>> activities(RegisteredUser viewer, String taskId) {
        return viewer.browser().get(activitiesPath(taskId) + "?size=100").expectStatus(200).json("$.items");
    }

    @SuppressWarnings("unchecked")
    public static String taskIdOf(Map<String, Object> notification) {
        Map<String, Object> task = (Map<String, Object>) notification.get("task");
        return task == null ? null : (String) task.get("id");
    }
}
