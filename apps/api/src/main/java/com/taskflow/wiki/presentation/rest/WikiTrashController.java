package com.taskflow.wiki.presentation.rest;

import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.shared.presentation.web.RequestOrigins;
import com.taskflow.wiki.application.WikiTrashService;
import com.taskflow.wiki.presentation.rest.WikiRequests.VersionRequest;
import com.taskflow.wiki.presentation.rest.WikiResponses.WikiPageSummaryResponse;
import com.taskflow.wiki.presentation.rest.WikiResponses.WikiTrashEntryResponse;
import com.taskflow.wiki.presentation.rest.WikiResponses.WikiTrashListResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 위키 휴지통 (계약 {@code trashWikiPage}·{@code listWikiTrash}·{@code restoreWikiPage}·{@code purgeWikiPage} — 카드 W5, FR-354,
 * ADR-013 §3.3). 역할 표·판정 순서는 {@link WikiTrashService}.
 */
@RestController
@RequestMapping("/api/v1")
public class WikiTrashController {

    private final WikiTrashService wikiTrashService;

    public WikiTrashController(WikiTrashService wikiTrashService) {
        this.wikiTrashService = wikiTrashService;
    }

    /** 페이지와 살아 있는 자손 전부를 한 묶음으로 — 뿌리 페이지의 {@code version} 필수. */
    @PostMapping("/wiki/pages/{pageId}/trash")
    WikiTrashEntryResponse trashWikiPage(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID pageId,
            @Valid @RequestBody VersionRequest body, HttpServletRequest request) {
        return WikiTrashEntryResponse.from(wikiTrashService.trash(Actors.require(actor).userId(), pageId, body.version(),
                RequestOrigins.of(request)));
    }

    /** 휴지통 묶음의 뿌리 — {@code deletedAt} 내림차순 → {@code id} 내림차순. */
    @GetMapping("/workspaces/{workspaceId}/wiki/trash")
    WikiTrashListResponse listWikiTrash(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID workspaceId) {
        return new WikiTrashListResponse(wikiTrashService.list(Actors.require(actor).userId(), workspaceId).stream()
                .map(WikiTrashEntryResponse::from)
                .toList());
    }

    /** 묶음을 되돌린다 — 본문 없음, 자리는 서버가 정한다. */
    @PostMapping("/wiki/trash/{pageId}/restore")
    WikiPageSummaryResponse restoreWikiPage(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID pageId,
            HttpServletRequest request) {
        return WikiPageSummaryResponse.from(wikiTrashService.restore(Actors.require(actor).userId(), pageId,
                RequestOrigins.of(request)));
    }

    /** 영구 삭제 — ADMIN/OWNER 만. */
    @DeleteMapping("/wiki/trash/{pageId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void purgeWikiPage(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID pageId, HttpServletRequest request) {
        wikiTrashService.purge(Actors.require(actor).userId(), pageId, RequestOrigins.of(request));
    }
}
