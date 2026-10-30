package com.taskflow.task.application;

import com.taskflow.identity.application.UserQueryService;
import com.taskflow.identity.application.UserSummary;
import com.taskflow.shared.application.PageResult;
import com.taskflow.task.application.TaskViews.ProjectRef;
import com.taskflow.task.application.TaskViews.StatusRef;
import com.taskflow.task.application.TaskViews.TaskDetailView;
import com.taskflow.task.application.TaskViews.TaskPageQuery;
import com.taskflow.task.application.TaskViews.TaskRef;
import com.taskflow.task.application.TaskViews.TaskSummaryView;
import com.taskflow.task.application.TaskViews.UserRef;
import com.taskflow.task.application.port.TaskQueryRepository;
import com.taskflow.task.application.port.TaskQueryRepository.TaskDetailRow;
import com.taskflow.task.application.port.TaskQueryRepository.TaskSummaryRow;
import com.taskflow.task.application.port.TaskRepository;
import com.taskflow.task.domain.TaskPolicies;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * 조회 재료 → 계약 표현({@link TaskSummaryView}·{@link TaskDetailView}). 권한 판정은 하지 않는다 — 호출자({@link TaskQueryService}
 * ·{@link TaskService})가 먼저 했다. 자체 트랜잭션이 없어 호출자 트랜잭션에서 돈다(쓰기 직후의 응답은 같은 트랜잭션의 미커밋 값을
 * 본다).
 *
 * <p>"오늘"은 요청한 사용자의 시간대 기준이다(D-007) — {@code overdue}·{@code dueSoon}(D-026a, 범위는 {@link TaskSettings}).
 * 사용자 정의 필드 값(Phase 4)·마일스톤(Phase 5)은 아직 없다 — 응답은 빈 배열·null.
 */
@Component
class TaskViewAssembler {

    /** 사용자 시간대를 읽지 못할 때(정상 경로에서는 없다 — 저장 전에 검증된다)의 기본값(D-007). */
    static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Seoul");

    private final TaskQueryRepository queries;
    private final TaskRepository tasks;
    private final UserQueryService users;
    private final TaskSettings settings;
    private final Clock clock;

    TaskViewAssembler(TaskQueryRepository queries, TaskRepository tasks, UserQueryService users, TaskSettings settings,
            Clock clock) {
        this.queries = queries;
        this.tasks = tasks;
        this.users = users;
        this.settings = settings;
        this.clock = clock;
    }

    /** 상세 — 하위 Task(보관 포함)·참여자를 함께. 없으면 404. */
    TaskDetailView detail(UUID viewerId, UUID taskId) {
        TaskDetailRow row = queries.findDetail(taskId).orElseThrow(TaskErrors::notFound);
        LocalDate today = today(viewerId);
        TaskSummaryRow summary = row.summary();
        List<TaskSummaryView> subtasks = summary.parentTaskId() != null ? List.of()
                : queries.findSubtasks(summary.projectId(), summary.id()).stream()
                        .map(subtask -> summary(subtask, today))
                        .toList();
        UserRef archivedBy = row.archivedById() == null ? null : new UserRef(row.archivedById(), row.archivedByName());
        return new TaskDetailView(summary(summary, today), row.description(),
                tasks.participants(summary.projectId(), summary.id()), subtasks, archivedBy, row.archivedViaParent(),
                new UserRef(row.createdById(), row.createdByName()));
    }

    PageResult<TaskSummaryView> page(UUID viewerId, TaskPageQuery query) {
        LocalDate today = today(viewerId);
        return queries.page(query).map(row -> summary(row, today));
    }

    TaskSummaryView summary(TaskSummaryRow row, LocalDate today) {
        TaskRef parent = row.parentTaskId() == null ? null
                : new TaskRef(row.parentTaskId(), row.parentTitle(), row.parentStatusCategory(),
                        row.parentArchivedAt() != null);
        UserRef assignee = row.assigneeId() == null ? null : new UserRef(row.assigneeId(), row.assigneeName());
        return new TaskSummaryView(row.id(), row.projectId(), new ProjectRef(row.projectId(), row.projectName(),
                row.workspaceId()), row.parentTaskId(), parent, row.statusId(),
                new StatusRef(row.statusId(), row.statusCategory(), row.statusNameKo(), row.statusNameEn(),
                        row.statusColor()), row.title(), row.assigneeId(), assignee, row.priority(), row.startDate(),
                row.dueDate(), row.completedAt(),
                TaskPolicies.isOverdue(row.dueDate(), row.statusCategory(), today),
                TaskPolicies.isDueSoon(row.dueDate(), row.statusCategory(), today, settings.dueSoonDays()),
                null, row.parentTaskId() == null ? row.subtaskCount() : 0, row.archivedAt(), row.version(),
                row.createdAt(), row.updatedAt());
    }

    /** 그 사용자의 시간대로 본 오늘(D-007). */
    LocalDate today(UUID userId) {
        ZoneId zone = users.findById(userId).map(UserSummary::timeZone).map(TaskViewAssembler::zoneOrDefault)
                .orElse(DEFAULT_ZONE);
        return LocalDate.now(clock.withZone(zone));
    }

    private static ZoneId zoneOrDefault(String timeZone) {
        try {
            return ZoneId.of(timeZone);
        } catch (DateTimeException e) {
            return DEFAULT_ZONE;
        }
    }
}
