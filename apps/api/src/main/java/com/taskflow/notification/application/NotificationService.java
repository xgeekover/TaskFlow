package com.taskflow.notification.application;

import com.taskflow.notification.application.port.NotificationRepository;
import com.taskflow.notification.application.port.NotificationRepository.OwnedNotification;
import com.taskflow.project.application.ProjectAccessService;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 알림 읽음 처리 (계약 {@code markNotificationRead}·{@code markAllNotificationsRead}, ADR-012 §3.7) — 둘 다 204·멱등, 알림은
 * {@code version} 대상이 아니다.
 *
 * <ul>
 *   <li>하나: <b>본인 알림이고 지금 볼 수 있을 때만</b>(목록·미읽음 수와 같은 접근 필터 — D-046). 남의 알림·없는 ID·접근을 잃은 프로젝트의
 *       알림은 모두 같은 404 다(본문이 무작위 UUID 와 같다 — 존재 비노출). 이미 읽었으면 그대로 204(처음 읽은 시각 유지).</li>
 *   <li>모두: 요청 시점({@link Clock})까지 생성된 본인의 읽지 않은 알림 중 <b>지금 보이는 것</b>만 읽음으로 — 처리 중 새로 생긴 알림은
 *       미읽음으로 남는다(계약). 보이지 않는 알림은 건드리지 않는다(접근이 돌아오면 그대로 미읽음으로 보인다).</li>
 * </ul>
 */
@Service
public class NotificationService {

    private final NotificationRepository notifications;
    private final ProjectAccessService projectAccess;
    private final Clock clock;

    NotificationService(NotificationRepository notifications, ProjectAccessService projectAccess, Clock clock) {
        this.notifications = notifications;
        this.projectAccess = projectAccess;
        this.clock = clock;
    }

    /** @throws com.taskflow.shared.domain.DomainException 404 — 본인 알림이 아니거나 지금 볼 수 없을 때 */
    @Transactional
    public void markRead(UUID userId, UUID notificationId) {
        OwnedNotification owned = notifications.findOwned(userId, notificationId)
                .orElseThrow(NotificationErrors::notFound);
        if (owned.projectId() == null || projectAccess.access(userId, owned.projectId()).isEmpty()) {
            throw NotificationErrors.notFound();
        }
        if (owned.readAt() == null) {
            notifications.markRead(userId, notificationId, clock.instant());
        }
    }

    @Transactional
    public void markAllRead(UUID userId) {
        Instant now = clock.instant();
        Set<UUID> visible = projectAccess.accessibleProjectIds(userId);
        if (!visible.isEmpty()) {
            notifications.markAllRead(userId, visible, now, now);
        }
    }
}
