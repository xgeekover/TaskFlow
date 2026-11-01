package com.taskflow.notification.infrastructure.persistence;

import com.taskflow.notification.application.port.NotificationRepository;
import com.taskflow.notification.domain.NewNotification;
import com.taskflow.notification.domain.NotificationType;
import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code notifications} JDBC 어댑터 (스키마 명세 §2.34, V9 — 이 테이블의 유일한 쓰기 경로, overview §3.4 W1).
 *
 * <ul>
 *   <li>삽입: 여러 건을 한 문장 {@code INSERT … VALUES (…), (…) ON DUPLICATE KEY UPDATE id = id}(ADR-012 §3.4) — 중복이면 기존 행을
 *       바꾸지 않는다(기존 ID·{@code created_at}·{@code read_at} 유지). {@code INSERT IGNORE} 는 쓰지 않는다. 행은
 *       {@code (recipient_id, dedupe_key)} 순으로 넣는다 — 같은 알림들을 동시에 넣는 트랜잭션은 유일 키를 같은 순서로 잠가 하나가 다른
 *       하나의 커밋을 기다릴 뿐 교착하지 않는다(NFR-043). 드라이버의 "찾은 행 수" 보고 때문에 갱신 수로는 새로 들어간 수를 알 수 없어
 *       세야 할 때는 {@link #countExisting} 을 쓴다.</li>
 *   <li>조회: 수신자 + 접근 가능한 프로젝트({@code project_id IN (…)} — 호출자가 준 ID, overview §3.4 R2) + (미읽음). 정렬
 *       {@code created_at DESC, id DESC} 고정은 {@code ix_notifications__recipient_id_created_at}(미읽음은
 *       {@code ix_notifications__recipient_id_read_at_created_at})를 거꾸로 읽는다(보조 인덱스 끝에 기본 키 — filesort 없음, 명세 Q8·Q8b).
 *       행위자 이름은 {@code users} 를 읽기 전용으로 조인한다(R1 — identity 에 묶음 조회 API 가 없다).</li>
 * </ul>
 */
@Repository
public class JdbcNotificationRepository implements NotificationRepository {

    /** 같은 문장 안의 잠금 순서 — 수신자 → 키(모든 삽입 경로가 같은 순서). */
    private static final Comparator<NewNotification> LOCK_ORDER = Comparator.comparing(NewNotification::recipientId)
            .thenComparing(NewNotification::dedupeKey);

    private static final String ROW_COLUMNS = """
            n.id, n.type, n.actor_id, au.display_name AS actor_name, n.project_id, n.task_id, n.comment_id,
            n.created_at, n.read_at""";

    private final JdbcClient jdbc;

    public JdbcNotificationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insertIgnoringDuplicates(List<NewNotification> notifications) {
        if (notifications.isEmpty()) {
            return;
        }
        List<NewNotification> ordered = notifications.stream().sorted(LOCK_ORDER).toList();
        StringJoiner values = new StringJoiner(",\n");
        for (int i = 0; i < ordered.size(); i++) {
            values.add("(:id%1$d, :recipient%1$d, :type%1$d, :actor%1$d, :project%1$d, :task%1$d, :comment%1$d, :key%1$d, :createdAt%1$d)"
                    .formatted(i));
        }
        JdbcClient.StatementSpec statement = jdbc.sql("""
                INSERT INTO notifications (id, recipient_id, type, actor_id, project_id, task_id, comment_id, dedupe_key,
                                           created_at)
                VALUES
                """ + values + """

                ON DUPLICATE KEY UPDATE id = id
                """);
        for (int i = 0; i < ordered.size(); i++) {
            NewNotification row = ordered.get(i);
            statement = statement.param("id" + i, row.id())
                    .param("recipient" + i, row.recipientId())
                    .param("type" + i, row.type().name())
                    .param("actor" + i, row.actorId())
                    .param("project" + i, row.projectId())
                    .param("task" + i, row.taskId())
                    .param("comment" + i, row.commentId())
                    .param("key" + i, row.dedupeKey())
                    .param("createdAt" + i, JdbcValues.utc(row.createdAt()));
        }
        statement.update();
    }

    @Override
    public int countExisting(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return 0;
        }
        return jdbc.sql("SELECT COUNT(*) FROM notifications WHERE id IN (:ids)")
                .param("ids", List.copyOf(ids))
                .query(Integer.class)
                .single();
    }

    @Override
    public PageResult<NotificationRow> page(UUID recipientId, Set<UUID> projectIds, boolean unreadOnly, int page,
            int size) {
        String where = where(unreadOnly);
        long total = jdbc.sql("SELECT COUNT(*) FROM notifications n" + where)
                .param("recipientId", recipientId)
                .param("projectIds", List.copyOf(projectIds))
                .query(Long.class)
                .single();
        List<NotificationRow> items = jdbc.sql("SELECT " + ROW_COLUMNS + """

                  FROM notifications n
                  LEFT JOIN users au ON au.id = n.actor_id
                """ + where + """

                 ORDER BY n.created_at DESC, n.id DESC
                 LIMIT :limit OFFSET :offset
                """)
                .param("recipientId", recipientId)
                .param("projectIds", List.copyOf(projectIds))
                .param("limit", size)
                .param("offset", PageResult.offset(page, size))
                .query((rs, rowNum) -> mapRow(rs))
                .list();
        return new PageResult<>(items, page, size, total);
    }

    @Override
    public int countUnread(UUID recipientId, Set<UUID> projectIds) {
        return jdbc.sql("SELECT COUNT(*) FROM notifications n" + where(true))
                .param("recipientId", recipientId)
                .param("projectIds", List.copyOf(projectIds))
                .query(Integer.class)
                .single();
    }

    @Override
    public Optional<OwnedNotification> findOwned(UUID recipientId, UUID notificationId) {
        return jdbc.sql("SELECT id, project_id, read_at FROM notifications WHERE id = :id AND recipient_id = :recipientId")
                .param("id", notificationId)
                .param("recipientId", recipientId)
                .query((rs, rowNum) -> new OwnedNotification(JdbcValues.getUuid(rs, "id"),
                        JdbcValues.getUuid(rs, "project_id"), JdbcValues.getInstant(rs, "read_at")))
                .optional();
    }

    @Override
    public void markRead(UUID recipientId, UUID notificationId, Instant readAt) {
        jdbc.sql("""
                UPDATE notifications SET read_at = :readAt
                 WHERE id = :id AND recipient_id = :recipientId AND read_at IS NULL
                """)
                .param("readAt", JdbcValues.utc(readAt))
                .param("id", notificationId)
                .param("recipientId", recipientId)
                .update();
    }

    @Override
    public int markAllRead(UUID recipientId, Set<UUID> projectIds, Instant createdUpTo, Instant readAt) {
        return jdbc.sql("""
                UPDATE notifications SET read_at = :readAt
                 WHERE recipient_id = :recipientId AND read_at IS NULL AND created_at <= :createdUpTo
                   AND project_id IN (:projectIds)
                """)
                .param("readAt", JdbcValues.utc(readAt))
                .param("recipientId", recipientId)
                .param("createdUpTo", JdbcValues.utc(createdUpTo))
                .param("projectIds", List.copyOf(projectIds))
                .update();
    }

    /** 수신자 + 접근 가능한 프로젝트(+ 미읽음) — 목록·개수·미읽음 수가 같은 조건이다. */
    private static String where(boolean unreadOnly) {
        return " WHERE n.recipient_id = :recipientId AND n.project_id IN (:projectIds)"
                + (unreadOnly ? " AND n.read_at IS NULL" : "");
    }

    private static NotificationRow mapRow(ResultSet rs) throws SQLException {
        return new NotificationRow(JdbcValues.getUuid(rs, "id"), NotificationType.valueOf(rs.getString("type")),
                JdbcValues.getUuid(rs, "actor_id"), rs.getString("actor_name"), JdbcValues.getUuid(rs, "project_id"),
                JdbcValues.getUuid(rs, "task_id"), JdbcValues.getUuid(rs, "comment_id"),
                JdbcValues.getInstant(rs, "created_at"), JdbcValues.getInstant(rs, "read_at"));
    }
}
