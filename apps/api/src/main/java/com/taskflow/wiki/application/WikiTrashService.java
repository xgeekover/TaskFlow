package com.taskflow.wiki.application;

import com.taskflow.shared.application.AuditEntry;
import com.taskflow.shared.application.AuditLogService;
import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.domain.AuditEventType;
import com.taskflow.shared.domain.AuditTargetType;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.wiki.application.WikiViews.WikiPageSummaryView;
import com.taskflow.wiki.application.WikiViews.WikiTrashEntryView;
import com.taskflow.wiki.application.port.WikiPageRepository;
import com.taskflow.wiki.application.port.WikiPurgeFileCleanup;
import com.taskflow.wiki.domain.WikiPage;
import com.taskflow.wiki.domain.WikiTreeRules;
import com.taskflow.workspace.application.WorkspaceAccessService;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceMembership;
import com.taskflow.workspace.domain.WorkspaceRole;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 위키 휴지통 — 보내기·목록·복원·영구 삭제 (계약 {@code trashWikiPage}·{@code listWikiTrash}·{@code restoreWikiPage}·{@code purgeWikiPage},
 * 카드 W5, FR-354·FR-364·FR-365, ADR-013 §3.3·§3.4).
 *
 * <p><b>역할</b>(FR-364): 보내기 = 그 페이지를 만든 사람 또는 ADMIN/OWNER, 복원 = 그 묶음을 보낸 사람 또는 ADMIN/OWNER, 영구 삭제 = ADMIN/OWNER,
 * 목록 = 구성원. 비구성원은 404(무작위 ID 와 같은 본문 — D-010), 역할이 모자란 구성원은 403 {@code ACCESS_DENIED}.
 *
 * <p><b>판정 순서</b>(README §2.2): 요청 형식 400 → 접근 404 → 역할 403 → (잠금) → 다시 404·403(그사이 빠졌거나 강등됐거나 묶음이 바뀌었다) →
 * 보내기만 409 {@code VERSION_CONFLICT}(뿌리 페이지의 {@code version}). 셋 다 구조 변경이라 W4 의 생성·이동과 같은 잠금을 쓴다:
 * {@link WorkspaceAccessService#lockForUpdate} → 관련 페이지 행 {@code FOR UPDATE}(ADR-013 §3.3, architecture-overview §7.3 L3a).
 *
 * <p><b>version</b>(README §17.5): 보내기·복원은 어느 페이지의 {@code version}·{@code updatedAt}·{@code updatedBy} 도 바꾸지 않는다(이동과
 * 같다 — 제목·본문이 바뀌지 않고, 휴지통의 페이지는 편집할 수 없어 그사이 잃을 쓰기가 없다). 멱등이 아니다(Queen 결정 R4 — 다시 보내면 404).
 *
 * <p>감사 로그(FR-365): {@code WIKI_PAGE_TRASHED}·{@code WIKI_PAGE_RESTORED}·{@code WIKI_PAGE_PURGED} — 대상은 묶음의 뿌리, 제목·본문 없음.
 */
@Service
public class WikiTrashService {

    private final WikiPageRepository pages;
    private final WikiPageAccess access;
    private final WorkspaceAccessService workspaceAccess;
    private final WikiPurgeFileCleanup fileCleanup;
    private final AuditLogService audit;
    private final Clock clock;

    WikiTrashService(WikiPageRepository pages, WikiPageAccess access, WorkspaceAccessService workspaceAccess,
            WikiPurgeFileCleanup fileCleanup, AuditLogService audit, Clock clock) {
        this.pages = pages;
        this.access = access;
        this.workspaceAccess = workspaceAccess;
        this.fileCleanup = fileCleanup;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * 페이지와 그 살아 있는 자손 전부를 한 묶음({@code trash_root_id} = 이 페이지)으로 휴지통에. 남은 형제를 0..n−1 로 다시 매긴다. 이미 따로
     * 휴지통에 있던 아래 묶음은 그대로 따로 남는다.
     *
     * @throws DomainException 404(없음·휴지통·비구성원) · 403(만든 사람도 ADMIN/OWNER 도 아님) · 409 {@code VERSION_CONFLICT}
     */
    @Transactional
    public WikiTrashEntryView trash(UUID actorId, UUID pageId, long version, RequestOrigin origin) {
        WikiPage page = pages.findLive(pageId).orElseThrow(WikiPageAccess::notFound);
        UUID workspaceId = page.workspaceId();
        requireMayTrash(actorId, page, access.requireMembership(actorId, workspaceId));
        workspaceAccess.lockForUpdate(workspaceId);
        requireMayTrash(actorId, page, access.requireMembership(actorId, workspaceId)); // 잠근 뒤 다시 — 그사이 빠졌거나 강등됐을 수 있다
        WikiTree tree = WikiTree.of(pages.lockLiveTree(workspaceId));
        if (!tree.contains(pageId)) {
            throw WikiPageAccess.notFound(); // 그사이 (조상과 함께) 휴지통으로 갔다
        }
        long current = tree.versionOf(pageId);
        if (current != version) {
            throw DomainException.versionConflict("The wiki page was modified by another request.", current);
        }
        List<UUID> bundle = tree.subtreeOf(pageId);
        UUID parentId = tree.parentOf(pageId);
        pages.trash(workspaceId, pageId, bundle, actorId, clock.instant());
        pages.updatePositions(workspaceId, tree.changedPositions(without(tree.childrenOf(parentId), pageId)));
        audit.record(AuditEntry.of(AuditEventType.WIKI_PAGE_TRASHED, actorId)
                .inWorkspace(workspaceId)
                .target(AuditTargetType.WIKI_PAGE, pageId)
                .with("pageCount", bundle.size()), origin);
        return pages.findTrashEntry(pageId).orElseThrow();
    }

    /** 휴지통 묶음의 뿌리 전부 — {@code deletedAt} 내림차순 → {@code id} 내림차순. 비구성원 404. */
    @Transactional(readOnly = true)
    public List<WikiTrashEntryView> list(UUID actorId, UUID workspaceId) {
        workspaceAccess.requireMember(actorId, workspaceId);
        return pages.listTrash(workspaceId);
    }

    /**
     * 묶음을 되돌린다 — 원래 부모가 살아 있고 결과 깊이가 {@value WikiTreeRules#MAX_DEPTH} 이하면 그 아래 맨 뒤, 아니면 루트의 맨 뒤. 묶음 안의
     * 모양·순서는 그대로다.
     *
     * @throws DomainException 404(휴지통 항목이 아님·비구성원) · 403(보낸 사람도 ADMIN/OWNER 도 아님)
     */
    @Transactional
    public WikiPageSummaryView restore(UUID actorId, UUID pageId, RequestOrigin origin) {
        WikiPage root = pages.findTrashRoot(pageId).orElseThrow(WikiPageAccess::notFound);
        UUID workspaceId = root.workspaceId();
        requireMayRestore(actorId, root, access.requireMembership(actorId, workspaceId));
        workspaceAccess.lockForUpdate(workspaceId);
        WorkspaceMembership membership = access.requireMembership(actorId, workspaceId);
        // 잠근 뒤 다시 읽는다 — 그사이 복원·영구 삭제됐거나, 복원된 뒤 다른 사람이 다시 보냈을 수 있다(보낸 사람이 바뀐다)
        WikiPage lockedRoot = pages.findTrashRoot(pageId).orElseThrow(WikiPageAccess::notFound);
        requireMayRestore(actorId, lockedRoot, membership);
        WikiTree tree = WikiTree.of(pages.lockLiveTree(workspaceId));
        WikiTrashBundle bundle = WikiTrashBundle.of(pageId, pages.lockBundle(workspaceId, pageId));
        if (bundle.isEmpty()) {
            throw WikiPageAccess.notFound();
        }
        UUID originalParentId = bundle.originalParentId();
        boolean underOriginalParent = originalParentId != null && tree.contains(originalParentId)
                && WikiTreeRules.fitsUnder(tree.parentById(), originalParentId, bundle.height());
        UUID parentId = underOriginalParent ? originalParentId : null;
        pages.restore(workspaceId, pageId, parentId, tree.childrenOf(parentId).size(), bundle.pageCount());
        audit.record(AuditEntry.of(AuditEventType.WIKI_PAGE_RESTORED, actorId)
                .inWorkspace(workspaceId)
                .target(AuditTargetType.WIKI_PAGE, pageId)
                .with("pageCount", bundle.pageCount())
                .with("toRoot", originalParentId != null && !underOriginalParent), origin);
        return pages.findLiveSummary(pageId).orElseThrow();
    }

    /**
     * 묶음을 되돌릴 수 없게 지운다 — 한 트랜잭션, 순서는 ADR-013 §3.3(INV-48 실측): ① 묶음 페이지의 위키 파일(카드 W7 의 자리 —
     * {@link WikiPurgeFileCleanup}) → ② 부모가 이 묶음 안인 다른 휴지통 묶음을 루트로(C2-1 — 페이지를 지우기 전에) → ③ 뿌리 아래 페이지를 잎부터
     * (깊은 층부터) → ④ 뿌리의 휴지통 세 컬럼을 한 UPDATE 로 비우고 DELETE → ⑤ 커밋 뒤 저장된 파일 삭제(D-078 — W7 의 자리).
     *
     * @throws DomainException 404(휴지통 항목이 아님·비구성원) · 403(ADMIN/OWNER 아님)
     */
    @Transactional
    public void purge(UUID actorId, UUID pageId, RequestOrigin origin) {
        WikiPage root = pages.findTrashRoot(pageId).orElseThrow(WikiPageAccess::notFound);
        UUID workspaceId = root.workspaceId();
        requireMayPurge(access.requireMembership(actorId, workspaceId));
        workspaceAccess.lockForUpdate(workspaceId);
        requireMayPurge(access.requireMembership(actorId, workspaceId)); // 잠근 뒤 다시 — 그사이 강등됐을 수 있다
        WikiTrashBundle bundle = WikiTrashBundle.of(pageId, pages.lockBundle(workspaceId, pageId));
        if (bundle.isEmpty()) {
            throw WikiPageAccess.notFound(); // 그사이 복원·영구 삭제됐다
        }
        List<UUID> pageIds = bundle.pageIds();
        fileCleanup.purgeFilesOf(workspaceId, pageIds);
        int detached = pages.detachOtherBundles(workspaceId, pageId, pageIds);
        for (List<UUID> level : bundle.levelsBelowRootDeepestFirst()) {
            pages.deleteBundlePages(workspaceId, pageId, level);
        }
        pages.deleteTrashRoot(workspaceId, pageId);
        audit.record(AuditEntry.of(AuditEventType.WIKI_PAGE_PURGED, actorId)
                .inWorkspace(workspaceId)
                .target(AuditTargetType.WIKI_PAGE, pageId)
                .with("pageCount", bundle.pageCount())
                .with("detachedBundles", detached), origin);
    }

    // ── 역할 표 (FR-364 — ADR-013 §3.4) ─────────────────────────────────────────────────────

    private static void requireMayTrash(UUID actorId, WikiPage page, WorkspaceMembership membership) {
        if (!isAdmin(membership) && !page.createdBy().equals(actorId)) {
            throw WikiPageAccess.accessDenied();
        }
    }

    private static void requireMayRestore(UUID actorId, WikiPage root, WorkspaceMembership membership) {
        if (!isAdmin(membership) && !actorId.equals(root.deletedBy())) {
            throw WikiPageAccess.accessDenied();
        }
    }

    private static void requireMayPurge(WorkspaceMembership membership) {
        if (!isAdmin(membership)) {
            throw WikiPageAccess.accessDenied();
        }
    }

    private static boolean isAdmin(WorkspaceMembership membership) {
        return membership.role().isAtLeast(WorkspaceRole.ADMIN);
    }

    private static List<UUID> without(List<UUID> ids, UUID excluded) {
        List<UUID> copy = new ArrayList<>(ids);
        copy.remove(excluded);
        return copy;
    }
}
