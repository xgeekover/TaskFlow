package com.taskflow.dashboard.presentation.rest;

import com.taskflow.dashboard.application.DashboardQueryService;
import com.taskflow.dashboard.presentation.rest.DashboardResponses.DashboardOverviewResponse;
import com.taskflow.dashboard.presentation.rest.DashboardResponses.ProjectDashboardResponse;
import com.taskflow.dashboard.presentation.rest.DashboardResponses.TaskSummaryResponse;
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
import com.taskflow.task.application.TaskDashboardQueries.MyTaskQuery;
import com.taskflow.task.application.TaskDashboardQueries.OverdueQuery;
import com.taskflow.task.application.TaskViews.TaskSort;
import com.taskflow.task.application.TaskViews.TaskSortField;
import com.taskflow.workflow.domain.StatusCategory;
import jakarta.servlet.http.HttpServletRequest;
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
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 대시보드 (계약 {@code getDashboardOverview}·{@code listMyTasks}·{@code listOverdueTasks}·{@code getProjectDashboard}) — 읽기만.
 *
 * <p>핸들러 인자는 경로 → 쿼리 순서로 둔다 — Spring 이 선언 순서대로 해석하므로 그것이 오류 판정 순서가 된다(README §2.2: 쿼리 형식
 * 400 이 범위 파라미터의 접근 판정 404 보다 먼저). 반복 파라미터({@code statusCategory}·{@code assigneeId}·{@code sort})는
 * {@code @RequestParam} 으로 받지 않는다 — Spring 이 값 하나를 쉼표로 쪼개고 빈 값을 null 요소로 만든다(D-055). Task 리스트와 같은
 * 검사·같은 오류다({@code TaskController}).
 */
@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {

    /** 계약 {@code MyTaskSort} 허용 필드. */
    static final Set<String> MY_TASK_SORT_FIELDS = Set.of("title", "priority", "startDate", "dueDate", "createdAt",
            "updatedAt");
    /** 계약 {@code OverdueSort} 허용 필드. */
    static final Set<String> OVERDUE_SORT_FIELDS = Set.of("dueDate", "priority", "updatedAt");
    /** 계약 {@code MyTaskSort}·{@code OverdueSort} — {@code maxItems: 3}. */
    static final int MAX_SORT_KEYS = 3;
    /** 계약 {@code TaskStatusCategoryQuery} — {@code maxItems: 4}. */
    static final int MAX_CATEGORY_FILTERS = 4;
    /** 계약 {@code TaskAssigneeIdQuery} — {@code maxItems: 50}, {@code uniqueItems}. */
    static final int MAX_ASSIGNEE_FILTERS = 50;

    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final DashboardQueryService dashboard;

    public DashboardController(DashboardQueryService dashboard) {
        this.dashboard = dashboard;
    }

    /** 통합 대시보드 요약 — {@code workspaceId}(범위, 접근 불가면 404). */
    @GetMapping("/overview")
    DashboardOverviewResponse getDashboardOverview(@AuthenticationPrincipal AuthenticatedUser actor,
            @RequestParam(required = false) UUID workspaceId) {
        return DashboardOverviewResponse.from(dashboard.overview(Actors.require(actor).userId(), workspaceId));
    }

    /**
     * 내 업무 — 범위 {@code workspaceId}·{@code projectId}(각각 접근 불가면 404), 필터 {@code statusCategory}(반복 = OR)·
     * {@code dueBefore}·{@code dueAfter}·{@code dueSoon}, 정렬 기본 {@code dueDate,asc} → {@code priority,desc}(마지막 키는 항상
     * {@code id}).
     */
    @GetMapping("/my-tasks")
    PageResponse<TaskSummaryResponse> listMyTasks(@AuthenticationPrincipal AuthenticatedUser actor,
            @RequestParam(required = false) UUID workspaceId,
            @RequestParam(required = false) UUID projectId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueBefore,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueAfter,
            @RequestParam(defaultValue = "false") boolean dueSoon,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest request) {
        List<StatusCategory> categories = EnumListParameters.read(request, "statusCategory", StatusCategory.class,
                MAX_CATEGORY_FILTERS);
        List<String> sort = SortParameters.read(request, "sort", MY_TASK_SORT_FIELDS, MAX_SORT_KEYS);
        MyTaskQuery query = new MyTaskQuery(categories.isEmpty() ? Set.of() : EnumSet.copyOf(categories), dueBefore,
                dueAfter, dueSoon, page, size, parseSort(sort));
        return PageResponse.of(dashboard.myTasks(Actors.require(actor).userId(), workspaceId, projectId, query),
                TaskSummaryResponse::from);
    }

    /**
     * 지연 업무 — 범위 {@code workspaceId}·{@code projectId}(각각 접근 불가면 404), 필터 {@code assigneeId}(반복 = OR — "내 담당만"은 내
     * ID), 정렬 기본 {@code dueDate,asc}(마지막 키는 항상 {@code id}).
     */
    @GetMapping("/overdue")
    PageResponse<TaskSummaryResponse> listOverdueTasks(@AuthenticationPrincipal AuthenticatedUser actor,
            @RequestParam(required = false) UUID workspaceId,
            @RequestParam(required = false) UUID projectId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest request) {
        List<UUID> assigneeIds = uuidList(request, "assigneeId", MAX_ASSIGNEE_FILTERS);
        List<String> sort = SortParameters.read(request, "sort", OVERDUE_SORT_FIELDS, MAX_SORT_KEYS);
        OverdueQuery query = new OverdueQuery(new LinkedHashSet<>(assigneeIds), page, size, parseSort(sort));
        return PageResponse.of(dashboard.overdue(Actors.require(actor).userId(), workspaceId, projectId, query),
                TaskSummaryResponse::from);
    }

    /** 프로젝트 대시보드 — 읽을 수 있으면(VIEWER 포함, 보관된 프로젝트도) 200, 아니면 404. */
    @GetMapping("/projects/{projectId}")
    ProjectDashboardResponse getProjectDashboard(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID projectId) {
        return ProjectDashboardResponse.from(dashboard.project(Actors.require(actor).userId(), projectId));
    }

    /**
     * 반복 UUID 쿼리 파라미터(계약 {@code style: form, explode: true}, {@code format: uuid}, {@code uniqueItems}) — 원래 값을 그대로
     * 읽는다({@code TaskController} 의 리스트 필터와 같은 검사): 형식 밖(빈 값 포함)은 {@code INVALID_FORMAT}, 항목 수 초과는
     * {@code TOO_LONG}, 같은 ID 반복은 {@code DUPLICATE} — 모두 400 {@code VALIDATION_FAILED}, {@code field} = 파라미터 이름.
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

    /**
     * 검증을 통과한 {@code field[,asc|desc]} 목록 → 정렬 키(방향 기본 asc). 같은 필드를 다시 적으면 앞의 것이 이긴다(리스트와 같다). 허용
     * 필드는 엔드포인트마다 {@link SortParameters} 가 이미 걸렀다.
     */
    static List<TaskSort> parseSort(List<String> sort) {
        List<TaskSort> keys = new ArrayList<>();
        Set<TaskSortField> seen = EnumSet.noneOf(TaskSortField.class);
        for (String item : sort) {
            String[] parts = item.split(",", 2);
            TaskSortField field = switch (parts[0]) {
                case "title" -> TaskSortField.TITLE;
                case "priority" -> TaskSortField.PRIORITY;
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
