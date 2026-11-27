package com.taskflow.wiki.presentation.rest;

import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.wiki.application.WikiContentService;
import com.taskflow.wiki.application.WikiPageService;
import com.taskflow.wiki.presentation.rest.WikiRequests.CreateWikiPageRequest;
import com.taskflow.wiki.presentation.rest.WikiRequests.MoveWikiPageRequest;
import com.taskflow.wiki.presentation.rest.WikiRequests.UpdateWikiPageRequest;
import com.taskflow.wiki.presentation.rest.WikiResponses.WikiPageListResponse;
import com.taskflow.wiki.presentation.rest.WikiResponses.WikiPageResponse;
import com.taskflow.wiki.presentation.rest.WikiResponses.WikiPageSummaryResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 위키 페이지 트리 (계약 {@code listWikiPages}·{@code createWikiPage}·{@code getWikiPage}·{@code updateWikiPage}·{@code moveWikiPage} — 카드 W4,
 * ADR-013 §3.3)와 본문 저장({@code replaceWikiPageContent} — 카드 W6, ADR-013 §3.6). 권한·판정 순서는 {@link WikiPageService}·
 * {@link WikiContentService}.
 */
@RestController
@RequestMapping("/api/v1")
public class WikiPageController {

    private final WikiPageService wikiPageService;
    private final WikiContentService wikiContentService;

    public WikiPageController(WikiPageService wikiPageService, WikiContentService wikiContentService) {
        this.wikiPageService = wikiPageService;
        this.wikiContentService = wikiContentService;
    }

    /** 살아 있는 페이지 전부(본문 없음) — 부모(루트 먼저) → {@code position} → {@code id}. */
    @GetMapping("/workspaces/{workspaceId}/wiki/pages")
    WikiPageListResponse listWikiPages(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID workspaceId) {
        return new WikiPageListResponse(wikiPageService.list(Actors.require(actor).userId(), workspaceId).stream()
                .map(WikiPageSummaryResponse::from)
                .toList());
    }

    /** 구성원 누구나 — 빈 문서로 시작한다. */
    @PostMapping("/workspaces/{workspaceId}/wiki/pages")
    @ResponseStatus(HttpStatus.CREATED)
    WikiPageResponse createWikiPage(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID workspaceId,
            @Valid @RequestBody CreateWikiPageRequest body) {
        return WikiPageResponse.from(wikiPageService.create(Actors.require(actor).userId(), workspaceId, body.title(),
                body.parentId(), body.afterPageId()));
    }

    /** 페이지와 저장된 본문 그대로. */
    @GetMapping("/wiki/pages/{pageId}")
    WikiPageResponse getWikiPage(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID pageId) {
        return WikiPageResponse.from(wikiPageService.get(Actors.require(actor).userId(), pageId));
    }

    /** 이름 바꾸기 — {@code version} 필수. */
    @PatchMapping("/wiki/pages/{pageId}")
    WikiPageSummaryResponse updateWikiPage(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID pageId,
            @Valid @RequestBody UpdateWikiPageRequest body) {
        return WikiPageSummaryResponse.from(wikiPageService.rename(Actors.require(actor).userId(), pageId, body.version(),
                body.title()));
    }

    /**
     * 본문 저장 — 전역 JSON 변환기를 거치지 않는다(ADR-013 §3.6). {@code consumes} 가 JSON 이 아닌 요청을 핸들러 선택 단계에서 415
     * {@code UNSUPPORTED_MEDIA_TYPE} 로 막고(본문을 읽기 전), {@link WikiContentBody} 가 1 MiB + 1 바이트까지만 읽어 넘으면 413, 그다음은
     * {@link WikiContentService}(400 → 404 → 409 → 422 → 저장). 경로 ID 의 형식 판정(인자 바인딩)은 본문 판독보다 먼저다.
     */
    @PutMapping(path = "/wiki/pages/{pageId}/content", consumes = MediaType.APPLICATION_JSON_VALUE)
    WikiPageSummaryResponse replaceWikiPageContent(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID pageId,
            HttpServletRequest request) throws IOException {
        UUID actorId = Actors.require(actor).userId();
        byte[] body = WikiContentBody.read(request.getInputStream(), request.getContentLengthLong());
        return WikiPageSummaryResponse.from(wikiContentService.replace(actorId, pageId, body));
    }

    /** 옮기기 — {@code parentId}·{@code afterPageId} 둘 다 필수(null 가능). 빠지면 400 {@code REQUIRED}. */
    @PostMapping("/wiki/pages/{pageId}/move")
    WikiPageSummaryResponse moveWikiPage(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID pageId,
            @RequestBody MoveWikiPageRequest body) {
        List<FieldViolation> missing = new ArrayList<>();
        if (!body.parentIdSent()) {
            missing.add(new FieldViolation("parentId", FieldErrorCode.REQUIRED, "parentId is required (null = root)."));
        }
        if (!body.afterPageIdSent()) {
            missing.add(new FieldViolation("afterPageId", FieldErrorCode.REQUIRED,
                    "afterPageId is required (null = first)."));
        }
        if (!missing.isEmpty()) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(), missing);
        }
        return WikiPageSummaryResponse.from(wikiPageService.move(Actors.require(actor).userId(), pageId, body.parentId(),
                body.afterPageId()));
    }
}
