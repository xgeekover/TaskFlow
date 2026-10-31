package com.taskflow.task.application;

import com.taskflow.customfield.application.CustomFieldViews.CustomFieldValueView;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.task.domain.Priority;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** task 의 공개 조회 결과·조건 (application 공개 API — 계약 {@code TaskSummary}·{@code Task}·{@code listTasks}). */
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

    /** 계약 {@code TaskRef} — 부모 Task 요약. */
    public record TaskRef(UUID id, String title, StatusCategory statusCategory, boolean archived) {
    }

    /** 계약 {@code MilestoneRef} — 마일스톤 연결은 Phase 5(그 전까지 항상 null). */
    public record MilestoneRef(UUID id, String name) {
    }

    /**
     * 계약 {@code TaskSummary} — 리스트·하위 Task·(Phase 5~7) 보드·타임라인·대시보드가 공유하는 요약. {@code overdue}·{@code dueSoon}
     * 은 요청한 사용자의 시간대로 본 "오늘" 기준이다(D-007·D-026a).
     *
     * @param subtaskCount 보관되지 않은 하위 Task 수(하위 Task 자신은 항상 0)
     */
    public record TaskSummaryView(UUID id, UUID projectId, ProjectRef project, UUID parentTaskId, TaskRef parentTask,
            UUID statusId, StatusRef status, String title, UUID assigneeId, UserRef assignee, Priority priority,
            LocalDate startDate, LocalDate dueDate, Instant completedAt, boolean overdue, boolean dueSoon,
            MilestoneRef milestone, int subtaskCount, Instant archivedAt, long version, Instant createdAt,
            Instant updatedAt) {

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
     * @param subtasks          하위 Task(보관된 것 포함, {@code createdAt} 오름차순 → {@code id}, 최대 200개 — D-049). 하위 Task 의
     *                          상세에서는 빈 목록
     * @param customFieldValues 값이 있는 <b>활성</b> 필드만(필드 순서) — 보관된 필드의 값은 보존되지만 나오지 않고, 필드를 복원하면
     *                          다시 나온다(D-021)
     */
    public record TaskDetailView(TaskSummaryView summary, String description, List<UserRef> participants,
            List<TaskSummaryView> subtasks, List<CustomFieldValueView> customFieldValues, UserRef archivedBy,
            boolean archivedViaParent, UserRef createdBy) {

        public TaskDetailView {
            participants = List.copyOf(participants);
            subtasks = List.copyOf(subtasks);
            customFieldValues = List.copyOf(customFieldValues);
        }
    }

    /** 리스트 정렬 필드(계약 {@code TaskSort} 허용 목록). {@code STATUS} 는 상태의 {@code position}. */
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
     * Task 목록 조회 조건(계약 {@code listTasks}). 서로 다른 필터는 AND, 같은 필터의 여러 값은 OR. {@code unassigned} 는 담당자
     * 필터에 "담당자 없음"을 더한다(같은 차원의 OR — FR-082). 정렬이 비면 {@code createdAt,desc}, 마지막 키는 항상 {@code id}(마지막
     * 정렬 키의 방향 — D-048 A-22).
     *
     * @param archived    false = 보관되지 않은 것만, true = 보관된 것만(D-018)
     * @param milestoneId 이 마일스톤에 연결된 Task 만 — 마일스톤 연결은 Phase 5 라 지금은 항상 빈 결과
     * @param search      제목 부분 일치(대소문자 무시) 또는 null
     * @param dueBefore   {@code dueDate ≤ dueBefore}(마감일 없는 Task 제외) 또는 null
     * @param dueAfter    {@code dueDate ≥ dueAfter}(마감일 없는 Task 제외) 또는 null
     */
    public record TaskPageQuery(UUID projectId, boolean archived, Set<UUID> statusIds,
            Set<StatusCategory> statusCategories, Set<UUID> assigneeIds, boolean unassigned, Set<Priority> priorities,
            LocalDate dueBefore, LocalDate dueAfter, UUID milestoneId, String search, int page, int size,
            List<TaskSort> sort) {

        public static final List<TaskSort> DEFAULT_SORT =
                List.of(new TaskSort(TaskSortField.CREATED_AT, SortDirection.DESC));

        public TaskPageQuery {
            Objects.requireNonNull(projectId, "projectId");
            statusIds = statusIds == null ? Set.of() : Set.copyOf(new LinkedHashSet<>(statusIds));
            statusCategories = statusCategories == null || statusCategories.isEmpty() ? Set.of()
                    : Set.copyOf(EnumSet.copyOf(statusCategories));
            assigneeIds = assigneeIds == null ? Set.of() : Set.copyOf(new LinkedHashSet<>(assigneeIds));
            priorities = priorities == null || priorities.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(priorities));
            sort = sort == null || sort.isEmpty() ? DEFAULT_SORT : List.copyOf(sort);
            if (page < 0 || size < 1) {
                throw new IllegalArgumentException("page ≥ 0, size ≥ 1: " + page + "/" + size);
            }
        }
    }
}
