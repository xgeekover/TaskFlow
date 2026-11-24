package com.taskflow.wiki.presentation.rest;

import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.wiki.application.WikiPageService;
import com.taskflow.wiki.presentation.rest.WikiRequests.CreateWikiPageRequest;
import com.taskflow.wiki.presentation.rest.WikiRequests.MoveWikiPageRequest;
import com.taskflow.wiki.presentation.rest.WikiRequests.UpdateWikiPageRequest;
import com.taskflow.wiki.presentation.rest.WikiResponses.WikiPageListResponse;
import com.taskflow.wiki.presentation.rest.WikiResponses.WikiPageResponse;
import com.taskflow.wiki.presentation.rest.WikiResponses.WikiPageSummaryResponse;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 위키 페이지 트리 (계약 {@code listWikiPages}·{@code createWikiPage}·{@code getWikiPage}·{@code updateWikiPage}·{@code moveWikiPage} — 카드 W4,
 * ADR-013 §3.3). 권한·판정 순서는 {@link WikiPageService}.
 */
@RestController
@RequestMapping("/api/v1")
public class WikiPageController {

    private final WikiPageService wikiPageService;

    public WikiPageController(WikiPageService wikiPageService) {
        this.wikiPageService = wikiPageService;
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
