package com.taskflow.task.application;

import com.taskflow.customfield.application.CustomFieldValueQuery;
import com.taskflow.customfield.application.CustomFieldViews.CustomFieldValueView;
import com.taskflow.project.application.ProjectViews.TaskCountsView;
import com.taskflow.shared.application.PageResult;
import com.taskflow.task.application.TaskViews.BoardColumnView;
import com.taskflow.task.application.TaskViews.BoardQuery;
import com.taskflow.task.application.TaskViews.BoardView;
import com.taskflow.task.application.TaskViews.DependencyEdgeView;
import com.taskflow.task.application.TaskViews.MilestoneRef;
import com.taskflow.task.application.TaskViews.ProjectRef;
import com.taskflow.task.application.TaskViews.StatusRef;
import com.taskflow.task.application.TaskViews.TaskDetailView;
import com.taskflow.task.application.TaskViews.TaskFilter;
import com.taskflow.task.application.TaskViews.TaskListItemView;
import com.taskflow.task.application.TaskViews.TaskPageQuery;
import com.taskflow.task.application.TaskViews.TaskRef;
import com.taskflow.task.application.TaskViews.TaskSummaryView;
import com.taskflow.task.application.TaskViews.TimelineMilestoneView;
import com.taskflow.task.application.TaskViews.TimelineQuery;
import com.taskflow.task.application.TaskViews.TimelineView;
import com.taskflow.task.application.TaskViews.TimelineWarningType;
import com.taskflow.task.application.TaskViews.TimelineWarningView;
import com.taskflow.task.application.TaskViews.UserRef;
import com.taskflow.task.application.port.TaskDependencyRepository;
import com.taskflow.task.application.port.TaskQueryRepository;
import com.taskflow.task.application.port.TaskQueryRepository.TaskDetailRow;
import com.taskflow.task.application.port.TaskQueryRepository.TaskScope;
import com.taskflow.task.application.port.TaskQueryRepository.TaskSummaryRow;
import com.taskflow.task.application.port.TaskRepository;
import com.taskflow.task.application.spi.TaskMilestoneLookup;
import com.taskflow.task.application.spi.TaskMilestoneSnapshot;
import com.taskflow.task.domain.TaskDependency;
import com.taskflow.task.domain.TaskPolicies;
import com.taskflow.workflow.application.WorkflowViews.TransitionConfigView;
import com.taskflow.workflow.application.WorkflowViews.WorkflowStatusView;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * 조회 재료 → 계약 표현(상세·리스트·보드·타임라인). 권한 판정은 하지 않는다 — 호출자({@link TaskQueryService}·{@link TaskService})가
 * 먼저 했다. 자체 트랜잭션이 없어 호출자 트랜잭션에서 돈다(쓰기 직후의 응답은 같은 트랜잭션의 미커밋 값을 본다). Task 를 담는 응답
 * ({@code TaskSummary} — 상세·하위 Task·리스트·보드·타임라인, 그리고 상세를 돌려주는 모든 쓰기 응답)은 전부 이 클래스가 만든다.
 *
 * <p>"오늘"은 요청한 사용자의 시간대 기준이다(D-007 — {@link TaskCounting#today}) — {@code overdue}·{@code dueSoon}(D-026a, 범위는
 * {@link TaskSettings})과 타임라인의 {@code today}·마일스톤 {@code taskCounts} 가 같은 값을 쓴다. 사용자 정의 필드 값은 customfield 의
 * {@link CustomFieldValueQuery} 로 <b>한 번에</b> 붙인다(활성 필드 값만 — 보관된 필드의 값은 숨는다, D-021). 목록·보드·타임라인은 응답의
 * Task 전부를 한 번에 조회해 문장 수가 행 수와 무관하다(N+1 금지 — E-19).
 *
 * <p><b>마일스톤은 이 클래스의 "마일스톤 자리" 세 메서드에서만 정한다</b>(아래 절) — 필터의 Task ID 집합, Task 마다의 연결 마일스톤,
 * 타임라인의 마일스톤 목록. 연결은 milestone 모듈 소유라(D-064) task 는 조회 SPI {@link TaskMilestoneLookup}(milestone 이 구현 —
 * 정확히 하나, 직접 주입이라 없거나 둘이면 기동이 실패한다 — overview §4.2 E8)로만 얻는다.
 */
@Component
class TaskViewAssembler {

    private final TaskQueryRepository queries;
    private final TaskRepository tasks;
    private final TaskDependencyRepository dependencies;
    private final CustomFieldValueQuery customFieldValues;
    private final TaskMilestoneLookup milestoneLookup;
    private final TaskCounting counting;
    private final TaskSettings settings;

    TaskViewAssembler(TaskQueryRepository queries, TaskRepository tasks, TaskDependencyRepository dependencies,
            CustomFieldValueQuery customFieldValues, TaskMilestoneLookup milestoneLookup, TaskCounting counting,
            TaskSettings settings) {
        this.queries = queries;
        this.tasks = tasks;
        this.dependencies = dependencies;
        this.customFieldValues = customFieldValues;
        this.milestoneLookup = milestoneLookup;
        this.counting = counting;
        this.settings = settings;
    }

    /**
     * 상세 — 조상(뿌리 → 부모)·자식(보관 포함, ({@code wbs_position}, {@code id}) 순)·참여자·활성 필드 값을 함께. 없으면 404. 조상은
     * 부모 사슬만 단계마다 한 문장으로 읽는다 — 상세를 돌려주는 쓰기 응답도 이 메서드라 프로젝트 골격을 읽지 않는다(D-131·AC-388).
     */
    TaskDetailView detail(UUID viewerId, UUID taskId) {
        TaskDetailRow row = queries.findDetail(taskId).orElseThrow(TaskErrors::notFound);
        LocalDate today = today(viewerId);
        TaskSummaryRow summary = row.summary();
        List<TaskRef> ancestors = queries.findAncestors(summary.projectId(), summary.parentTaskId()).stream()
                .map(ancestor -> new TaskRef(ancestor.id(), ancestor.title(), ancestor.statusCategory(),
                        ancestor.archivedAt() != null))
                .toList();
        List<TaskSummaryRow> subtaskRows = queries.findSubtasks(summary.projectId(), summary.id());
        List<TaskSummaryRow> shown = Stream.concat(Stream.of(summary), subtaskRows.stream()).toList();
        Lookups lookups = lookups(today, summary.projectId(), shown);
        List<TaskSummaryView> subtasks = subtaskRows.stream().map(subtask -> summary(subtask, lookups)).toList();
        UserRef archivedBy = row.archivedById() == null ? null : new UserRef(row.archivedById(), row.archivedByName());
        List<CustomFieldValueView> values = customFieldValues.valuesFor(List.of(summary.id()))
                .getOrDefault(summary.id(), List.of());
        return new TaskDetailView(summary(summary, lookups), row.description(),
                tasks.participants(summary.projectId(), summary.id()), ancestors, subtasks, values, archivedBy,
                row.archivedViaParent(), new UserRef(row.createdById(), row.createdByName()));
    }

    /** 목록 페이지 — 항목마다 활성 필드 값(페이지 전체를 한 번에 조회). */
    PageResult<TaskListItemView> page(UUID viewerId, TaskPageQuery query) {
        LocalDate today = today(viewerId);
        PageResult<TaskSummaryRow> rows = queries.page(scope(query.projectId(), query.filter()), query.page(),
                query.size(), query.sort());
        List<UUID> ids = rows.items().stream().map(TaskSummaryRow::id).toList();
        Lookups lookups = lookups(today, query.projectId(), rows.items());
        Map<UUID, List<CustomFieldValueView>> values = ids.isEmpty() ? Map.of() : customFieldValues.valuesFor(ids);
        return rows.map(row -> new TaskListItemView(summary(row, lookups), values.getOrDefault(row.id(), List.of())));
    }

    /**
     * 보드 — 열은 {@code columns}(활성 상태, {@code position} → {@code id}), 카드는 리스트와 같은 조건으로 열 순서 → 열 안 정렬 순서로
     * 앞에서부터 응답 상한({@link TaskPolicies#MAX_VIEW_TASKS})까지. 상한을 하나 넘겨 읽어 그 한 건이 있으면 잘린 것이다
     * ({@code truncated} — 카드를 읽은 같은 문장이 판정한다). 열의 {@code taskCount} 는 잘려도 실제 개수.
     *
     * @param columns     활성 상태(workflow 공개 API {@code WorkflowQueryService.list} — 활성 먼저 → {@code position} → {@code id})
     * @param transitions 전환 규칙(workflow 공개 API {@code WorkflowTransitionService.get})
     */
    BoardView board(UUID viewerId, BoardQuery query, List<WorkflowStatusView> columns,
            TransitionConfigView transitions) {
        LocalDate today = today(viewerId);
        TaskScope scope = scope(query.projectId(), query.filter());
        List<UUID> statusIds = columns.stream().map(WorkflowStatusView::id).toList();
        Map<UUID, Integer> counts = queries.countByStatus(scope, statusIds);
        List<TaskSummaryRow> rows = queries.boardRows(scope, statusIds, query.sort(), TaskPolicies.MAX_VIEW_TASKS + 1);
        boolean truncated = rows.size() > TaskPolicies.MAX_VIEW_TASKS;
        List<TaskSummaryRow> shown = truncated ? rows.subList(0, TaskPolicies.MAX_VIEW_TASKS) : rows;
        Lookups lookups = lookups(today, query.projectId(), shown);
        Map<UUID, List<TaskSummaryView>> cards = new HashMap<>();
        for (TaskSummaryRow row : shown) {
            cards.computeIfAbsent(row.statusId(), id -> new ArrayList<>()).add(summary(row, lookups));
        }
        List<BoardColumnView> boardColumns = columns.stream()
                .map(status -> new BoardColumnView(
                        new StatusRef(status.id(), status.category(), status.nameKo(), status.nameEn(), status.color()),
                        status.isDefault(), counts.getOrDefault(status.id(), 0),
                        cards.getOrDefault(status.id(), List.of())))
                .toList();
        return new BoardView(query.projectId(), transitions.enforceTransitions(), transitions.transitions(),
                boardColumns, truncated);
    }

    /**
     * 타임라인 — 리스트와 같은 조건의 보관되지 않은 Task(일정 없는 Task 포함)를 {@code startDate}(null 은 마지막) → {@code createdAt} →
     * {@code id} 순으로 응답 상한({@link TaskPolicies#MAX_VIEW_TASKS})까지, 양끝이 응답에 있는 의존성만(잘리거나 필터로 빠진 Task·보관된
     * Task 의 간선은 빠진다)을 의존성 생성 순({@code id})으로 간선 응답 상한({@link TaskPolicies#MAX_TIMELINE_DEPENDENCIES} — D-069
     * P5-S-04)까지, 그 <b>담긴</b> 간선 중 일정이 어긋난 것은 경고(ADR-009 §3.3 — {@link TaskPolicies#isScheduleConflict}). 경고도 간선
     * 순서다. 두 상한 모두 하나를 넘겨 읽어 그 한 건이 있으면 잘린 것이다 — Task 는 Task 를, 간선은 간선을 읽은 같은 문장이 판정한다
     * (D-066). 둘 중 하나라도 잘리면 {@code truncated}.
     */
    TimelineView timeline(UUID viewerId, TimelineQuery query) {
        LocalDate today = today(viewerId);
        List<TaskSummaryRow> rows = queries.timelineRows(scope(query.projectId(), query.filter()),
                TaskPolicies.MAX_VIEW_TASKS + 1);
        boolean tasksTruncated = rows.size() > TaskPolicies.MAX_VIEW_TASKS;
        List<TaskSummaryRow> shown = tasksTruncated ? rows.subList(0, TaskPolicies.MAX_VIEW_TASKS) : rows;
        Map<UUID, TaskSummaryRow> byId = new LinkedHashMap<>();
        shown.forEach(row -> byId.put(row.id(), row));
        List<TaskDependency> among = byId.isEmpty() ? List.of()
                : dependencies.listAmong(query.projectId(), byId.keySet(),
                        TaskPolicies.MAX_TIMELINE_DEPENDENCIES + 1);
        boolean edgesTruncated = among.size() > TaskPolicies.MAX_TIMELINE_DEPENDENCIES;
        List<DependencyEdgeView> edges = new ArrayList<>();
        List<TimelineWarningView> warnings = new ArrayList<>();
        for (TaskDependency dependency : edgesTruncated ? among.subList(0, TaskPolicies.MAX_TIMELINE_DEPENDENCIES)
                : among) {
            TaskSummaryRow predecessor = byId.get(dependency.predecessorTaskId());
            TaskSummaryRow successor = byId.get(dependency.successorTaskId());
            edges.add(new DependencyEdgeView(dependency.id(), dependency.type(), predecessor.id(), successor.id()));
            if (TaskPolicies.isScheduleConflict(predecessor.dueDate(), successor.startDate())) {
                warnings.add(new TimelineWarningView(TimelineWarningType.DEPENDENCY_SCHEDULE_CONFLICT,
                        dependency.id(), predecessor.id(), successor.id()));
            }
        }
        Lookups lookups = lookups(today, query.projectId(), shown);
        return new TimelineView(query.projectId(), today, shown.stream().map(row -> summary(row, lookups)).toList(),
                edges, timelineMilestones(query.projectId(), today), warnings, tasksTruncated || edgesTruncated);
    }

    /**
     * 여러 프로젝트에 걸친 Task 요약 — 대시보드({@link TaskDashboardQueries} — D-081)의 내 업무·지연 목록. 리스트·보드·타임라인과
     * <b>같은 투영</b>({@link #summary})이고 표시 재료도 묶음마다 한 번씩이다(N+1 금지 — E-19): 연결된 마일스톤(SPI 한 번 — 여러
     * 프로젝트가 섞여도 된다), 보관되지 않은 자식 수(프로젝트를 가로지르는 집계 한 문장 — 어느 깊이든 묻는다, D-131). 사용자 정의
     * 필드 값은 없다(계약 {@code TaskSummary}).
     *
     * @param today 요청자 시간대의 오늘({@link TaskCounting#today}) — 같은 응답의 다른 판정과 같은 값
     */
    List<TaskSummaryView> summaries(LocalDate today, List<TaskSummaryRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<UUID>> parentsByProject = new LinkedHashMap<>();
        rows.forEach(row -> parentsByProject.computeIfAbsent(row.projectId(), projectId -> new ArrayList<>())
                .add(row.id()));
        Map<UUID, Integer> subtaskCounts = parentsByProject.isEmpty() ? Map.of()
                : queries.activeSubtaskCountsAcrossProjects(parentsByProject);
        Lookups lookups = new Lookups(today, milestonesOf(rows.stream().map(TaskSummaryRow::id).toList()),
                subtaskCounts);
        return rows.stream().map(row -> summary(row, lookups)).toList();
    }

    private TaskSummaryView summary(TaskSummaryRow row, Lookups lookups) {
        TaskRef parent = row.parentTaskId() == null ? null
                : new TaskRef(row.parentTaskId(), row.parentTitle(), row.parentStatusCategory(),
                        row.parentArchivedAt() != null);
        UserRef assignee = row.assigneeId() == null ? null : new UserRef(row.assigneeId(), row.assigneeName());
        LocalDate today = lookups.today();
        return new TaskSummaryView(row.id(), row.projectId(), new ProjectRef(row.projectId(), row.projectName(),
                row.workspaceId()), row.parentTaskId(), parent, row.statusId(),
                new StatusRef(row.statusId(), row.statusCategory(), row.statusNameKo(), row.statusNameEn(),
                        row.statusColor()), row.title(), row.assigneeId(), assignee, row.priority(), row.startDate(),
                row.dueDate(), row.completedAt(),
                TaskPolicies.isOverdue(row.dueDate(), row.statusCategory(), today),
                TaskPolicies.isDueSoon(row.dueDate(), row.statusCategory(), today, settings.dueSoonDays()),
                lookups.milestones().get(row.id()), lookups.subtaskCounts().getOrDefault(row.id(), 0),
                row.archivedAt(), row.version(), row.createdAt(), row.updatedAt());
    }

    /**
     * 응답 하나에 담긴 Task 묶음의 표시 재료 — 묶음마다 한 번씩만 조회한다(N+1 금지 — E-19): 연결된 마일스톤(SPI 한 번)과 보관되지 않은
     * 자식 수(집계 한 문장 — D-069 P5-S-05). 다단계 트리라(D-128) 묶음의 <b>모든</b> Task 를 묻는다. 같은 프로젝트의 Task 묶음이다(모든
     * Task 투영이 한 프로젝트 범위).
     */
    private Lookups lookups(LocalDate today, UUID projectId, Collection<TaskSummaryRow> shown) {
        List<UUID> parents = shown.stream().map(TaskSummaryRow::id).toList();
        Map<UUID, Integer> subtaskCounts = parents.isEmpty() ? Map.of() : queries.activeSubtaskCounts(projectId, parents);
        return new Lookups(today, milestonesOf(shown.stream().map(TaskSummaryRow::id).toList()), subtaskCounts);
    }

    /** {@link #lookups} 의 결과 — "오늘"(요청자 시간대), Task 마다 연결된 마일스톤, Task 마다 보관되지 않은 자식 수. */
    private record Lookups(LocalDate today, Map<UUID, MilestoneRef> milestones, Map<UUID, Integer> subtaskCounts) {
    }

    /** 그 사용자의 시간대로 본 오늘(D-007) — task 안의 한 곳({@link TaskCounting#today}). */
    private LocalDate today(UUID userId) {
        return counting.today(userId);
    }

    /** 조회 범위 — 마일스톤 필터가 있으면 그 Task ID 집합으로 푼다(task 의 SQL 은 마일스톤 테이블을 읽지 않는다 — D-064). */
    private TaskScope scope(UUID projectId, TaskFilter filter) {
        return new TaskScope(projectId, filter,
                filter.milestoneId() == null ? null : milestoneTaskIds(projectId, filter.milestoneId()));
    }

    // ── 마일스톤 자리 (D-064) — 조회 SPI TaskMilestoneLookup 은 이 세 메서드에서만 부른다 ─────────────────────────────

    /**
     * 마일스톤 필터({@code listTasks}·{@code getBoard}·{@code getTimeline} 의 {@code milestoneId})의 Task ID 집합 — 응답마다 한 번.
     * 다른 프로젝트·없는 마일스톤은 빈 집합(→ {@code AND FALSE} — 존재를 드러내지 않는 빈 결과, README §3). 보관된 마일스톤도 연결은
     * 그대로 거른다. 보관된 Task 의 ID 도 들어 있지만 조회의 보관 범위({@link TaskFilter#archived})가 거른다.
     */
    private Set<UUID> milestoneTaskIds(UUID projectId, UUID milestoneId) {
        return milestoneLookup.linkedTaskIds(projectId, milestoneId);
    }

    /**
     * Task 마다 연결된 마일스톤(계약 {@code TaskSummary.milestone}) — 응답의 Task ID 묶음으로 한 번(N+1 금지 — E-19). 연결된 마일스톤이
     * 보관돼도 그대로 보인다(D-064·FR-123). 연결이 없는 Task 는 빠진다(→ {@code null}).
     */
    private Map<UUID, MilestoneRef> milestonesOf(Collection<UUID> taskIds) {
        Map<UUID, MilestoneRef> refs = new HashMap<>();
        if (taskIds.isEmpty()) {
            return refs;
        }
        milestoneLookup.milestonesByTaskIds(taskIds)
                .forEach((taskId, milestone) -> refs.put(taskId, new MilestoneRef(milestone.id(), milestone.name())));
        return refs;
    }

    /**
     * 타임라인의 마일스톤(계약 {@code Timeline.milestones}) — 보관되지 않은 것, {@code dueDate} → {@code id}(SPI 의 순서 그대로).
     * {@code taskCounts} 는 task 가 {@code Project.taskCounts}·{@code Milestone.taskCounts} 와 같은 판정식으로 센다(D-064 —
     * {@link TaskCounting#byGroup}, "오늘"은 응답의 {@code today}). 타임라인의 필터·응답 상한과 무관하게 마일스톤에 연결된 Task 전체
     * 기준이다(보관된 Task 는 세지 않는다). 문장 수는 마일스톤·연결 수와 무관하다(SPI 2 + 집계 1).
     */
    private List<TimelineMilestoneView> timelineMilestones(UUID projectId, LocalDate today) {
        List<TaskMilestoneSnapshot> active = milestoneLookup.activeMilestones(projectId);
        if (active.isEmpty()) {
            return List.of();
        }
        Map<UUID, Set<UUID>> groups = new LinkedHashMap<>();
        active.forEach(milestone -> groups.put(milestone.id(), milestone.taskIds()));
        Map<UUID, TaskMilestoneCounts> counts = counting.byGroup(projectId, groups, () -> today);
        return active.stream()
                .map(milestone -> new TimelineMilestoneView(milestone.id(), milestone.projectId(), milestone.name(),
                        milestone.description(), milestone.dueDate(), milestone.status(),
                        countsView(counts.get(milestone.id())), milestone.archivedAt(), milestone.version(),
                        milestone.createdAt(), milestone.updatedAt()))
                .toList();
    }

    /** {@link TaskMilestoneCounts}(task 의 계산 — {@code Milestone.taskCounts} 와 같은 값) → 계약 {@code TaskCounts} 표현. */
    private static TaskCountsView countsView(TaskMilestoneCounts counts) {
        return new TaskCountsView(counts.total(), counts.notStarted(), counts.inProgress(), counts.done(),
                counts.cancelled(), counts.overdue(), counts.dueSoon(), counts.progress());
    }
}
