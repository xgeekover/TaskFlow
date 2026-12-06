package com.taskflow.task.application;

import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.task.application.TaskActivityRecorder.DependencyRole;
import com.taskflow.task.application.TaskViews.TaskRef;
import com.taskflow.task.application.port.TaskDependencyRepository;
import com.taskflow.task.application.port.TaskDependencyRepository.DependencyRow;
import com.taskflow.task.application.port.TaskDependencyRepository.End;
import com.taskflow.task.application.port.TaskRepository;
import com.taskflow.task.domain.DependencyGraph;
import com.taskflow.task.domain.DependencyType;
import com.taskflow.task.domain.Task;
import com.taskflow.task.domain.TaskDependency;
import com.taskflow.task.domain.TaskPolicies;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Task 의존성 (계약 {@code listTaskDependencies}·{@code addTaskDependency}·{@code removeTaskDependency}, D-022·D-049·D-064,
 * ADR-009 §3). Finish-to-Start 만, 같은 프로젝트만. <b>경로의 Task 가 후행</b>, 본문의 {@code predecessorTaskId} 가 선행이다.
 *
 * <p>추가·삭제는 관계 행만 바꾸는 증분 연산이다 — {@code version} 을 받지 않고(README §5) 두 Task 행의 {@code version}·
 * {@code updatedAt} 도 바꾸지 않는다(D-064). 기록은 두 Task 모두의 활동 이력({@code DEPENDENCY_ADDED}/{@code DEPENDENCY_REMOVED})뿐이다.
 *
 * <h2>추가 — 판정 순서와 잠금 (ADR-009 §3.2, README §2.2)</h2>
 * 400(본문 — presentation) → 경로 Task 없음·읽을 수 없음 404 → 역할 403(MEMBER 이상 — 잠금 전에, VIEWER 가 프로젝트 행 배타 잠금을 잡지
 * 못하게) → <b>프로젝트 행 {@code FOR UPDATE}</b>(같은 프로젝트의 의존성 추가를 직렬화 — 동시 A→B·B→A 경쟁 방지. 배타 잠금은
 * {@code requireWritable} 의 공유 잠금보다 먼저: 공유 잠금을 쥔 둘이 배타로 올리면 교착이다) → 다시 판정·409 {@code PROJECT_ARCHIVED}
 * → (여기부터는 잠근 뒤의 최신 커밋 — READ COMMITTED, D-042) 경로 Task 보관 409 {@code TASK_ARCHIVED} → 선행 Task 없음·다른 프로젝트 422
 * {@code TASK_NOT_IN_PROJECT}(같은 본문) → 선행 Task 보관 409 {@code TASK_ARCHIVED} → 같은 쌍 409 {@code DEPENDENCY_ALREADY_EXISTS} →
 * 자기 참조·순환·<b>조상–자손 간선</b> 422 {@code DEPENDENCY_CYCLE} → 양쪽 100 상한 422 {@code LIMIT_EXCEEDED} → INSERT(UNIQUE 위반도
 * 409 — 최후 방어선) → 두 Task 의 활동 이력.
 * <ul>
 *   <li><b>계층 규칙</b>(D-131 — 사용자 결정 Q3): 의존성은 요약 Task 에도 걸 수 있지만 Task 와 자기 조상·자손 사이의 <b>새</b> 간선은 422
 *       {@code DEPENDENCY_CYCLE} 이다(요약의 기간은 자식을 담으므로 그 간선은 늘 모순). 방향은 상관없다(선행이 조상이든 자손이든). 두
 *       Task 의 부모 사슬을 잠그지 않고 읽는다 — 프로젝트 행 배타 잠금 아래라 모양 변경(부모 변경·이동 — 프로젝트 행 공유 이상)이 끼어들지
 *       못해 사슬이 그대로다. V11 전에 만든 부모–자식 간선은 그대로 남는다(지우지 않는다 — 같은 쌍을 다시 추가하면 409 가 먼저).</li>
 *   <li>그래프·개수의 정본은 프로젝트의 간선 <b>전부</b>(보관된 Task 의 간선 포함 — 복원은 간선을 만들지 않으므로 빼면 복원하는 순간
 *       순환이 생긴다, ADR-009 §3.2). 다만 판정에 필요한 간선만, 두 열(선행·후행)만 읽는다(D-069 P5-S-04 — 예전에는 프로젝트 간선 전부를
 *       행 전체로 읽어 간선 98,725 그래프에서 추가 한 건이 약 190 ms·할당 109 MB 였다): 중복·개수는 두 Task 에 닿는 간선 한 문장, 순환은
 *       새 간선의 후행에서 도달 가능한 부분만 단계별로({@link ReachableSuccessors}).</li>
 *   <li>422 끼리의 순서(계약이 정하지 않음 — ADR-009 §3.2·§8 "구현에서 정해 테스트로 고정"): <b>순환이 상한보다 먼저</b>. 순환·자기
 *       참조는 그 간선 자체가 어떤 경우에도 만들 수 없다는 판정이라, 상한을 먼저 알리면 사용자가 자리를 비운 뒤에도 같은 요청이 다시
 *       거부된다(자기 참조 A→A 도 A 가 100개든 아니든 {@code DEPENDENCY_CYCLE}).</li>
 *   <li>프로젝트 행 배타 잠금 아래에서는 같은 프로젝트의 Task 쓰기(프로젝트 행 공유 잠금 — 보관 포함)가 끼어들지 않으므로, 잠근 뒤 읽은
 *       두 Task 의 보관 여부가 커밋까지 그대로다. Task 행은 잠그지 않는다(바꾸지 않으므로).</li>
 * </ul>
 *
 * <h2>삭제 — 판정 순서와 잠금 (D-069 P5-S-01)</h2>
 * 경로 Task 404 → 그 Task 의 의존성이 아님 404(다른 Task·프로젝트의 의존성 ID 는 없는 ID 와 같은 본문 — 리소스 접근이 역할보다 먼저,
 * README §2.2) → 역할 403(잠금 전에) → <b>프로젝트 행 {@code FOR UPDATE}</b>(추가와 같은 자리 — {@code requireWritable} 의 공유 잠금보다
 * 먼저) → 409 {@code PROJECT_ARCHIVED} → (잠근 뒤 다시 읽어) 두 Task 중 보관 409 {@code TASK_ARCHIVED} → DELETE(그 사이 다른 요청이
 * 지웠으면 404) → 두 Task 의 활동 이력. 삭제는 순환을 만들 수 없지만 배타 잠금이 Task 보관(프로젝트 행 공유 잠금)과 삭제를 직렬화한다 —
 * 공유 잠금만이던 때는 판정과 DELETE 사이에 보관이 커밋돼 보관된 Task 의 의존성이 지워지고 보관 뒤에 이력이 남았다(D-066 이 남긴 위험,
 * D-064·ADR-009 §3.2 의 "삭제는 잠금 없음"을 정정). Task 행은 잠그지 않는다 — 보관 연쇄(부모 → 하위)와 잠금 순서가 엇갈려 교착할 수 있다.
 */
@Service
public class TaskDependencyService {

    /**
     * 계약 {@code TaskDependency}.
     *
     * @param scheduleConflict 후행 {@code startDate} &lt; 선행 {@code dueDate}(둘 다 있을 때) — 보관 여부와 무관(D-064)
     */
    public record TaskDependencyView(UUID id, DependencyType type, UUID predecessorTaskId, UUID successorTaskId,
            TaskRef predecessor, TaskRef successor, boolean scheduleConflict, Instant createdAt) {
    }

    /**
     * 계약 {@code TaskDependencyList} — 합쳐 최대 100건(D-049).
     *
     * @param predecessors 이 Task 가 후행인 의존성(이 Task 가 기다리는 선행 Task 들), 생성 순({@code id})
     * @param successors   이 Task 가 선행인 의존성(이 Task 를 기다리는 후행 Task 들), 생성 순({@code id})
     */
    public record TaskDependencyListView(List<TaskDependencyView> predecessors, List<TaskDependencyView> successors) {

        public TaskDependencyListView {
            predecessors = List.copyOf(predecessors);
            successors = List.copyOf(successors);
        }
    }

    private final TaskRepository tasks;
    private final TaskHierarchyLocks hierarchy;
    private final TaskDependencyRepository dependencies;
    private final TaskActivityRecorder activities;
    private final ProjectAccessService projectAccess;
    private final IdGenerator idGenerator;
    private final Clock clock;

    TaskDependencyService(TaskRepository tasks, TaskHierarchyLocks hierarchy, TaskDependencyRepository dependencies,
            TaskActivityRecorder activities, ProjectAccessService projectAccess, IdGenerator idGenerator, Clock clock) {
        this.tasks = tasks;
        this.hierarchy = hierarchy;
        this.dependencies = dependencies;
        this.activities = activities;
        this.projectAccess = projectAccess;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    /** 목록 — 소속 프로젝트를 읽을 수 있으면(VIEWER 포함, 보관된 Task·보관된 상대 포함). 아니면 404. */
    @Transactional(readOnly = true)
    public TaskDependencyListView list(UUID viewerId, UUID taskId) {
        UUID projectId = locate(viewerId, taskId);
        List<DependencyRow> rows = dependencies.listByTask(projectId, taskId);
        return new TaskDependencyListView(
                rows.stream().filter(row -> row.successor().id().equals(taskId)).map(TaskDependencyService::view).toList(),
                rows.stream().filter(row -> row.predecessor().id().equals(taskId)).map(TaskDependencyService::view)
                        .toList());
    }

    /**
     * 추가 — 판정 순서·잠금은 클래스 설명. 일정이 어긋나도 만든다({@code scheduleConflict=true} — 막지 않는다, D-022).
     *
     * @param successorTaskId 경로의 Task(후행)
     */
    @Transactional
    public TaskDependencyView add(UUID actorId, UUID successorTaskId, UUID predecessorTaskId, DependencyType type) {
        Objects.requireNonNull(predecessorTaskId, "predecessorTaskId");
        Objects.requireNonNull(type, "type");
        UUID projectId = locate(actorId, successorTaskId);
        projectAccess.requireRole(actorId, projectId, ProjectRole.MEMBER);
        projectAccess.lockForUpdate(projectId);
        projectAccess.requireWritable(actorId, projectId, ProjectRole.MEMBER);

        Task successor = tasks.findById(successorTaskId).filter(task -> task.projectId().equals(projectId))
                .orElseThrow(TaskErrors::notFound);
        if (successor.archived()) {
            throw TaskErrors.archived();
        }
        Task predecessor = tasks.findById(predecessorTaskId).filter(task -> task.projectId().equals(projectId))
                .orElseThrow(TaskErrors::notInProject);
        if (predecessor.archived()) {
            throw TaskErrors.archived();
        }
        List<DependencyGraph.Edge> touching = dependencies.edgesTouching(projectId,
                List.of(successorTaskId, predecessorTaskId));
        if (DependencyGraph.contains(touching, predecessorTaskId, successorTaskId)) {
            throw TaskErrors.dependencyAlreadyExists();
        }
        if (DependencyGraph.wouldCreateCycle(new ReachableSuccessors(dependencies, projectId), predecessorTaskId,
                successorTaskId) || areAncestorAndDescendant(projectId, predecessor, successor)) {
            throw TaskErrors.dependencyCycle();
        }
        if (DependencyGraph.dependencyCount(touching, successorTaskId) >= TaskPolicies.MAX_DEPENDENCIES_PER_TASK
                || DependencyGraph.dependencyCount(touching, predecessorTaskId)
                        >= TaskPolicies.MAX_DEPENDENCIES_PER_TASK) {
            throw TaskErrors.dependencyLimitExceeded();
        }

        Instant now = clock.instant();
        TaskDependency dependency = new TaskDependency(idGenerator.newId(), projectId, predecessorTaskId,
                successorTaskId, type, actorId, now);
        dependencies.insert(dependency);
        activities.dependencyAdded(projectId, successorTaskId, dependency.id(), DependencyRole.PREDECESSOR,
                predecessor.id(), predecessor.title(), actorId, now);
        activities.dependencyAdded(projectId, predecessorTaskId, dependency.id(), DependencyRole.SUCCESSOR,
                successor.id(), successor.title(), actorId, now);
        return new TaskDependencyView(dependency.id(), dependency.type(), predecessorTaskId, successorTaskId,
                ref(predecessor), ref(successor),
                TaskPolicies.isScheduleConflict(predecessor.dueDate(), successor.startDate()), now);
    }

    /** 삭제 — 판정 순서·잠금은 클래스 설명. */
    @Transactional
    public void remove(UUID actorId, UUID taskId, UUID dependencyId) {
        UUID projectId = locate(actorId, taskId);
        dependencies.findForTask(projectId, taskId, dependencyId).orElseThrow(TaskErrors::dependencyNotFound);
        projectAccess.requireRole(actorId, projectId, ProjectRole.MEMBER);
        projectAccess.lockForUpdate(projectId); // Task 보관(프로젝트 행 공유 잠금)과 직렬화 — D-069 P5-S-01
        projectAccess.requireWritable(actorId, projectId, ProjectRole.MEMBER);
        DependencyRow row = dependencies.findForTask(projectId, taskId, dependencyId)
                .orElseThrow(TaskErrors::dependencyNotFound);
        if (row.predecessor().archived() || row.successor().archived()) {
            throw TaskErrors.archived();
        }
        if (!dependencies.delete(projectId, dependencyId)) {
            throw TaskErrors.dependencyNotFound(); // 그 사이 다른 요청이 지웠다 — 아무것도 쓰지 않았다
        }
        Instant now = clock.instant();
        End predecessor = row.predecessor();
        End successor = row.successor();
        activities.dependencyRemoved(projectId, successor.id(), dependencyId, DependencyRole.PREDECESSOR,
                predecessor.id(), predecessor.title(), actorId, now);
        activities.dependencyRemoved(projectId, predecessor.id(), dependencyId, DependencyRole.SUCCESSOR,
                successor.id(), successor.title(), actorId, now);
    }

    /**
     * 한쪽이 다른 쪽의 조상인가(D-131 계층 규칙 — 방향 무관). 두 부모 사슬을 잠그지 않고 읽는다(단계마다 한 문장 — 깊이 ≤ 4 라 문장 수가
     * 프로젝트 크기와 무관). 프로젝트 행 배타 잠금 아래라 사슬이 그대로다(클래스 설명).
     */
    private boolean areAncestorAndDescendant(UUID projectId, Task predecessor, Task successor) {
        return hierarchy.ancestorIds(projectId, successor.parentTaskId()).contains(predecessor.id())
                || hierarchy.ancestorIds(projectId, predecessor.parentTaskId()).contains(successor.id());
    }

    /** Task 의 프로젝트를 찾고 그 프로젝트를 읽을 수 있는지 본다 — 둘 중 하나라도 아니면 같은 404(존재를 숨김). */
    private UUID locate(UUID actorId, UUID taskId) {
        UUID projectId = tasks.findProjectId(taskId).orElseThrow(TaskErrors::notFound);
        if (projectAccess.access(actorId, projectId).isEmpty()) {
            throw TaskErrors.notFound();
        }
        return projectId;
    }

    private static TaskRef ref(Task task) {
        return new TaskRef(task.id(), task.title(), task.statusCategory(), task.archived());
    }

    private static TaskDependencyView view(DependencyRow row) {
        End predecessor = row.predecessor();
        End successor = row.successor();
        return new TaskDependencyView(row.id(), row.type(), predecessor.id(), successor.id(), ref(predecessor),
                ref(successor), TaskPolicies.isScheduleConflict(predecessor.dueDate(), successor.startDate()),
                row.createdAt());
    }

    private static TaskRef ref(End end) {
        return new TaskRef(end.id(), end.title(), end.statusCategory(), end.archived());
    }
}
