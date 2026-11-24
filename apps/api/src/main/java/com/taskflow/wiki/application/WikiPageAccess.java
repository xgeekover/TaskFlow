package com.taskflow.wiki.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.wiki.application.port.WikiPageRepository;
import com.taskflow.wiki.domain.WikiPage;
import com.taskflow.workspace.application.WorkspaceAccessService;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceMembership;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * 위키 페이지 경로({@code /wiki/pages/{pageId}…})의 접근 판정 — 페이지가 속한 워크스페이스의 구성원인지 본다(FR-364, D-013). 페이지가 없거나
 * 휴지통에 있거나 행위자가 그 워크스페이스의 구성원이 아니면 <b>같은</b> 404(같은 {@code detail} 까지 — 무작위 ID 와 구별되지 않는다, D-010·AC-356).
 * W4 의 다섯 오퍼레이션은 구성원이면 된다(MEMBER 이상). 역할 403 은 W5 의 휴지통·복원·영구 삭제부터({@link WikiTrashService} — 역할 표
 * FR-364).
 */
@Component
class WikiPageAccess {

    private final WikiPageRepository pages;
    private final WorkspaceAccessService workspaceAccess;

    WikiPageAccess(WikiPageRepository pages, WorkspaceAccessService workspaceAccess) {
        this.pages = pages;
        this.workspaceAccess = workspaceAccess;
    }

    /** @throws DomainException 404 — 살아 있는 페이지가 없거나 행위자가 그 워크스페이스 구성원이 아닐 때 */
    WikiPage requireLivePage(UUID actorId, UUID pageId) {
        WikiPage page = pages.findLive(pageId).orElseThrow(WikiPageAccess::notFound);
        requireMemberOf(actorId, page.workspaceId());
        return page;
    }

    /** @throws DomainException 404(페이지 없음과 같은 본문) — 행위자가 그 워크스페이스 구성원이 아닐 때 */
    void requireMemberOf(UUID actorId, UUID workspaceId) {
        requireMembership(actorId, workspaceId);
    }

    /**
     * 행위자의 그 워크스페이스 멤버십(역할 판정용).
     *
     * @throws DomainException 404(페이지 없음과 같은 본문) — 구성원이 아닐 때
     */
    WorkspaceMembership requireMembership(UUID actorId, UUID workspaceId) {
        return workspaceAccess.membership(actorId, workspaceId).orElseThrow(WikiPageAccess::notFound);
    }

    static DomainException notFound() {
        return new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "Wiki page was not found.");
    }

    /** 구성원이지만 역할 표(FR-364)가 허락하지 않는다 — 403. */
    static DomainException accessDenied() {
        return new DomainException(ErrorCode.ACCESS_DENIED, ErrorCode.ACCESS_DENIED.defaultDetail());
    }
}
