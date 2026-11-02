package com.taskflow.collaboration.presentation.rest;

import com.taskflow.attachment.application.AttachmentUploadForm;
import com.taskflow.attachment.application.UploadedFile;
import com.taskflow.collaboration.application.CommentAttachmentService;
import com.taskflow.collaboration.application.CommentQueryService;
import com.taskflow.collaboration.application.CommentService;
import com.taskflow.collaboration.application.CommentViews.CommentChange;
import com.taskflow.collaboration.application.CommentViews.NewComment;
import com.taskflow.collaboration.presentation.rest.CommentRequests.CreateCommentRequest;
import com.taskflow.collaboration.presentation.rest.CommentRequests.UpdateCommentRequest;
import com.taskflow.collaboration.presentation.rest.CommentResponses.CommentAttachmentResponse;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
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
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

/**
 * 댓글 (계약 {@code listComments}·{@code listCommentReplies}·{@code createComment}·{@code updateComment}·{@code deleteComment}, D-024·
 * D-080). 목록·작성은 Task 아래, 대댓글 목록·수정·삭제는 경로에 프로젝트·Task 가 없다({@code /comments/{commentId}…} — 권한은 댓글의 Task 의
 * 프로젝트로 판정하고, 읽을 수 없으면 없는 ID 와 같은 404). 댓글 첨부 업로드({@code uploadCommentAttachment} —
 * {@code POST /comments/{commentId}/attachments})도 여기서 받는다
 * (overview T8 — 댓글 판정은 collaboration, 저장은 attachment 의 {@code storeForComment}).
 *
 * <p>핸들러 인자는 경로 → 쿼리 → 본문 순서로 둔다 — Spring 이 선언 순서대로 해석하므로 그것이 오류 판정 순서가 된다(README §2.2 — 경로
 * ID 형식 오류 404 가 쿼리·본문 오류 400 보다 먼저, 그다음 리소스 접근 404). 단 multipart 본문의 크기 초과(413)·구조 오류(400
 * {@code MALFORMED_REQUEST})는 핸들러를 고르기 전에 나므로 경로 404 보다 먼저다(D-076 — README §2.2 의 예외).
 */
@RestController
@RequestMapping("/api/v1")
public class CommentController {

    /** 계약 {@code CreatedAtSort} — {@code createdAt}·{@code createdAt,asc|desc} 한 개. */
    static final Set<String> SORT_FIELDS = Set.of("createdAt");

    private final CommentQueryService queries;
    private final CommentService comments;
    private final CommentAttachmentService commentAttachments;

    public CommentController(CommentQueryService queries, CommentService comments,
            CommentAttachmentService commentAttachments) {
        this.queries = queries;
        this.comments = comments;
        this.commentAttachments = commentAttachments;
    }

    /**
     * 최상위 댓글 페이지 + 스레드마다 대댓글의 앞쪽 일부와 전체 수({@code replyCount} — 응답 상한 D-080, 나머지는
     * {@link #listCommentReplies}) — 소속 프로젝트를 읽을 수 있으면(VIEWER 포함, 보관된 Task 포함). 기본 작성순({@code createdAt,asc}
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

    /**
     * 최상위 댓글 하나의 대댓글 페이지(D-080) — 정렬은 작성순 고정({@code createdAt} 오름차순 → {@code id}, {@code sort} 없음). 권한은
     * {@link #listComments} 와 같다. 판정 순서: 401(보안 체인) → 경로 형식 404 → 400({@code page}·{@code size}) → 404(없음·읽을 수 없음 — 같은
     * 본문). 대댓글의 ID 면 빈 페이지.
     */
    @GetMapping("/comments/{commentId}/replies")
    PageResponse<CommentResponse> listCommentReplies(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID commentId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.of(queries.listReplies(Actors.require(actor).userId(), commentId, page, size),
                CommentResponse::from);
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

    /**
     * 댓글에 파일 첨부 — <b>그 댓글의 작성자만</b>(VIEWER 작성자 포함 — D-044, MANAGER 도 남의 댓글은 403). {@code file} 파트 하나(201 — 저장된
     * 메타데이터, {@code commentId} 채워짐). 파일 처리는 트랜잭션 밖에서 attachment 가 한다(D-073·D-076). multipart 가 아니면 415
     * {@code UNSUPPORTED_MEDIA_TYPE}(핸들러 선택 단계), CSRF 는 보안 필터가 {@code X-XSRF-TOKEN} 헤더로만 판정했다(D-012a — {@code _csrf}
     * 필드를 읽지 않는다).
     */
    @PostMapping(path = "/comments/{commentId}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    CommentAttachmentResponse uploadCommentAttachment(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID commentId, MultipartHttpServletRequest request) {
        return CommentAttachmentResponse.from(commentAttachments.upload(Actors.require(actor).userId(), commentId,
                uploadedFile(request)));
    }

    /**
     * multipart 의 파일 파트 → {@link UploadedFile} — 모양은 {@link AttachmentUploadForm} 이 판정한다({@code file} 하나만, 400 — Task 첨부
     * 업로드와 같은 규칙). 파트의 {@code Content-Type} 은 넘기지 않는다(형식은 바이트로 판별 — D-025).
     */
    static UploadedFile uploadedFile(MultipartHttpServletRequest request) {
        MultiValueMap<String, MultipartFile> files = request.getMultiFileMap();
        List<String> names = new ArrayList<>();
        files.forEach((name, parts) -> parts.forEach(part -> names.add(name)));
        AttachmentUploadForm.requireSingleFile(names);
        MultipartFile file = files.getFirst(AttachmentUploadForm.FILE_PART);
        return new UploadedFile(file.getOriginalFilename(), file.getSize(), file);
    }
}
