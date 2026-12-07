package com.taskflow.task.application;

import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.task.application.TaskViews.BoardQuery;
import com.taskflow.task.application.TaskViews.BoardView;
import com.taskflow.task.application.TaskViews.TaskActivityView;
import com.taskflow.task.application.TaskViews.TaskDetailView;
import com.taskflow.task.application.TaskViews.TaskListItemView;
import com.taskflow.task.application.TaskViews.TaskPageQuery;
import com.taskflow.task.application.TaskViews.TaskTreeQuery;
import com.taskflow.task.application.TaskViews.TaskTreeView;
import com.taskflow.task.application.TaskViews.TimelineQuery;
import com.taskflow.task.application.TaskViews.TimelineView;
import com.taskflow.task.application.port.TaskActivityRepository;
import com.taskflow.task.application.port.TaskRepository;
import com.taskflow.workflow.application.WorkflowQueryService;
import com.taskflow.workflow.application.WorkflowTransitionService;
import com.taskflow.workflow.application.WorkflowViews.TransitionConfigView;
import com.taskflow.workflow.application.WorkflowViews.WorkflowStatusView;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Task 조회 (계약 {@code getTask}·{@code listTasks}·{@code getBoard}·{@code getTimeline}·{@code getTaskTree}·{@code listTaskActivities}) — task 의 공개 조회 API. 읽기 권한은 소속
 * 프로젝트의 것을 상속한다(D-013 — VIEWER 포함). 참여자 등록은 권한을 주지 않는다(D-020): 판정은 {@link ProjectAccessService} 만 본다.
 * 리스트·보드·타임라인은 같은 Task 모델·같은 필터 의미를 쓴다(뷰 간 일관성 — 표현은 {@link TaskViewAssembler}).
 */
@Service
public class TaskQueryService {

    private final TaskRepository tasks;
    private final TaskActivityRepository activities;
    private final ProjectAccessService projectAccess;
    private final WorkflowQueryService workflowStatuses;
    private final WorkflowTransitionService workflowTransitions;
    private final TaskViewAssembler assembler;

    TaskQueryService(TaskRepository tasks, TaskActivityRepository activities, ProjectAccessService projectAccess,
            WorkflowQueryService workflowStatuses, WorkflowTransitionService workflowTransitions,
            TaskViewAssembler assembler) {
        this.tasks = tasks;
        this.activities = activities;
        this.projectAccess = projectAccess;
        this.workflowStatuses = workflowStatuses;
        this.workflowTransitions = workflowTransitions;
        this.assembler = assembler;
    }

    /**
     * 상세 — 소속 프로젝트를 읽을 수 있으면(보관된 Task·보관된 프로젝트 포함, 읽기 전용). 없거나 읽을 수 없으면 404 이고 두 경우의 본문이
     * 같다(다른 워크스페이스의 Task ID 를 알아도 존재를 알 수 없다 — D-010).
     */
    @Transactional(readOnly = true)
    public TaskDetailView get(UUID viewerId, UUID taskId) {
        UUID projectId = tasks.findProjectId(taskId).orElseThrow(TaskErrors::notFound);
        if (projectAccess.access(viewerId, projectId).isEmpty()) {
            throw TaskErrors.notFound();
        }
        return assembler.detail(viewerId, taskId);
    }

    /**
     * 프로젝트의 Task 페이지 — 프로젝트를 읽을 수 없으면 404(범위 파라미터 — README §3). 하위 Task 도 평평하게 함께 나온다. 필터의
     * 상태·담당자·마일스톤 ID 는 일치하는 것이 없으면 빈 결과일 뿐이다. 항목마다 활성 필드 값이 붙는다(계약 {@code TaskListItem}).
     */
    @Transactional(readOnly = true)
    public PageResult<TaskListItemView> list(UUID viewerId, TaskPageQuery query) {
        projectAccess.requireRead(viewerId, query.projectId());
        return assembler.page(viewerId, query);
    }

    /**
     * 칸반 보드 — 프로젝트를 읽을 수 있으면(VIEWER 포함, 보관된 프로젝트도 읽기로) 열 = 활성 상태, 카드 = 보관되지 않은 Task(하위 Task
     * 포함). 열과 전환 규칙은 workflow 의 공개 API 로 읽는다(task 는 상태·전환 규칙을 다시 정의하지 않는다).
     */
    @Transactional(readOnly = true)
    public BoardView board(UUID viewerId, BoardQuery query) {
        projectAccess.requireRead(viewerId, query.projectId());
        List<WorkflowStatusView> columns = workflowStatuses.list(viewerId, query.projectId(), false);
        TransitionConfigView transitions = workflowTransitions.get(viewerId, query.projectId());
        return assembler.board(viewerId, query, columns, transitions);
    }

    /** 타임라인(간트) — 프로젝트를 읽을 수 있으면(VIEWER 포함). 아니면 404. */
    @Transactional(readOnly = true)
    public TimelineView timeline(UUID viewerId, TimelineQuery query) {
        projectAccess.requireRead(viewerId, query.projectId());
        return assembler.timeline(viewerId, query);
    }

    /**
     * Task 트리(계약 {@code getTaskTree} — D-131) — 프로젝트를 읽을 수 있으면(VIEWER 포함, 보관된 프로젝트도 읽기로). 아니면 404(없는
     * 프로젝트와 같은 본문). {@code rootTaskId} 가 없는·다른 프로젝트의 ID 면 빈 트리다(존재 오라클 없음).
     */
    @Transactional(readOnly = true)
    public TaskTreeView tree(UUID viewerId, TaskTreeQuery query) {
        projectAccess.requireRead(viewerId, query.projectId());
        return assembler.tree(viewerId, query);
    }

    /**
     * 활동 이력 페이지(계약 {@code listTaskActivities}, D-027) — 소속 프로젝트를 읽을 수 있으면(VIEWER 포함, <b>보관된 Task·보관된 프로젝트
     * 포함</b>). Task 가 없거나 읽을 수 없으면 404 이고 두 경우의 본문이 같다({@link #get} 과 같은 판정). 정렬은 {@code createdAt} →
     * {@code id}(같은 방향 — D-048 A-22), 기본 최신순은 호출자가 정한다. {@code cause} 는 기록된 6종 그대로(D-048 A-02 — NULL 없음),
     * 설명 변경은 값 없이(D-044). 페이지·개수·접근 판정의 문장 수는 행 수와 무관하다(행위자 이름은 같은 문장 — N+1 없음).
     */
    @Transactional(readOnly = true)
    public PageResult<TaskActivityView> activities(UUID viewerId, UUID taskId, int page, int size,
            SortDirection direction) {
        UUID projectId = tasks.findProjectId(taskId).orElseThrow(TaskErrors::notFound);
        if (projectAccess.access(viewerId, projectId).isEmpty()) {
            throw TaskErrors.notFound();
        }
        return activities.page(projectId, taskId, page, size, direction);
    }
}
