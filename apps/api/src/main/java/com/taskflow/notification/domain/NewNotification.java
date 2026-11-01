package com.taskflow.notification.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 새로 만들 알림 한 건 (스키마 명세 §2.34, D-026). 저장은 중복 무시 삽입이다 — 같은 {@code (recipientId, dedupeKey)} 가 이미 있으면 아무것도
 * 바꾸지 않는다({@code uq_notifications__recipient_id_dedupe_key}, ADR-012 §3.4). 읽음 시각은 새 알림에 없다(미읽음으로 시작).
 *
 * <p>불변식(DB CHECK 와 같다 — 앱이 먼저 지킨다): MVP 5개 유형은 모두 Task·프로젝트가 있다, 댓글 알림은 댓글이 있다, 키는 비어 있지 않다.
 * "자기 행동으로 자기에게 알리지 않는다"(D-026)는 여기서 던지지 않고 수신자를 고르는 리스너가 건너뛴다 — 정상 상황에서 예외를 내면
 * 원 변경 전체가 롤백된다(ADR-012 §3.2).
 *
 * @param actorId 알림을 일으킨 사용자 — 스케줄 작업(마감 임박·지연)이면 null
 */
public record NewNotification(UUID id, UUID recipientId, NotificationType type, UUID actorId, UUID projectId,
        UUID taskId, UUID commentId, String dedupeKey, Instant createdAt) {

    public NewNotification {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(recipientId, "recipientId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(projectId, "projectId (ck_notifications__task_requires_project)");
        Objects.requireNonNull(taskId, "taskId (ck_notifications__task_types_have_task)");
        Objects.requireNonNull(dedupeKey, "dedupeKey");
        Objects.requireNonNull(createdAt, "createdAt");
        if (type.requiresComment() != (commentId != null)) {
            throw new IllegalArgumentException("댓글 알림에만 댓글이 있다 (ck_notifications__comment_types_have_comment): " + type);
        }
        if (dedupeKey.isBlank() || dedupeKey.length() > NotificationKeys.MAX_LENGTH) {
            throw new IllegalArgumentException("dedupeKey 는 1~" + NotificationKeys.MAX_LENGTH + "자: " + dedupeKey);
        }
    }
}
