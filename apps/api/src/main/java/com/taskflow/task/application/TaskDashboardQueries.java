package com.taskflow.task.application;

import com.taskflow.project.application.ProjectViews.TaskCountsView;
import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.task.application.TaskViews.TaskSort;
import com.taskflow.task.application.TaskViews.TaskSortField;
import com.taskflow.task.application.TaskViews.TaskSummaryView;
import com.taskflow.task.application.TaskViews.UserRef;
import com.taskflow.task.application.port.TaskQueryRepository;
import com.taskflow.task.application.port.TaskQueryRepository.DashboardTaskScope;
import com.taskflow.task.application.port.TaskQueryRepository.DueState;
import com.taskflow.task.application.port.TaskQueryRepository.StatusAssigneeCountsRow;
import com.taskflow.task.application.port.TaskQueryRepository.TaskCountsRow;
import com.taskflow.task.application.port.TaskQueryRepository.TaskSummaryRow;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * dashboard 가 쓰는 Task 조회 — task 의 공개 application API (P7-T01, D-081 — milestone 의 {@code TaskMilestoneStatistics}·notification 의
 * {@link TaskNotificationQueries} 선례). dashboard 는 <b>범위(접근 가능·보관되지 않은 프로젝트 ID)와 조합만</b> 하고 {@code tasks} 를 읽는 SQL 을
 * 쓰지 않는다 — 판정식과 투영은 여기서 task 의 한 곳을 그대로 쓴다:
 *
 * <ul>
 *   <li>"오늘"(요청자 시간대 — D-007)과 임박 창의 끝({@code today + dueSoonDays} — D-026a)은 {@link TaskCounting}, 창의 크기는
 *       {@link TaskSettings}(마감 알림과 같은 값 — 임박 창 하나, ADR-012 §8 #4). 한 응답의 모든 판정이 같은 오늘을 쓴다(응답의
 *       {@code today} 도 그 값이다).</li>
 *   <li>집계는 판정식 한 곳({@code JdbcTaskQueryRepository} 의 집계 SQL 조각 — {@code Project.taskCounts}·{@code Milestone.taskCounts} 와
 *       같다), {@code total}·{@code progress} 는 {@link TaskMilestoneCounts#of}.</li>
 *   <li>목록의 Task 요약({@code TaskSummary})은 리스트·보드·타임라인과 같은 투영({@link TaskViewAssembler}) — 문장 수가 행 수와 무관하다
 *       (E-19).</li>
 * </ul>
 * "한 시점"(D-081): overview 의 {@code myTasks}·{@code allTasks} 는 <b>한 문장</b>(담당자별 행)에서 더하므로 {@code myTasks} 의 각 수 ≤
 * {@code allTasks} 의 같은 수이고, 프로젝트 대시보드의 {@code taskCounts}·상태별·담당자별은 <b>한 문장</b>((상태, 담당자)별 행)에서 더하므로
 * Σ 상태별 = Σ 담당자별 = {@code total} 이다.
 *
 * <p>권한 판정은 하지 않는다 — 호출자(dashboard)가 범위를 정했다(D-013·overview §3.4 R2: 접근 가능한 프로젝트로 SQL 에서 먼저 제한한다).
 * 호출자 트랜잭션이 있으면 그 안에서, 없으면 읽기 전용 트랜잭션으로.
 */
@Service
public class TaskDashboardQueries {

    private final TaskQueryRepository queries;
    private final TaskCounting counting;
    private final TaskViewAssembler assembler;
    private final TaskSettings settings;

    TaskDashboardQueries(TaskQueryRepository queries, TaskCounting counting, TaskViewAssembler assembler,
            TaskSettings settings) {
        this.queries = queries;
        this.counting = counting;
        this.assembler = assembler;
        this.settings = settings;
    }

    // ── 결과 ─────────────────────────────────────────────────────────────────────

    /**
     * 통합 대시보드 요약 재료(계약 {@code DashboardOverview} 의 {@code today}·{@code dueSoonDays}·{@code myTasks}·{@code allTasks}).
     *
     * @param today       요청자 시간대의 오늘 — 집계의 기준일
     * @param dueSoonDays 임박 창(일)
     * @param myTasks     범위 안 나에게 배정된 Task 의 집계
     * @param allTasks    범위 안 전체 Task 의 집계
     */
    public record Overview(LocalDate today, int dueSoonDays, TaskCountsView myTasks, TaskCountsView allTasks) {

        public Overview {
            Objects.requireNonNull(today, "today");
            Objects.requireNonNull(myTasks, "myTasks");
            Objects.requireNonNull(allTasks, "allTasks");
        }
    }

    /**
     * 프로젝트 대시보드 재료(계약 {@code ProjectDashboard} 의 수치).
     *
     * @param taskCountByStatus 상태 ID → 그 상태의 보관되지 않은 Task 수(Task 가 없는 상태는 빠진다 — 0)
     * @param byAssignee        Task 가 1건 이상인 담당자마다 하나 — 표시 이름 → 사용자 {@code id} 순, 담당자 없음({@code assignee =
     *                          null})은 있으면 마지막
     */
    public record ProjectBreakdown(LocalDate today, int dueSoonDays, TaskCountsView taskCounts,
            Map<UUID, Integer> taskCountByStatus, List<AssigneeCounts> byAssignee) {

        public ProjectBreakdown {
            Objects.requireNonNull(today, "today");
            Objects.requireNonNull(taskCounts, "taskCounts");
            taskCountByStatus = Map.copyOf(taskCountByStatus);
            byAssignee = List.copyOf(byAssignee);
        }

        /** 그 상태의 Task 수(없으면 0). */
        public int taskCountOf(UUID statusId) {
            return taskCountByStatus.getOrDefault(statusId, 0);
        }
    }

    /** 담당자 하나의 집계 — {@code assignee} 가 null 이면 "담당자 없음" 묶음(계약 {@code AssigneeTaskCounts}). */
    public record AssigneeCounts(UserRef assignee, TaskCountsView taskCounts) {

        public AssigneeCounts {
            Objects.requireNonNull(taskCounts, "taskCounts");
        }
    }

    // ── 조건 ─────────────────────────────────────────────────────────────────────

    /**
     * 내 업무 조건(계약 {@code listMyTasks}) — 범위·담당자(나)는 메서드 인자. 정렬이 비면 {@code dueDate,asc}(없음은 뒤) →
     * {@code priority,desc}(요구사항 A-23), 마지막 키는 항상 {@code id}(마지막 정렬 키의 방향 — D-048 A-22).
     *
     * @param statusCategories 비면 무관(반복하면 OR)
     * @param dueSoon          true 면 마감 임박만({@code TaskSummary.dueSoon} 과 같은 정의)
     */
    public record MyTaskQuery(Set<StatusCategory> statusCategories, LocalDate dueBefore, LocalDate dueAfter,
            boolean dueSoon, int page, int size, List<TaskSort> sort) {

        public static final List<TaskSort> DEFAULT_SORT = List.of(
                new TaskSort(TaskSortField.DUE_DATE, SortDirection.ASC),
                new TaskSort(TaskSortField.PRIORITY, SortDirection.DESC));

        public MyTaskQuery {
            statusCategories = statusCategories == null || statusCategories.isEmpty() ? Set.of()
                    : Set.copyOf(EnumSet.copyOf(statusCategories));
            sort = sort == null || sort.isEmpty() ? DEFAULT_SORT : List.copyOf(sort);
            requirePage(page, size);
        }
    }

    /**
     * 지연 업무 조건(계약 {@code listOverdueTasks}). 정렬이 비면 {@code dueDate,asc}(가장 오래 지연된 것부터) → {@code id}.
     *
     * @param assigneeIds 비면 담당자 무관, 아니면 그중 하나(일치 없음 = 빈 결과 — README §3 의 일반 필터)
     */
    public record OverdueQuery(Set<UUID> assigneeIds, int page, int size, List<TaskSort> sort) {

        public static final List<TaskSort> DEFAULT_SORT =
                List.of(new TaskSort(TaskSortField.DUE_DATE, SortDirection.ASC));

        public OverdueQuery {
            assigneeIds = assigneeIds == null ? Set.of() : Set.copyOf(new LinkedHashSet<>(assigneeIds));
            sort = sort == null || sort.isEmpty() ? DEFAULT_SORT : List.copyOf(sort);
            requirePage(page, size);
        }
    }

    // ── 조회 ─────────────────────────────────────────────────────────────────────

    /**
     * 범위 안 보관되지 않은 Task 의 나에게 배정된 것({@code myTasks})과 전체({@code allTasks}) — 담당자별 집계 <b>한 문장</b>을 더한다
     * (한 시점 — {@code myTasks} 의 각 수 ≤ {@code allTasks} 의 같은 수). 범위가 비면 집계 문장은 없다(전부 0, {@code progress = null}).
     *
     * @param projectIds 범위 — 호출자가 접근 가능·보관되지 않은 프로젝트로 정했다
     */
    @Transactional(readOnly = true)
    public Overview overview(UUID viewerId, Collection<UUID> projectIds) {
        LocalDate today = counting.today(viewerId);
        Map<UUID, TaskCountsRow> byAssignee = projectIds.isEmpty() ? new HashMap<>()
                : queries.countsByAssignee(projectIds, today, counting.dueSoonUntil(today));
        Tally mine = new Tally();
        Tally all = new Tally();
        byAssignee.forEach((assigneeId, row) -> {
            all.add(row);
            if (viewerId.equals(assigneeId)) {
                mine.add(row);
            }
        });
        return new Overview(today, settings.dueSoonDays(), mine.view(), all.view());
    }

    /**
     * 내 업무 — 범위 안 <b>나에게 배정된</b> 보관되지 않은 Task 페이지(D-014). 문장 수는 행 수와 무관하다(개수·항목·오늘 + 표시 재료).
     */
    @Transactional(readOnly = true)
    public PageResult<TaskSummaryView> myTasks(UUID viewerId, Collection<UUID> projectIds, MyTaskQuery query) {
        LocalDate today = counting.today(viewerId);
        DashboardTaskScope scope = new DashboardTaskScope(Set.copyOf(projectIds), Set.of(viewerId),
                query.statusCategories(), query.dueBefore(), query.dueAfter(),
                query.dueSoon() ? DueState.DUE_SOON : null, today, counting.dueSoonUntil(today));
        return page(today, scope, query.page(), query.size(), query.sort());
    }

    /**
     * 지연 업무 — 범위 안 보관되지 않은 Task 중 {@code dueDate < 오늘}(요청자 시간대) 이고 DONE·CANCELLED 가 아닌 것(D-007·D-015 —
     * 집계의 {@code overdue} 와 같은 정의). 문장 수는 행 수와 무관하다.
     */
    @Transactional(readOnly = true)
    public PageResult<TaskSummaryView> overdue(UUID viewerId, Collection<UUID> projectIds, OverdueQuery query) {
        LocalDate today = counting.today(viewerId);
        DashboardTaskScope scope = new DashboardTaskScope(Set.copyOf(projectIds), query.assigneeIds(), Set.of(), null,
                null, DueState.OVERDUE, today, counting.dueSoonUntil(today));
        return page(today, scope, query.page(), query.size(), query.sort());
    }

    /**
     * 프로젝트 하나의 집계(계약 {@code ProjectDashboard}) — 보관되지 않은 Task 를 (상태, 담당자) 별로 센 <b>한 문장</b>을 전체·상태별·
     * 담당자별로 더한다(Σ 가 같다). 프로젝트가 보관됐어도 그 프로젝트의 보관되지 않은 Task 를 센다(계약 — 보관된 프로젝트도 조회 가능,
     * {@code Project.taskCounts} 와 같은 규칙). 문장 수는 상태·담당자·Task 수와 무관하다(오늘 + 집계).
     *
     * @param projectId 호출자가 읽기 권한을 확인한 프로젝트
     */
    @Transactional(readOnly = true)
    public ProjectBreakdown project(UUID viewerId, UUID projectId) {
        LocalDate today = counting.today(viewerId);
        List<StatusAssigneeCountsRow> rows = queries.countsByStatusAndAssignee(projectId, today,
                counting.dueSoonUntil(today));
        Tally total = new Tally();
        Map<UUID, Integer> byStatus = new HashMap<>();
        Map<UUID, Tally> byAssignee = new LinkedHashMap<>();
        Map<UUID, String> names = new HashMap<>();
        for (StatusAssigneeCountsRow row : rows) {
            total.add(row.counts());
            byStatus.merge(row.statusId(), taskCount(row.counts()), Integer::sum);
            byAssignee.computeIfAbsent(row.assigneeId(), assigneeId -> new Tally()).add(row.counts());
            if (row.assigneeId() != null) {
                names.put(row.assigneeId(), row.assigneeName());
            }
        }
        List<AssigneeCounts> assignees = new ArrayList<>();
        byAssignee.forEach((assigneeId, tally) -> assignees.add(new AssigneeCounts(
                assigneeId == null ? null : new UserRef(assigneeId, names.get(assigneeId)), tally.view())));
        return new ProjectBreakdown(today, settings.dueSoonDays(), total.view(), byStatus, assignees);
    }

    // ── 도우미 ───────────────────────────────────────────────────────────────────

    /** 페이지 — 행(개수 + 항목 두 문장) → 리스트와 같은 투영(표시 재료는 묶음마다 한 번). */
    private PageResult<TaskSummaryView> page(LocalDate today, DashboardTaskScope scope, int page, int size,
            List<TaskSort> sort) {
        PageResult<TaskSummaryRow> rows = queries.dashboardPage(scope, page, size, sort);
        return new PageResult<>(assembler.summaries(today, rows.items()), rows.page(), rows.size(),
                rows.totalElements());
    }

    /** 집계 행 하나의 Task 수 — 네 카테고리의 합(계약 {@code TaskCounts.total} 과 같은 정의). */
    private static int taskCount(TaskCountsRow row) {
        return row.notStarted() + row.inProgress() + row.done() + row.cancelled();
    }

    private static void requirePage(int page, int size) {
        if (page < 0 || size < 1) {
            throw new IllegalArgumentException("page ≥ 0, size ≥ 1: " + page + "/" + size);
        }
    }

    /**
     * 집계 행의 합 — 카테고리별·지연·임박을 더하고 {@code total}·{@code progress} 는 {@link TaskMilestoneCounts#of}(task 의 한 곳)가
     * 계산한다.
     */
    private static final class Tally {

        private int notStarted;
        private int inProgress;
        private int done;
        private int cancelled;
        private int overdue;
        private int dueSoon;

        void add(TaskCountsRow row) {
            notStarted += row.notStarted();
            inProgress += row.inProgress();
            done += row.done();
            cancelled += row.cancelled();
            overdue += row.overdue();
            dueSoon += row.dueSoon();
        }

        TaskCountsView view() {
            TaskMilestoneCounts counts = TaskMilestoneCounts.of(notStarted, inProgress, done, cancelled, overdue,
                    dueSoon);
            return new TaskCountsView(counts.total(), counts.notStarted(), counts.inProgress(), counts.done(),
                    counts.cancelled(), counts.overdue(), counts.dueSoon(), counts.progress());
        }
    }
}
