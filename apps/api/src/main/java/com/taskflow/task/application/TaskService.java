package com.taskflow.task.application;

import com.taskflow.customfield.application.CustomFieldValueService;
import com.taskflow.customfield.application.CustomFieldValueService.ValueChange;
import com.taskflow.customfield.application.CustomFieldValueService.ValueInput;
import com.taskflow.customfield.application.CustomFieldValueService.WriteMode;
import com.taskflow.identity.application.RateLimitKey;
import com.taskflow.identity.application.RateLimiter;
import com.taskflow.project.application.ProjectAccess;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.shared.application.AuditEntry;
import com.taskflow.shared.application.AuditLogService;
import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.domain.AuditEventType;
import com.taskflow.shared.domain.AuditTargetType;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.domain.Texts;
import com.taskflow.task.application.TaskViews.TaskDetailView;
import com.taskflow.task.application.TaskViews.UserRef;
import com.taskflow.task.application.event.TaskAssigneeChanged;
import com.taskflow.task.application.port.TaskDependencyRepository;
import com.taskflow.task.application.port.TaskRepository;
import com.taskflow.task.application.port.TaskRepository.ChildRow;
import com.taskflow.task.application.port.TaskRepository.ChildScope;
import com.taskflow.task.application.port.TaskRepository.NodeRow;
import com.taskflow.task.application.port.TaskRepository.SiblingRow;
import com.taskflow.task.application.port.TaskRepository.StatusSnapshot;
import com.taskflow.task.application.port.TaskRepository.StatusTarget;
import com.taskflow.task.domain.DependencyGraph;
import com.taskflow.task.domain.Priority;
import com.taskflow.task.domain.Task;
import com.taskflow.task.domain.TaskActivityCause;
import com.taskflow.task.domain.TaskActivityField;
import com.taskflow.task.domain.TaskHierarchy;
import com.taskflow.task.domain.TaskPolicies;
import com.taskflow.workflow.application.TransitionPolicy;
import com.taskflow.workflow.application.WorkflowQueryService;
import com.taskflow.workflow.application.WorkflowViews.StatusRef;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Task 생성·수정·상태 변경·일정 변경·보관·복원·참여자 교체 (계약 {@code createTask}·{@code updateTask}·{@code changeTaskStatus}·
 * {@code changeTaskSchedule}·{@code archiveTask}·{@code restoreTask}·{@code replaceTaskParticipants}, D-009·D-014~D-018·D-020·D-027·
 * D-044·D-046·D-049·D-064). 상태 변경·일정 변경 전용 API 는 {@link #update} 를 그대로 부른다(같은 규칙·같은 코드 경로).
 *
 * <h2>판정 순서 (README §2.2)</h2>
 * Task 없음·프로젝트를 읽을 수 없음 404(같은 본문) → 역할 403(MEMBER 이상 — VIEWER 불가, D-013a) → 보관된 프로젝트 409
 * {@code PROJECT_ARCHIVED} → 보관된 Task 409 {@code TASK_ARCHIVED} → {@code version} 409 → 상태 422 {@code INVALID_STATUS} → (수정의
 * 상태 변경) 전환 규칙 422 {@code TRANSITION_NOT_ALLOWED} → 부모 422/409/422 → 담당자 422 → 참여자 422 → 일정 422(요약에 날짜를 보냄
 * {@code SCHEDULE_DERIVED} → {@code INVALID_SCHEDULE}) → 사용자 정의 필드 422. 보관·복원은 멱등이라 이미 그 상태면 {@code version} 을 보지 않고 200 이다. 부모를 바꾸는 수정은 새 부모의 <b>소속 사전 판정</b>(없는·
 * 다른 프로젝트 ID → 무작위 UUID 와 같은 422 — 잠그지 않음)이 어느 잠금보다도 앞이라(D-133) 403 바로 뒤, 409 {@code PROJECT_ARCHIVED}·
 * {@code TASK_ARCHIVED}·{@code VERSION_CONFLICT} 보다 먼저다(D-131 판정 순서 — {@code moveTask} 와 같다. 낡은 {@code version} + 다른
 * 프로젝트 부모는 422).
 *
 * <h2>트리 (D-128·D-131 — 다단계, {@link TaskHierarchy})</h2>
 * 부모는 같은 프로젝트의 어느 Task 든 되고 5단계(깊이 0..4) 안에 들어야 한다. 부모 판정 순서(생성·부모 변경 같음): 422
 * {@code INVALID_PARENT_TASK}(없음·다른 프로젝트·자기 자신·순환·깊이 초과) → 409 {@code PARENT_ARCHIVED} → 422 {@code LIMIT_EXCEEDED}(자식
 * 200 보관 포함, 그다음 새 뿌리의 보관되지 않은 자손 1,999 — 부모 변경은 하위 트리가 다른 뿌리의 트리로 들어갈 때만) → (부모 변경만) 422
 * {@code INVALID_PARENT_TASK}(새로 조상이 되는 Task 와 옮기는 하위 트리 사이의 의존성 간선). 새 자리는 형제 묶음 맨 뒤(D-130).
 *
 * <h2>잠금 (ADR-011 §3.4, D-052·D-055·D-057)</h2>
 * 순서는 프로젝트 행 공유 잠금({@code requireWritable} — 보관·구성원 제거·역할 변경과 직렬화) → 상태 행 공유 잠금(지정하는 상태·복원하는
 * Task 의 상태 — 상태 보관과 직렬화) → Task 행 {@code FOR UPDATE} 다. 상태 행은 어느 경로에서도 Task 행보다 먼저 잠근다(하위 Task
 * 복원의 사슬 행보다도). Task 행끼리는 (깊이, {@code id}) 순이다(D-133 — ADR-011 §3.4 WBS 부록, 단계 나누기는
 * {@link TaskHierarchyLocks}). 경로마다 이렇다.
 * <ul>
 *   <li>보관: 사슬(뿌리 → 부모, 잠그지 않고 읽어 단계마다 한 행) → 자기 → 자손 단계마다 한 문장(단계 안 {@code id} 오름차순 — 어느
 *       깊이든, D-128). 복원: 상태 행 공유 → 사슬 → 자기 → 자손 단계별(같은 방식). 연쇄의 단계마다 묶음 UPDATE 한 문장·묶음 활동
 *       INSERT 한 문장이고 행마다 {@code version} +1, 감사 이벤트는 요청한 Task 하나.</li>
 *   <li>부모 변경(모양 변경 — D-133 ⓐ): 403·409 사전 판정과 새 부모 소속 사전 판정(잠그지 않음) 뒤 <b>첫 잠금이 {@code projects} 행
 *       {@code FOR UPDATE}</b>(배타 — {@code requireWritable} 의 공유 잠금은 그 안에서, 배타를 먼저 — D-062) → 자기 행 하나. 새 부모·두
 *       사슬·하위 트리는 잠그지 않고 읽는다 — 다른 Task 쓰기는 모두 같은 행을 공유 잠금하므로 배타 잠금 동안 트리가 얼어 있다. 그래서
 *       두 이동의 순환 경쟁(a → b 아래 ∥ c → d 아래, b 는 c 의 자식·d 는 a 의 자식)도, 최대 깊이에서의 자식 생성 ∥ 그 부모를 깊게 하는
 *       이동도 차례로 판정된다(AC-381(a)). WBS-03 까지의 자기·새 부모 (깊이, {@code id}) 두 행 잠금({@code lockByDepth})과 그 사전 판정
 *       (잠금 순서로 막던 P3-S-01·WBS-03 R1 교착)은 배타 잠금이 대신한다.</li>
 *   <li>이동({@code moveTask} — D-131·D-133 ⓐ, {@link #move}): 부모 변경과 같은 사전 판정 뒤 {@code projects} 행 {@code FOR UPDATE} →
 *       자기 행 하나 → (자리가 없어 다시 매길 때만) 대상 형제 묶음 <b>전체</b>(보관 포함·자기 빼고 — 최상위 묶음이면 상한 없이 수천 행일
 *       수 있다)를 UPDATE 한 문장으로({@code wbs_position} 만 — {@code version}·활동 그대로, D-130). 그 행 잠금도 배타 잠금 아래라 다른
 *       Task 쓰기(모두 같은 행을 공유 잠금한다)와 겹치지 않는다. 부모가 바뀌든 순서만 바뀌든 같다.</li>
 *   <li>생성: 새 부모가 그 프로젝트의 Task 인지 잠그기 전에 잠그지 않는 읽기로 보고(요청의 ID 를 그대로 잠그면 다른 워크스페이스 Task 의
 *       행 잠금을 기다린다 — D-069 P5-S-02 와 같은 오라클), 사슬 뿌리 → … → 새 부모를 단계마다 한 행 잠근다
 *       ({@link TaskHierarchyLocks#lockChain} — 뿌리 행이 같은 트리 아래 생성끼리 자손 한도를 직렬화).</li>
 *   <li>날짜 없는 필드 수정·참여자 교체: 자기 행 하나.</li>
 *   <li>날짜를 담은 수정({@code startDate}·{@code dueDate} 가 본문에 있음 — 부모 변경이 없을 때)·일정 변경
 *       ({@code changeTaskSchedule}): 사슬(뿌리 → 부모, 잠그지 않고 읽어 단계마다 한 행 —
 *       {@link TaskHierarchyLocks#lockAncestors}) → 자기(D-133·D-129 — 집계할 조상을 자기보다 먼저, 최상위면 빈 사슬). 부모 변경을 함께
 *       담은 수정은 위 부모 변경 항목이다.</li>
 *   <li>보관은 맨 위 항목대로 사슬 → 자기 → 자손 단계별이다(자기 행 하나가 아니다).</li>
 * </ul>
 * 결정(보관 여부·{@code version}·부모 판정)은 Task 행을 잠근 <b>뒤</b> 다시 한다 — READ COMMITTED 라 잠금 뒤 읽기가 최신 커밋을
 * 본다(D-042). 잠그기 전의 같은 판정은 흔한 경우(오래된 {@code version}·잘못된 부모)를 잠금보다 먼저 4xx 로 돌려주려는 사전 판정이다.
 *
 * <h2>요약 날짜 집계 (D-129 — {@link TaskRollups})</h2>
 * 요약 Task(보관되지 않은 자식이 있음)의 시작·마감은 자식에서 파생되는 저장 값이다. 부모가 있는 생성·날짜를 바꾼 수정과 일정 변경·부모를
 * 바꾼 수정과 이동(옛 사슬·새 사슬)·보관(조상 사슬)·복원(복원된 하위 트리를 아래에서 위로, 그다음 조상 사슬)이 같은 트랜잭션에서 다시
 * 계산한다. 요약에 {@code startDate}·{@code dueDate} 를 보낸 수정·일정 변경은 422 {@code SCHEDULE_DERIVED}(필드가 본문에 있으면 — 값이
 * 같아도). 날짜를 담은 수정은 집계할 사슬(뿌리 → 부모)을 자기 행보다 먼저 잠근다(D-133 — 조상 → 자손).
 *
 * <h2>같은 값</h2>
 * 바뀌는 것이 없으면(같은 값의 PATCH, 같은 참여자 집합) {@code version}·{@code updatedAt} 을 그대로 두고 활동 이력도 남기지 않는다
 * (D-053·D-055). 시스템 연쇄 변경(하위 Task 보관·복원, 복원 때의 상태 이동)도 {@code version} 을 올린다(ADR-011 §3.1).
 *
 * <h2>이벤트</h2>
 * 담당자가 바뀌면(생성의 담당자 지정 포함) 그 배정의 활동 이력 행을 남긴 직후 {@link TaskAssigneeChanged} 를 같은 트랜잭션에서
 * 발행한다(overview §4.3 — notification 이 {@code TASK_ASSIGNED} 를 만든다, D-026). 리스너의 예외는 이 쓰기 전체를 롤백한다(E5).
 */
@Service
public class TaskService {

    /**
     * 생성 요청(계약 {@code CreateTaskRequest}) — 형식 검사(400)는 끝났다. {@code statusId}·{@code priority} 가 null 이면 프로젝트 기본
     * 상태·{@code NONE}. 목록은 null 이면 빈 목록.
     */
    public record NewTask(String title, String description, UUID statusId, UUID assigneeId, List<UUID> participantIds,
            Priority priority, LocalDate startDate, LocalDate dueDate, UUID parentTaskId,
            List<ValueInput> customFieldValues) {

        public NewTask {
            Objects.requireNonNull(title, "title");
            participantIds = participantIds == null ? List.of() : List.copyOf(participantIds);
            customFieldValues = customFieldValues == null ? List.of() : List.copyOf(customFieldValues);
        }
    }

    /**
     * 수정 요청(계약 {@code UpdateTaskRequest}) — 보낸 필드만 바뀐다. nullable 필드는 "보냄" 표시로 생략과 null(비움)을 가른다.
     * {@code title}·{@code statusId}·{@code priority} 는 nullable 이 아니라 null 이면 "보내지 않음". {@code customFieldValues} 가 null
     * 이면 보내지 않음(빈 배열은 "보냄" — 필수 필드 검사가 돈다, D-021).
     */
    public record TaskChange(long version, String title, boolean descriptionSent, String description, UUID statusId,
            boolean assigneeSent, UUID assigneeId, Priority priority, boolean startDateSent, LocalDate startDate,
            boolean dueDateSent, LocalDate dueDate, boolean parentSent, UUID parentTaskId,
            List<ValueInput> customFieldValues) {

        /** 상태만 바꾸는 수정 — 계약 {@code changeTaskStatus} 가 {@code updateTask} 의 {@code statusId} 변경과 같은 경로를 타게. */
        public static TaskChange status(long version, UUID statusId) {
            Objects.requireNonNull(statusId, "statusId");
            return new TaskChange(version, null, false, null, statusId, false, null, null, false, null, false, null,
                    false, null, null);
        }

        /** 일정만 바꾸는 수정 — 두 날짜를 모두 "보냄"(null = 비움, 계약 {@code changeTaskSchedule}). */
        public static TaskChange schedule(long version, LocalDate startDate, LocalDate dueDate) {
            return new TaskChange(version, null, false, null, null, false, null, null, true, startDate, true, dueDate,
                    false, null, null);
        }
    }

    private final TaskRepository tasks;
    private final TaskDependencyRepository dependencies;
    private final TaskHierarchyLocks hierarchy;
    private final TaskRollups rollups;
    private final TaskActivityRecorder activities;
    private final TaskViewAssembler assembler;
    private final ProjectAccessService projectAccess;
    private final WorkflowQueryService workflow;
    private final TransitionPolicy transitions;
    private final CustomFieldValueService customFields;
    private final AuditLogService audit;
    private final ApplicationEventPublisher events;
    private final IdGenerator idGenerator;
    private final Clock clock;
    private final RateLimiter rateLimiter;

    TaskService(TaskRepository tasks, TaskDependencyRepository dependencies, TaskHierarchyLocks hierarchy,
            TaskRollups rollups, TaskActivityRecorder activities,
            TaskViewAssembler assembler, ProjectAccessService projectAccess, WorkflowQueryService workflow,
            TransitionPolicy transitions, CustomFieldValueService customFields, AuditLogService audit,
            ApplicationEventPublisher events, IdGenerator idGenerator, Clock clock, RateLimiter rateLimiter) {
        this.tasks = tasks;
        this.dependencies = dependencies;
        this.hierarchy = hierarchy;
        this.rollups = rollups;
        this.activities = activities;
        this.assembler = assembler;
        this.projectAccess = projectAccess;
        this.workflow = workflow;
        this.transitions = transitions;
        this.customFields = customFields;
        this.audit = audit;
        this.events = events;
        this.idGenerator = idGenerator;
        this.clock = clock;
        this.rateLimiter = rateLimiter;
    }

    // ── 생성 ─────────────────────────────────────────────────────────────────────

    /**
     * 생성 — MEMBER 이상(개인 Todo 도 PERSONAL 워크스페이스 프로젝트의 Task — D-014). 판정 순서: (한도가 이미 찼으면 맨 먼저 429 —
     * 세지 않는 이른 판정, 아무 일도 하지 않는다) → 404 → 403 → 409
     * {@code PROJECT_ARCHIVED} → 상태 422 {@code INVALID_STATUS}(생략하면 기본 상태) → 부모: 소속 사전 판정(잠그지 않음) → 사슬 뿌리 → …
     * → 부모 잠금 → 422 {@code INVALID_PARENT_TASK}(깊이 4 인 부모 아래 = 6단계) → 409 {@code PARENT_ARCHIVED} → 422
     * {@code LIMIT_EXCEEDED}(자식 200 보관 포함, 뿌리의 보관되지 않은 자손 1,999 — D-128) → 담당자 422 → 참여자 422 → 일정 422 →
     * INSERT(형제 맨 뒤 {@code wbs_position} — D-130)
     * → 사용자 정의 필드 422 → 429 {@code RATE_LIMITED}(쓰기 한도 {@code task-create:user} — 마지막, D-093: 429 면 위 INSERT 도
     * 롤백된다. 빠른 추가·하위 Task 도 이 메서드라 같은 한도) → 활동 이력 {@code CREATED} → (담당자를 지정했으면) {@link TaskAssigneeChanged}.
     */
    @Transactional
    public TaskDetailView create(UUID actorId, UUID projectId, NewTask draft) {
        // 한도가 이미 찼으면 아무 일도 하기 전에 429(세지 않는다 — RateLimiter#check). 세는 것은 아래 마지막 판정이다.
        rateLimiter.check(RateLimitKey.TASK_CREATE_USER, actorId.toString());
        projectAccess.requireWritable(actorId, projectId, ProjectRole.MEMBER);
        StatusRef status = draft.statusId() == null ? workflow.defaultStatus(projectId)
                : workflow.requireActiveStatus(projectId, draft.statusId());
        List<UUID> chain = List.of();
        if (draft.parentTaskId() != null) {
            // 소속은 잠그기 전에 잠그지 않는 읽기로 — 요청의 ID 를 그대로 잠그면 기본 키로 읽어 잠근 뒤 프로젝트로 거르므로 다른
            // 워크스페이스 Task 의 행 잠금을 기다린다(D-069 P5-S-02 와 같은 오라클). Task 는 프로젝트를 옮기지 않아 이 판정이 최종이다.
            requireInProject(projectId, draft.parentTaskId());
            chain = requireParentForNewTask(projectId, draft.parentTaskId());
        }
        if (draft.assigneeId() != null) {
            requireAssignable(projectId, draft.assigneeId());
        }
        requireParticipants(projectId, draft.participantIds());
        TaskPolicies.requireValidSchedule(draft.startDate(), draft.dueDate());

        Instant now = clock.instant();
        Task task = new Task(idGenerator.newId(), projectId, draft.parentTaskId(), status.id(), status.category(),
                Texts.strip(draft.title()), Texts.stripToNull(draft.description()), draft.assigneeId(),
                draft.priority() != null ? draft.priority() : Priority.DEFAULT, draft.startDate(), draft.dueDate(),
                TaskPolicies.nextPosition(maxPosition(projectId, status.id())),
                TaskPolicies.nextWbsPosition(maxWbsPosition(projectId, draft.parentTaskId())),
                status.category() == StatusCategory.DONE ? now : null, null, null, false, actorId, 0, now, now);
        tasks.insert(task);
        if (!draft.participantIds().isEmpty()) {
            tasks.addParticipants(projectId, task.id(), new LinkedHashSet<>(draft.participantIds()), now);
        }
        customFields.apply(projectId, task.id(), draft.customFieldValues(), WriteMode.CREATE);
        // 쓰기 한도 — 판정 순서의 마지막(D-093): 위 404·403·409·422(사용자 정의 필드 포함)로 거절된 요청은 세지 않고, 이 뒤의 실패로
        // 롤백되면 되돌린다. 429 면 이 트랜잭션이 롤백되어 위 INSERT 도 남지 않는다.
        rateLimiter.acquireForWrite(RateLimitKey.TASK_CREATE_USER, actorId.toString());
        UUID createdActivityId = activities.created(task, actorId, now);
        if (task.assigneeId() != null) {
            events.publishEvent(new TaskAssigneeChanged(task.id(), projectId, null, task.assigneeId(), actorId,
                    task.version(), createdActivityId));
        }
        if (!chain.isEmpty()) {
            rollups.recomputeChains(projectId, List.of(chain), actorId, now); // 새 자식의 사슬 — 이미 잠갔다(D-129)
        }
        return assembler.writeResponse(actorId, task.id());
    }

    // ── 수정 ─────────────────────────────────────────────────────────────────────

    /**
     * 부분 수정 — MEMBER 이상, {@code version} 필수. 판정 순서는 클래스 설명과 같다. {@code statusId} 변경은 활성 상태여야 하고 전환 규칙을
     * 따른다({@code enforceTransitions=true} 면 등록된 전환만 — 422 {@code TRANSITION_NOT_ALLOWED}, D-015) — 출발 상태는 요청의
     * {@code version} 과 같은 판의 상태다(잠근 뒤 {@code version} 을 다시 보므로 그 사이 바뀌었으면 409). 카테고리 사본·
     * {@code completedAt}·열 안 위치를 함께 바꾼다. {@code parentTaskId} 변경은 모양 변경이다(D-133 — 클래스 설명 "잠금"·"트리"): 하위
     * 트리가 함께 가고, 순환(자기 자신·자기 자손 아래)·깊이(새 부모 깊이 + 1 + 하위 트리 높이 ≤ 4)는 422 {@code INVALID_PARENT_TASK}, 보관된
     * 새 부모 409, 자식 200·자손 1,999(다른 뿌리의 트리로 들어갈 때만 — 같은 뿌리 안·최상위로는 보지 않는다, D-128) 422
     * {@code LIMIT_EXCEEDED}, 새 조상–하위 트리 의존성 422 {@code INVALID_PARENT_TASK}(D-131), 새 형제 묶음 맨 뒤, 그리고 옛 사슬·새
     * 사슬의 요약 집계(D-129). {@code startDate}·{@code dueDate} 가 본문에 있으면: 요약이면 422 {@code SCHEDULE_DERIVED}(값이 같아도 —
     * D-129), 부모가 있으면 사슬을 자기보다 먼저 잠그고 날짜가 바뀌면 사슬을 다시 집계한다. 일정은 변경 후 값으로 판정한다. 바뀐 항목마다
     * 활동 이력 {@code UPDATED}(설명은 값 없이 — D-044).
     */
    @Transactional
    public TaskDetailView update(UUID actorId, UUID taskId, TaskChange change) {
        UUID projectId = locate(actorId, taskId);
        Task snapshot = tasks.findById(taskId).orElseThrow(TaskErrors::notFound); // 잠그지 않음 — 사전 판정용
        boolean parentChanges = change.parentSent() && !Objects.equals(change.parentTaskId(), snapshot.parentTaskId());
        UUID newParentId = parentChanges ? change.parentTaskId() : null;
        if (parentChanges) {
            lockForShapeChange(actorId, projectId, snapshot, change.version(), newParentId, null);
        }
        projectAccess.requireWritable(actorId, projectId, ProjectRole.MEMBER);
        requireWritableTask(snapshot, change.version());

        StatusRef newStatus = change.statusId() == null || change.statusId().equals(snapshot.statusId()) ? null
                : workflow.requireActiveStatus(projectId, change.statusId());
        if (newStatus != null) {
            transitions.assertAllowed(projectId, snapshot.statusId(), newStatus.id()); // 생성·상태 보관 이동에는 적용하지 않는다
        }
        boolean datesSent = change.startDateSent() || change.dueDateSent();
        // 날짜를 담은 수정은 집계할 사슬을 자기보다 먼저 잠근다(D-133 — 조상 → 자손, D-129). 부모 변경은 projects 행 배타 잠금 아래라
        // 사슬을 잠그지 않는다(다른 Task 쓰기가 돌지 않는다). 부모 유무는 잠그지 않은 snapshot 이 아니라 공유 잠금 뒤 다시 읽은 사슬로
        // 정한다 — snapshot 과 공유 잠금 사이에 이동(배타)이 커밋돼 최상위 Task 가 부모를 얻었을 수 있다(최상위면 빈 사슬, 잠금 없음).
        List<UUID> chain = !parentChanges && datesSent
                ? hierarchy.lockAncestors(projectId, taskId).stream().map(Task::id).toList()
                : List.of();
        Task current = tasks.lockById(projectId, taskId).orElseThrow(TaskErrors::notFound);
        requireWritableTask(current, change.version());
        if (parentChanges && !Objects.equals(newParentId, current.parentTaskId())) {
            requireTreeRulesForParentChange(projectId, current, newParentId);
        }
        boolean assigneeChanges = change.assigneeSent() && !Objects.equals(change.assigneeId(), current.assigneeId());
        if (assigneeChanges && change.assigneeId() != null) {
            requireAssignable(projectId, change.assigneeId());
        }
        if (datesSent && tasks.hasActiveChildren(projectId, taskId)) {
            // 요약의 날짜는 자식에서 파생되는 읽기 전용 값 — 필드가 본문에 있으면 값이 같아도 422(D-129 Q1). 자기 행을 잠근 뒤라 자식
            // 집합이 그대로다(자식 생성·복원은 이 행을 사슬로 잠그고, 이동해 들어오기는 projects 행 배타 잠금이다).
            throw TaskErrors.scheduleDerived();
        }
        LocalDate startDate = change.startDateSent() ? change.startDate() : current.startDate();
        LocalDate dueDate = change.dueDateSent() ? change.dueDate() : current.dueDate();
        TaskPolicies.requireValidSchedule(startDate, dueDate);
        List<ValueChange> fieldChanges = change.customFieldValues() == null ? List.of()
                : customFields.apply(projectId, taskId, change.customFieldValues(), WriteMode.UPDATE);

        Instant now = clock.instant();
        Task next = current;
        if (change.title() != null) {
            next = next.withTitle(Texts.strip(change.title()));
        }
        if (change.descriptionSent()) {
            next = next.withDescription(Texts.stripToNull(change.description()));
        }
        if (newStatus != null) {
            next = next.movedTo(newStatus.id(), newStatus.category(),
                    TaskPolicies.nextPosition(maxPosition(projectId, newStatus.id())), now);
        }
        if (assigneeChanges) {
            next = next.withAssignee(change.assigneeId());
        }
        if (change.priority() != null) {
            next = next.withPriority(change.priority());
        }
        next = next.withSchedule(startDate, dueDate);
        if (parentChanges) {
            // 새 형제 묶음의 맨 뒤(D-130 — 보관된 형제 포함, 옮기는 Task 는 아직 그 묶음에 없다)
            next = next.withParent(change.parentTaskId(),
                    TaskPolicies.nextWbsPosition(maxWbsPosition(projectId, change.parentTaskId())));
        }
        if (next.equals(current) && fieldChanges.isEmpty()) {
            return assembler.writeResponse(actorId, taskId); // 같은 값 — version·updatedAt 유지, 활동 이력 없음(D-055)
        }
        if (!tasks.update(next, current.version(), now)) {
            throw conflictAfterLock(taskId);
        }
        recordUpdates(current, next, fieldChanges, actorId, now);
        if (parentChanges) {
            // 옛 사슬과 새 사슬(D-129) — 모양 변경의 배타 잠금 아래라 잠그지 않고 읽는다
            rollups.recomputeChains(projectId, List.of(hierarchy.ancestorIds(projectId, current.parentTaskId()),
                    hierarchy.ancestorIds(projectId, next.parentTaskId())), actorId, now);
        } else if (!chain.isEmpty() && (!Objects.equals(current.startDate(), next.startDate())
                || !Objects.equals(current.dueDate(), next.dueDate()))) {
            rollups.recomputeChains(projectId, List.of(chain), actorId, now);
        }
        return assembler.writeResponse(actorId, taskId);
    }

    /**
     * 상태 변경 — 계약 {@code changeTaskStatus}(칸반 이동). {@link #update} 의 {@code statusId} 변경을 <b>그대로</b> 부른다(같은 규칙·같은
     * 코드 경로 — D-061·D-064): 판정 순서 404 → 403 → 409 {@code PROJECT_ARCHIVED} → 409 {@code TASK_ARCHIVED} → 409
     * {@code VERSION_CONFLICT} → 422 {@code INVALID_STATUS}(없음·다른 프로젝트·보관됨 — 상태 행 공유 잠금으로 상태 보관과 직렬화) → 422
     * {@code TRANSITION_NOT_ALLOWED}({@code TransitionPolicy.assertAllowed} — 출발 상태는 잠근 뒤 {@code version} 을 다시 본 판의 상태).
     * 잠금 순서 프로젝트 행 공유 → 상태 행 공유 → Task 행. DONE 으로 들어가면 {@code completedAt}, 나오면 null, 활동 이력
     * {@code UPDATED}/{@code STATUS}. 같은 상태면 변경 없이 200({@code version} 유지 — D-055).
     */
    @Transactional
    public TaskDetailView changeStatus(UUID actorId, UUID taskId, long version, UUID statusId) {
        return update(actorId, taskId, TaskChange.status(version, statusId));
    }

    /**
     * 일정 변경 — 계약 {@code changeTaskSchedule}(간트 이동·크기 조절). {@link #update} 의 일정 변경을 그대로 부른다: 두 날짜를 모두 받고
     * ({@code null} = 비움) 변경 후 값으로 {@code startDate ≤ dueDate}(422 {@code INVALID_SCHEDULE}), 날짜 범위(D-063)는 요청 단계에서
     * 이미 걸렀다. 요약 Task 면 422 {@code SCHEDULE_DERIVED}(두 날짜를 늘 보내므로 값이 같아도 — D-129). 부모가 있으면 사슬(뿌리 → 부모)을
     * 자기보다 먼저 잠그고 날짜가 바뀌면 같은 트랜잭션에서 사슬의 요약을 다시 집계한다({@link TaskRollups}). 의존성과 어긋나는 일정은 막지
     * 않는다(D-022 — 경고는 타임라인·의존성 목록에). 활동 이력 {@code UPDATED}/{@code START_DATE}·{@code DUE_DATE}, 같은 값이면 변경 없이
     * 200.
     */
    @Transactional
    public TaskDetailView changeSchedule(UUID actorId, UUID taskId, long version, LocalDate startDate,
            LocalDate dueDate) {
        return update(actorId, taskId, TaskChange.schedule(version, startDate, dueDate));
    }

    // ── 이동 ─────────────────────────────────────────────────────────────────────

    /**
     * 이동 — 계약 {@code moveTask}(D-131): 부모 바꾸기와 순서 바꾸기를 한 번에 하고 하위 트리가 함께 간다(자손 행은 바뀌지 않는다).
     * MEMBER 이상, {@code version} 필수. 옮긴 Task 는 {@code afterTaskId} 바로 뒤({@code null} 이면 형제 맨 앞)에 놓인다.
     *
     * <p>판정 순서(D-131 정본 — README §16.4): 404 → 403 → {@code parentTaskId}·{@code afterTaskId} 소속 사전 판정 422(잠그지 않음) →
     * {@code projects} 행 {@code FOR UPDATE} → 409 {@code PROJECT_ARCHIVED} → 409 {@code TASK_ARCHIVED} → 409 {@code VERSION_CONFLICT} →
     * 트리 규칙: 422 {@code INVALID_PARENT_TASK}(자기 자신·순환·깊이, 그다음 대상 부모의 보관되지 않은 자식이 아니거나 {@code taskId}
     * 자신인 {@code afterTaskId} — 위치 {@code afterTaskId}) → (부모가 바뀔 때만) 409 {@code PARENT_ARCHIVED} → 422
     * {@code LIMIT_EXCEEDED}(자식 200, 다른 뿌리로 들어갈 때 자손 1,999) → 422 {@code INVALID_PARENT_TASK}(새 조상–하위 트리 의존성) →
     * 같은 자리(같은 부모이고 {@code afterTaskId} = 보관되지 않은 바로 앞 형제, 맨 앞이면 null)면 아무것도 하지 않는다(200, version
     * 그대로 — D-055). 부모가 그대로면 트리 규칙은 {@code afterTaskId} 만 본다(모양이 그대로다).
     *
     * <p>자리(D-130): 형제는 보관 포함·옮기는 Task 빼고 ({@code wbs_position}, {@code id}) 순 — {@code afterTaskId} 와 다음 형제의 가운데
     * 값(내림), 마지막 형제 뒤는 최댓값 + 65,536, 맨 앞은 첫 형제 − 65,536(형제 없으면 65,536). 정수가 없으면 그 형제 묶음 전체를 다시
     * 매긴 뒤 놓는다. 부모가 바뀌면 활동 {@code UPDATED}/{@code PARENT_TASK}·version+1, 순서만이면 version+1 이고 활동 없음.
     *
     * <p>잠금: {@link #lockForShapeChange}({@code projects} 행 {@code FOR UPDATE} — D-133 ⓐ) → 자기 행 하나 → 다시 매길 때만 대상 형제
     * 묶음 전체(보관 포함·자기 빼고, 최상위면 상한 없음)를 UPDATE 한 문장으로({@code wbs_position} 만 — 다른 형제의 {@code version}·활동은
     * 그대로). 클래스 설명 "잠금" 의 이동 항목.
     */
    @Transactional
    public TaskDetailView move(UUID actorId, UUID taskId, long version, UUID parentTaskId, UUID afterTaskId) {
        UUID projectId = locate(actorId, taskId);
        Task snapshot = tasks.findById(taskId).orElseThrow(TaskErrors::notFound); // 잠그지 않음 — 사전 판정용
        lockForShapeChange(actorId, projectId, snapshot, version, parentTaskId, afterTaskId);
        projectAccess.requireWritable(actorId, projectId, ProjectRole.MEMBER);
        Task current = tasks.lockById(projectId, taskId).orElseThrow(TaskErrors::notFound);
        requireWritableTask(current, version);

        boolean parentChanges = !Objects.equals(parentTaskId, current.parentTaskId());
        List<UUID> newChain = parentChanges ? requireShapeForParentChange(projectId, current, parentTaskId) : List.of();
        SiblingRow previous = afterTaskId == null ? null : requireAfterTask(projectId, current, parentTaskId, afterTaskId);
        if (parentChanges) {
            requireRoomForParentChange(projectId, current, parentTaskId, newChain);
        } else if (Objects.equals(afterTaskId, tasks.previousActiveSibling(projectId, parentTaskId,
                new SiblingRow(current.id(), current.wbsPosition())).orElse(null))) {
            return assembler.writeResponse(actorId, taskId); // 같은 자리 — version·updatedAt 유지, 활동 이력 없음(D-055)
        }

        Task moved = current.withParent(parentTaskId, wbsSlot(projectId, parentTaskId, previous, taskId));
        Instant now = clock.instant();
        if (!tasks.update(moved, current.version(), now)) {
            throw conflictAfterLock(taskId);
        }
        if (parentChanges) {
            recordUpdates(current, moved, List.of(), actorId, now); // PARENT_TASK 하나(wbs_position 은 활동이 아니다)
            // 옛 사슬과 새 사슬(D-129 — WBS-05 리뷰 R8). 순서만 바꾼 이동은 자식 집합이 그대로라 날짜도 그대로다.
            rollups.recomputeChains(projectId, List.of(hierarchy.ancestorIds(projectId, current.parentTaskId()), newChain),
                    actorId, now);
        }
        return assembler.writeResponse(actorId, taskId);
    }

    /**
     * {@code afterTaskId} 판정 — 옮기는 Task 자신이 아니고, 대상 부모({@code parentTaskId} null = 최상위)의 보관되지 않은 자식이어야 한다
     * (아니면 422 {@code INVALID_PARENT_TASK}, 위치 {@code afterTaskId}). 배타 잠금 아래라 잠그지 않고 읽는다.
     *
     * @return 그 형제의 순서 열쇠
     */
    private SiblingRow requireAfterTask(UUID projectId, Task moving, UUID parentTaskId, UUID afterTaskId) {
        if (afterTaskId.equals(moving.id())) {
            throw TaskErrors.invalidAfterTask(); // 자기 자신 뒤 — 요청만으로 판정되지만 422(승인된 예외 E-3)
        }
        Task after = tasks.findById(afterTaskId).filter(task -> task.projectId().equals(projectId))
                .orElseThrow(TaskErrors::invalidAfterTask);
        if (after.archived() || !Objects.equals(after.parentTaskId(), parentTaskId)) {
            throw TaskErrors.invalidAfterTask();
        }
        return new SiblingRow(after.id(), after.wbsPosition());
    }

    /**
     * 옮긴 Task 의 {@code wbs_position}(D-130) — {@code previous} 바로 뒤({@code null} 이면 맨 앞). 다음 형제를 한 문장으로 읽고
     * ({@link TaskPolicies#wbsPositionBetween}), 자리가 없으면 그 형제 묶음을 다시 매긴 뒤 새 값으로 다시 구한다.
     */
    private long wbsSlot(UUID projectId, UUID parentTaskId, SiblingRow previous, UUID movingId) {
        OptionalLong slot = between(previous, tasks.nextSibling(projectId, parentTaskId, previous, movingId));
        if (slot.isPresent()) {
            return slot.getAsLong();
        }
        tasks.renumberWbsPositions(projectId, parentTaskId, movingId);
        SiblingRow renumbered = previous == null ? null
                : new SiblingRow(previous.id(), tasks.findById(previous.id()).orElseThrow().wbsPosition());
        return between(renumbered, tasks.nextSibling(projectId, parentTaskId, renumbered, movingId))
                .orElseThrow(() -> new IllegalStateException("다시 매긴 형제 묶음에 자리가 없다: " + movingId));
    }

    private static OptionalLong between(SiblingRow previous, Optional<SiblingRow> next) {
        return TaskPolicies.wbsPositionBetween(previous == null ? null : previous.wbsPosition(),
                next.map(SiblingRow::wbsPosition).orElse(null));
    }

    // ── 보관·복원 ──────────────────────────────────────────────────────────────────

    /**
     * 보관 — MEMBER 이상(VIEWER 403 — D-013a), {@code version} 필수, 이미 보관이면 변경 없이 200(멱등 — version 검사·감사 없음).
     * 보관되지 않은 <b>모든 자손</b>을 어느 깊이든 함께 보관하고 {@code archivedViaParent=true}(D-018 → D-128). 활동 이력
     * {@code ARCHIVED}(자손은 {@code PARENT_ARCHIVED}), 감사 {@code TASK_ARCHIVED}(요청한 Task 1건 — 명세 §2.5).
     *
     * <p>잠금(D-133): 프로젝트 행 공유 → 사슬(뿌리 → 부모) → 자기 → 자손 단계별({@link #cascadeArchive}). 이미 보관된 자식(스스로
     * 보관됨)의 하위 트리는 모두 보관돼 있으므로(보관은 모든 자손에 연쇄하고, 보관된 부모 아래는 복원·생성이 409) 그 아래로 내려가지
     * 않는다.
     */
    @Transactional
    public TaskDetailView archive(UUID actorId, UUID taskId, long version, RequestOrigin origin) {
        UUID projectId = locate(actorId, taskId);
        ProjectAccess project = projectAccess.requireWritable(actorId, projectId, ProjectRole.MEMBER);
        List<UUID> chain = hierarchy.lockAncestors(projectId, taskId).stream().map(Task::id).toList();
        Task current = tasks.lockById(projectId, taskId).orElseThrow(TaskErrors::notFound);
        if (current.archived()) {
            return assembler.writeResponse(actorId, taskId);
        }
        requireVersion(current, version);
        Instant now = clock.instant();
        Task archived = current.archive(actorId, now, false);
        if (!tasks.update(archived, current.version(), now)) {
            throw conflictAfterLock(taskId);
        }
        activities.archived(archived, actorId, TaskActivityCause.USER, now);
        cascadeArchive(projectId, taskId, actorId, now);
        rollups.recomputeChains(projectId, List.of(chain), actorId, now); // 조상 사슬만 — 보관된 하위 트리는 다시 계산하지 않는다(D-129)
        audit.record(taskAudit(AuditEventType.TASK_ARCHIVED, actorId, project, taskId), origin);
        return assembler.writeResponse(actorId, taskId);
    }

    /**
     * 복원 — MEMBER 이상, {@code version} 필수, 보관되지 않았으면 변경 없이 200(멱등). 부모가 보관 상태면 단독 복원 409
     * {@code PARENT_ARCHIVED}(D-018). 부모 경유로 보관된 자손을 <b>복원된 노드를 거쳐</b> 어느 깊이든 함께 복원하고
     * ({@code PARENT_RESTORED}) 스스로 보관된 Task(와 그 하위 트리)에서 멈춘다(D-128). 복원하는 Task 의 상태가 그사이 보관됐으면 프로젝트
     * 기본 상태로 옮긴다(D-046 — 활동 이력 {@code UPDATED}/{@code STATUS}, {@code cause = STATUS_ARCHIVED}). 감사 {@code TASK_RESTORED}
     * (요청한 Task 1건).
     *
     * <p>잠금(D-133): 프로젝트 행 공유 → 상태 행 공유(함께 복원될 Task 모두의 상태 — 어느 Task 행보다도 먼저) → 사슬(뿌리 → 부모) → 자기
     * → 자손 단계별({@link #cascadeRestore}).
     */
    @Transactional
    public TaskDetailView restore(UUID actorId, UUID taskId, long version, RequestOrigin origin) {
        UUID projectId = locate(actorId, taskId);
        ProjectAccess project = projectAccess.requireWritable(actorId, projectId, ProjectRole.MEMBER);
        Task snapshot = tasks.findById(taskId).orElseThrow(TaskErrors::notFound);
        if (!snapshot.archived()) {
            return assembler.writeResponse(actorId, taskId);
        }
        // 상태 행 공유 잠금은 어느 Task 행보다도 먼저(ADR-011 §3.4 — 사슬의 행보다도) — 함께 복원될 Task 들(자기 + 복원된 노드를 거쳐
        // 닿는 부모 경유 보관 자손 — 잠그지 않고 단계별로 읽는다)의 상태 행을 공유 잠금으로 읽고(보관된 Task 는 읽기 전용이라 잠그기 전에
        // 읽은 상태 ID 가 그대로다) 잠긴 값으로 "상태가 보관됐는가"를 판정한다. 보관된 상태가 있으면 기본 상태 행도 잠근다(D-046). Task
        // 행을 쥔 채 상태 행을 기다리면 상태 보관(상태 행 배타 잠금 → 그 상태의 Task 행)과 서로를 기다린다.
        Set<UUID> statusIds = new HashSet<>();
        statusIds.add(snapshot.statusId());
        List<UUID> level = List.of(taskId);
        for (int depth = 0; !level.isEmpty(); depth++) {
            requireCascadeDepth(depth, taskId);
            List<ChildRow> children = tasks.findChildRows(projectId, level, ChildScope.ARCHIVED_VIA_PARENT);
            children.forEach(child -> statusIds.add(child.statusId()));
            level = children.stream().map(ChildRow::id).toList();
        }
        RestoreContext context = new RestoreContext(projectId, tasks.lockStatusesForShare(projectId, statusIds));
        if (statusIds.stream().anyMatch(context::isArchivedStatus)) {
            context.fallback();
        }
        List<Task> ancestors = hierarchy.lockAncestors(projectId, taskId);
        if (snapshot.isSubtask()) {
            // 부모 보관과 직렬화된다(그 사이 보관되면 409). 부모가 보관되지 않았으면 조상도 모두 보관되지 않았다(보관은 모든 자손에 연쇄).
            Task parent = ancestors.isEmpty() ? null : ancestors.getLast();
            if (parent == null || !parent.id().equals(snapshot.parentTaskId())) {
                throw new IllegalStateException("하위 Task 의 부모 사슬을 잠그지 못했다: " + taskId);
            }
            if (parent.archived()) {
                throw TaskErrors.parentArchived();
            }
        }

        Task current = tasks.lockById(projectId, taskId).orElseThrow(TaskErrors::notFound);
        if (!current.archived()) {
            return assembler.writeResponse(actorId, taskId); // 그 사이 다른 요청이 복원했다
        }
        requireVersion(current, version);
        Instant now = clock.instant();
        restoreOne(current, actorId, TaskActivityCause.USER, context, now);
        List<List<UUID>> restoredLevels = cascadeRestore(projectId, taskId, actorId, context, now);
        // 복원된 하위 트리를 아래에서 위로 먼저, 그다음 조상 사슬(D-129) — 잠금은 이미 쥔 사슬 → 자기 → 자손 그대로
        rollups.recomputeRestoredSubtree(projectId, restoredLevels, ancestors.stream().map(Task::id).toList(), actorId,
                now);
        audit.record(taskAudit(AuditEventType.TASK_RESTORED, actorId, project, taskId), origin);
        return assembler.writeResponse(actorId, taskId);
    }

    // ── 참여자 ─────────────────────────────────────────────────────────────────────

    /**
     * 참여자 전체 교체(멱등, D-020) — MEMBER 이상, {@code version} 필수. 판정 순서: 404 → 403 → 409 {@code PROJECT_ARCHIVED} → 409
     * {@code TASK_ARCHIVED} → 409 {@code VERSION_CONFLICT} → 422 {@code PARTICIPANT_NOT_ALLOWED}(명시적 구성원이 아님 — 역할 무관).
     * 집합이 같으면 변경 없음(version 유지). 바뀌면 {@code version} +1, 활동 이력 {@code UPDATED}/{@code PARTICIPANTS}.
     */
    @Transactional
    public TaskDetailView replaceParticipants(UUID actorId, UUID taskId, long version, List<UUID> participantIds) {
        UUID projectId = locate(actorId, taskId);
        projectAccess.requireWritable(actorId, projectId, ProjectRole.MEMBER);
        Task snapshot = tasks.findById(taskId).orElseThrow(TaskErrors::notFound);
        requireWritableTask(snapshot, version);
        Task current = tasks.lockById(projectId, taskId).orElseThrow(TaskErrors::notFound);
        requireWritableTask(current, version);
        requireParticipants(projectId, participantIds);

        List<UserRef> before = tasks.participants(projectId, taskId);
        Set<UUID> beforeIds = new HashSet<>(before.stream().map(UserRef::id).toList());
        Set<UUID> afterIds = new LinkedHashSet<>(participantIds);
        if (beforeIds.equals(afterIds)) {
            return assembler.writeResponse(actorId, taskId);
        }
        Instant now = clock.instant();
        List<UUID> removed = beforeIds.stream().filter(id -> !afterIds.contains(id)).toList();
        List<UUID> added = afterIds.stream().filter(id -> !beforeIds.contains(id)).toList();
        if (!removed.isEmpty()) {
            tasks.removeParticipants(projectId, taskId, removed);
        }
        if (!added.isEmpty()) {
            tasks.addParticipants(projectId, taskId, added, now);
        }
        if (!tasks.update(current, current.version(), now)) {
            throw conflictAfterLock(taskId);
        }
        activities.updated(current, TaskActivityField.PARTICIPANTS, TaskActivityRecorder.users(before),
                TaskActivityRecorder.users(tasks.participants(projectId, taskId)), actorId, TaskActivityCause.USER, now);
        return assembler.writeResponse(actorId, taskId);
    }

    // ── 내부 ─────────────────────────────────────────────────────────────────────

    /** Task 의 프로젝트를 찾고 그 프로젝트를 읽을 수 있는지 본다 — 둘 중 하나라도 아니면 같은 404(존재를 숨김). */
    private UUID locate(UUID actorId, UUID taskId) {
        UUID projectId = tasks.findProjectId(taskId).orElseThrow(TaskErrors::notFound);
        if (projectAccess.access(actorId, projectId).isEmpty()) {
            throw TaskErrors.notFound();
        }
        return projectId;
    }

    /** 보관된 Task 는 읽기 전용(409 {@code TASK_ARCHIVED} — D-018), 그다음 {@code version}(D-009). */
    private static void requireWritableTask(Task task, long version) {
        if (task.archived()) {
            throw TaskErrors.archived();
        }
        requireVersion(task, version);
    }

    private static void requireVersion(Task task, long version) {
        if (task.version() != version) {
            throw TaskErrors.versionConflict(task.version());
        }
    }

    /**
     * 소속 사전 판정 — {@code taskId} 가 그 프로젝트의 Task 가 아니면(없는 ID·다른 프로젝트 — 구분하지 않는다, 같은 본문) 422
     * {@code INVALID_PARENT_TASK}. 잠그지 않는 읽기라 다른 워크스페이스 Task 의 행 잠금을 기다리지 않는다(D-069 P5-S-02·D-133 — 시간으로
     * 존재가 드러나지 않게). Task 는 프로젝트를 옮기지 않아 이 판정이 최종이다.
     */
    private void requireInProject(UUID projectId, UUID taskId) {
        if (!tasks.idsInProject(projectId, List.of(taskId)).contains(taskId)) {
            throw TaskErrors.invalidParent();
        }
    }

    /**
     * 생성의 부모 판정 — 사슬 뿌리 → … → 부모를 잠근 뒤(D-133 ⓑ, 잠근 뒤 읽기는 최신 커밋 — D-042): 깊이(부모 깊이 4 아래 = 6단계) 422
     * {@code INVALID_PARENT_TASK} → 보관 409 {@code PARENT_ARCHIVED}(D-018) → 자식 200(보관 포함 — D-049) 422 {@code LIMIT_EXCEEDED} →
     * 뿌리의 보관되지 않은 자손 + 1 ≤ 1,999(D-128) 422 {@code LIMIT_EXCEEDED}. 사슬은 잠그지 않고 읽었지만 공유 잠금을 쥔 동안에는
     * 모양 변경(배타)이 없어 그대로다.
     *
     * @return 잠근 사슬의 ID(뿌리 → 부모) — 삽입 뒤 집계({@link TaskRollups})가 그대로 쓴다
     */
    private List<UUID> requireParentForNewTask(UUID projectId, UUID parentId) {
        List<Task> chain = hierarchy.lockChain(projectId, parentId);
        if (chain.isEmpty() || !chain.getLast().id().equals(parentId)) {
            throw TaskErrors.invalidParent(); // 소속 사전 판정을 지났으므로 정상 경로에서는 없다
        }
        List<UUID> chainIds = chain.stream().map(Task::id).toList();
        if (!TaskHierarchy.fitsDepth(chainIds, 0)) {
            throw TaskErrors.invalidParent();
        }
        if (chain.getLast().archived()) {
            throw TaskErrors.parentArchived();
        }
        if (!TaskHierarchy.canAddChild(tasks.countChildren(projectId, parentId))) {
            throw TaskErrors.subtaskLimitExceeded();
        }
        if (!TaskHierarchy.fitsDescendantLimit(activeDescendantCount(projectId, chainIds.getFirst()), 1)) {
            throw TaskErrors.descendantLimitExceeded();
        }
        return chainIds;
    }

    /**
     * 모양 변경({@code updateTask} 의 {@code parentTaskId} 변경·{@code moveTask})의 잠금 앞 판정과 첫 잠금(D-133 ⓐ). 순서는 D-131 의 판정
     * 순서(정본): 역할 403(잠금 전에 — VIEWER 가 프로젝트 행 배타 잠금을 잡지 못하게) → <b>{@code parentTaskId}·{@code afterTaskId} 소속
     * 사전 판정 422</b>(없는·다른 프로젝트 ID — 무작위 UUID 와 같은 본문, 한 문장으로 어느 잠금보다도 앞 — D-133. 그래서 낡은
     * {@code version} + 다른 프로젝트 부모는 409 가 아니라 422) → 보관된 프로젝트 409 → 보관된 Task 409 → {@code version} 409 →
     * <b>{@code projects} 행 {@code FOR UPDATE}</b>. 409 판정은 잠그지 않은 값으로 미리 하는 사전 판정이다(실패할 요청이 배타 잠금을 잡지
     * 않게 — 잠근 뒤 같은 순서로 다시 판정하므로 보이는 우선순위는 D-131 그대로). 자기 자신을 부모로 주는 경우는 여기서 보지 않는다 — 트리
     * 규칙의 순환 판정({@link TaskHierarchy#isCycle} — 새 부모의 사슬이 자기를 담는다)이 같은 422 로 잡는다(WBS-04 리뷰 R4: 그래서 수정의
     * 판정 순서 "상태 422 → 부모 422" 가 자기 자신에도 그대로다). 이어지는 {@code requireWritable} 의 공유 잠금은 이 배타 잠금 안에서
     * 얻는다(배타를 먼저 — 공유를 쥔 둘이 배타로 올리면 교착, D-062).
     */
    private void lockForShapeChange(UUID actorId, UUID projectId, Task snapshot, long version, UUID newParentId,
            UUID afterTaskId) {
        ProjectAccess access = projectAccess.requireRole(actorId, projectId, ProjectRole.MEMBER);
        Set<UUID> referenced = nonNull(newParentId, afterTaskId);
        if (!referenced.isEmpty()) {
            Set<UUID> inProject = tasks.idsInProject(projectId, referenced);
            if (newParentId != null && !inProject.contains(newParentId)) {
                throw TaskErrors.invalidParent();
            }
            if (afterTaskId != null && !inProject.contains(afterTaskId)) {
                throw TaskErrors.invalidAfterTask();
            }
        }
        if (access.archived()) {
            throw new DomainException(ErrorCode.PROJECT_ARCHIVED, ErrorCode.PROJECT_ARCHIVED.defaultDetail());
        }
        requireWritableTask(snapshot, version);
        projectAccess.lockForUpdate(projectId);
    }

    /**
     * 부모 변경의 트리 규칙 — {@code projects} 행 배타 잠금 아래(트리가 얼어 있다 — 새 부모·사슬·하위 트리를 잠그지 않고 읽는다). 순서
     * (D-131): 순환 422 → 깊이 422 → 보관된 새 부모 409 → 자식 200 422 → 자손 1,999 422(다른 뿌리의 트리로 들어갈 때만 — D-128) → 새
     * 조상–하위 트리 의존성 422. {@code moveTask} 는 둘 사이에 {@code afterTaskId} 판정(422)을 끼운다 — 그래서 둘로 나눴다.
     */
    private void requireTreeRulesForParentChange(UUID projectId, Task moving, UUID newParentId) {
        List<UUID> newChain = requireShapeForParentChange(projectId, moving, newParentId);
        requireRoomForParentChange(projectId, moving, newParentId, newChain);
    }

    /**
     * 모양 규칙 — 순환(자기 자신·자기 자손 아래) 422 → 깊이(새 부모 깊이 + 1 + 하위 트리 높이 ≤ 4, 보관된 자손 포함) 422
     * {@code INVALID_PARENT_TASK}. 최상위로 옮기면({@code newParentId} null) 볼 것이 없다(깊이는 준다).
     *
     * @return 새 부모의 사슬(뿌리 → 새 부모, 최상위로 옮기면 빈 목록)
     */
    private List<UUID> requireShapeForParentChange(UUID projectId, Task moving, UUID newParentId) {
        if (newParentId == null) {
            return List.of();
        }
        List<UUID> newChain = hierarchy.ancestorIds(projectId, newParentId);
        if (newChain.isEmpty() || TaskHierarchy.isCycle(moving.id(), newChain)) {
            throw TaskErrors.invalidParent();
        }
        // 들어갈 수 있는 높이보다 한 단계만 더 내려가 본다 — 그보다 높으면 어차피 422(WBS-04 리뷰 R3: 큰 하위 트리를 끝까지 걷지 않는다)
        int fittingHeight = Math.max(-1, TaskHierarchy.DEEPEST - newChain.size());
        if (!TaskHierarchy.fitsDepth(newChain, subtreeHeight(projectId, moving.id(), fittingHeight + 1))) {
            throw TaskErrors.invalidParent();
        }
        return newChain;
    }

    /**
     * 자리 규칙 — 보관된 새 부모 409 {@code PARENT_ARCHIVED} → 자식 200(보관 포함) 422 → 자손 1,999 422({@code LIMIT_EXCEEDED} — 하위
     * 트리가 다른 뿌리의 트리로 들어갈 때만, 같은 뿌리 안·최상위로는 보지 않는다 — D-128) → 새 조상–하위 트리 의존성 422
     * {@code INVALID_PARENT_TASK}(D-131). 최상위로 옮기면 볼 것이 없다(다른 뿌리에 자손을 더하지 않고, 새 조상이 없다).
     */
    private void requireRoomForParentChange(UUID projectId, Task moving, UUID newParentId, List<UUID> newChain) {
        if (newParentId == null) {
            return;
        }
        Task newParent = tasks.findById(newParentId).orElseThrow(TaskErrors::invalidParent);
        if (newParent.archived()) {
            throw TaskErrors.parentArchived();
        }
        if (!TaskHierarchy.canAddChild(tasks.countChildren(projectId, newParentId))) {
            throw TaskErrors.subtaskLimitExceeded();
        }
        List<UUID> currentChain = hierarchy.ancestorIds(projectId, moving.parentTaskId());
        // 들어오는 보관되지 않은 행은 보관되지 않은 자식만 따라 센다(보관된 Task 아래는 모두 보관됐다 — WBS-04 리뷰 R3)
        if (TaskHierarchy.entersAnotherRoot(moving.id(), currentChain, newChain)
                && !TaskHierarchy.fitsDescendantLimit(activeDescendantCount(projectId, newChain.getFirst()),
                        activeDescendantCount(projectId, moving.id()) + 1)) {
            throw TaskErrors.descendantLimitExceeded();
        }
        Set<UUID> newAncestors = TaskHierarchy.newAncestors(currentChain, newChain);
        if (newAncestors.isEmpty()) {
            return;
        }
        List<DependencyGraph.Edge> edges = dependencies.edgesTouching(projectId, newAncestors);
        Set<UUID> others = new HashSet<>();
        for (DependencyGraph.Edge edge : edges) {
            others.add(edge.predecessorId());
            others.add(edge.successorId());
        }
        others.removeAll(newAncestors);
        Set<UUID> inSubtree = withinSubtree(projectId, moving.id(), others);
        for (DependencyGraph.Edge edge : edges) {
            if (TaskHierarchy.linksNewAncestorToSubtree(edge.predecessorId(), edge.successorId(), newAncestors,
                    inSubtree)) {
                throw TaskErrors.invalidParent(); // 이동하면 조상–자손이 되는 의존성(D-131)
            }
        }
    }

    /**
     * 옮기는 Task 아래 단계 수(보관된 자손 포함 — 복원하면 돌아오는 행이라 5단계 안에 있어야 한다). 단계마다 한 문장
     * ({@code findChildNodes}), {@code cap} 단계까지만 내려간다 — 더 높으면 {@code cap} 을 돌려준다(호출자는 그 값으로 깊이 422 를 낸다).
     */
    private int subtreeHeight(UUID projectId, UUID rootId, int cap) {
        int height = 0;
        List<UUID> level = List.of(rootId);
        while (height < cap) {
            requireCascadeDepth(height, rootId);
            List<UUID> children = tasks.findChildNodes(projectId, level).stream().map(NodeRow::id).toList();
            if (children.isEmpty()) {
                break;
            }
            height++;
            level = children;
        }
        return height;
    }

    /**
     * {@code candidates} 가운데 {@code rootId} 의 하위 트리(자기 포함)에 든 Task — 후보들의 부모 사슬을 한꺼번에 단계마다 한 문장으로
     * 올라가며({@code parentIds}) {@code rootId} 에 닿는지 본다. 깊이 5 라 많아야 4 단계다. 의존성 규칙이 하위 트리 전체의 ID 를 모으지
     * 않게 한다(WBS-04 리뷰 R3 — 간선 끝점만 본다).
     */
    private Set<UUID> withinSubtree(UUID projectId, UUID rootId, Set<UUID> candidates) {
        Set<UUID> inside = new HashSet<>();
        Map<UUID, UUID> cursor = new HashMap<>(); // 후보 → 지금 올라와 있는 조상
        for (UUID candidate : candidates) {
            if (candidate.equals(rootId)) {
                inside.add(candidate);
            } else {
                cursor.put(candidate, candidate);
            }
        }
        for (int step = 0; !cursor.isEmpty(); step++) {
            requireCascadeDepth(step, rootId);
            Map<UUID, UUID> parents = tasks.parentIds(projectId, new HashSet<>(cursor.values()));
            Map<UUID, UUID> next = new HashMap<>();
            cursor.forEach((candidate, node) -> {
                UUID parent = parents.get(node);
                if (rootId.equals(parent)) {
                    inside.add(candidate);
                } else if (parent != null) {
                    next.put(candidate, parent);
                }
            });
            cursor = next;
        }
        return inside;
    }

    /**
     * 뿌리의 보관되지 않은 자손 수 — 보관되지 않은 자식을 단계마다 한 문장으로 따라 내려가며 센다(D-128 — 보관되지 않은 Task 의 조상은
     * 모두 보관되지 않았으므로 보관된 행 아래로는 내려가지 않는다). 자손 1,999 판정 전용(호출자가 뿌리 행을 잠갔거나 배타 잠금 아래).
     */
    private int activeDescendantCount(UUID projectId, UUID rootId) {
        int count = 0;
        List<UUID> level = List.of(rootId);
        for (int depth = 0; !level.isEmpty(); depth++) {
            requireCascadeDepth(depth, rootId);
            List<UUID> children = tasks.findChildNodes(projectId, level).stream().filter(child -> !child.archived())
                    .map(NodeRow::id).toList();
            count += children.size();
            level = children;
        }
        return count;
    }

    /** 담당자 = 명시적 MANAGER·MEMBER 구성원(D-020) — 비구성원·VIEWER·암묵적 MANAGER 는 구분 없이 422. */
    private void requireAssignable(UUID projectId, UUID assigneeId) {
        if (!projectAccess.isAssignable(projectId, assigneeId)) {
            throw TaskErrors.assigneeNotAllowed();
        }
    }

    /** 참여자 = 명시적 구성원(역할 무관 — D-020). 참여는 권한을 주지 않는다. */
    private void requireParticipants(UUID projectId, List<UUID> participantIds) {
        if (participantIds.isEmpty()) {
            return;
        }
        Set<UUID> requested = new LinkedHashSet<>(participantIds);
        if (!projectAccess.explicitMemberIds(projectId, requested).containsAll(requested)) {
            throw TaskErrors.participantNotAllowed();
        }
    }

    private Long maxPosition(UUID projectId, UUID statusId) {
        OptionalLong max = tasks.maxPosition(projectId, statusId);
        return max.isPresent() ? max.getAsLong() : null;
    }

    private Long maxWbsPosition(UUID projectId, UUID parentTaskId) {
        OptionalLong max = tasks.maxWbsPosition(projectId, parentTaskId);
        return max.isPresent() ? max.getAsLong() : null;
    }

    /**
     * 복원 한 번의 상태 정보 — 함께 복원될 Task 들의 상태(미리 읽음)와, 필요할 때만 잠그는 기본 상태. 미리 읽지 못한 상태가 나오면
     * (정상 경로에서는 없다 — 보관된 Task 는 바뀌지 않는다) 그때 읽는다.
     */
    private final class RestoreContext {

        private final UUID projectId;
        private final Map<UUID, StatusSnapshot> statuses;
        private StatusRef fallback;

        RestoreContext(UUID projectId, Map<UUID, StatusSnapshot> statuses) {
            this.projectId = projectId;
            this.statuses = new HashMap<>(statuses);
        }

        StatusSnapshot status(UUID statusId) {
            if (!statuses.containsKey(statusId)) {
                statuses.putAll(tasks.statuses(projectId, List.of(statusId)));
            }
            return statuses.get(statusId);
        }

        /** 상태가 보관됐는가(없는 상태도 옮길 대상으로 본다 — FK 가 있어 정상 경로에서는 없다). */
        boolean isArchivedStatus(UUID statusId) {
            StatusSnapshot status = status(statusId);
            return status == null || status.archived();
        }

        /** 프로젝트 기본 상태 — 처음 부를 때 상태 행을 공유 잠금으로 읽는다. */
        StatusRef fallback() {
            if (fallback == null) {
                fallback = workflow.defaultStatus(projectId);
            }
            return fallback;
        }
    }

    /** 하나를 복원 — 상태가 보관돼 있으면 기본 상태(열 끝)로 옮긴다(D-046). 위치는 그대로다(스키마 명세 §4). */
    private void restoreOne(Task task, UUID actorId, TaskActivityCause cause, RestoreContext context, Instant now) {
        Task restored = task.restore();
        boolean moved = context.isArchivedStatus(task.statusId());
        StatusRef fallback = moved ? context.fallback() : null;
        if (moved) {
            restored = restored.movedTo(fallback.id(), fallback.category(),
                    TaskPolicies.nextPosition(maxPosition(task.projectId(), fallback.id())), now);
        }
        if (!tasks.update(restored, task.version(), now)) {
            throw new IllegalStateException("잠근 Task 의 version 이 바뀌었다: " + task.id());
        }
        activities.restored(restored, actorId, cause, now);
        if (moved) {
            activities.updated(restored, TaskActivityField.STATUS, statusValue(context.status(task.statusId())),
                    TaskActivityRecorder.status(fallback.id(), fallback.category(), fallback.nameKo(), fallback.nameEn()),
                    actorId, TaskActivityCause.STATUS_ARCHIVED, now);
        }
    }

    /**
     * 보관 연쇄 — 보관한 {@code rootId} 아래로 단계마다: 보관되지 않은 자식을 잠그지 않고 찾아 한 문장으로 잠그고
     * ({@link TaskHierarchyLocks#lockChildLevel}), 묶음 UPDATE 한 문장({@code archived_via_parent=1}, 행마다 {@code version} +1)과 묶음
     * 활동 INSERT 한 문장({@code ARCHIVED}/{@code PARENT_ARCHIVED}). 다음 단계는 이 단계에서 보관한 행의 자식이다. 어느 단계든 실패하면
     * 예외가 트랜잭션 전체를 되돌린다(NFR-024).
     */
    private void cascadeArchive(UUID projectId, UUID rootId, UUID actorId, Instant now) {
        List<UUID> level = List.of(rootId);
        for (int depth = 0; !level.isEmpty(); depth++) {
            requireCascadeDepth(depth, rootId);
            List<Task> children = hierarchy.lockChildLevel(projectId, level, ChildScope.ACTIVE);
            if (children.isEmpty()) {
                return;
            }
            List<UUID> ids = children.stream().map(Task::id).toList();
            int updated = tasks.archiveViaParent(projectId, ids, actorId, now);
            if (updated != ids.size()) {
                throw new IllegalStateException("잠근 하위 Task 의 보관이 %d/%d 행만 바뀌었다".formatted(updated, ids.size()));
            }
            TaskActivityRecorder.Batch batch = activities.batch();
            children.forEach(child -> batch.archived(child, actorId, TaskActivityCause.PARENT_ARCHIVED, now));
            batch.insert();
            level = ids;
        }
    }

    /**
     * 복원 연쇄 — 복원한 {@code rootId} 아래로 단계마다: 부모 경유로 보관된 자식을 잠그지 않고 찾아 한 문장으로 잠그고, 묶음 UPDATE 한
     * 문장(상태가 보관된 행은 같은 문장에서 기본 상태 열 끝으로 — D-046)과 묶음 활동 INSERT 한 문장({@code RESTORED}/
     * {@code PARENT_RESTORED}, 옮긴 행은 이어서 {@code UPDATED}/{@code STATUS}·{@code STATUS_ARCHIVED}). 다음 단계는 이 단계에서 복원한
     * 행의 자식이다 — 스스로 보관된 자식은 고르지 않으므로 그 하위 트리에서 멈춘다(D-128).
     *
     * @return 복원된 단계(0 = {@code rootId}, 다음은 그 단계에서 복원된 자식들) — 하위 트리 집계({@link TaskRollups})가 아래에서 위로 쓴다
     */
    private List<List<UUID>> cascadeRestore(UUID projectId, UUID rootId, UUID actorId, RestoreContext context,
            Instant now) {
        List<List<UUID>> levels = new ArrayList<>();
        List<UUID> level = List.of(rootId);
        for (int depth = 0; !level.isEmpty(); depth++) {
            requireCascadeDepth(depth, rootId);
            levels.add(level);
            List<Task> children = hierarchy.lockChildLevel(projectId, level, ChildScope.ARCHIVED_VIA_PARENT);
            if (children.isEmpty()) {
                return levels;
            }
            Map<UUID, Long> fallbackPositions = new LinkedHashMap<>();
            StatusRef fallback = null;
            Long columnMax = null;
            for (Task child : children) {
                if (context.isArchivedStatus(child.statusId())) {
                    if (fallback == null) {
                        fallback = context.fallback();
                        columnMax = maxPosition(projectId, fallback.id());
                    }
                    columnMax = TaskPolicies.nextPosition(columnMax);
                    fallbackPositions.put(child.id(), columnMax);
                }
            }
            List<UUID> ids = children.stream().map(Task::id).toList();
            StatusTarget target = fallback == null ? null : new StatusTarget(fallback.id(), fallback.category());
            int updated = tasks.restoreViaParent(projectId, ids, target, fallbackPositions, now);
            if (updated != ids.size()) {
                throw new IllegalStateException("잠근 하위 Task 의 복원이 %d/%d 행만 바뀌었다".formatted(updated, ids.size()));
            }
            TaskActivityRecorder.Batch batch = activities.batch();
            for (Task child : children) {
                Task restored = child.restore();
                batch.restored(restored, actorId, TaskActivityCause.PARENT_RESTORED, now);
                if (fallbackPositions.containsKey(child.id())) {
                    batch.updated(restored, TaskActivityField.STATUS, statusValue(context.status(child.statusId())),
                            TaskActivityRecorder.status(fallback.id(), fallback.category(), fallback.nameKo(),
                                    fallback.nameEn()),
                            actorId, TaskActivityCause.STATUS_ARCHIVED, now);
                }
            }
            batch.insert();
            level = ids;
        }
        return levels;
    }

    /** 연쇄 단계 수의 방어 상한 — 트리는 5단계(D-128)라 정상 경로에서는 닿지 않는다(닿으면 부모 사슬의 순환 — 데이터가 깨졌다). */
    private static void requireCascadeDepth(int depth, UUID rootId) {
        if (depth > TaskHierarchyLocks.MAX_CHAIN_STEPS) {
            throw new IllegalStateException("하위 트리 연쇄가 너무 깊다(순환?): " + rootId);
        }
    }

    /**
     * 바뀐 항목마다 {@code UPDATED} — {@code TaskActivityField} 의 나열 순서로. 담당자가 바뀌었으면 그 {@code ASSIGNEE} 행을 남긴 직후
     * {@link TaskAssigneeChanged} 를 발행한다(해제 포함 — 리스너가 새 담당자 없음을 거른다). 뒤 항목의 이력 쓰기가 실패하면 알림도 함께
     * 롤백된다(같은 트랜잭션 — D-026). {@code after} 의 {@code version} 은 UPDATE 전 값이라 바뀐 뒤 값은 {@code before.version() + 1}.
     */
    private void recordUpdates(Task before, Task after, List<ValueChange> fieldChanges, UUID actorId, Instant now) {
        TaskActivityCause cause = TaskActivityCause.USER;
        if (!before.title().equals(after.title())) {
            activities.updated(after, TaskActivityField.TITLE, before.title(), after.title(), actorId, cause, now);
        }
        if (!Objects.equals(before.description(), after.description())) {
            activities.updated(after, TaskActivityField.DESCRIPTION, null, null, actorId, cause, now);
        }
        if (!before.statusId().equals(after.statusId())) {
            Map<UUID, StatusSnapshot> statuses = tasks.statuses(after.projectId(),
                    List.of(before.statusId(), after.statusId()));
            activities.updated(after, TaskActivityField.STATUS, statusValue(statuses.get(before.statusId())),
                    statusValue(statuses.get(after.statusId())), actorId, cause, now);
        }
        if (!Objects.equals(before.assigneeId(), after.assigneeId())) {
            Map<UUID, String> names = tasks.displayNames(nonNull(before.assigneeId(), after.assigneeId()));
            UUID activityId = activities.updated(after, TaskActivityField.ASSIGNEE,
                    TaskActivityRecorder.user(before.assigneeId(), names.get(before.assigneeId())),
                    TaskActivityRecorder.user(after.assigneeId(), names.get(after.assigneeId())), actorId, cause, now);
            events.publishEvent(new TaskAssigneeChanged(after.id(), after.projectId(), before.assigneeId(),
                    after.assigneeId(), actorId, before.version() + 1, activityId));
        }
        if (before.priority() != after.priority()) {
            activities.updated(after, TaskActivityField.PRIORITY, TaskActivityRecorder.priority(before.priority()),
                    TaskActivityRecorder.priority(after.priority()), actorId, cause, now);
        }
        if (!Objects.equals(before.startDate(), after.startDate())) {
            activities.updated(after, TaskActivityField.START_DATE, TaskActivityRecorder.date(before.startDate()),
                    TaskActivityRecorder.date(after.startDate()), actorId, cause, now);
        }
        if (!Objects.equals(before.dueDate(), after.dueDate())) {
            activities.updated(after, TaskActivityField.DUE_DATE, TaskActivityRecorder.date(before.dueDate()),
                    TaskActivityRecorder.date(after.dueDate()), actorId, cause, now);
        }
        if (!Objects.equals(before.parentTaskId(), after.parentTaskId())) {
            Map<UUID, String> titles = tasks.titles(after.projectId(),
                    nonNull(before.parentTaskId(), after.parentTaskId()));
            activities.updated(after, TaskActivityField.PARENT_TASK,
                    TaskActivityRecorder.parent(before.parentTaskId(), titles.get(before.parentTaskId())),
                    TaskActivityRecorder.parent(after.parentTaskId(), titles.get(after.parentTaskId())), actorId, cause,
                    now);
        }
        for (ValueChange fieldChange : fieldChanges) {
            activities.customFieldUpdated(after, fieldChange.fieldId(), fieldChange.oldSnapshot(),
                    fieldChange.newSnapshot(), actorId, cause, now);
        }
    }

    private static Object statusValue(StatusSnapshot status) {
        return status == null ? null
                : TaskActivityRecorder.status(status.id(), status.category(), status.nameKo(), status.nameEn());
    }

    private static Set<UUID> nonNull(UUID first, UUID second) {
        Set<UUID> ids = new HashSet<>();
        if (first != null) {
            ids.add(first);
        }
        if (second != null) {
            ids.add(second);
        }
        return ids;
    }

    private static AuditEntry taskAudit(AuditEventType type, UUID actorId, ProjectAccess project, UUID taskId) {
        return AuditEntry.of(type, actorId)
                .inWorkspace(project.workspaceId())
                .inProject(project.projectId())
                .target(AuditTargetType.TASK, taskId);
    }

    /** 잠금을 쥔 뒤의 버전 조건 UPDATE 가 0행 — 정상 경로에서는 오지 않는다(방어). 최신 version 으로 409 또는 404. */
    private RuntimeException conflictAfterLock(UUID taskId) {
        return tasks.findById(taskId).<RuntimeException>map(latest -> TaskErrors.versionConflict(latest.version()))
                .orElseGet(TaskErrors::notFound);
    }
}
