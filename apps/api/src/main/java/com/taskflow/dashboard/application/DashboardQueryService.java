package com.taskflow.dashboard.application;

import com.taskflow.dashboard.application.DashboardViews.OverviewView;
import com.taskflow.dashboard.application.DashboardViews.ProjectDashboardView;
import com.taskflow.dashboard.application.DashboardViews.StatusCountView;
import com.taskflow.project.application.ProjectAccess;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.project.application.ProjectScopeQueries;
import com.taskflow.project.application.ProjectScopeQueries.ProjectScope;
import com.taskflow.shared.application.PageResult;
import com.taskflow.task.application.TaskDashboardQueries;
import com.taskflow.task.application.TaskDashboardQueries.MyTaskQuery;
import com.taskflow.task.application.TaskDashboardQueries.OverdueQuery;
import com.taskflow.task.application.TaskDashboardQueries.Overview;
import com.taskflow.task.application.TaskDashboardQueries.ProjectBreakdown;
import com.taskflow.task.application.TaskViews.ProjectRef;
import com.taskflow.task.application.TaskViews.StatusRef;
import com.taskflow.task.application.TaskViews.TaskSummaryView;
import com.taskflow.workflow.application.WorkflowQueryService;
import com.taskflow.workflow.application.WorkflowViews;
import com.taskflow.workspace.application.WorkspaceAccessService;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 읽기 전용 집계 — 계약 {@code getDashboardOverview}·{@code listMyTasks}·{@code listOverdueTasks}·{@code getProjectDashboard} (overview
 * §3.1 dashboard 행 — 자기 테이블·포트 없음). dashboard 는 <b>범위와 조합만</b> 맡는다(D-081): 범위는 project·workspace 의 접근 판정으로
 * 정하고(역할 규칙을 다시 쓰지 않는다 — overview §3.4 R2), Task 의 판정식·투영은 task 의 공개 API {@link TaskDashboardQueries} 가 한다 —
 * 이 모듈의 어떤 SQL 도 {@code tasks} 를 읽지 않는다(이 모듈에는 SQL 이 없다).
 *
 * <ul>
 *   <li><b>범위</b>: 접근 가능하고 보관되지 않은 프로젝트(D-013·D-018). 범위 파라미터 {@code workspaceId}·{@code projectId} 는 각각 접근할 수
 *       있어야 하고(아니면 404 — 없는 ID 와 같은 본문, README §3), 둘 다 주면 교집합이다. 접근은 되지만 보관된 프로젝트를 {@code projectId} 로
 *       주면 빈 범위(200·빈 결과 — 404 는 "없음·접근 불가"에만).</li>
 *   <li><b>한 시점</b>: overview 의 수치와 목록은 task 가 한 문장으로 센다. 프로젝트 대시보드는 활성 상태 목록(workflow)과 집계(task)를 다른
 *       문장으로 읽으므로 그 조회만 {@code REPEATABLE_READ} 읽기 전용 트랜잭션이다(ADR-011 §3.3 — 읽기 전용이라 1020 이 나지 않는다) —
 *       Σ {@code byStatus.count} = {@code taskCounts.total}.</li>
 * </ul>
 */
@Service
public class DashboardQueryService {

    private final ProjectAccessService projectAccess;
    private final ProjectScopeQueries projectScopes;
    private final WorkspaceAccessService workspaceAccess;
    private final WorkflowQueryService workflowStatuses;
    private final TaskDashboardQueries tasks;

    public DashboardQueryService(ProjectAccessService projectAccess, ProjectScopeQueries projectScopes,
            WorkspaceAccessService workspaceAccess, WorkflowQueryService workflowStatuses, TaskDashboardQueries tasks) {
        this.projectAccess = projectAccess;
        this.projectScopes = projectScopes;
        this.workspaceAccess = workspaceAccess;
        this.workflowStatuses = workflowStatuses;
        this.tasks = tasks;
    }

    /** 통합 대시보드 요약 — {@code workspaceId} 로 좁힐 수 있다(접근 불가 → 404). */
    @Transactional(readOnly = true)
    public OverviewView overview(UUID viewerId, UUID workspaceId) {
        Set<UUID> scope = scope(viewerId, workspaceId, null);
        Overview counts = tasks.overview(viewerId, scope);
        return new OverviewView(counts.today(), counts.dueSoonDays(), workspaceId, scope.size(), counts.myTasks(),
                counts.allTasks());
    }

    /** 내 업무 — 범위 안 나에게 배정된 보관되지 않은 Task 페이지(D-014). */
    @Transactional(readOnly = true)
    public PageResult<TaskSummaryView> myTasks(UUID viewerId, UUID workspaceId, UUID projectId, MyTaskQuery query) {
        return tasks.myTasks(viewerId, scope(viewerId, workspaceId, projectId), query);
    }

    /** 지연 업무 — 범위 안 지연 Task 페이지({@code assigneeId} 로 좁힐 수 있다 — 일치 없음은 빈 결과). */
    @Transactional(readOnly = true)
    public PageResult<TaskSummaryView> overdue(UUID viewerId, UUID workspaceId, UUID projectId, OverdueQuery query) {
        return tasks.overdue(viewerId, scope(viewerId, workspaceId, projectId), query);
    }

    /**
     * 프로젝트 대시보드 — 읽을 수 있으면(VIEWER 포함, 보관된 프로젝트도 — 계약) 200, 아니면 404. 상태별은 활성 상태 전부(workflow 공개 API
     * {@code activeStatuses} — {@code position} → {@code id}, 0건 포함, 상태별 수를 세지 않는 읽기 — D-090), 수치는 task 가 한 문장으로 센
     * 것(보관되지 않은 Task 만). 활성 상태 목록과 집계를 한 스냅샷에서 읽는다({@code REPEATABLE_READ} — 사이에 상태가 생기거나 보관돼 Task 가
     * 옮겨져도 Σ 상태별 = 전체).
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ProjectDashboardView project(UUID viewerId, UUID projectId) {
        ProjectAccess project = projectAccess.requireRead(viewerId, projectId);
        List<WorkflowViews.StatusRef> statuses = workflowStatuses.activeStatuses(viewerId, projectId);
        ProjectBreakdown breakdown = tasks.project(viewerId, projectId);
        List<StatusCountView> byStatus = statuses.stream()
                .map(status -> new StatusCountView(new StatusRef(status.id(), status.category(), status.nameKo(),
                        status.nameEn(), status.color()), breakdown.taskCountOf(status.id())))
                .toList();
        return new ProjectDashboardView(new ProjectRef(project.projectId(), project.projectName(),
                project.workspaceId()), breakdown.today(), breakdown.dueSoonDays(), breakdown.taskCounts(), byStatus,
                breakdown.byAssignee());
    }

    /**
     * 집계 범위 — 접근 가능하고 보관되지 않은 프로젝트를 범위 파라미터로 좁힌다. 범위 파라미터의 접근 판정은 project·workspace 의 판정
     * 그대로다(404 본문이 없는 ID 와 같다): 워크스페이스 구성원이 아니면 404, 프로젝트를 읽을 수 없으면 404. 문장은 범위 파라미터 판정(있으면
     * 각 한 문장) + 접근 가능한 프로젝트 목록 한 문장 — 프로젝트 수와 무관하다.
     */
    private Set<UUID> scope(UUID viewerId, UUID workspaceId, UUID projectId) {
        if (workspaceId != null) {
            workspaceAccess.requireMember(viewerId, workspaceId);
        }
        if (projectId != null) {
            projectAccess.requireRead(viewerId, projectId);
        }
        Set<UUID> scope = new LinkedHashSet<>();
        for (ProjectScope project : projectScopes.accessibleProjects(viewerId)) {
            if (!project.archived()
                    && (workspaceId == null || workspaceId.equals(project.workspaceId()))
                    && (projectId == null || projectId.equals(project.projectId()))) {
                scope.add(project.projectId());
            }
        }
        return scope;
    }
}
