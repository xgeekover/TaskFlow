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
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.domain.Texts;
import com.taskflow.task.application.TaskViews.TaskDetailView;
import com.taskflow.task.application.TaskViews.UserRef;
import com.taskflow.task.application.event.TaskAssigneeChanged;
import com.taskflow.task.application.port.TaskRepository;
import com.taskflow.task.application.port.TaskRepository.ChildRow;
import com.taskflow.task.application.port.TaskRepository.ChildScope;
import com.taskflow.task.application.port.TaskRepository.StatusSnapshot;
import com.taskflow.task.application.port.TaskRepository.StatusTarget;
import com.taskflow.task.domain.Priority;
import com.taskflow.task.domain.Task;
import com.taskflow.task.domain.TaskActivityCause;
import com.taskflow.task.domain.TaskActivityField;
import com.taskflow.task.domain.TaskPolicies;
import com.taskflow.workflow.application.TransitionPolicy;
import com.taskflow.workflow.application.WorkflowQueryService;
import com.taskflow.workflow.application.WorkflowViews.StatusRef;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 * 상태 변경) 전환 규칙 422 {@code TRANSITION_NOT_ALLOWED} → 부모 422/409/422 → 담당자 422 → 참여자 422 → 일정 422 → 사용자 정의 필드
 * 422. 보관·복원은 멱등이라 이미 그 상태면 {@code version} 을 보지 않고 200 이다.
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
 *   <li>부모 변경: 자기 행과 새 부모 행을 (깊이, {@code id}) 오름차순({@link TaskHierarchyLocks#lockByDepth} — 깊이가 같으면
 *       <b>한 문장으로 {@code id} 오름차순</b>, 하위 Task 를 최상위 새 부모 아래로 옮기면 새 부모 → 자기, D-133). "새 부모 → 자기"
 *       순서를 깊이와 상관없이 쓰면 서로를 (또는 셋 이상이 고리처럼) 새 부모로 지정하는 최상위 Task 요청끼리 반대 순서가 되어
 *       교착(MariaDB 1213 → 500)이 났고(P3-S-01), 깊이와 상관없이 {@code id} 순 한 문장이면 마일스톤 연결(깊이 단계별)과 엇갈렸다(WBS-03
 *       리뷰 R1). 이전 부모도, 같은 프로젝트의 다른 Task 도 잠그지 않는다 — 하위가 빠지는 것은 이전 부모의 어떤 판정(하위 200·보관
 *       연쇄)도 깨지 않고, 이전 부모를 기다리면 그 부모의 보관 연쇄(부모 → 하위 = 자기)와 서로를 기다린다(두 행만 잠그는 이유). 새 부모는
 *       잠그기 전에도 한 번 판정한다 — "자기의 하위를 부모로" 같은 잘못된 요청이 자기(=그 하위의 부모)의 보관 연쇄(부모 → 하위)와 반대
 *       순서로 기다리지 않고 잠금 없이 끝나게.</li>
 *   <li>생성: 새 부모 행 하나 — 그 프로젝트의 Task 인지는 잠그기 전에 잠그지 않는 읽기로 본다(요청의 ID 를 그대로 잠그면 다른
 *       워크스페이스 Task 의 행 잠금을 기다린다 — D-069 P5-S-02 와 같은 오라클). 필드 수정·참여자 교체·보관(연쇄 전): 자기 행 하나.</li>
 * </ul>
 * 결정(보관 여부·{@code version}·부모 판정)은 Task 행을 잠근 <b>뒤</b> 다시 한다 — READ COMMITTED 라 잠금 뒤 읽기가 최신 커밋을
 * 본다(D-042). 잠그기 전의 같은 판정은 흔한 경우(오래된 {@code version}·잘못된 부모)를 잠금보다 먼저 4xx 로 돌려주려는 사전 판정이다.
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
    private final TaskHierarchyLocks hierarchy;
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

    TaskService(TaskRepository tasks, TaskHierarchyLocks hierarchy, TaskActivityRecorder activities,
            TaskViewAssembler assembler, ProjectAccessService projectAccess, WorkflowQueryService workflow,
            TransitionPolicy transitions, CustomFieldValueService customFields, AuditLogService audit,
            ApplicationEventPublisher events, IdGenerator idGenerator, Clock clock, RateLimiter rateLimiter) {
        this.tasks = tasks;
        this.hierarchy = hierarchy;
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
     * {@code PROJECT_ARCHIVED} → 상태 422 {@code INVALID_STATUS}(생략하면 기본 상태) → 부모(잠금) 422 {@code INVALID_PARENT_TASK} →
     * 409 {@code PARENT_ARCHIVED} → 422 {@code LIMIT_EXCEEDED}(하위 200, 보관 포함) → 담당자 422 → 참여자 422 → 일정 422 → INSERT(형제 맨 뒤
     * {@code wbs_position} — D-130)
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
        if (draft.parentTaskId() != null) {
            // 소속은 잠그기 전에 잠그지 않는 읽기로 — 요청의 ID 를 그대로 잠그면 기본 키로 읽어 잠근 뒤 프로젝트로 거르므로 다른
            // 워크스페이스 Task 의 행 잠금을 기다린다(D-069 P5-S-02 와 같은 오라클). Task 는 프로젝트를 옮기지 않아 이 판정이 최종이다.
            if (!tasks.idsInProject(projectId, List.of(draft.parentTaskId())).contains(draft.parentTaskId())) {
                throw TaskErrors.invalidParent();
            }
            requireValidParent(projectId, tasks.lockById(projectId, draft.parentTaskId()).orElse(null));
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
        return assembler.detail(actorId, task.id());
    }

    // ── 수정 ─────────────────────────────────────────────────────────────────────

    /**
     * 부분 수정 — MEMBER 이상, {@code version} 필수. 판정 순서는 클래스 설명과 같다. {@code statusId} 변경은 활성 상태여야 하고 전환 규칙을
     * 따른다({@code enforceTransitions=true} 면 등록된 전환만 — 422 {@code TRANSITION_NOT_ALLOWED}, D-015) — 출발 상태는 요청의
     * {@code version} 과 같은 판의 상태다(잠근 뒤 {@code version} 을 다시 보므로 그 사이 바뀌었으면 409). 카테고리 사본·
     * {@code completedAt}·열 안 위치를 함께 바꾼다. {@code parentTaskId} 는 생성과 같은 규칙 +
     * 자기 자신·하위를 가진 Task 는 부모를 가질 수 없다(422 {@code INVALID_PARENT_TASK}). 일정은 변경 후 값으로 판정한다. 바뀐 항목마다
     * 활동 이력 {@code UPDATED}(설명은 값 없이 — D-044).
     */
    @Transactional
    public TaskDetailView update(UUID actorId, UUID taskId, TaskChange change) {
        UUID projectId = locate(actorId, taskId);
        projectAccess.requireWritable(actorId, projectId, ProjectRole.MEMBER);
        Task snapshot = tasks.findById(taskId).orElseThrow(TaskErrors::notFound);
        requireWritableTask(snapshot, change.version());

        StatusRef newStatus = change.statusId() == null || change.statusId().equals(snapshot.statusId()) ? null
                : workflow.requireActiveStatus(projectId, change.statusId());
        if (newStatus != null) {
            transitions.assertAllowed(projectId, snapshot.statusId(), newStatus.id()); // 생성·상태 보관 이동에는 적용하지 않는다
        }
        boolean parentChanges = change.parentSent() && !Objects.equals(change.parentTaskId(), snapshot.parentTaskId());
        UUID newParentId = parentChanges ? change.parentTaskId() : null;
        if (newParentId != null) {
            if (newParentId.equals(taskId)) {
                throw TaskErrors.invalidParent(); // 자기 자신 — 요청만으로 판정되지만 422(승인된 예외 E-3)
            }
            requireValidParent(projectId, tasks.findById(newParentId).orElse(null)); // 사전 판정 — 잠그지 않는다
        }
        Map<UUID, Task> locked = lockSelfAndNewParent(projectId, taskId, newParentId);
        Task current = locked.get(taskId);
        if (current == null) {
            throw TaskErrors.notFound();
        }
        requireWritableTask(current, change.version());
        if (newParentId != null) {
            requireValidParent(projectId, locked.get(newParentId));
            if (tasks.countChildren(projectId, taskId) > 0) {
                throw TaskErrors.invalidParent(); // 하위를 가진 Task 는 하위가 될 수 없다(깊이 1 — D-017)
            }
        }
        boolean assigneeChanges = change.assigneeSent() && !Objects.equals(change.assigneeId(), current.assigneeId());
        if (assigneeChanges && change.assigneeId() != null) {
            requireAssignable(projectId, change.assigneeId());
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
            return assembler.detail(actorId, taskId); // 같은 값 — version·updatedAt 유지, 활동 이력 없음(D-055)
        }
        if (!tasks.update(next, current.version(), now)) {
            throw conflictAfterLock(taskId);
        }
        recordUpdates(current, next, fieldChanges, actorId, now);
        return assembler.detail(actorId, taskId);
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
     * 이미 걸렀다. 의존성과 어긋나는 일정은 막지 않는다(D-022 — 경고는 타임라인·의존성 목록에). 활동 이력 {@code UPDATED}/
     * {@code START_DATE}·{@code DUE_DATE}, 같은 값이면 변경 없이 200.
     */
    @Transactional
    public TaskDetailView changeSchedule(UUID actorId, UUID taskId, long version, LocalDate startDate,
            LocalDate dueDate) {
        return update(actorId, taskId, TaskChange.schedule(version, startDate, dueDate));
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
        hierarchy.lockAncestors(projectId, taskId);
        Task current = tasks.lockById(projectId, taskId).orElseThrow(TaskErrors::notFound);
        if (current.archived()) {
            return assembler.detail(actorId, taskId);
        }
        requireVersion(current, version);
        Instant now = clock.instant();
        Task archived = current.archive(actorId, now, false);
        if (!tasks.update(archived, current.version(), now)) {
            throw conflictAfterLock(taskId);
        }
        activities.archived(archived, actorId, TaskActivityCause.USER, now);
        cascadeArchive(projectId, taskId, actorId, now);
        audit.record(taskAudit(AuditEventType.TASK_ARCHIVED, actorId, project, taskId), origin);
        return assembler.detail(actorId, taskId);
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
            return assembler.detail(actorId, taskId);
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
            return assembler.detail(actorId, taskId); // 그 사이 다른 요청이 복원했다
        }
        requireVersion(current, version);
        Instant now = clock.instant();
        restoreOne(current, actorId, TaskActivityCause.USER, context, now);
        cascadeRestore(projectId, taskId, actorId, context, now);
        audit.record(taskAudit(AuditEventType.TASK_RESTORED, actorId, project, taskId), origin);
        return assembler.detail(actorId, taskId);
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
            return assembler.detail(actorId, taskId);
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
        return assembler.detail(actorId, taskId);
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
     * 새 부모 판정: 없음·같은 프로젝트에 없음(다른 프로젝트·없는 ID 를 구분하지 않는다)·하위 Task 면 422 {@code INVALID_PARENT_TASK}
     * (D-017) → 보관됨 409 {@code PARENT_ARCHIVED}(D-018) → 하위 Task 200개(보관 포함 — D-049) 422 {@code LIMIT_EXCEEDED}. 결정은
     * 부모 행을 {@code FOR UPDATE} 로 잠근 뒤의 값으로 한다(하위 200 상한·부모 보관과의 경쟁 — ADR-011 §3.4). 부모 변경은 잠그기 전
     * 값으로 한 번 더 앞서 판정한다(사전 판정 — 클래스 설명 "잠금").
     *
     * @param parent 판정할 부모 행 — 없으면 null
     */
    private void requireValidParent(UUID projectId, Task parent) {
        if (parent == null || !parent.projectId().equals(projectId) || parent.isSubtask()) {
            throw TaskErrors.invalidParent();
        }
        if (parent.archived()) {
            throw TaskErrors.parentArchived();
        }
        if (tasks.countChildren(projectId, parent.id()) >= TaskPolicies.MAX_SUBTASKS_PER_PARENT) {
            throw TaskErrors.subtaskLimitExceeded();
        }
    }

    /**
     * 수정할 Task 행과 새 부모 행(있으면)을 (깊이, {@code id}) 오름차순으로 {@code FOR UPDATE} 하고 {@code id} 로 찾게 돌려준다(클래스
     * 설명 "잠금" — P3-S-01·D-133). 부모가 바뀌지 않으면 자기 행 하나({@code lockById}). 부모가 바뀌면
     * {@link TaskHierarchyLocks#lockByDepth} — 깊이가 같은 두 행(최상위끼리)은 <b>한 문장으로</b> {@code id} 오름차순이라 두 요청이 서로를,
     * 또는 셋 이상이 고리처럼 서로를 새 부모로 지정해도 모두 같은 순서로 기다려 교착이 없다(P3-S-01 그대로). 하위 Task 를 최상위 새 부모
     * 아래로 옮기면 새 부모(깊이 0)를 먼저, 자기(깊이 1)를 다음 문장에서 잠근다 — 마일스톤 연결({@code TaskMilestoneLinks.lockForLinking})·
     * 보관 연쇄(조상 → 자손)와 같은 전체 순서. 두 행을 한 {@code IN} 목록으로 잠그면 자기 {@code id} 가 새 부모보다 작을 때 자기를 먼저
     * 쥐고 새 부모를 기다려, 새 부모를 먼저 쥐고 자기를 기다리는 연결 {새 부모, 자기} 와 교착했다(1213 → 500 — WBS-03 cycle 1 리뷰 R1).
     * WBS-04 는 부모 변경을 {@code projects} 행 {@code FOR UPDATE} 아래로 옮긴다(D-133 ⓐ). 행이 없으면(다른 프로젝트 포함) 빠진다.
     */
    private Map<UUID, Task> lockSelfAndNewParent(UUID projectId, UUID taskId, UUID newParentId) {
        List<Task> rows = newParentId == null ? tasks.lockById(projectId, taskId).stream().toList()
                : hierarchy.lockByDepth(projectId, List.of(taskId, newParentId));
        Map<UUID, Task> locked = new HashMap<>();
        rows.forEach(row -> locked.put(row.id(), row));
        return locked;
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
     */
    private void cascadeRestore(UUID projectId, UUID rootId, UUID actorId, RestoreContext context, Instant now) {
        List<UUID> level = List.of(rootId);
        for (int depth = 0; !level.isEmpty(); depth++) {
            requireCascadeDepth(depth, rootId);
            List<Task> children = hierarchy.lockChildLevel(projectId, level, ChildScope.ARCHIVED_VIA_PARENT);
            if (children.isEmpty()) {
                return;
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
