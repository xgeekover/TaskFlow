package com.taskflow.notification.presentation.rest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.taskflow.notification.application.NotificationViews.NotificationView;
import com.taskflow.notification.domain.NotificationType;
import java.time.Instant;
import java.util.UUID;

/** 알림 응답 본문 — 계약 스키마와 필드명·nullable 이 같다(필드는 항상 존재, 값이 없으면 null — D-028). */
final class NotificationResponses {

    private NotificationResponses() {
    }

    /** 계약 {@code UserSummary}. */
    @JsonPropertyOrder({"id", "displayName"})
    record UserSummaryResponse(UUID id, String displayName) {
    }

    /** 계약 {@code ProjectRef}. */
    @JsonPropertyOrder({"id", "name", "workspaceId"})
    record ProjectRefResponse(UUID id, String name, UUID workspaceId) {
    }

    /** 계약 {@code TaskRef} — {@code statusCategory} 는 계약 {@code StatusCategory} 코드 문자열. */
    @JsonPropertyOrder({"id", "title", "statusCategory", "archived"})
    record TaskRefResponse(UUID id, String title, String statusCategory, boolean archived) {
    }

    /** 계약 {@code Notification} — {@code read} 는 {@code readAt != null} 과 같다(편의 필드). */
    @JsonPropertyOrder({"id", "type", "read", "readAt", "actor", "project", "task", "commentId", "createdAt"})
    record NotificationResponse(UUID id, NotificationType type, boolean read, Instant readAt,
            UserSummaryResponse actor, ProjectRefResponse project, TaskRefResponse task, UUID commentId,
            Instant createdAt) {

        static NotificationResponse from(NotificationView view) {
            UserSummaryResponse actor = view.actor() == null ? null
                    : new UserSummaryResponse(view.actor().id(), view.actor().displayName());
            ProjectRefResponse project = view.project() == null ? null
                    : new ProjectRefResponse(view.project().id(), view.project().name(), view.project().workspaceId());
            TaskRefResponse task = view.task() == null ? null
                    : new TaskRefResponse(view.task().id(), view.task().title(), view.task().statusCategory(),
                            view.task().archived());
            return new NotificationResponse(view.id(), view.type(), view.read(), view.readAt(), actor, project, task,
                    view.commentId(), view.createdAt());
        }
    }

    /** 계약 {@code UnreadNotificationCount}. */
    record UnreadNotificationCountResponse(int count) {
    }
}
