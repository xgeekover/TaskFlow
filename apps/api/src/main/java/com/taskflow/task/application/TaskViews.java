package com.taskflow.task.application;

import com.taskflow.customfield.application.CustomFieldViews.CustomFieldValueView;
import com.taskflow.project.application.ProjectViews.TaskCountsView;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.task.domain.DependencyType;
import com.taskflow.task.domain.Priority;
import com.taskflow.task.domain.TaskActivityCause;
import com.taskflow.task.domain.TaskActivityField;
import com.taskflow.task.domain.TaskActivityType;
import com.taskflow.task.domain.TaskProgress;
import com.taskflow.workflow.domain.StatusCategory;
import com.taskflow.workflow.domain.WorkflowTransition;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * task 의 공개 조회 결과·조건 (application 공개 API — 계약 {@code TaskSummary}·{@code Task}·{@code listTasks}·{@code getBoard}·
 * {@code getTimeline}). 리스트·보드·타임라인은 같은 Task 의 다른 투영이고 같은 필터({@link TaskFilter})를 같은 SQL 로 쓴다(뷰 간
 * 일관성 — Phase 5 게이트).
 */
public final class TaskViews {

    private TaskViews() {
    }

    /** 계약 {@code ProjectRef}. */
    public record ProjectRef(UUID id, String name, UUID workspaceId) {
    }

    /** 계약 {@code StatusRef} — UI 는 언어에 따라 {@code nameKo}/{@code nameEn} 을 고른다. */
    public record StatusRef(UUID id, StatusCategory category, String nameKo, String nameEn, String color) {
    }

    /** 계약 {@code UserSummary} — 이메일 없음. */
    public record UserRef(UUID id, String displayName) {
    }

    /** 계약 {@code TaskRef} — 부모 Task·의존성 상대 요약. */
    public record TaskRef(UUID id, String title, StatusCategory statusCategory, boolean archived) {
    }

    /**
     * 계약 {@code MilestoneRef} — 연결된 마일스톤(보관돼도 그대로 보인다 — D-064·FR-123, 연결이 없으면 {@code TaskSummary.milestone} 이
     * null). 연결은 milestone 모듈 소유라 조회 SPI({@code task.application.spi.TaskMilestoneLookup})로만 채운다 — {@link TaskViewAssembler}
     * 의 "마일스톤 자리".
     */
    public record MilestoneRef(UUID id, String name) {
    }

    /**
     * 계약 {@code TaskSummary} — 리스트·하위 Task·보드·타임라인·(Phase 7) 대시보드가 공유하는 요약. {@code overdue}·{@code dueSoon}
     * 은 요청한 사용자의 시간대로 본 "오늘" 기준이다(D-007·D-026a).
     *
     * @param subtaskCount 보관되지 않은 자식 수(어느 깊이든 — D-131)
     * @param depth        깊이 0..4(D-128) — 보관된 Task 와 대시보드 목록은 null(D-131)
     * @param wbsCode      WBS 코드(예 {@code 2.1.3} — 단계마다 보관되지 않은 형제의 ({@code wbs_position}, {@code id}) 순번, D-130) —
     *                     보관된 Task 와 대시보드 목록은 null
     * @param progress     요약 Task 의 진척(잎만, CANCELLED 제외 — D-129) — 잎·보관된 Task·대시보드 목록은 null
     */
    public record TaskSummaryView(UUID id, UUID projectId, ProjectRef project, UUID parentTaskId, TaskRef parentTask,
            UUID statusId, StatusRef status, String title, UUID assigneeId, UserRef assignee, Priority priority,
            LocalDate startDate, LocalDate dueDate, Instant completedAt, boolean overdue, boolean dueSoon,
            MilestoneRef milestone, int subtaskCount, Integer depth, String wbsCode, TaskProgress progress,
            Instant archivedAt, long version, Instant createdAt, Instant updatedAt) {

        public boolean archived() {
            return archivedAt != null;
        }
    }

    /**
     * 계약 {@code TaskListItem} = 요약 + 사용자 정의 필드 값(리스트의 필드 열 표시용).
     *
     * @param customFieldValues 값이 있는 <b>활성</b> 필드만(필드 순서) — 보관된 필드의 값은 보존되지만 나오지 않는다(D-021)
     */
    public record TaskListItemView(TaskSummaryView summary, List<CustomFieldValueView> customFieldValues) {

        public TaskListItemView {
            Objects.requireNonNull(summary, "summary");
            customFieldValues = List.copyOf(customFieldValues);
        }
    }

    /**
     * 계약 {@code Task}(상세) = 요약 + 아래.
     *
     * @param participants      참여자(표시 이름 → 사용자 {@code id} 순) — 참여자 등록은 권한을 주지 않는다(D-020)
     * @param ancestors         조상 — 뿌리 → … → 부모 순서의 {@code TaskRef}(최상위면 빈 목록 — D-131). 부모 사슬만 읽어 채운다(쓰기 응답도
     *                          같다 — 프로젝트 골격을 읽지 않는다)
     * @param subtasks          자식(보관된 것 포함, 형제 순서 ({@code wbs_position}, {@code id}), 최대 200개 — D-049·D-130). 어느 깊이의
     *                          Task 든 자식이 있으면 담는다
     * @param customFieldValues 값이 있는 <b>활성</b> 필드만(필드 순서) — 보관된 필드의 값은 보존되지만 나오지 않고, 필드를 복원하면
     *                          다시 나온다(D-021)
     */
    public record TaskDetailView(TaskSummaryView summary, String description, List<UserRef> participants,
            List<TaskRef> ancestors, List<TaskSummaryView> subtasks, List<CustomFieldValueView> customFieldValues,
            UserRef archivedBy, boolean archivedViaParent, UserRef createdBy) {

        public TaskDetailView {
            participants = List.copyOf(participants);
            ancestors = List.copyOf(ancestors);
            subtasks = List.copyOf(subtasks);
            customFieldValues = List.copyOf(customFieldValues);
        }
    }

    /**
     * 계약 {@code TaskActivity} — 활동 이력 한 건(D-027·D-044). 값은 기록 시점의 표시용 스냅샷을 <b>저장된 JSON 원문 그대로</b> 돌려준다
     * (형식은 계약의 type/field 표 — 다시 해석하지 않으므로 NUMBER 값의 자릿수·키 순서가 기록 그대로다). 설명({@code DESCRIPTION}) 변경은
     * 둘 다 null(D-044 — DB CHECK 가 보장).
     *
     * @param oldValueJson 변경 전 스냅샷의 JSON 원문 또는 null
     * @param newValueJson 변경 후 스냅샷의 JSON 원문 또는 null
     * @param actor        행위자(연쇄 변경이면 그 연쇄를 일으킨 사용자), 사용자 없는 시스템 작업이면 null
     */
    public record TaskActivityView(UUID id, UUID taskId, TaskActivityType type, TaskActivityCause cause,
            TaskActivityField field, UUID customFieldId, String oldValueJson, String newValueJson, UserRef actor,
            Instant createdAt) {

        public TaskActivityView {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(taskId, "taskId");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(cause, "cause");
            Objects.requireNonNull(createdAt, "createdAt");
        }
    }

    // ── 조건 ─────────────────────────────────────────────────────────────────────

    /** 리스트·보드 정렬 필드(계약 {@code TaskSort}·{@code BoardSort} 허용 목록). {@code STATUS} 는 상태의 {@code position}(리스트만). */
    public enum TaskSortField {
        TITLE,
        PRIORITY,
        STATUS,
        START_DATE,
        DUE_DATE,
        CREATED_AT,
        UPDATED_AT
    }

    public record TaskSort(TaskSortField field, SortDirection direction) {

        public TaskSort {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(direction, "direction");
        }
    }

    /**
     * Task 필터 — 리스트·보드·타임라인이 <b>같은 의미로</b> 쓴다(계약 "Task 필터 (리스트·보드·타임라인·대시보드가 같은 의미로 쓴다)",
     * README §4). 서로 다른 필터는 AND, 같은 필터의 여러 값은 OR. {@code unassigned} 는 담당자 필터에 "담당자 없음"을 더한다(같은 차원의
     * OR — FR-082). 보드·타임라인은 담당자·미배정·우선순위·마일스톤·검색어만 받고 보관되지 않은 Task 만 본다({@link #ofView}).
     *
     * @param archived    false = 보관되지 않은 것만, true = 보관된 것만(D-018 — 리스트만 true 를 받는다)
     * @param milestoneId 이 마일스톤에 연결된 Task 만 — 연결은 milestone 모듈의 조회 SPI 가 준 Task ID 집합으로 거른다(D-064 — D-057
     *                    의 "실제 조인"을 정정). 보관된 마일스톤이어도 연결대로 거르고, 없는 마일스톤·다른 프로젝트의 마일스톤은 빈
     *                    결과(존재를 드러내지 않는다)
     * @param search      제목 부분 일치(대소문자 무시) 또는 null
     * @param dueBefore   {@code dueDate ≤ dueBefore}(마감일 없는 Task 제외) 또는 null
     * @param dueAfter    {@code dueDate ≥ dueAfter}(마감일 없는 Task 제외) 또는 null
     * @param rootTaskId  그 Task 와 그 하위 트리만(D-131 — 프로젝트 골격(D-130)의 하위 트리 집합으로 거른다) 또는 null. 없는·보관된·다른
     *                    프로젝트의 ID 는 골격에 없어 빈 결과다(존재를 드러내지 않는다 — {@code milestoneId} 와 같다, D-064). 골격은
     *                    보관되지 않은 행이라 {@code archived=true} 와 함께 주면 늘 빈 결과다
     * @param leafOnly    true = 보관되지 않은 자식이 없는 Task 만(D-131 — 부모 인덱스를 고정한 "자식 없음" 하위 쿼리, D-069 P5-S-05). false = 조건 없음
     */
    public record TaskFilter(boolean archived, Set<UUID> statusIds, Set<StatusCategory> statusCategories,
            Set<UUID> assigneeIds, boolean unassigned, Set<Priority> priorities, LocalDate dueBefore,
            LocalDate dueAfter, UUID milestoneId, String search, UUID rootTaskId, boolean leafOnly) {

        public TaskFilter {
            statusIds = statusIds == null ? Set.of() : Set.copyOf(new LinkedHashSet<>(statusIds));
            statusCategories = statusCategories == null || statusCategories.isEmpty() ? Set.of()
                    : Set.copyOf(EnumSet.copyOf(statusCategories));
            assigneeIds = assigneeIds == null ? Set.of() : Set.copyOf(new LinkedHashSet<>(assigneeIds));
            priorities = priorities == null || priorities.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(priorities));
        }

        /** 계층 필터({@code rootTaskId}·{@code leafOnly}) 없는 필터 — WBS-08 전의 호출자(테스트 포함). */
        public TaskFilter(boolean archived, Set<UUID> statusIds, Set<StatusCategory> statusCategories,
                Set<UUID> assigneeIds, boolean unassigned, Set<Priority> priorities, LocalDate dueBefore,
                LocalDate dueAfter, UUID milestoneId, String search) {
            this(archived, statusIds, statusCategories, assigneeIds, unassigned, priorities, dueBefore, dueAfter,
                    milestoneId, search, null, false);
        }

        /** 보드·타임라인의 필터(계약 {@code getBoard}·{@code getTimeline} 파라미터) — 보관되지 않은 Task, 상태·마감 범위 필터 없음. */
        public static TaskFilter ofView(Set<UUID> assigneeIds, boolean unassigned, Set<Priority> priorities,
                UUID milestoneId, String search, UUID rootTaskId, boolean leafOnly) {
            return new TaskFilter(false, Set.of(), Set.of(), assigneeIds, unassigned, priorities, null, null,
                    milestoneId, search, rootTaskId, leafOnly);
        }

        /**
         * 범위({@code archived}) 밖의 조건이 하나라도 있는가 — 트리({@code getTaskTree})가 "필터 없음"(활성 트리의 전위 앞부분, 모두
         * {@code matched}) 과 "필터 있음"(맞는 노드 + 조상 맥락)을 가른다(D-131). {@code unassigned=false}·{@code leafOnly=false} 는 조건이 아니다.
         */
        public boolean hasConditions() {
            return !statusIds.isEmpty() || !statusCategories.isEmpty() || !assigneeIds.isEmpty() || unassigned
                    || !priorities.isEmpty() || dueBefore != null || dueAfter != null || milestoneId != null
                    || search != null || rootTaskId != null || leafOnly;
        }
    }

    /**
     * Task 목록 조회 조건(계약 {@code listTasks}). 정렬이 비면 {@code createdAt,desc}, 마지막 키는 항상 {@code id}(마지막 정렬 키의
     * 방향 — D-048 A-22).
     */
    public record TaskPageQuery(UUID projectId, TaskFilter filter, int page, int size, List<TaskSort> sort) {

        public static final List<TaskSort> DEFAULT_SORT =
                List.of(new TaskSort(TaskSortField.CREATED_AT, SortDirection.DESC));

        public TaskPageQuery {
            Objects.requireNonNull(projectId, "projectId");
            Objects.requireNonNull(filter, "filter");
            sort = sort == null || sort.isEmpty() ? DEFAULT_SORT : List.copyOf(sort);
            if (page < 0 || size < 1) {
                throw new IllegalArgumentException("page ≥ 0, size ≥ 1: " + page + "/" + size);
            }
        }
    }

    /**
     * 보드 조회 조건(계약 {@code getBoard}). 열 안 정렬이 비면 {@code priority,desc → dueDate,asc(없음은 뒤) → createdAt,asc}(FR-065),
     * 지정해도 기본 정렬은 붙지 않고 마지막 키는 항상 {@code id}(마지막 정렬 키의 방향 — D-048 A-22). {@code STATUS} 는 받지 않는다(열이
     * 상태다 — 계약 {@code BoardSort}).
     */
    public record BoardQuery(UUID projectId, TaskFilter filter, List<TaskSort> sort) {

        public static final List<TaskSort> DEFAULT_SORT = List.of(
                new TaskSort(TaskSortField.PRIORITY, SortDirection.DESC),
                new TaskSort(TaskSortField.DUE_DATE, SortDirection.ASC),
                new TaskSort(TaskSortField.CREATED_AT, SortDirection.ASC));

        public BoardQuery {
            Objects.requireNonNull(projectId, "projectId");
            Objects.requireNonNull(filter, "filter");
            if (filter.archived()) {
                throw new IllegalArgumentException("보드는 보관되지 않은 Task 만 본다");
            }
            sort = sort == null || sort.isEmpty() ? DEFAULT_SORT : List.copyOf(sort);
            if (sort.stream().anyMatch(key -> key.field() == TaskSortField.STATUS)) {
                throw new IllegalArgumentException("보드 열 안 정렬에 status 는 없다(계약 BoardSort)");
            }
        }
    }

    /** 타임라인 조회 조건(계약 {@code getTimeline}) — 정렬은 고정(WBS 전위 — D-131). */
    public record TimelineQuery(UUID projectId, TaskFilter filter) {

        public TimelineQuery {
            Objects.requireNonNull(projectId, "projectId");
            Objects.requireNonNull(filter, "filter");
            if (filter.archived()) {
                throw new IllegalArgumentException("타임라인은 보관되지 않은 Task 만 본다");
            }
        }
    }

    // ── 보드 ─────────────────────────────────────────────────────────────────────

    /**
     * 계약 {@code BoardColumn} — 활성 상태 하나.
     *
     * @param taskCount 필터에 맞는 이 열의 <b>실제</b> Task 수(응답이 잘려도 정확 — D-011)
     * @param tasks     이 응답에 담긴 카드(열 안 정렬 순서)
     */
    public record BoardColumnView(StatusRef status, boolean isDefault, int taskCount, List<TaskSummaryView> tasks) {

        public BoardColumnView {
            tasks = List.copyOf(tasks);
        }
    }

    /**
     * 계약 {@code Board} — 열은 활성 상태({@code position} → {@code id}), 전환 규칙은 드래그 가능한 열을 미리 보이게(최종 판정은 서버 —
     * {@code enforceTransitions=false} 면 참고용).
     *
     * @param truncated 응답 상한({@link com.taskflow.task.domain.TaskPolicies#MAX_VIEW_TASKS})을 넘어 일부 카드가 빠졌는가 — 데이터
     *                  상한이 아니다(D-048 A-04)
     */
    public record BoardView(UUID projectId, boolean enforceTransitions, List<WorkflowTransition> transitions,
            List<BoardColumnView> columns, boolean truncated) {

        public BoardView {
            transitions = List.copyOf(transitions);
            columns = List.copyOf(columns);
        }
    }

    // ── 타임라인 ─────────────────────────────────────────────────────────────────

    /** 계약 {@code DependencyEdge} — 양쪽 Task 가 모두 {@code Timeline.tasks} 에 있는 간선. */
    public record DependencyEdgeView(UUID id, DependencyType type, UUID predecessorTaskId, UUID successorTaskId) {
    }

    /** 계약 {@code TimelineWarningType}(D-022). */
    public enum TimelineWarningType {
        /** 후행 Task 의 시작일이 선행 Task 의 마감일보다 이르다(ADR-009 §3.3). */
        DEPENDENCY_SCHEDULE_CONFLICT
    }

    /** 계약 {@code TimelineWarning} — 막지 않고 알리기만 한다(자동 일정 조정 없음 — D-022). */
    public record TimelineWarningView(TimelineWarningType type, UUID dependencyId, UUID predecessorTaskId,
            UUID successorTaskId) {
    }

    /**
     * 계약 {@code Milestone} 의 타임라인 항목 — 보관되지 않은 마일스톤({@code dueDate} → {@code id}). milestone 모듈 소유 데이터라 조회
     * SPI 로만 채우고 {@code taskCounts} 는 task 가 센다(D-064 — {@code Project.taskCounts}·{@code listMilestones} 의
     * {@code Milestone.taskCounts} 와 같은 판정식, 타임라인 필터와 무관하게 마일스톤 전체 기준).
     *
     * @param status 계약 {@code MilestoneStatus} 코드({@code OPEN}·{@code COMPLETED}) — 상태 enum 은 milestone 모듈의 것이라 코드로 받는다
     */
    public record TimelineMilestoneView(UUID id, UUID projectId, String name, String description, LocalDate dueDate,
            String status, TaskCountsView taskCounts, Instant archivedAt, long version, Instant createdAt,
            Instant updatedAt) {
    }

    /**
     * Task 트리 조회 조건(계약 {@code getTaskTree} — D-131): {@code listTasks} 와 같은 필터(정렬·페이지·{@code archived} 없음 — 보관되지
     * 않은 Task 만) + {@code rootTaskId}·{@code leafOnly}.
     */
    public record TaskTreeQuery(UUID projectId, TaskFilter filter) {

        public TaskTreeQuery {
            Objects.requireNonNull(projectId, "projectId");
            Objects.requireNonNull(filter, "filter");
            if (filter.archived()) {
                throw new IllegalArgumentException("트리는 보관되지 않은 Task 만 본다");
            }
        }
    }

    /**
     * 계약 {@code TaskTreeNode} = 리스트 항목({@code TaskListItem}) + {@code matched}.
     *
     * @param matched 필터에 맞는 노드면 true, 맞는 노드의 조상이라 맥락으로 온 노드면 false(필터가 없으면 모두 true)
     */
    public record TaskTreeNodeView(TaskListItemView item, boolean matched) {

        public TaskTreeNodeView {
            Objects.requireNonNull(item, "item");
        }
    }

    /**
     * 계약 {@code TaskTree}(D-131).
     *
     * @param today     요청한 사용자 시간대의 오늘(D-007)
     * @param nodes     WBS 전위 순서 — 필터 없음이면 활성 트리, 필터 있음이면 맞는 노드 + 그 조상(맥락 — {@code matched=false})
     * @param truncated 노드가 응답 상한(2,000 — 맥락 행도 센다, D-130)을 넘어 전위 앞부분만 담았는가
     */
    public record TaskTreeView(UUID projectId, LocalDate today, List<TaskTreeNodeView> nodes, boolean truncated) {

        public TaskTreeView {
            Objects.requireNonNull(projectId, "projectId");
            Objects.requireNonNull(today, "today");
            nodes = List.copyOf(nodes);
        }
    }

    /**
     * 계약 {@code Timeline}.
     *
     * @param today     요청한 사용자 시간대의 오늘(D-007 — 간트의 오늘 선, {@code overdue} 와 같은 기준)
     * @param tasks     보관되지 않은 Task(일정 없는 Task 포함), WBS 전위 순서(D-131) — 잘리면 전위 앞부분
     * @param dependencies 양끝이 {@code tasks} 에 있는 간선 — 의존성 {@code id} 순으로 간선 응답 상한(5,000 — D-069)까지
     * @param warnings     담긴 간선({@code dependencies}) 중 일정이 어긋난 것만, 간선 순서
     * @param truncated    Task 응답 상한(2,000)이나 간선 응답 상한(5,000)을 넘어 일부 Task(와 그 간선·경고)나 간선(과 그 경고)이 빠졌는가
     *                     — 데이터 상한이 아니다(D-048 A-04·D-069)
     */
    public record TimelineView(UUID projectId, LocalDate today, List<TaskSummaryView> tasks,
            List<DependencyEdgeView> dependencies, List<TimelineMilestoneView> milestones,
            List<TimelineWarningView> warnings, boolean truncated) {

        public TimelineView {
            tasks = List.copyOf(tasks);
            dependencies = List.copyOf(dependencies);
            milestones = List.copyOf(milestones);
            warnings = List.copyOf(warnings);
        }
    }
}
