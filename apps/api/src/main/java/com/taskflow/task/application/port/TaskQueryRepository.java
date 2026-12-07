package com.taskflow.task.application.port;

import com.taskflow.shared.application.PageResult;
import com.taskflow.task.application.TaskViews.TaskFilter;
import com.taskflow.task.application.TaskViews.TaskSort;
import com.taskflow.task.domain.Priority;
import com.taskflow.task.domain.TaskTree;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Task 표현·집계 조회 포트 — 표시에 필요한 프로젝트·상태·사용자 이름을 한 SQL 로 함께 읽는다(N+1 금지, overview §3.4 R1: 하위
 * 모듈 테이블은 표시 목적으로 읽기 전용 조인). 접근 판정은 호출자가 먼저 했다.
 *
 * <p>리스트({@link #page})·보드({@link #countByStatus}·{@link #boardRows})·타임라인({@link #timelineIds})은 같은 {@link TaskScope}
 * 를 <b>같은 조건 SQL</b> 로 바꾼다(뷰 간 일관성 — 같은 필터면 같은 Task 집합).
 */
public interface TaskQueryRepository {

    /** 상세 재료 — 없으면 비어 있다. */
    Optional<TaskDetailRow> findDetail(UUID taskId);

    /** 하위 Task 요약 — 보관된 것 포함, 형제 순서 ({@code wbs_position}, {@code id})(계약 {@code Task.subtasks} — D-130·D-131). */
    List<TaskSummaryRow> findSubtasks(UUID projectId, UUID parentTaskId);

    /**
     * 조상 사슬 — 뿌리 → … → {@code parentTaskId} 순서의 {@code TaskRef} 재료(계약 {@code Task.ancestors}, D-131). 부모 사슬만 따라가며
     * 단계마다 한 행 한 문장(기본 키 점 읽기 — 깊이 5 라 많아야 4 문장, 프로젝트 크기와 무관 — AC-388). {@code parentTaskId} 가 null 이면
     * 빈 목록. 잠그지 않는다.
     */
    List<AncestorRow> findAncestors(UUID projectId, UUID parentTaskId);

    /** 프로젝트의 Task 페이지 — 필터·정렬(허용 목록의 열만 SQL 에 들어간다)·마지막 키 {@code id}. */
    PageResult<TaskSummaryRow> page(TaskScope scope, int page, int size, List<TaskSort> sort);

    /**
     * 보드 열마다 필터에 맞는 <b>실제</b> Task 수 — {@code statusIds}(보드의 열 = 활성 상태) 안에서만. Task 가 없는 상태는 빠진다.
     */
    Map<UUID, Integer> countByStatus(TaskScope scope, Collection<UUID> statusIds);

    /**
     * 보드 카드 — {@code statusIds} 안에서 열 순서(상태 {@code position} → {@code id}) → 열 안 정렬 → 마지막 키 {@code id} 로 앞에서부터
     * 최대 {@code limit} 건(응답 상한 판정은 호출자가 {@code limit} 을 하나 크게 줘서 한다).
     */
    List<TaskSummaryRow> boardRows(TaskScope scope, Collection<UUID> statusIds, List<TaskSort> sort, int limit);

    /**
     * 타임라인·트리 후보 — 리스트와 같은 조건(같은 {@link TaskScope} SQL)에 맞는 Task 의 {@code id} 만, 순서 없이 전부(D-130 "id 만 거른
     * 문장"). 순서(전위)와 응답 상한(앞 2,000)은 호출자가 골격({@link #skeleton})으로 정하고 행은 {@link #summariesByIds} 로 읽는다.
     */
    List<UUID> timelineIds(TaskScope scope);

    /**
     * 그 프로젝트의 <b>보관되지 않은</b> Task 요약 — {@code ids} 에 있는 것만(순서 없음, 없는·보관된 ID 는 빠진다). 묶음 크기와 무관하게 한
     * 문장. 보관 조건을 다시 거는 것은 ID 문장(또는 골격)과 이 문장 사이에 보관된 Task 가 창에 섞이지 않게 하려는 것이다(READ COMMITTED —
     * 문장마다 최신 커밋, WBS-07 리뷰 R1).
     */
    List<TaskSummaryRow> summariesByIds(UUID projectId, Collection<UUID> ids);

    /**
     * 골격 문장(D-130) — 그 프로젝트의 <b>보관되지 않은</b> Task 마다 {@code id}·{@code parent_task_id}·{@code wbs_position}·
     * {@code status_category}, 골격 인덱스 고정. 프로젝트 범위 <b>읽기</b> 응답(리스트·보드·타임라인·상세)마다 한 번 — 순수 domain
     * {@link TaskTree} 의 재료(깊이·WBS 코드·자식 수·진척·전위). 쓰기 응답은 부르지 않는다(D-131 — {@link #activeChildren}·
     * {@link #siblingRanks}).
     */
    List<TaskTree.Node> skeleton(UUID projectId);

    /**
     * 그 부모들의 <b>보관되지 않은</b> 자식 — 골격과 같은 열, 부모 인덱스 고정, 한 문장(순서 없음). 쓰기 응답이 그 Task 의 하위 트리를 단계마다
     * 읽어 진척·자식 수를 센다(D-131 — 프로젝트 전체 골격을 읽지 않는다). 비면 문장 없이 빈 목록.
     */
    List<TaskTree.Node> activeChildren(UUID projectId, Collection<UUID> parentTaskIds);

    /**
     * 사슬의 Task 마다 (({@code wbs_position}, {@code id}) 순으로) 앞선 <b>보관되지 않은</b> 형제 수 — {@code chain} 과 같은 순서의 목록. 쓰기 응답의
     * WBS 코드 재료(D-131 — 단계마다 순번 = 이 수 + 1). 사슬 길이와 무관하게 한 문장(단계마다 부모 인덱스 범위를 세는 스칼라 하위 쿼리).
     * 비면 문장 없이 빈 목록.
     */
    List<Integer> siblingRanks(UUID projectId, List<UUID> chain);

    /**
     * 프로젝트별 <b>보관되지 않은</b> Task 집계(계약 {@code Project.taskCounts}). Task 가 없는 프로젝트는 빠진다. 판정식은
     * {@link #countsByTask} 와 <b>같은 집계 SQL 조각</b>이다(묶음 키만 다르다 — {@code Project}·{@code Milestone}·
     * {@code Timeline.milestones[]} 의 {@code taskCounts} 가 같은 규칙, D-064).
     *
     * @param dueSoonUntil 마감 임박의 끝(포함) = {@code today + dueSoonDays}
     */
    Map<UUID, TaskCountsRow> countsByProject(Collection<UUID> projectIds, LocalDate today, LocalDate dueSoonUntil);

    /**
     * 그 프로젝트의 <b>보관되지 않은</b> Task 중 {@code taskIds} 에 있는 것 — Task 마다 한 행({@link #countsByProject} 와 같은 판정식,
     * 값은 0 또는 1). 묶음별 합(마일스톤의 연결 Task — {@code Milestone.taskCounts}·{@code Timeline.milestones[].taskCounts})은
     * application 이 한다: 연결은 milestone 모듈 소유라 task 의 SQL 은 그 테이블을 읽지 않는다(overview §3.4 R1, D-064). 다른 프로젝트의
     * Task·없는 ID·보관된 Task 는 빠진다(세지 않는다).
     */
    Map<UUID, TaskCountsRow> countsByTask(UUID projectId, Collection<UUID> taskIds, LocalDate today,
            LocalDate dueSoonUntil);

    /** 그 프로젝트의 상태별 보관되지 않은 Task 수(계약 {@code WorkflowStatus.taskCount}). Task 가 없는 상태는 빠진다. */
    Map<UUID, Integer> activeTaskCountsByStatus(UUID projectId);

    // ── 알림(notification)이 쓰는 조회 — TaskNotificationQueries (P6-T03) ─────────────────────────

    /** Task ID 묶음의 요약 + 프로젝트(보관 포함) — 없는 ID 는 빠진다. 묶음 크기와 무관하게 한 문장. */
    Map<UUID, TaskReferenceRow> references(Collection<UUID> taskIds);

    /** 그 프로젝트의 그 Task 의 담당자·참여자(참여자는 {@code user_id} 순) — 그 프로젝트에 없는 Task 면 비어 있다. */
    Optional<TaskAudienceRow> audience(UUID projectId, UUID taskId);

    /**
     * 마감 알림 후보(ADR-012 §3.6 ①) 중 <b>한 상태 카테고리의 창</b> — 보관되지 않음 · 그 카테고리 · {@code dueFrom ≤ due_date ≤ dueTo} ·
     * 담당자 있음 · 프로젝트 보관되지 않음. {@code (due_date, id)} 오름차순, 자리 {@code (afterDueDate, afterTaskId)} 보다 뒤인 것부터 최대
     * {@code limit} 건(키셋 — P8-T08 ②, D-087 의 "카테고리별 키셋"). 카테고리 하나는 후보 인덱스 {@code (archived_at, status_category,
     * due_date)} 의 앞 두 열이 등호인 범위이고 그 안의 순서가 곧 {@code (due_date, 기본 키)} 순이라, 읽는 행이 돌려주는 행에 비례한다(정렬
     * 없음 — P6-S-02: 창 전체를 다시 정렬하면 청크마다 창 전체를 다시 읽는다). 한 청크의 문장 수가 창의 날짜 수와 무관하다(쌍마다 읽던
     * 고정 26문장 → 카테고리 2). 끝나지 않은 카테고리를 차례로 넘기는 것은 호출자(application)다. 담당자의 시간대를 같은 문장으로 읽는다.
     *
     * @param category     끝나지 않은 카테고리(NOT_STARTED·IN_PROGRESS) — 호출자가 고른다
     * @param afterDueDate 앞에서 마지막으로 준 행의 마감일 — {@code afterTaskId} 와 함께 null(그 카테고리 창의 처음부터)이거나 함께 값
     * @param afterTaskId  앞에서 마지막으로 준 행의 {@code id}
     */
    List<DueCandidateRow> dueCandidates(StatusCategory category, LocalDate dueFrom, LocalDate dueTo,
            LocalDate afterDueDate, UUID afterTaskId, int limit);

    // ── 대시보드(dashboard)가 쓰는 조회 — TaskDashboardQueries (P7-T01, D-081) ─────────────────────
    // 범위(프로젝트 ID 묶음 — 접근 가능·보관되지 않은 프로젝트)는 호출자가 정했다. 세는 행·목록 행은 그 안의 보관되지 않은 Task 다.

    /**
     * 프로젝트 묶음 안 <b>보관되지 않은</b> Task 의 담당자별 집계 — {@link #countsByProject} 와 같은 판정식·같은 문장이고 묶음 키만
     * 담당자다(담당자 없는 Task 는 {@code null} 키 — 돌려주는 지도는 {@code null} 키를 받는다). Task 가 없는 담당자는 빠진다. 한 문장.
     */
    Map<UUID, TaskCountsRow> countsByAssignee(Collection<UUID> projectIds, LocalDate today, LocalDate dueSoonUntil);

    /**
     * 그 프로젝트의 <b>보관되지 않은</b> Task 를 (상태, 담당자) 별로 센 행 — 같은 판정식, 한 문장(계약 {@code ProjectDashboard} 의
     * {@code taskCounts}·{@code byStatus}·{@code byAssignee} 를 같은 행에서 더한다). 행 순서는 담당자 표시 이름(DB 콜레이션 — 구성원
     * 목록과 같은 정렬) → 담당자 {@code id}, 담당자 없음은 마지막 → 상태 {@code id}.
     */
    List<StatusAssigneeCountsRow> countsByStatusAndAssignee(UUID projectId, LocalDate today, LocalDate dueSoonUntil);

    /**
     * 대시보드 Task 페이지 — 범위·조건({@link DashboardTaskScope}) → 정렬(허용 목록의 열만 SQL 에 들어간다) → 마지막 키 {@code id}(방향은
     * 마지막 정렬 키 — D-048 A-22). 개수와 항목은 같은 조건이다. 범위가 비면 문장 없이 빈 페이지.
     */
    PageResult<TaskSummaryRow> dashboardPage(DashboardTaskScope scope, int page, int size, List<TaskSort> sort);

    /**
     * 여러 프로젝트에 걸친 부모 Task 들의 <b>보관되지 않은</b> 하위 Task 수 — 보관되지 않은 자식을 부모 인덱스 고정으로 세고
     * 범위만 (프로젝트, 부모) 쌍의 묶음이다. 한 문장(묶음 크기·프로젝트 수와 무관 — E-19). 하위 Task 가 없는 부모는 빠진다(→ 0).
     *
     * @param parentTaskIdsByProject 프로젝트 ID → 그 프로젝트의 부모 Task ID
     */
    Map<UUID, Integer> activeSubtaskCountsAcrossProjects(Map<UUID, ? extends Collection<UUID>> parentTaskIdsByProject);

    /** {@link #countsByStatusAndAssignee} 한 행 — {@code assigneeId}·{@code assigneeName} 은 담당자 없음이면 null. */
    record StatusAssigneeCountsRow(UUID statusId, UUID assigneeId, String assigneeName, TaskCountsRow counts) {

        public StatusAssigneeCountsRow {
            Objects.requireNonNull(statusId, "statusId");
            Objects.requireNonNull(counts, "counts");
        }
    }

    /** 끝나지 않은(NOT_STARTED·IN_PROGRESS) Task 의 마감 판정 — 집계의 {@code overdue}·{@code dueSoon} 과 같은 정의(D-026a). */
    enum DueState {
        /** {@code dueDate < today}. */
        OVERDUE,
        /** {@code today ≤ dueDate ≤ dueSoonUntil}(경계 포함). */
        DUE_SOON
    }

    /**
     * 대시보드 Task 목록의 범위·조건 — 서로 다른 조건은 AND, 같은 조건의 여러 값은 OR(README §4).
     *
     * @param projectIds       범위(호출자가 접근 가능·보관되지 않은 프로젝트로 정했다) — 비면 결과 없음
     * @param assigneeIds      비면 담당자 무관, 아니면 그 담당자 중 하나(일치 없음 = 빈 결과)
     * @param statusCategories 비면 무관
     * @param dueBefore        {@code dueDate ≤ dueBefore}(마감일 없는 Task 제외) 또는 null
     * @param dueAfter         {@code dueDate ≥ dueAfter}(마감일 없는 Task 제외) 또는 null
     * @param dueState         마감 판정 또는 null(무관)
     * @param today            요청자 시간대의 오늘 — {@code dueState} 의 기준
     * @param dueSoonUntil     임박의 끝(포함) = {@code today + dueSoonDays}
     */
    record DashboardTaskScope(Set<UUID> projectIds, Set<UUID> assigneeIds, Set<StatusCategory> statusCategories,
            LocalDate dueBefore, LocalDate dueAfter, DueState dueState, LocalDate today, LocalDate dueSoonUntil) {

        public DashboardTaskScope {
            projectIds = Set.copyOf(projectIds);
            assigneeIds = assigneeIds == null ? Set.of() : Set.copyOf(assigneeIds);
            statusCategories = statusCategories == null ? Set.of() : Set.copyOf(statusCategories);
            Objects.requireNonNull(today, "today");
            Objects.requireNonNull(dueSoonUntil, "dueSoonUntil");
        }
    }

    /** {@link #references} 한 행 — 계약 {@code TaskRef}·{@code ProjectRef} 재료. */
    record TaskReferenceRow(UUID id, String title, StatusCategory statusCategory, Instant archivedAt, UUID projectId,
            String projectName, UUID workspaceId) {
    }

    /** {@link #audience} 결과 — 담당자(없으면 null)와 참여자. */
    record TaskAudienceRow(UUID assigneeId, List<UUID> participantIds) {

        public TaskAudienceRow {
            participantIds = List.copyOf(participantIds);
        }
    }

    /** {@link #dueCandidates} 한 행 — {@code assigneeTimeZone} 은 {@code users.time_zone}(IANA). */
    record DueCandidateRow(UUID taskId, UUID projectId, UUID assigneeId, LocalDate dueDate,
            StatusCategory statusCategory, String assigneeTimeZone) {
    }

    /**
     * 조회 범위 — 프로젝트 + 필터 + 마일스톤 필터를 풀어 둔 Task ID 집합. 마일스톤 연결은 milestone 모듈 소유라 task 의 SQL 은 그 테이블을
     * 읽지 않고(overview §3.4 R1), 조회 SPI 가 준 ID 집합으로만 거른다(D-064).
     *
     * <p>{@code rootTaskId}(D-131)도 같은 식으로 푼다 — 그 Task 의 하위 트리를 요청의 골격({@link #skeleton} → {@link TaskTree#subtree})에서
     * 구한 ID 집합({@code subtreeTaskIds})이다. 없는·다른 프로젝트의 ID 는 골격에 없어 빈 집합(존재를 드러내지 않는 빈 결과).
     *
     * <p>{@code filter.rootTaskId()} 가 있는데 {@code subtreeTaskIds} 가 null 이면 {@link IllegalArgumentException} — null 은 "제한
     * 없음"이라 하위 트리 조건이 조용히 빠져 프로젝트 전체가 나온다(WBS-08 리뷰 R4). 하위 트리를 풀지 않는 호출자는 {@code rootTaskId}
     * 없는 필터를 쓴다.
     *
     * @param onlyTaskIds    null 이면 제한 없음, 비어 있으면 결과 없음(일치하는 Task 가 없는 필터 — README §3 "빈 결과")
     * @param subtreeTaskIds {@code rootTaskId} 의 하위 트리 — null 이면 제한 없음(그때 {@code rootTaskId} 는 null 이어야 한다), 비어
     *                       있으면 결과 없음
     */
    record TaskScope(UUID projectId, TaskFilter filter, Set<UUID> onlyTaskIds, Set<UUID> subtreeTaskIds) {

        public TaskScope {
            Objects.requireNonNull(projectId, "projectId");
            Objects.requireNonNull(filter, "filter");
            if (filter.rootTaskId() != null && subtreeTaskIds == null) {
                throw new IllegalArgumentException("rootTaskId 가 있는 필터는 하위 트리 ID 집합(subtreeTaskIds)을 함께 준다");
            }
            onlyTaskIds = onlyTaskIds == null ? null : Set.copyOf(onlyTaskIds);
            subtreeTaskIds = subtreeTaskIds == null ? null : Set.copyOf(subtreeTaskIds);
        }

        /** {@code rootTaskId} 없는 범위 — {@code filter.rootTaskId()} 가 있으면 {@link IllegalArgumentException}. */
        public TaskScope(UUID projectId, TaskFilter filter, Set<UUID> onlyTaskIds) {
            this(projectId, filter, onlyTaskIds, null);
        }
    }

    /**
     * 계약 {@code TaskSummary} 재료 — {@code overdue}·{@code dueSoon} 은 요청자의 "오늘"로 서비스가 계산한다. {@code subtaskCount}·
     * {@code depth}·{@code wbsCode}·{@code progress} 는 여기 없다 — 프로젝트 범위 읽기는 골격({@link #skeleton}), 쓰기 응답은 사슬 문장
     * ({@link #activeChildren}·{@link #siblingRanks}), 대시보드는 {@link #activeSubtaskCountsAcrossProjects}(D-069 P5-S-05·D-130·D-131).
     */
    record TaskSummaryRow(UUID id, UUID projectId, String projectName, UUID workspaceId, UUID parentTaskId,
            String parentTitle, StatusCategory parentStatusCategory, Instant parentArchivedAt, UUID statusId,
            StatusCategory statusCategory, String statusNameKo, String statusNameEn, String statusColor, String title,
            UUID assigneeId, String assigneeName, Priority priority, LocalDate startDate, LocalDate dueDate,
            Instant completedAt, Instant archivedAt, long version, Instant createdAt, Instant updatedAt) {
    }

    /** {@link #findAncestors} 한 행 — 계약 {@code TaskRef} 재료. */
    record AncestorRow(UUID id, String title, StatusCategory statusCategory, Instant archivedAt) {
    }

    /** 계약 {@code Task}(상세) 재료. */
    record TaskDetailRow(TaskSummaryRow summary, String description, UUID archivedById, String archivedByName,
            boolean archivedViaParent, UUID createdById, String createdByName) {
    }

    /**
     * 집계 SQL 한 행(묶음 키 하나 — 프로젝트 또는 Task)의 카테고리별·지연·임박 수(계약 {@code TaskCounts} 의 재료 — {@code total}·
     * {@code progress} 는 만드는 쪽이 계산한다). 지연·임박은 동시에 세지지 않는다(경계가 겹치지 않는다).
     */
    record TaskCountsRow(int notStarted, int inProgress, int done, int cancelled, int overdue, int dueSoon) {

        public TaskCountsRow {
            if (notStarted < 0 || inProgress < 0 || done < 0 || cancelled < 0 || overdue < 0 || dueSoon < 0) {
                throw new IllegalArgumentException("Task 수는 음수가 아니다");
            }
        }
    }
}
