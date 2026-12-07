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
import com.taskflow.task.application.TaskViews.TaskTreeNodeView;
import com.taskflow.task.application.TaskViews.TaskTreeQuery;
import com.taskflow.task.application.TaskViews.TaskTreeView;
import com.taskflow.task.application.TaskViews.TimelineMilestoneView;
import com.taskflow.task.application.TaskViews.TimelineQuery;
import com.taskflow.task.application.TaskViews.TimelineView;
import com.taskflow.task.application.TaskViews.TimelineWarningType;
import com.taskflow.task.application.TaskViews.TimelineWarningView;
import com.taskflow.task.application.TaskViews.UserRef;
import com.taskflow.task.application.port.TaskDependencyRepository;
import com.taskflow.task.application.port.TaskQueryRepository;
import com.taskflow.task.application.port.TaskQueryRepository.AncestorRow;
import com.taskflow.task.application.port.TaskQueryRepository.TaskDetailRow;
import com.taskflow.task.application.port.TaskQueryRepository.TaskScope;
import com.taskflow.task.application.port.TaskQueryRepository.TaskSummaryRow;
import com.taskflow.task.application.port.TaskRepository;
import com.taskflow.task.application.spi.TaskMilestoneLookup;
import com.taskflow.task.application.spi.TaskMilestoneSnapshot;
import com.taskflow.task.domain.TaskDependency;
import com.taskflow.task.domain.TaskPolicies;
import com.taskflow.task.domain.TaskProgress;
import com.taskflow.task.domain.TaskTree;
import com.taskflow.workflow.application.WorkflowViews.TransitionConfigView;
import com.taskflow.workflow.application.WorkflowViews.WorkflowStatusView;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
     * 상세(계약 {@code getTask} — 읽기) — 조상(뿌리 → 부모)·자식(보관 포함, ({@code wbs_position}, {@code id}) 순)·참여자·활성 필드 값을
     * 함께. 없으면 404. 조상은 부모 사슬만 단계마다 한 문장으로 읽고, {@code depth}·{@code wbsCode}·{@code progress}·{@code subtaskCount}
     * 는 프로젝트 골격 한 문장(D-130)에서 — 리스트·보드·타임라인과 같은 값이다(AC-384).
     */
    TaskDetailView detail(UUID viewerId, UUID taskId) {
        return detail(viewerId, taskId,
                (summary, ancestors, subtasks) -> Hierarchy.of(TaskTree.of(queries.skeleton(summary.projectId()))));
    }

    /**
     * {@code Task} 를 돌려주는 쓰기 응답(생성·수정·상태·일정 변경·이동·보관·복원) — {@link #detail} 과 같은 표현이지만 프로젝트 골격을
     * <b>읽지 않는다</b>(D-131·AC-388): {@code depth}·조상은 부모 사슬, {@code wbsCode} 는 사슬의 단계마다 앞선 보관되지 않은 형제 수(한
     * 문장 — {@link TaskQueryRepository#siblingRanks}), {@code progress}·{@code subtaskCount} 는 그 Task 의 보관되지 않은 하위 트리를
     * 단계마다 한 문장씩({@link TaskQueryRepository#activeChildren} — 잎이면 문장 없음). 문장 수는 프로젝트 크기와 무관하다.
     */
    TaskDetailView writeResponse(UUID actorId, UUID taskId) {
        return detail(actorId, taskId, this::chainHierarchy);
    }

    private TaskDetailView detail(UUID viewerId, UUID taskId, HierarchySource source) {
        TaskDetailRow row = queries.findDetail(taskId).orElseThrow(TaskErrors::notFound);
        LocalDate today = today(viewerId);
        TaskSummaryRow summary = row.summary();
        List<AncestorRow> ancestorRows = queries.findAncestors(summary.projectId(), summary.parentTaskId());
        List<TaskRef> ancestors = ancestorRows.stream()
                .map(ancestor -> new TaskRef(ancestor.id(), ancestor.title(), ancestor.statusCategory(),
                        ancestor.archivedAt() != null))
                .toList();
        List<TaskSummaryRow> subtaskRows = queries.findSubtasks(summary.projectId(), summary.id());
        List<TaskSummaryRow> shown = Stream.concat(Stream.of(summary), subtaskRows.stream()).toList();
        Lookups lookups = lookups(today, shown, source.hierarchy(summary, ancestorRows, subtaskRows));
        List<TaskSummaryView> subtasks = subtaskRows.stream().map(subtask -> summary(subtask, lookups)).toList();
        UserRef archivedBy = row.archivedById() == null ? null : new UserRef(row.archivedById(), row.archivedByName());
        List<CustomFieldValueView> values = customFieldValues.valuesFor(List.of(summary.id()))
                .getOrDefault(summary.id(), List.of());
        return new TaskDetailView(summary(summary, lookups), row.description(),
                tasks.participants(summary.projectId(), summary.id()), ancestors, subtasks, values, archivedBy,
                row.archivedViaParent(), new UserRef(row.createdById(), row.createdByName()));
    }

    /**
     * 쓰기 응답의 계층 값(D-131 — 사슬만): 보관된 Task 는 셋 다 null·자식 수 0(보관은 하위 트리 전체로 번진다 — D-128). 아니면 사슬
     * (뿌리 → … → 자기)의 형제 순번 한 문장으로 WBS 코드를, 자기 하위 트리를 단계마다 읽어 그 Task 를 뿌리로 한 작은 {@link TaskTree} 로
     * 진척·자식 수·자식들의 코드를 만든다. 첫 단계(자식)는 이미 읽은 {@code subtaskRows}(형제 순서)를 쓴다.
     */
    private Hierarchy chainHierarchy(TaskSummaryRow task, List<AncestorRow> ancestors, List<TaskSummaryRow> subtaskRows) {
        if (task.archivedAt() != null) {
            return Hierarchy.NONE;
        }
        UUID projectId = task.projectId();
        List<UUID> chain = Stream.concat(ancestors.stream().map(AncestorRow::id), Stream.of(task.id())).toList();
        String code = String.join(".", queries.siblingRanks(projectId, chain).stream()
                .map(rank -> Integer.toString(rank + 1)).toList());
        int depth = ancestors.size();
        List<TaskTree.Node> nodes = new ArrayList<>();
        nodes.add(new TaskTree.Node(task.id(), null, 0, task.statusCategory()));
        List<UUID> level = new ArrayList<>();
        for (TaskSummaryRow child : subtaskRows) {
            if (child.archivedAt() == null) {
                nodes.add(new TaskTree.Node(child.id(), task.id(), level.size(), child.statusCategory()));
                level.add(child.id());
            }
        }
        // 자식(깊이 depth + 1)은 이미 있다 — 단계 below 는 깊이 depth + 1 + below 를 읽고, 그 깊이는 최대 MAX_DEPTH - 1(D-128)이다.
        // 그래서 below < MAX_DEPTH - 1 - depth 까지만 묻는다(마지막 깊이 아래의 빈 문장 없음 — WBS-07 리뷰 R2).
        for (int below = 1; !level.isEmpty() && below < TaskPolicies.MAX_DEPTH - 1 - depth; below++) {
            List<TaskTree.Node> next = queries.activeChildren(projectId, level);
            nodes.addAll(next);
            level = next.stream().map(TaskTree.Node::id).toList();
        }
        TaskTree subtree = TaskTree.of(nodes);
        return new Hierarchy() {
            @Override
            public int childCount(UUID id) {
                return subtree.childCount(id);
            }

            @Override
            public Integer depth(UUID id) {
                Integer below = subtree.depth(id);
                return below == null ? null : depth + below;
            }

            @Override
            public String wbsCode(UUID id) {
                String relative = subtree.wbsCode(id); // 그 Task 가 "1" 인 코드
                return relative == null ? null : code + relative.substring(1);
            }

            @Override
            public TaskProgress progress(UUID id) {
                return subtree.progress(id);
            }
        };
    }

    /** 목록 페이지 — 항목마다 활성 필드 값(페이지 전체를 한 번에 조회). */
    PageResult<TaskListItemView> page(UUID viewerId, TaskPageQuery query) {
        LocalDate today = today(viewerId);
        TaskTree tree = TaskTree.of(queries.skeleton(query.projectId()));
        PageResult<TaskSummaryRow> rows = queries.page(scope(query.projectId(), query.filter(), tree), query.page(),
                query.size(), query.sort());
        List<UUID> ids = rows.items().stream().map(TaskSummaryRow::id).toList();
        Lookups lookups = lookups(today, rows.items(), Hierarchy.of(tree));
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
        TaskTree tree = TaskTree.of(queries.skeleton(query.projectId()));
        TaskScope scope = scope(query.projectId(), query.filter(), tree);
        List<UUID> statusIds = columns.stream().map(WorkflowStatusView::id).toList();
        Map<UUID, Integer> counts = queries.countByStatus(scope, statusIds);
        List<TaskSummaryRow> rows = queries.boardRows(scope, statusIds, query.sort(), TaskPolicies.MAX_VIEW_TASKS + 1);
        boolean truncated = rows.size() > TaskPolicies.MAX_VIEW_TASKS;
        List<TaskSummaryRow> shown = truncated ? rows.subList(0, TaskPolicies.MAX_VIEW_TASKS) : rows;
        Lookups lookups = lookups(today, shown, Hierarchy.of(tree));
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
     * 타임라인 — 리스트와 같은 조건의 보관되지 않은 Task(일정 없는 Task 포함)를 <b>WBS 전위 순서</b>(D-131)로 응답 상한
     * ({@link TaskPolicies#MAX_VIEW_TASKS})까지: id 만 거른 문장 → 골격({@link TaskTree})의 전위로 정렬 → 앞 2,000 → 그 창의 행 문장(D-130).
     * 잘리면 전위 앞부분이 남는다. 양끝이 응답에 있는 의존성만(잘리거나 필터로 빠진 Task·보관된 Task 의 간선은 빠진다)을 의존성 생성 순
     * ({@code id})으로 간선 응답 상한({@link TaskPolicies#MAX_TIMELINE_DEPENDENCIES} — D-069 P5-S-04)까지, 그 <b>담긴</b> 간선 중 일정이
     * 어긋난 것은 경고(ADR-009 §3.3 — {@link TaskPolicies#isScheduleConflict}). 경고도 간선 순서다. Task 는 거른 ID 수로, 간선은 하나를
     * 넘겨 읽은 간선 문장으로 잘림을 판정한다(D-066). 둘 중 하나라도 잘리면 {@code truncated}. 골격과 ID 문장 사이에 생긴 Task(골격에 없음
     * — 같은 읽기 트랜잭션도 READ COMMITTED 라 문장마다 최신 커밋을 본다, D-042)는 전위 뒤에 {@code id} 순으로 온다.
     */
    TimelineView timeline(UUID viewerId, TimelineQuery query) {
        LocalDate today = today(viewerId);
        TaskTree tree = TaskTree.of(queries.skeleton(query.projectId()));
        List<UUID> ids = new ArrayList<>(queries.timelineIds(scope(query.projectId(), query.filter(), tree)));
        ids.sort(Comparator.comparingInt((UUID id) -> {
            int index = tree.preorderIndex(id);
            return index < 0 ? Integer.MAX_VALUE : index;
        }).thenComparing(TaskTree.ID_ORDER));
        boolean tasksTruncated = ids.size() > TaskPolicies.MAX_VIEW_TASKS;
        List<UUID> window = tasksTruncated ? ids.subList(0, TaskPolicies.MAX_VIEW_TASKS) : ids;
        Map<UUID, TaskSummaryRow> rows = new HashMap<>();
        queries.summariesByIds(query.projectId(), window).forEach(row -> rows.put(row.id(), row));
        List<TaskSummaryRow> shown = window.stream().map(rows::get).filter(Objects::nonNull).toList();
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
        Lookups lookups = lookups(today, shown, Hierarchy.of(tree));
        return new TimelineView(query.projectId(), today, shown.stream().map(row -> summary(row, lookups)).toList(),
                edges, timelineMilestones(query.projectId(), today), warnings, tasksTruncated || edgesTruncated);
    }

    /**
     * 트리(계약 {@code getTaskTree} — D-130·D-131). 골격 한 문장으로 만든 {@link TaskTree} 에서 노드를 정한다:
     * <ul>
     *   <li><b>필터 없음</b>({@link TaskFilter#hasConditions} 가 false): 활성 트리 전체를 전위 순서로 — 모두 {@code matched}. ID 문장 없음.</li>
     *   <li><b>필터 있음</b>: 리스트와 같은 조건의 ID 문장({@link TaskQueryRepository#timelineIds} — 같은 {@code TaskFilterSql}) → 맞는 노드와 그
     *       조상(골격의 부모 사슬 — 맥락, {@code matched=false})의 합집합을 전위 순서로.</li>
     * </ul>
     * 응답 상한({@link TaskPolicies#MAX_VIEW_TASKS} — 맥락 행도 센다, D-130)을 넘으면 전위 앞부분과 {@code truncated}. 전위의 앞부분은
     * 늘 조상이 닫혀 있다(조상이 자손보다 앞). 창의 행은 보관되지 않은 것만 한 문장으로 읽는다({@link TaskQueryRepository#summariesByIds}
     * — 골격과 그 문장 사이에 보관된 Task 는 빠진다, WBS-07 리뷰 R1). 골격 뒤에 생긴 Task(ID 문장에는 있고 골격에는 없다 — READ
     * COMMITTED, D-042)는 트리에 넣지 않는다 — 깊이·코드·부모 맥락이 없는 행이 트리를 깨지 않게(다음 읽기에 나온다, 타임라인은 전위 뒤에
     * 붙인다). 행마다 리스트 항목처럼 활성 필드 값을 한 번에 붙인다. 문장 수는 노드 수와 무관하다(AC-388).
     */
    TaskTreeView tree(UUID viewerId, TaskTreeQuery query) {
        LocalDate today = today(viewerId);
        UUID projectId = query.projectId();
        TaskTree tree = TaskTree.of(queries.skeleton(projectId));
        List<UUID> ordered;
        Set<UUID> matched;
        if (!query.filter().hasConditions()) {
            ordered = tree.preorder();
            matched = null;
        } else {
            matched = new HashSet<>();
            for (UUID id : queries.timelineIds(scope(projectId, query.filter(), tree))) {
                if (tree.contains(id)) {
                    matched.add(id);
                }
            }
            Set<UUID> withContext = new HashSet<>(matched);
            for (UUID id : matched) {
                // 이미 든 조상에서 멈춘다 — 그 위는 그 조상이 넣었거나(맥락) 넣을 것이다(맞는 노드) — 전체 O(노드 수)
                for (UUID up = tree.parent(id); up != null && withContext.add(up); up = tree.parent(up)) {
                    // 사슬을 올라가며 맥락을 더한다
                }
            }
            ordered = new ArrayList<>(withContext);
            ordered.sort(Comparator.comparingInt(tree::preorderIndex));
        }
        boolean truncated = ordered.size() > TaskPolicies.MAX_VIEW_TASKS;
        List<UUID> window = truncated ? ordered.subList(0, TaskPolicies.MAX_VIEW_TASKS) : ordered;
        Map<UUID, TaskSummaryRow> rows = new HashMap<>();
        queries.summariesByIds(projectId, window).forEach(row -> rows.put(row.id(), row));
        List<TaskSummaryRow> shown = window.stream().map(rows::get).filter(Objects::nonNull).toList();
        Lookups lookups = lookups(today, shown, Hierarchy.of(tree));
        List<UUID> shownIds = shown.stream().map(TaskSummaryRow::id).toList();
        Map<UUID, List<CustomFieldValueView>> values = shownIds.isEmpty() ? Map.of()
                : customFieldValues.valuesFor(shownIds);
        List<TaskTreeNodeView> nodes = shown.stream()
                .map(row -> new TaskTreeNodeView(new TaskListItemView(summary(row, lookups),
                        values.getOrDefault(row.id(), List.of())), matched == null || matched.contains(row.id())))
                .toList();
        return new TaskTreeView(projectId, today, nodes, truncated);
    }

    /**
     * 여러 프로젝트에 걸친 Task 요약 — 대시보드({@link TaskDashboardQueries} — D-081)의 내 업무·지연 목록. 리스트·보드·타임라인과
     * <b>같은 투영</b>({@link #summary})이고 표시 재료도 묶음마다 한 번씩이다(N+1 금지 — E-19): 연결된 마일스톤(SPI 한 번 — 여러
     * 프로젝트가 섞여도 된다), 보관되지 않은 자식 수(프로젝트를 가로지르는 집계 한 문장 — 어느 깊이든 묻는다, D-131). 프로젝트 골격은
     * 읽지 않아 {@code depth}·{@code wbsCode}·{@code progress} 는 null 이다(D-130·D-131). 사용자 정의 필드 값은 없다(계약 {@code TaskSummary}).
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
        Lookups lookups = lookups(today, rows, Hierarchy.countsOnly(subtaskCounts));
        return rows.stream().map(row -> summary(row, lookups)).toList();
    }

    private TaskSummaryView summary(TaskSummaryRow row, Lookups lookups) {
        TaskRef parent = row.parentTaskId() == null ? null
                : new TaskRef(row.parentTaskId(), row.parentTitle(), row.parentStatusCategory(),
                        row.parentArchivedAt() != null);
        UserRef assignee = row.assigneeId() == null ? null : new UserRef(row.assigneeId(), row.assigneeName());
        LocalDate today = lookups.today();
        Hierarchy hierarchy = lookups.hierarchy();
        return new TaskSummaryView(row.id(), row.projectId(), new ProjectRef(row.projectId(), row.projectName(),
                row.workspaceId()), row.parentTaskId(), parent, row.statusId(),
                new StatusRef(row.statusId(), row.statusCategory(), row.statusNameKo(), row.statusNameEn(),
                        row.statusColor()), row.title(), row.assigneeId(), assignee, row.priority(), row.startDate(),
                row.dueDate(), row.completedAt(),
                TaskPolicies.isOverdue(row.dueDate(), row.statusCategory(), today),
                TaskPolicies.isDueSoon(row.dueDate(), row.statusCategory(), today, settings.dueSoonDays()),
                lookups.milestones().get(row.id()), hierarchy.childCount(row.id()), hierarchy.depth(row.id()),
                hierarchy.wbsCode(row.id()), hierarchy.progress(row.id()), row.archivedAt(), row.version(),
                row.createdAt(), row.updatedAt());
    }

    /**
     * 응답 하나에 담긴 Task 묶음의 표시 재료 — 묶음마다 한 번씩만 조회한다(N+1 금지 — E-19): 연결된 마일스톤(SPI 한 번)과 계층 값
     * ({@link Hierarchy} — 읽기는 골격 한 문장, 쓰기 응답은 사슬 문장, 대시보드는 자식 수 집계 한 문장).
     */
    private Lookups lookups(LocalDate today, Collection<TaskSummaryRow> shown, Hierarchy hierarchy) {
        return new Lookups(today, milestonesOf(shown.stream().map(TaskSummaryRow::id).toList()), hierarchy);
    }

    /** {@link #lookups} 의 결과 — "오늘"(요청자 시간대), Task 마다 연결된 마일스톤, 계층 값. */
    private record Lookups(LocalDate today, Map<UUID, MilestoneRef> milestones, Hierarchy hierarchy) {
    }

    /**
     * Task 마다의 계층 값(계약 {@code TaskSummary.subtaskCount}·{@code depth}·{@code wbsCode}·{@code progress}). 보관된 Task 는 null·0
     * (D-131).
     */
    private interface Hierarchy {

        /** 계층 값 없음(보관된 Task 의 쓰기 응답) — 셋 다 null, 자식 수 0. */
        Hierarchy NONE = countsOnly(Map.of());

        int childCount(UUID id);

        Integer depth(UUID id);

        String wbsCode(UUID id);

        TaskProgress progress(UUID id);

        static Hierarchy of(TaskTree tree) {
            return new Hierarchy() {
                @Override
                public int childCount(UUID id) {
                    return tree.childCount(id);
                }

                @Override
                public Integer depth(UUID id) {
                    return tree.depth(id);
                }

                @Override
                public String wbsCode(UUID id) {
                    return tree.wbsCode(id);
                }

                @Override
                public TaskProgress progress(UUID id) {
                    return tree.progress(id);
                }
            };
        }

        /** 자식 수만 — 대시보드(프로젝트를 가로지르는 목록 — 골격 없음, 셋 다 null). */
        static Hierarchy countsOnly(Map<UUID, Integer> childCounts) {
            return new Hierarchy() {
                @Override
                public int childCount(UUID id) {
                    return childCounts.getOrDefault(id, 0);
                }

                @Override
                public Integer depth(UUID id) {
                    return null;
                }

                @Override
                public String wbsCode(UUID id) {
                    return null;
                }

                @Override
                public TaskProgress progress(UUID id) {
                    return null;
                }
            };
        }
    }

    /** {@link #detail} 의 계층 값 출처 — 읽기는 골격, 쓰기 응답은 사슬({@link #chainHierarchy}). */
    @FunctionalInterface
    private interface HierarchySource {
        Hierarchy hierarchy(TaskSummaryRow task, List<AncestorRow> ancestors, List<TaskSummaryRow> subtasks);
    }

    /** 그 사용자의 시간대로 본 오늘(D-007) — task 안의 한 곳({@link TaskCounting#today}). */
    private LocalDate today(UUID userId) {
        return counting.today(userId);
    }

    /**
     * 조회 범위 — 마일스톤 필터가 있으면 그 Task ID 집합으로 푼다(task 의 SQL 은 마일스톤 테이블을 읽지 않는다 — D-064). {@code rootTaskId}
     * 는 요청의 골격({@code tree} — 응답마다 한 번 읽은 것)에서 그 하위 트리 집합으로 푼다(D-131): 없는·보관된·다른 프로젝트의 ID 는 골격에
     * 없어 빈 집합 → 빈 결과(존재를 드러내지 않는다). 골격만 보므로 잠그지도 다른 프로젝트를 읽지도 않는다.
     */
    private TaskScope scope(UUID projectId, TaskFilter filter, TaskTree tree) {
        return new TaskScope(projectId, filter,
                filter.milestoneId() == null ? null : milestoneTaskIds(projectId, filter.milestoneId()),
                filter.rootTaskId() == null ? null : new HashSet<>(tree.subtree(filter.rootTaskId())));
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
