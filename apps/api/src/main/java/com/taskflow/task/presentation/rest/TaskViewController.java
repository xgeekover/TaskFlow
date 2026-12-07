package com.taskflow.task.presentation.rest;

import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.presentation.rest.SortParameters;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.task.application.TaskQueryService;
import com.taskflow.task.application.TaskViews.BoardQuery;
import com.taskflow.task.application.TaskViews.TaskFilter;
import com.taskflow.task.application.TaskViews.TaskTreeQuery;
import com.taskflow.task.application.TaskViews.TimelineQuery;
import com.taskflow.task.presentation.rest.TaskViewResponses.BoardResponse;
import com.taskflow.task.presentation.rest.TaskViewResponses.TaskTreeResponse;
import com.taskflow.task.presentation.rest.TaskViewResponses.TimelineResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.hibernate.validator.constraints.CodePointLength;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 칸반 보드·타임라인·트리 (계약 {@code getBoard}·{@code getTimeline}·{@code getTaskTree}) — 같은 Task 의 다른 뷰다(overview §3.3 — task 모듈). 필터는 리스트
 * ({@code listTasks})와 같은 파라미터 이름·같은 검사·같은 SQL 조건이다(뷰 간 일관성). 페이지 대신 응답 상한 2,000(D-011 — {@code truncated}).
 *
 * <p>핸들러 인자는 경로 → 쿼리 순서로 둔다 — Spring 이 선언 순서대로 해석하므로 그것이 오류 판정 순서가 된다(README §2.2).
 */
@RestController
@RequestMapping("/api/v1")
public class TaskViewController {

    /** 계약 {@code BoardSort} 허용 필드(리스트의 {@code status} 는 없다 — 열이 상태다)와 항목 수 상한. */
    static final Set<String> BOARD_SORT_FIELDS = Set.of("title", "priority", "startDate", "dueDate", "createdAt",
            "updatedAt");

    private final TaskQueryService queries;

    public TaskViewController(TaskQueryService queries) {
        this.queries = queries;
    }

    /** 보드 — 프로젝트를 읽을 수 있으면(VIEWER 포함). 열 안 기본 정렬 우선순위 높은 순 → 마감일 빠른 순(없음은 뒤) → 생성 순 → {@code id}. */
    @GetMapping("/projects/{projectId}/board")
    BoardResponse getBoard(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID projectId,
            @RequestParam(defaultValue = "false") boolean unassigned,
            @RequestParam(required = false) UUID milestoneId,
            @RequestParam(name = "q", required = false) @CodePointLength(min = 1, max = 100) String search,
            @RequestParam(required = false) UUID rootTaskId,
            @RequestParam(defaultValue = "false") boolean leafOnly,
            HttpServletRequest request) {
        TaskFilter filter = TaskController.viewFilter(request, unassigned, milestoneId, search, rootTaskId, leafOnly);
        List<String> sort = SortParameters.read(request, "sort", BOARD_SORT_FIELDS, TaskController.MAX_SORT_KEYS);
        BoardQuery query = new BoardQuery(projectId, filter, TaskController.parseSort(sort));
        return BoardResponse.from(queries.board(Actors.require(actor).userId(), query));
    }

    /** 타임라인 — 프로젝트를 읽을 수 있으면(VIEWER 포함). 정렬은 고정({@code startDate}(null 은 마지막) → {@code createdAt} → {@code id}). */
    @GetMapping("/projects/{projectId}/timeline")
    TimelineResponse getTimeline(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID projectId,
            @RequestParam(defaultValue = "false") boolean unassigned,
            @RequestParam(required = false) UUID milestoneId,
            @RequestParam(name = "q", required = false) @CodePointLength(min = 1, max = 100) String search,
            @RequestParam(required = false) UUID rootTaskId,
            @RequestParam(defaultValue = "false") boolean leafOnly,
            HttpServletRequest request) {
        TaskFilter filter = TaskController.viewFilter(request, unassigned, milestoneId, search, rootTaskId, leafOnly);
        return TimelineResponse.from(queries.timeline(Actors.require(actor).userId(), new TimelineQuery(projectId,
                filter)));
    }

    /**
     * Task 트리(D-131) — 프로젝트를 읽을 수 있으면(VIEWER 포함). 필터는 리스트와 같다(정렬·페이지·{@code archived} 없음) +
     * {@code rootTaskId}·{@code leafOnly}. 노드는 WBS 전위 순서, 필터가 있으면 맞는 노드와 그 조상({@code matched=false}), 응답 상한 2,000
     * (맥락 행도 센다 — {@code truncated}).
     */
    @GetMapping("/projects/{projectId}/task-tree")
    TaskTreeResponse getTaskTree(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID projectId,
            @RequestParam(defaultValue = "false") boolean unassigned,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueBefore,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueAfter,
            @RequestParam(required = false) UUID milestoneId,
            @RequestParam(name = "q", required = false) @CodePointLength(min = 1, max = 100) String search,
            @RequestParam(required = false) UUID rootTaskId,
            @RequestParam(defaultValue = "false") boolean leafOnly,
            HttpServletRequest request) {
        TaskFilter filter = TaskController.treeFilter(request, unassigned, dueBefore, dueAfter, milestoneId, search,
                rootTaskId, leafOnly);
        return TaskTreeResponse.from(queries.tree(Actors.require(actor).userId(), new TaskTreeQuery(projectId,
                filter)));
    }
}
