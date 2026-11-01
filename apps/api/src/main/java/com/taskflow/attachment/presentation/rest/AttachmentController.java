package com.taskflow.attachment.presentation.rest;

import com.taskflow.attachment.application.AttachmentContentService;
import com.taskflow.attachment.application.AttachmentQueryService;
import com.taskflow.attachment.application.AttachmentService;
import com.taskflow.attachment.application.AttachmentUploadForm;
import com.taskflow.attachment.application.UploadedFile;
import com.taskflow.attachment.presentation.rest.AttachmentResponses.AttachmentListResponse;
import com.taskflow.attachment.presentation.rest.AttachmentResponses.AttachmentResponse;
import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.shared.presentation.web.RequestOrigins;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

/**
 * 첨부 (계약 {@code listTaskAttachments}·{@code uploadTaskAttachment}·{@code previewAttachment}·{@code downloadAttachment}·
 * {@code deleteAttachment} — D-025). 댓글 첨부 업로드({@code POST /comments/{commentId}/attachments})는 collaboration 이 처리한다
 * (overview T8 — attachment 의 {@code AttachmentService.storeForComment} 로 저장을 맡긴다).
 *
 * <p>핸들러 인자는 경로 → 본문 순서로 둔다(README §2.2 — 경로 ID 형식 오류 404 가 본문 오류 400 보다 먼저). 단 multipart 본문의
 * <b>크기 초과(413)와 구조 오류(400 {@code MALFORMED_REQUEST})</b>는 DispatcherServlet 이 핸들러를 고르기 전에 본문을 해석하는 단계에서
 * 나므로 경로 404 보다 먼저다(D-052 실측 — README §2.2 의 예외, {@code AttachmentUploadLimitHttpIntegrationTest}). 업로드는
 * {@code consumes = multipart/form-data} — multipart 가 아니면 415 {@code UNSUPPORTED_MEDIA_TYPE}. CSRF 는 보안 필터가
 * {@code X-XSRF-TOKEN} 헤더로만 판정했다(D-012a — {@code _csrf} 필드를 읽지 않는다).
 */
@RestController
@RequestMapping("/api/v1")
public class AttachmentController {

    private final AttachmentService attachments;
    private final AttachmentQueryService queries;
    private final AttachmentContentService contents;

    public AttachmentController(AttachmentService attachments, AttachmentQueryService queries,
            AttachmentContentService contents) {
        this.attachments = attachments;
        this.queries = queries;
        this.contents = contents;
    }

    /** Task 와 그 댓글의 삭제되지 않은 첨부 전체 — 최신순(VIEWER 포함 읽기). */
    @GetMapping("/tasks/{taskId}/attachments")
    AttachmentListResponse listTaskAttachments(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID taskId) {
        return AttachmentListResponse.from(queries.listByTask(Actors.require(actor).userId(), taskId));
    }

    /** Task 에 파일 첨부 — MEMBER 이상. {@code file} 파트 하나(201 — 저장된 메타데이터). */
    @PostMapping(path = "/tasks/{taskId}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    AttachmentResponse uploadTaskAttachment(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID taskId, MultipartHttpServletRequest request) {
        return AttachmentResponse.from(attachments.uploadToTask(Actors.require(actor).userId(), taskId,
                uploadedFile(request)));
    }

    /** 래스터 이미지만 인라인으로 — 그 외 422. */
    @GetMapping("/attachments/{attachmentId}/preview")
    ResponseEntity<InputStreamResource> previewAttachment(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID attachmentId) {
        return AttachmentContentResponses.inline(contents.openPreview(Actors.require(actor).userId(), attachmentId));
    }

    /** 원본 파일을 {@code attachment} 로. */
    @GetMapping("/attachments/{attachmentId}/download")
    ResponseEntity<InputStreamResource> downloadAttachment(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID attachmentId) {
        return AttachmentContentResponses.attachment(
                contents.openDownload(Actors.require(actor).userId(), attachmentId));
    }

    /** 소프트 삭제 — 업로더 또는 MANAGER. 이미 삭제됐으면 404(204 아님 — D-048 A-17). */
    @DeleteMapping("/attachments/{attachmentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteAttachment(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID attachmentId,
            HttpServletRequest request) {
        attachments.delete(Actors.require(actor).userId(), attachmentId, RequestOrigins.of(request));
    }

    /**
     * multipart 의 파일 파트 → {@link UploadedFile} — 모양은 {@link AttachmentUploadForm} 이 판정한다({@code file} 하나만, 400). 파트의
     * {@code Content-Type} 은 넘기지 않는다(형식은 바이트로 판별 — D-025).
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
