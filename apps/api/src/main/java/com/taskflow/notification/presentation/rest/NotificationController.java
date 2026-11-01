package com.taskflow.notification.presentation.rest;

import com.taskflow.notification.application.NotificationQueryService;
import com.taskflow.notification.application.NotificationService;
import com.taskflow.notification.presentation.rest.NotificationResponses.NotificationResponse;
import com.taskflow.notification.presentation.rest.NotificationResponses.UnreadNotificationCountResponse;
import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.presentation.rest.PageResponse;
import com.taskflow.shared.presentation.web.Actors;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 알림 (계약 {@code listNotifications}·{@code getUnreadNotificationCount}·{@code markNotificationRead}·
 * {@code markAllNotificationsRead}, ADR-012 §3.7) — 언제나 본인 것만, 지금 접근할 수 있는 프로젝트의 것만. 전달은 60초 폴링(D-026 —
 * 배지는 미읽음 수 전용 조회를 부른다). 목록 정렬은 고정이라 {@code sort} 를 받지 않는다(D-048 A-22).
 */
@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {

    private final NotificationQueryService queries;
    private final NotificationService notifications;

    public NotificationController(NotificationQueryService queries, NotificationService notifications) {
        this.queries = queries;
        this.notifications = notifications;
    }

    /** 내 알림 페이지 — {@code createdAt desc → id desc}, {@code unreadOnly=true} 면 읽지 않은 것만. */
    @GetMapping
    PageResponse<NotificationResponse> listNotifications(@AuthenticationPrincipal AuthenticatedUser actor,
            @RequestParam(defaultValue = "false") boolean unreadOnly,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.of(queries.list(Actors.require(actor).userId(), unreadOnly, page, size),
                NotificationResponse::from);
    }

    /** 미읽음 수(헤더 배지) — 집계 대상은 목록과 같다. */
    @GetMapping("/unread-count")
    UnreadNotificationCountResponse getUnreadNotificationCount(@AuthenticationPrincipal AuthenticatedUser actor) {
        return new UnreadNotificationCountResponse(queries.unreadCount(Actors.require(actor).userId()));
    }

    /** 하나 읽음 — 204 멱등. 남의 알림·없는 알림·지금 볼 수 없는 알림은 같은 404. */
    @PostMapping("/{notificationId}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void markNotificationRead(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID notificationId) {
        notifications.markRead(Actors.require(actor).userId(), notificationId);
    }

    /** 요청 시점까지 생성된 내 알림(지금 보이는 것)을 모두 읽음 — 204 멱등. */
    @PostMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void markAllNotificationsRead(@AuthenticationPrincipal AuthenticatedUser actor) {
        notifications.markAllRead(Actors.require(actor).userId());
    }
}
