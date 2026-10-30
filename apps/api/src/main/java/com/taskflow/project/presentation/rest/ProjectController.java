package com.taskflow.project.presentation.rest;

import com.taskflow.project.application.ProjectCreator.ProjectDraft;
import com.taskflow.project.application.ProjectService;
import com.taskflow.project.application.ProjectService.ProjectChange;
import com.taskflow.project.application.ProjectViews.ProjectPageQuery;
import com.taskflow.project.application.ProjectViews.ProjectSort;
import com.taskflow.project.application.ProjectViews.ProjectSortField;
import com.taskflow.project.domain.ProjectStatus;
import com.taskflow.project.presentation.rest.ProjectRequests.CreateProjectRequest;
import com.taskflow.project.presentation.rest.ProjectRequests.UpdateProjectRequest;
import com.taskflow.project.presentation.rest.ProjectRequests.VersionRequest;
import com.taskflow.project.presentation.rest.ProjectResponses.ProjectResponse;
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
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.hibernate.validator.constraints.CodePointLength;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 프로젝트 (계약 {@code listProjects}·{@code createProject}·{@code getProject}·{@code updateProject}·{@code archiveProject}·
 * {@code restoreProject}).
 */
@RestController
@RequestMapping("/api/v1/projects")
public class ProjectController {

    /** 계약 {@code ProjectSort} 허용 필드와 항목 수 상한. */
    static final Set<String> SORT_FIELDS = Set.of("name", "status", "startDate", "dueDate", "createdAt", "updatedAt");
    static final int MAX_SORT_KEYS = 3;
    /** 계약 {@code ProjectStatusQuery} — {@code maxItems: 5}, {@code uniqueItems}. */
    static final int MAX_STATUS_FILTERS = 5;

    private final ProjectService projectService;

    public ProjectController(ProjectService projectService) {
        this.projectService = projectService;
    }

    /**
     * 접근할 수 있는 프로젝트 페이지 — {@code workspaceId}(범위, 접근 불가면 404)·{@code teamId}·{@code status}(반복 = OR)·
     * {@code archived}·{@code q}(이름 부분 일치) 필터, 정렬 기본 {@code name,asc}(마지막 키는 항상 {@code id}).
     */
    @GetMapping
    PageResponse<ProjectResponse> listProjects(@AuthenticationPrincipal AuthenticatedUser actor,
            @RequestParam(required = false) UUID workspaceId,
            @RequestParam(required = false) UUID teamId,
            @RequestParam(defaultValue = "false") boolean archived,
            @RequestParam(name = "q", required = false) @CodePointLength(min = 1, max = 100) String search,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest request) {
        // status·sort 는 @RequestParam 으로 받지 않는다 — Spring 이 값 하나를 쉼표로 쪼개고 빈 값을 null 요소로 만든다.
        List<ProjectStatus> statuses = EnumListParameters.read(request, "status", ProjectStatus.class,
                MAX_STATUS_FILTERS);
        List<String> sort = SortParameters.read(request, "sort", SORT_FIELDS, MAX_SORT_KEYS);
        Set<ProjectStatus> statusFilter = statuses.isEmpty() ? Set.of() : EnumSet.copyOf(statuses);
        ProjectPageQuery query = new ProjectPageQuery(workspaceId, teamId, statusFilter, archived, search, page, size,
                parseSort(sort));
        return PageResponse.of(projectService.list(Actors.require(actor).userId(), query), ProjectResponse::from);
    }

    /** 워크스페이스 구성원 누구나 — 생성자가 소유자이자 명시적 MANAGER, 기본 상태 4종과 설정을 함께 만든다. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ProjectResponse createProject(@AuthenticationPrincipal AuthenticatedUser actor,
            @Valid @RequestBody CreateProjectRequest body) {
        ProjectDraft draft = new ProjectDraft(body.workspaceId(), body.name(), body.description(), body.teamId(),
                body.status(), body.startDate(), body.dueDate());
        return ProjectResponse.from(projectService.create(Actors.require(actor).userId(), draft));
    }

    @GetMapping("/{projectId}")
    ProjectResponse getProject(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID projectId) {
        return ProjectResponse.from(projectService.get(Actors.require(actor).userId(), projectId));
    }

    /** 부분 수정·소유권 이전 — 유효 MANAGER, {@code version} 필수. {@code version} 만 보내면 400(객체 전체 오류). */
    @PatchMapping("/{projectId}")
    ProjectResponse updateProject(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID projectId,
            @Valid @RequestBody UpdateProjectRequest body) {
        if (!body.hasChanges()) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(),
                    List.of(new FieldViolation(null, FieldErrorCode.REQUIRED,
                            "At least one of name, description, teamId, status, startDate, dueDate, ownerId is required.")));
        }
        ProjectChange change = new ProjectChange(body.version(), body.name(), body.descriptionSent(),
                body.description(), body.teamIdSent(), body.teamId(), body.status(), body.startDateSent(),
                body.startDate(), body.dueDateSent(), body.dueDate(), body.ownerId());
        return ProjectResponse.from(projectService.update(Actors.require(actor).userId(), projectId, change));
    }

    /** 보관 — 유효 MANAGER, {@code version} 필수, 이미 보관이면 200(멱등). */
    @PostMapping("/{projectId}/archive")
    ProjectResponse archiveProject(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID projectId,
            @Valid @RequestBody VersionRequest body, HttpServletRequest request) {
        return ProjectResponse.from(projectService.archive(Actors.require(actor).userId(), projectId, body.version(),
                RequestOrigins.of(request)));
    }

    /** 복원 — 유효 MANAGER, {@code version} 필수, 보관되지 않았으면 200(멱등). */
    @PostMapping("/{projectId}/restore")
    ProjectResponse restoreProject(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID projectId,
            @Valid @RequestBody VersionRequest body, HttpServletRequest request) {
        return ProjectResponse.from(projectService.restore(Actors.require(actor).userId(), projectId, body.version(),
                RequestOrigins.of(request)));
    }

    /** 검증을 통과한 {@code field[,asc|desc]} 목록 → 정렬 키(방향 기본 asc). 같은 필드를 다시 적으면 앞의 것이 이긴다. */
    static List<ProjectSort> parseSort(List<String> sort) {
        List<ProjectSort> keys = new ArrayList<>();
        Set<ProjectSortField> seen = new HashSet<>();
        for (String item : sort) {
            String[] parts = item.split(",", 2);
            ProjectSortField field = switch (parts[0]) {
                case "name" -> ProjectSortField.NAME;
                case "status" -> ProjectSortField.STATUS;
                case "startDate" -> ProjectSortField.START_DATE;
                case "dueDate" -> ProjectSortField.DUE_DATE;
                case "createdAt" -> ProjectSortField.CREATED_AT;
                case "updatedAt" -> ProjectSortField.UPDATED_AT;
                default -> throw new IllegalArgumentException("검증을 통과한 정렬 필드여야 한다: " + parts[0]);
            };
            SortDirection direction = parts.length > 1 && parts[1].equals("desc") ? SortDirection.DESC : SortDirection.ASC;
            if (seen.add(field)) {
                keys.add(new ProjectSort(field, direction));
            }
        }
        return keys;
    }
}
