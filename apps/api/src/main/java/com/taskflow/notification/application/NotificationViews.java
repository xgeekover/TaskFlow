package com.taskflow.notification.application;

import com.taskflow.notification.domain.NotificationType;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** notification 의 공개 조회 결과 (계약 {@code Notification}·{@code UnreadNotificationCount}). */
public final class NotificationViews {

    private NotificationViews() {
    }

    /** 계약 {@code UserSummary} — 알림을 일으킨 사용자(이메일 없음). */
    public record ActorRef(UUID id, String displayName) {
    }

    /** 계약 {@code ProjectRef}. */
    public record ProjectRef(UUID id, String name, UUID workspaceId) {
    }

    /**
     * 계약 {@code TaskRef} — {@code statusCategory} 는 계약 {@code StatusCategory} 코드 문자열(workflow 의 enum 을 쓰지 않는다 — AR-07).
     */
    public record TaskRef(UUID id, String title, String statusCategory, boolean archived) {
    }

    /**
     * 계약 {@code Notification} — 표시 문구는 프런트가 {@code type} 과 요약 필드로 만든다(i18n).
     *
     * @param actor   알림을 일으킨 사용자, 스케줄 작업(마감 임박·지연)이면 null
     * @param project 관련 프로젝트(목록에는 지금 접근할 수 있는 프로젝트의 알림만 나온다 — D-046)
     * @param task    관련 Task 요약(보관된 Task 포함 — {@code archived})
     */
    public record NotificationView(UUID id, NotificationType type, Instant readAt, ActorRef actor, ProjectRef project,
            TaskRef task, UUID commentId, Instant createdAt) {

        public NotificationView {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(createdAt, "createdAt");
        }

        /** 계약 {@code read} — {@code readAt != null}. */
        public boolean read() {
            return readAt != null;
        }
    }
}
