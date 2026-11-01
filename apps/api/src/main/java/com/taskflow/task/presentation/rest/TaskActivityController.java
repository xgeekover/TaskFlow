package com.taskflow.task.presentation.rest;

import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.shared.presentation.rest.PageResponse;
import com.taskflow.shared.presentation.rest.SortParameters;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.task.application.TaskQueryService;
import com.taskflow.task.presentation.rest.TaskActivityResponses.TaskActivityResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Task 활동 이력 (계약 {@code listTaskActivities}, D-027) — 기록은 Task 쓰기와 같은 트랜잭션에서 쌓이고(Phase 3~) 조회는 여기서. 핸들러
 * 인자는 경로 → 쿼리 순서다(그것이 오류 판정 순서 — README §2.2).
 */
@RestController
@RequestMapping("/api/v1")
public class TaskActivityController {

    /** 계약 {@code CreatedAtSort} — {@code createdAt}·{@code createdAt,asc|desc} 한 개. */
    static final Set<String> SORT_FIELDS = Set.of("createdAt");

    private final TaskQueryService queries;

    public TaskActivityController(TaskQueryService queries) {
        this.queries = queries;
    }

    /**
     * 활동 이력 페이지 — 소속 프로젝트를 읽을 수 있으면(VIEWER 포함, 보관된 Task 포함). 기본 최신순({@code createdAt,desc} → {@code id}
     * 내림차순), {@code sort=createdAt}·{@code createdAt,asc} 는 오래된 순. 다른 정렬 필드·형식·두 번 이상은 400.
     */
    @GetMapping("/tasks/{taskId}/activities")
    PageResponse<TaskActivityResponse> listTaskActivities(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID taskId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest request) {
        List<String> sort = SortParameters.read(request, "sort", SORT_FIELDS, 1);
        SortDirection direction = sort.isEmpty() || sort.getFirst().endsWith(",desc") ? SortDirection.DESC
                : SortDirection.ASC;
        return PageResponse.of(queries.activities(Actors.require(actor).userId(), taskId, page, size, direction),
                TaskActivityResponse::from);
    }
}
