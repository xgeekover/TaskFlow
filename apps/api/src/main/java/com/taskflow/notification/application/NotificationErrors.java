package com.taskflow.notification.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;

/** notification 의 오류 — 알림은 본인 것만 보인다(남의 알림·없는 알림·지금 볼 수 없는 알림은 같은 404 — 존재를 숨김, D-010). */
final class NotificationErrors {

    private NotificationErrors() {
    }

    static DomainException notFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Notification was not found.");
    }
}
