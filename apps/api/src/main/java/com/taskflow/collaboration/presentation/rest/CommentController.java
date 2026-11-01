package com.taskflow.collaboration.presentation.rest;

import com.taskflow.collaboration.application.CommentQueryService;
import com.taskflow.collaboration.application.CommentService;
import com.taskflow.collaboration.application.CommentViews.CommentChange;
import com.taskflow.collaboration.application.CommentViews.NewComment;
import com.taskflow.collaboration.presentation.rest.CommentRequests.CreateCommentRequest;
import com.taskflow.collaboration.presentation.rest.CommentRequests.UpdateCommentRequest;
import com.taskflow.collaboration.presentation.rest.CommentResponses.CommentResponse;
import com.taskflow.collaboration.presentation.rest.CommentResponses.CommentThreadResponse;
import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.shared.presentation.rest.PageResponse;
import com.taskflow.shared.presentation.rest.SortParameters;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.shared.presentation.web.RequestOrigins;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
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
 * 댓글 (계약 {@code listComments}·{@code createComment}·{@code updateComment}·{@code deleteComment}, D-024). 목록·작성은 Task 아래, 수정·
 * 삭제는 경로에 프로젝트·Task 가 없다({@code /comments/{commentId}} — 권한은 댓글의 Task 의 프로젝트로 판정하고, 읽을 수 없으면 없는 ID 와
 * 같은 404). 댓글 첨부 업로드({@code POST /comments/{commentId}/attachments})는 P6-T02 2단계.
 *
 * <p>핸들러 인자는 경로 → 쿼리 → 본문 순서로 둔다 — Spring 이 선언 순서대로 해석하므로 그것이 오류 판정 순서가 된다(README §2.2 — 경로
 * ID 형식 오류 404 가 쿼리·본문 오류 400 보다 먼저, 그다음 리소스 접근 404).
 */
@RestController
@RequestMapping("/api/v1")
public class CommentController {

    /** 계약 {@code CreatedAtSort} — {@code createdAt}·{@code createdAt,asc|desc} 한 개. */
    static final Set<String> SORT_FIELDS = Set.of("createdAt");

    private final CommentQueryService queries;
    private final CommentService comments;

    public CommentController(CommentQueryService queries, CommentService comments) {
        this.queries = queries;
        this.comments = comments;
    }

    /**
     * 최상위 댓글 페이지 + 대댓글 전부 — 소속 프로젝트를 읽을 수 있으면(VIEWER 포함, 보관된 Task 포함). 기본 작성순({@code createdAt,asc}
     * → {@code id}), {@code createdAt,desc} 는 최신순(최상위만 — 대댓글은 항상 작성순). 다른 정렬 필드·형식·두 번 이상은 400.
     */
    @GetMapping("/tasks/{taskId}/comments")
    PageResponse<CommentThreadResponse> listComments(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID taskId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest request) {
        List<String> sort = SortParameters.read(request, "sort", SORT_FIELDS, 1);
        SortDirection direction = !sort.isEmpty() && sort.getFirst().endsWith(",desc") ? SortDirection.DESC
                : SortDirection.ASC;
        return PageResponse.of(queries.listByTask(Actors.require(actor).userId(), taskId, page, size, direction),
                CommentThreadResponse::from);
    }

    /** 작성 — VIEWER 이상(작성자 = 세션 사용자). 대댓글은 같은 Task 의 삭제되지 않은 최상위 댓글에만(422·409), 부모당 500개(422). */
    @PostMapping("/tasks/{taskId}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    CommentResponse createComment(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID taskId,
            @Valid @RequestBody CreateCommentRequest body) {
        return CommentResponse.from(comments.create(Actors.require(actor).userId(), taskId,
                new NewComment(body.body(), body.parentCommentId())));
    }

    /** 수정 — 작성자만(MANAGER 도 403), {@code version} 필수. 삭제된 댓글 409 {@code COMMENT_DELETED}. */
    @PatchMapping("/comments/{commentId}")
    CommentResponse updateComment(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID commentId,
            @Valid @RequestBody UpdateCommentRequest body) {
        return CommentResponse.from(comments.edit(Actors.require(actor).userId(), commentId,
                new CommentChange(body.version(), body.body())));
    }

    /**
     * 소프트 삭제 — 작성자 또는 MANAGER, {@code version} 은 <b>쿼리</b>(DELETE 는 본문을 쓰지 않는다 — README §5). 이미 삭제된 댓글은
     * {@code version} 과 관계없이 204(멱등 — D-048 A-17). {@code version} 이 없거나 형식이 틀리면 400(리소스 판정보다 먼저).
     */
    @DeleteMapping("/comments/{commentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteComment(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID commentId,
            @RequestParam("version") @Min(0) Long version, HttpServletRequest request) {
        comments.delete(Actors.require(actor).userId(), commentId, version, RequestOrigins.of(request));
    }
}
