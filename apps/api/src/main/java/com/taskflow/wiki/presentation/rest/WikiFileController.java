package com.taskflow.wiki.presentation.rest;

import com.taskflow.attachment.application.AttachmentUploadForm;
import com.taskflow.attachment.application.AttachmentViews.AttachmentContent;
import com.taskflow.attachment.application.UploadedFile;
import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.shared.presentation.web.FileContentResponses;
import com.taskflow.shared.presentation.web.RequestOrigins;
import com.taskflow.wiki.application.WikiPageFileService;
import com.taskflow.wiki.presentation.rest.WikiResponses.WikiFileListResponse;
import com.taskflow.wiki.presentation.rest.WikiResponses.WikiFileResponse;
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
 * 위키 파일 다섯 오퍼레이션 (계약 tag {@code wiki} — 카드 W7, ADR-013 §3.8). 권한은 {@link WikiPageFileService}, 파일 규칙·응답 헤더는 attachment·
 * {@link FileContentResponses} 의 것을 그대로 쓴다(첨부와 같은 헤더 — ADR-008 §3.5). 업로드의 multipart 해석은 {@code MultipartGateFilter} 가
 * 이 경로에만 허락한다.
 */
@RestController
@RequestMapping("/api/v1")
public class WikiFileController {

    private final WikiPageFileService wikiFiles;

    public WikiFileController(WikiPageFileService wikiFiles) {
        this.wikiFiles = wikiFiles;
    }

    /** 페이지의 살아 있는 위키 파일 — 최신순. */
    @GetMapping("/wiki/pages/{pageId}/files")
    WikiFileListResponse listWikiPageFiles(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID pageId) {
        return new WikiFileListResponse(wikiFiles.list(Actors.require(actor).userId(), pageId).stream()
                .map(WikiFileResponse::from)
                .toList());
    }

    /** 페이지에 파일 하나 — {@code file} 파트 하나(201 — 저장된 메타데이터). */
    @PostMapping(path = "/wiki/pages/{pageId}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    WikiFileResponse uploadWikiPageFile(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID pageId,
            MultipartHttpServletRequest request) {
        return WikiFileResponse.from(wikiFiles.upload(Actors.require(actor).userId(), pageId, uploadedFile(request)));
    }

    /** 원본 파일을 {@code attachment} 로. */
    @GetMapping("/wiki/files/{fileId}/download")
    ResponseEntity<InputStreamResource> downloadWikiFile(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID fileId) {
        AttachmentContent content = wikiFiles.openDownload(Actors.require(actor).userId(), fileId);
        return FileContentResponses.attachment(content.fileName(), content.contentType(), content.sizeBytes(),
                content.content());
    }

    /** 래스터 이미지만 인라인으로 — 그 외 422. */
    @GetMapping("/wiki/files/{fileId}/preview")
    ResponseEntity<InputStreamResource> previewWikiFile(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID fileId) {
        AttachmentContent content = wikiFiles.openPreview(Actors.require(actor).userId(), fileId);
        return FileContentResponses.inline(content.fileName(), content.contentType(), content.sizeBytes(), content.content());
    }

    /** 소프트 삭제 — 올린 사람 또는 ADMIN/OWNER. 이미 지웠으면 404. */
    @DeleteMapping("/wiki/files/{fileId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteWikiFile(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID fileId,
            HttpServletRequest request) {
        wikiFiles.delete(Actors.require(actor).userId(), fileId, RequestOrigins.of(request));
    }

    /**
     * multipart 의 파일 파트 → {@link UploadedFile} — 모양은 {@link AttachmentUploadForm} 이 판정한다({@code file} 하나만, 400 — 첨부 업로드와 같은
     * 규칙). 파트의 {@code Content-Type} 은 넘기지 않는다(형식은 바이트로 판별 — D-025). 텍스트 파트({@code _csrf} 포함)는 읽지 않는다(D-012a).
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
