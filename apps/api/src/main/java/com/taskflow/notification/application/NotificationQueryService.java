package com.taskflow.notification.application;

import com.taskflow.notification.application.NotificationViews.ActorRef;
import com.taskflow.notification.application.NotificationViews.NotificationView;
import com.taskflow.notification.application.NotificationViews.ProjectRef;
import com.taskflow.notification.application.NotificationViews.TaskRef;
import com.taskflow.notification.application.port.NotificationRepository;
import com.taskflow.notification.application.port.NotificationRepository.NotificationRow;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.shared.application.PageResult;
import com.taskflow.task.application.TaskNotificationQueries;
import com.taskflow.task.application.TaskNotificationQueries.TaskReference;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 알림 조회 (계약 {@code listNotifications}·{@code getUnreadNotificationCount}, ADR-012 §3.7, D-046·D-048 A-22) — notification 의
 * 공개 조회 API.
 *
 * <ul>
 *   <li><b>본인 것만</b>({@code recipient_id = 나}), 그리고 <b>지금 접근할 수 있는 프로젝트의 알림만</b> — 구성원에서 제거된 뒤에도 알림으로
 *       Task 제목이 보이면 안 된다(D-046). 접근 판정은 {@link ProjectAccessService#accessibleProjectIds} 의 ID 집합을 SQL 의
 *       {@code project_id IN (…)} 으로 건다(overview §3.4 R2 — 규칙을 다시 쓰지 않는다, 가져온 뒤 거르지 않는다). 행은 지우지 않는다.</li>
 *   <li>목록 정렬은 {@code createdAt desc → id desc} 고정 — {@code sort} 파라미터가 없다(D-048 A-22).</li>
 *   <li>미읽음 수는 목록과 <b>같은 필터</b>의 {@code COUNT(*)} 다(배지 숫자와 목록이 어긋나지 않게).</li>
 *   <li>Task 제목·프로젝트 이름은 task 공개 API 로 페이지의 Task 묶음을 한 번에 읽는다({@link TaskNotificationQueries#references}),
 *       행위자 이름은 페이지 문장이 함께 읽는다 — 문장 수는 행 수와 무관하다(N+1 없음, NFR-124).</li>
 * </ul>
 */
@Service
public class NotificationQueryService {

    private final NotificationRepository notifications;
    private final ProjectAccessService projectAccess;
    private final TaskNotificationQueries tasks;

    NotificationQueryService(NotificationRepository notifications, ProjectAccessService projectAccess,
            TaskNotificationQueries tasks) {
        this.notifications = notifications;
        this.projectAccess = projectAccess;
        this.tasks = tasks;
    }

    /** 본인 알림 페이지 — {@code unreadOnly} 면 읽지 않은 것만. 볼 수 있는 프로젝트가 없으면 빈 페이지(SQL 없음). */
    @Transactional(readOnly = true)
    public PageResult<NotificationView> list(UUID userId, boolean unreadOnly, int page, int size) {
        Set<UUID> visible = projectAccess.accessibleProjectIds(userId);
        if (visible.isEmpty()) {
            return new PageResult<>(List.of(), page, size, 0);
        }
        PageResult<NotificationRow> rows = notifications.page(userId, visible, unreadOnly, page, size);
        Set<UUID> taskIds = new LinkedHashSet<>();
        rows.items().stream().map(NotificationRow::taskId).filter(Objects::nonNull).forEach(taskIds::add);
        Map<UUID, TaskReference> references = taskIds.isEmpty() ? Map.of() : tasks.references(taskIds);
        return rows.map(row -> view(row, references.get(row.taskId())));
    }

    /** 본인의 읽지 않은 알림 수 — {@link #list} 와 같은 접근 필터. */
    @Transactional(readOnly = true)
    public int unreadCount(UUID userId) {
        Set<UUID> visible = projectAccess.accessibleProjectIds(userId);
        return visible.isEmpty() ? 0 : notifications.countUnread(userId, visible);
    }

    private static NotificationView view(NotificationRow row, TaskReference reference) {
        ActorRef actor = row.actorId() == null ? null : new ActorRef(row.actorId(), row.actorName());
        ProjectRef project = reference == null ? null
                : new ProjectRef(reference.projectId(), reference.projectName(), reference.workspaceId());
        TaskRef task = reference == null ? null
                : new TaskRef(reference.taskId(), reference.title(), reference.statusCategory(), reference.archived());
        return new NotificationView(row.id(), row.type(), row.readAt(), actor, project, task, row.commentId(),
                row.createdAt());
    }
}
