package com.taskflow.task.presentation.rest;

import com.taskflow.customfield.application.CustomFieldValueService.ValueInput;
import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.shared.presentation.rest.EnumListParameters;
import com.taskflow.shared.presentation.rest.PageResponse;
import com.taskflow.shared.presentation.rest.SortParameters;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.shared.presentation.web.RequestOrigins;
import com.taskflow.task.application.TaskQueryService;
import com.taskflow.task.application.TaskService;
import com.taskflow.task.application.TaskService.NewTask;
import com.taskflow.task.application.TaskService.TaskChange;
import com.taskflow.task.application.TaskViews.TaskFilter;
import com.taskflow.task.application.TaskViews.TaskPageQuery;
import com.taskflow.task.application.TaskViews.TaskSort;
import com.taskflow.task.application.TaskViews.TaskSortField;
import com.taskflow.task.domain.Priority;
import com.taskflow.task.presentation.rest.TaskRequests.ChangeTaskScheduleRequest;
import com.taskflow.task.presentation.rest.TaskRequests.ChangeTaskStatusRequest;
import com.taskflow.task.presentation.rest.TaskRequests.CreateTaskRequest;
import com.taskflow.task.presentation.rest.TaskRequests.MoveTaskRequest;
import com.taskflow.task.presentation.rest.TaskRequests.ReplaceTaskParticipantsRequest;
import com.taskflow.task.presentation.rest.TaskRequests.UpdateTaskRequest;
import com.taskflow.task.presentation.rest.TaskRequests.VersionRequest;
import com.taskflow.task.presentation.rest.TaskResponses.TaskListItemResponse;
import com.taskflow.task.presentation.rest.TaskResponses.TaskResponse;
import com.taskflow.workflow.domain.StatusCategory;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.hibernate.validator.constraints.CodePointLength;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Task (계약 {@code listTasks}·{@code createTask}·{@code getTask}·{@code updateTask}·{@code changeTaskStatus}·
 * {@code changeTaskSchedule}·{@code moveTask}·{@code archiveTask}·{@code restoreTask}·{@code replaceTaskParticipants}). Task 삭제 오퍼레이션은 없다
 * (보관·복원만 — AC-053: {@code DELETE /tasks/{id}} 는 405). 보드·타임라인은 {@link TaskViewController}, 의존성은
 * {@link TaskDependencyController}.
 *
 * <p>핸들러 인자는 경로 → 쿼리 → 본문 순서로 둔다 — Spring 이 선언 순서대로 해석하므로 그것이 오류 판정 순서가 된다(README §2.2).
 */
@RestController
@RequestMapping("/api/v1")
public class TaskController {

    /** 계약 {@code TaskSort} 허용 필드와 항목 수 상한. */
    static final Set<String> SORT_FIELDS = Set.of("title", "priority", "status", "startDate", "dueDate", "createdAt",
            "updatedAt");
    static final int MAX_SORT_KEYS = 3;
    /** 계약 {@code TaskStatusIdQuery}·{@code TaskAssigneeIdQuery} — {@code maxItems: 50}, {@code uniqueItems}. */
    static final int MAX_ID_FILTERS = 50;
    /** 계약 {@code TaskStatusCategoryQuery} — {@code maxItems: 4}. */
    static final int MAX_CATEGORY_FILTERS = 4;
    /** 계약 {@code TaskPriorityQuery} — {@code maxItems: 5}. */
    static final int MAX_PRIORITY_FILTERS = 5;

    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final TaskService tasks;
    private final TaskQueryService queries;

    public TaskController(TaskService tasks, TaskQueryService queries) {
        this.tasks = tasks;
        this.queries = queries;
    }

    /**
     * 프로젝트의 Task 페이지 — 프로젝트를 읽을 수 있으면(VIEWER 포함). 필터끼리는 AND, 같은 필터 반복은 OR, {@code unassigned=true}
     * 는 담당자 필터에 "담당자 없음"을 더한다. 정렬 기본 {@code createdAt,desc}(마지막 키는 항상 {@code id}).
     */
    @GetMapping("/projects/{projectId}/tasks")
    PageResponse<TaskListItemResponse> listTasks(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID projectId,
            @RequestParam(defaultValue = "false") boolean archived,
            @RequestParam(defaultValue = "false") boolean unassigned,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueBefore,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueAfter,
            @RequestParam(required = false) UUID milestoneId,
            @RequestParam(name = "q", required = false) @CodePointLength(min = 1, max = 100) String search,
            @RequestParam(required = false) UUID rootTaskId,
            @RequestParam(defaultValue = "false") boolean leafOnly,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest request) {
        // 반복 파라미터는 @RequestParam 으로 받지 않는다 — Spring 이 값 하나를 쉼표로 쪼개고 빈 값을 null 요소로 만든다(D-055).
        List<UUID> statusIds = uuidList(request, "statusId", MAX_ID_FILTERS);
        List<StatusCategory> categories = EnumListParameters.read(request, "statusCategory", StatusCategory.class,
                MAX_CATEGORY_FILTERS);
        List<UUID> assigneeIds = uuidList(request, "assigneeId", MAX_ID_FILTERS);
        List<Priority> priorities = EnumListParameters.read(request, "priority", Priority.class, MAX_PRIORITY_FILTERS);
        List<String> sort = SortParameters.read(request, "sort", SORT_FIELDS, MAX_SORT_KEYS);
        TaskFilter filter = new TaskFilter(archived, new LinkedHashSet<>(statusIds),
                categories.isEmpty() ? Set.of() : EnumSet.copyOf(categories), new LinkedHashSet<>(assigneeIds),
                unassigned, priorities.isEmpty() ? Set.of() : EnumSet.copyOf(priorities), dueBefore, dueAfter,
                milestoneId, search, rootTaskId, leafOnly);
        TaskPageQuery query = new TaskPageQuery(projectId, filter, page, size, parseSort(sort));
        return PageResponse.of(queries.list(Actors.require(actor).userId(), query), TaskListItemResponse::from);
    }

    /** 생성 — MEMBER 이상. 개인 Todo 도 같은 경로(PERSONAL 워크스페이스의 프로젝트 — D-014). */
    @PostMapping("/projects/{projectId}/tasks")
    @ResponseStatus(HttpStatus.CREATED)
    TaskResponse createTask(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID projectId,
            @Valid @RequestBody CreateTaskRequest body) {
        List<ValueInput> values = CustomFieldValueInputs.toInputs(body.customFieldValues());
        NewTask draft = new NewTask(body.title(), body.description(), body.statusId(), body.assigneeId(),
                body.participantIds(), body.priority(), body.startDate(), body.dueDate(), body.parentTaskId(), values);
        return TaskResponse.from(tasks.create(Actors.require(actor).userId(), projectId, draft));
    }

    @GetMapping("/tasks/{taskId}")
    TaskResponse getTask(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID taskId) {
        return TaskResponse.from(queries.get(Actors.require(actor).userId(), taskId));
    }

    /** 부분 수정 — MEMBER 이상, {@code version} 필수. {@code version} 만 보내면 400(객체 전체 오류). */
    @PatchMapping("/tasks/{taskId}")
    TaskResponse updateTask(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID taskId,
            @Valid @RequestBody UpdateTaskRequest body) {
        if (!body.hasChanges()) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(),
                    List.of(new FieldViolation(null, FieldErrorCode.REQUIRED,
                            "At least one of title, description, statusId, assigneeId, priority, startDate, dueDate, "
                                    + "parentTaskId, customFieldValues is required.")));
        }
        List<ValueInput> values = body.customFieldValues() == null ? null
                : CustomFieldValueInputs.toInputs(body.customFieldValues());
        TaskChange change = new TaskChange(body.version(), body.title(), body.descriptionSent(), body.description(),
                body.statusId(), body.assigneeIdSent(), body.assigneeId(), body.priority(), body.startDateSent(),
                body.startDate(), body.dueDateSent(), body.dueDate(), body.parentTaskIdSent(), body.parentTaskId(),
                values);
        return TaskResponse.from(tasks.update(Actors.require(actor).userId(), taskId, change));
    }

    /** 보관 — MEMBER 이상, {@code version} 필수, 이미 보관이면 200(멱등). 보관되지 않은 하위 Task 를 함께 보관한다. */
    @PostMapping("/tasks/{taskId}/archive")
    TaskResponse archiveTask(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID taskId,
            @Valid @RequestBody VersionRequest body, HttpServletRequest request) {
        return TaskResponse.from(tasks.archive(Actors.require(actor).userId(), taskId, body.version(),
                RequestOrigins.of(request)));
    }

    /** 복원 — MEMBER 이상, {@code version} 필수, 보관되지 않았으면 200(멱등). 부모 경유로 보관된 하위 Task 를 함께 복원한다. */
    @PostMapping("/tasks/{taskId}/restore")
    TaskResponse restoreTask(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID taskId,
            @Valid @RequestBody VersionRequest body, HttpServletRequest request) {
        return TaskResponse.from(tasks.restore(Actors.require(actor).userId(), taskId, body.version(),
                RequestOrigins.of(request)));
    }

    /**
     * 이동(부모 바꾸기 + 순서 바꾸기 — D-131) — MEMBER 이상, 세 속성 모두 필수({@code parentTaskId}·{@code afterTaskId} 는 null 가능 —
     * 최상위·맨 앞). 같은 자리면 200·version 그대로.
     */
    @PostMapping("/tasks/{taskId}/move")
    TaskResponse moveTask(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID taskId,
            @Valid @RequestBody MoveTaskRequest body) {
        return TaskResponse.from(tasks.move(Actors.require(actor).userId(), taskId, body.version(), body.parentTaskId(),
                body.afterTaskId()));
    }

    /** 참여자 전체 교체(멱등) — MEMBER 이상, {@code version} 필수. */
    @PutMapping("/tasks/{taskId}/participants")
    TaskResponse replaceTaskParticipants(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID taskId,
            @Valid @RequestBody ReplaceTaskParticipantsRequest body) {
        return TaskResponse.from(tasks.replaceParticipants(Actors.require(actor).userId(), taskId, body.version(),
                body.participantIds()));
    }

    /**
     * 상태 변경(칸반 이동) — MEMBER 이상, {@code version} 필수. {@code updateTask} 의 {@code statusId} 변경과 같은 규칙(같은 코드 경로).
     */
    @PatchMapping("/tasks/{taskId}/status")
    TaskResponse changeTaskStatus(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID taskId,
            @Valid @RequestBody ChangeTaskStatusRequest body) {
        return TaskResponse.from(tasks.changeStatus(Actors.require(actor).userId(), taskId, body.version(),
                body.statusId()));
    }

    /** 일정 변경(간트 이동·크기 조절) — MEMBER 이상, {@code version} 필수, 두 날짜 모두 필수({@code null} = 비움). */
    @PatchMapping("/tasks/{taskId}/schedule")
    TaskResponse changeTaskSchedule(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID taskId,
            @Valid @RequestBody ChangeTaskScheduleRequest body) {
        return TaskResponse.from(tasks.changeSchedule(Actors.require(actor).userId(), taskId, body.version(),
                body.startDate(), body.dueDate()));
    }

    /**
     * 보드·타임라인의 필터(계약 {@code getBoard}·{@code getTimeline} 파라미터 — 리스트와 같은 이름·같은 검사·같은 의미): 반복
     * {@code assigneeId}(UUID, 최대 50, 중복 400)·{@code priority}(최대 5, 중복 400)는 원래 값으로 읽고, {@code unassigned}·
     * {@code milestoneId}·{@code q} 는 핸들러 인자로 받은 값이다(검사는 Spring 바인딩 — 리스트와 같다).
     */
    static TaskFilter viewFilter(HttpServletRequest request, boolean unassigned, UUID milestoneId, String search,
            UUID rootTaskId, boolean leafOnly) {
        List<UUID> assigneeIds = uuidList(request, "assigneeId", MAX_ID_FILTERS);
        List<Priority> priorities = EnumListParameters.read(request, "priority", Priority.class, MAX_PRIORITY_FILTERS);
        return TaskFilter.ofView(new LinkedHashSet<>(assigneeIds), unassigned,
                priorities.isEmpty() ? Set.of() : EnumSet.copyOf(priorities), milestoneId, search, rootTaskId,
                leafOnly);
    }

    /**
     * 트리의 필터(계약 {@code getTaskTree} — {@code listTasks} 와 같은 이름·같은 검사·같은 의미, {@code archived} 없음 — 보관되지 않은 Task):
     * 반복 {@code statusId}·{@code statusCategory}·{@code assigneeId}·{@code priority} 는 원래 값으로 읽고 나머지는 핸들러 인자다.
     */
    static TaskFilter treeFilter(HttpServletRequest request, boolean unassigned, LocalDate dueBefore,
            LocalDate dueAfter, UUID milestoneId, String search, UUID rootTaskId, boolean leafOnly) {
        List<UUID> statusIds = uuidList(request, "statusId", MAX_ID_FILTERS);
        List<StatusCategory> categories = EnumListParameters.read(request, "statusCategory", StatusCategory.class,
                MAX_CATEGORY_FILTERS);
        List<UUID> assigneeIds = uuidList(request, "assigneeId", MAX_ID_FILTERS);
        List<Priority> priorities = EnumListParameters.read(request, "priority", Priority.class, MAX_PRIORITY_FILTERS);
        return new TaskFilter(false, new LinkedHashSet<>(statusIds),
                categories.isEmpty() ? Set.of() : EnumSet.copyOf(categories), new LinkedHashSet<>(assigneeIds),
                unassigned, priorities.isEmpty() ? Set.of() : EnumSet.copyOf(priorities), dueBefore, dueAfter,
                milestoneId, search, rootTaskId, leafOnly);
    }

    /**
     * 반복 UUID 쿼리 파라미터(계약 {@code style: form, explode: true}, {@code format: uuid}, {@code uniqueItems}) — 원래 값을 그대로
     * 읽는다({@link EnumListParameters} 와 같은 이유). 형식 밖(빈 값 포함)은 {@code INVALID_FORMAT}, 항목 수 초과는 {@code TOO_LONG},
     * 같은 ID 반복은 {@code DUPLICATE} — 모두 400 {@code VALIDATION_FAILED}, {@code field} = 파라미터 이름.
     */
    static List<UUID> uuidList(HttpServletRequest request, String name, int maxItems) {
        String[] values = request.getParameterValues(name);
        List<UUID> ids = new ArrayList<>();
        if (values == null) {
            return ids;
        }
        List<FieldViolation> violations = new ArrayList<>();
        if (values.length > maxItems) {
            violations.add(new FieldViolation(name, FieldErrorCode.TOO_LONG, "At most " + maxItems + " values."));
        }
        Set<UUID> seen = new HashSet<>();
        for (String value : values) {
            if (value == null || !UUID_TEXT.matcher(value).matches()) {
                violations.add(new FieldViolation(name, FieldErrorCode.INVALID_FORMAT, "Value is not a UUID."));
                break;
            }
            UUID id = UUID.fromString(value);
            if (!seen.add(id)) {
                violations.add(new FieldViolation(name, FieldErrorCode.DUPLICATE, "Values must be unique."));
                break;
            }
            ids.add(id);
        }
        if (!violations.isEmpty()) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(), violations);
        }
        return ids;
    }

    /** 검증을 통과한 {@code field[,asc|desc]} 목록 → 정렬 키(방향 기본 asc). 같은 필드를 다시 적으면 앞의 것이 이긴다. */
    static List<TaskSort> parseSort(List<String> sort) {
        List<TaskSort> keys = new ArrayList<>();
        Set<TaskSortField> seen = EnumSet.noneOf(TaskSortField.class);
        for (String item : sort) {
            String[] parts = item.split(",", 2);
            TaskSortField field = switch (parts[0]) {
                case "title" -> TaskSortField.TITLE;
                case "priority" -> TaskSortField.PRIORITY;
                case "status" -> TaskSortField.STATUS;
                case "startDate" -> TaskSortField.START_DATE;
                case "dueDate" -> TaskSortField.DUE_DATE;
                case "createdAt" -> TaskSortField.CREATED_AT;
                case "updatedAt" -> TaskSortField.UPDATED_AT;
                default -> throw new IllegalArgumentException("검증을 통과한 정렬 필드여야 한다: " + parts[0]);
            };
            SortDirection direction = parts.length > 1 && parts[1].equals("desc") ? SortDirection.DESC : SortDirection.ASC;
            if (seen.add(field)) {
                keys.add(new TaskSort(field, direction));
            }
        }
        return keys;
    }
}
