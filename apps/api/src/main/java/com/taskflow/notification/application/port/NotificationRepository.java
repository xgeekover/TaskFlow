package com.taskflow.notification.application.port;

import com.taskflow.notification.domain.NewNotification;
import com.taskflow.notification.domain.NotificationType;
import com.taskflow.shared.application.PageResult;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * {@code notifications} 영속성 포트 (스키마 명세 §2.34 — notification 모듈 소유, {@code version} 없음: {@code read_at} 만 갱신). 조회는
 * 언제나 <b>수신자 본인</b>과 <b>지금 접근할 수 있는 프로젝트</b>({@code projectIds} — 호출자가 {@code accessibleProjectIds} 로 준다,
 * overview §3.4 R2)로 SQL 에서 제한한다(D-046 — 접근을 잃은 프로젝트의 알림은 지우지 않고 보이지 않게). {@code projectIds} 가 비면
 * 호출하지 않는다(결과 없음은 호출자가 정한다).
 */
public interface NotificationRepository {

    /**
     * 중복 무시 삽입 — {@code INSERT … ON DUPLICATE KEY UPDATE id = id}(ADR-012 §3.4: 같은 {@code (recipient_id, dedupe_key)} 가 있으면
     * 아무것도 바꾸지 않는다. {@code INSERT IGNORE} 는 중복 외 오류까지 경고로 낮출 수 있어 쓰지 않는다). 여러 건을 <b>한 문장</b>으로,
     * {@code (recipientId, dedupeKey)} 순서로 넣는다 — 같은 알림을 동시에 넣는 트랜잭션끼리 잠금 순서가 같아 교착하지 않는다(NFR-043).
     */
    void insertIgnoringDuplicates(List<NewNotification> notifications);

    /** {@code ids} 중 저장된 것의 수 — 중복 무시 삽입 뒤 실제로 새로 들어간 수를 셀 때(중복이면 기존 행의 ID 가 남는다). */
    int countExisting(Collection<UUID> ids);

    /** 본인 알림 페이지 — {@code createdAt desc → id desc} 고정(D-048 A-22), 행위자 표시 이름은 같은 문장으로(N+1 없음). */
    PageResult<NotificationRow> page(UUID recipientId, Set<UUID> projectIds, boolean unreadOnly, int page, int size);

    /** 본인의 읽지 않은 알림 수 — 카운터 컬럼이 아니라 {@code COUNT(*)}(ADR-012 §3.4). 목록과 같은 접근 필터. */
    int countUnread(UUID recipientId, Set<UUID> projectIds);

    /** 본인 알림 하나(읽음 처리 판정용) — 남의 알림·없는 ID 는 비어 있다. */
    Optional<OwnedNotification> findOwned(UUID recipientId, UUID notificationId);

    /** 읽지 않았으면 {@code read_at = readAt} — 이미 읽었으면 그대로(처음 읽은 시각 유지, 멱등). */
    void markRead(UUID recipientId, UUID notificationId, Instant readAt);

    /**
     * 본인의 읽지 않은 알림 중 {@code createdAt ≤ createdUpTo} 이고 {@code projectIds} 의 것을 모두 읽음으로(계약 "요청 시점까지 생성된
     * 것만" — 처리 중에 새로 생긴 알림은 미읽음으로 남는다). 바꾼 수.
     */
    int markAllRead(UUID recipientId, Set<UUID> projectIds, Instant createdUpTo, Instant readAt);

    /** 목록 한 행 — 계약 {@code Notification} 재료(Task·프로젝트 요약은 task 공개 API 로 붙인다). */
    record NotificationRow(UUID id, NotificationType type, UUID actorId, String actorName, UUID projectId,
            UUID taskId, UUID commentId, Instant createdAt, Instant readAt) {
    }

    /** 읽음 처리 대상 — 본인 것임이 확인된 알림. */
    record OwnedNotification(UUID id, UUID projectId, Instant readAt) {
    }
}
