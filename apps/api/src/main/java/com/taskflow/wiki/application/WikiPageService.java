package com.taskflow.wiki.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.wiki.application.WikiViews.WikiPageDetailView;
import com.taskflow.wiki.application.WikiViews.WikiPageSummaryView;
import com.taskflow.wiki.application.port.WikiPageRepository;
import com.taskflow.wiki.domain.WikiPage;
import com.taskflow.wiki.domain.WikiSiblingOrder;
import com.taskflow.wiki.domain.WikiTitles;
import com.taskflow.wiki.domain.WikiTreeRules;
import com.taskflow.workspace.application.WorkspaceAccessService;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 위키 페이지 트리 — 목록·생성·조회·이름 바꾸기·이동 (계약 {@code listWikiPages}·{@code createWikiPage}·{@code getWikiPage}·
 * {@code updateWikiPage}·{@code moveWikiPage}, FR-350~353·FR-355·FR-356, D-123, ADR-013 §3.3).
 *
 * <p>권한: 워크스페이스 구성원이면 다섯 오퍼레이션 모두(MEMBER 이상 — FR-364). 비구성원은 404(무작위 ID 와 같은 본문 — D-010).
 *
 * <p><b>구조 변경</b>(생성·이동): {@link WorkspaceAccessService#lockForUpdate} → 다시 판정(구성원) → 살아 있는 페이지 행 전부 {@code FOR UPDATE}
 * → 판정 → 쓰기. 워크스페이스 행이 먼저(ADR-011 §3.4 의 잠금 순서), 그래서 같은 워크스페이스의 구조 변경은 하나씩 돌고 판정은 잠근 뒤 읽은 최신
 * 트리로 한다(READ COMMITTED — D-042). 동시 이동이 순환을 만들 수 없다(AC-358).
 *
 * <p><b>판정 순서</b>(Queen 결정 R2 — 생성·이동 같다, README §17.5): 요청 형식 400 → 페이지·워크스페이스 접근 404 → {@code parentId} 가 살아 있는
 * 같은 워크스페이스 페이지가 아님 404 → {@code afterPageId} 가 대상 부모의 살아 있는 자식이 아님 409 {@code VERSION_CONFLICT}(트리가 낡았다 — 먼저)
 * → 이동만: 자기 뒤({@code afterPageId = pageId} — R3)·자기 아래·자손 아래 422 {@code WIKI_MOVE_INVALID} → 결과 깊이 10 초과, 생성은 그다음
 * 페이지 2,000 422 {@code LIMIT_EXCEEDED}.
 *
 * <p><b>version</b>: 이름 바꾸기만 {@code version + 1}(D-009). 이동·형제 다시 매기기는 어느 페이지의 {@code version}·{@code updatedAt}·
 * {@code updatedBy} 도 바꾸지 않는다(ADR-013 §3.3, README §17.4-4).
 */
@Service
public class WikiPageService {

    /** 새 페이지의 본문 — 서버가 쓴다(DB 기본값 없음 — V10, 계약 {@code createWikiPage}, Queen 결정 R1). */
    public static final String EMPTY_DOCUMENT = "{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\"}]}";

    /**
     * 생성의 409 에 싣는 {@code currentVersion} — 아직 없는 페이지라 가리킬 판이 없어 새 페이지의 첫 판(0)을 쓴다(README §17.5-5 — 화면은
     * 이 값을 쓰지 않고 트리를 다시 받는다).
     */
    static final long CREATE_CONFLICT_VERSION = 0;

    private final WikiPageRepository pages;
    private final WikiPageAccess access;
    private final WorkspaceAccessService workspaceAccess;
    private final IdGenerator idGenerator;
    private final Clock clock;

    WikiPageService(WikiPageRepository pages, WikiPageAccess access, WorkspaceAccessService workspaceAccess,
            IdGenerator idGenerator, Clock clock) {
        this.pages = pages;
        this.access = access;
        this.workspaceAccess = workspaceAccess;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    /** 살아 있는 페이지 전부(본문 없음) — 부모(루트 먼저) → {@code position} → {@code id}, SQL 한 문장. 비구성원 404. */
    @Transactional(readOnly = true)
    public List<WikiPageSummaryView> list(UUID actorId, UUID workspaceId) {
        workspaceAccess.requireMember(actorId, workspaceId);
        return pages.listLive(workspaceId);
    }

    /**
     * 페이지 만들기 — {@code parentId} null 이면 루트, {@code afterPageId} null 이면 형제의 맨 뒤. 형제를 0..n−1 로 다시 매긴다.
     *
     * @throws DomainException 400(제목) · 404(워크스페이스·부모) · 409(afterPageId) · 422 {@code LIMIT_EXCEEDED}(깊이·페이지 수)
     */
    @Transactional
    public WikiPageDetailView create(UUID actorId, UUID workspaceId, String rawTitle, UUID parentId, UUID afterPageId) {
        String title = WikiTitles.requireValid(rawTitle, "title");
        workspaceAccess.requireMember(actorId, workspaceId);
        workspaceAccess.lockForUpdate(workspaceId);
        workspaceAccess.requireMember(actorId, workspaceId);
        WikiTree tree = WikiTree.of(pages.lockLiveTree(workspaceId));
        if (parentId != null && !tree.contains(parentId)) {
            throw WikiPageAccess.notFound();
        }
        if (afterPageId != null && !tree.isChildOf(afterPageId, parentId)) {
            throw staleTree(CREATE_CONFLICT_VERSION);
        }
        WikiTreeRules.requireCreatableUnder(tree.parentById(), parentId);
        WikiTreeRules.requireBelowPageLimit(pages.countAll(workspaceId));

        UUID id = idGenerator.newId();
        List<UUID> siblings = tree.childrenOf(parentId);
        List<UUID> order = afterPageId == null ? WikiSiblingOrder.append(siblings, id)
                : WikiSiblingOrder.insertAfter(siblings, id, afterPageId);
        WikiPage page = WikiPage.create(id, workspaceId, parentId, order.indexOf(id), title, actorId, clock.instant());
        pages.updatePositions(workspaceId, tree.changedPositions(order));
        pages.insert(page, EMPTY_DOCUMENT);
        return pages.findLiveDetail(id).orElseThrow();
    }

    /** 페이지와 저장된 본문 그대로. 휴지통·없음·비구성원 404(같은 본문). */
    @Transactional(readOnly = true)
    public WikiPageDetailView get(UUID actorId, UUID pageId) {
        WikiPageDetailView detail = pages.findLiveDetail(pageId).orElseThrow(WikiPageAccess::notFound);
        access.requireMemberOf(actorId, detail.page().workspaceId());
        return detail;
    }

    /**
     * 제목 바꾸기 — {@code version} 필수, 낡으면 409 이고 아무것도 바꾸지 않는다(D-009). 같은 제목이면 바꾸지 않고 200({@code version} 그대로 —
     * 팀·프로젝트 수정과 같다). 구조 변경이 아니라 워크스페이스를 잠그지 않는다 — {@code version} 조건 UPDATE.
     *
     * @throws DomainException 400(제목) · 404 · 409 {@code VERSION_CONFLICT}
     */
    @Transactional
    public WikiPageSummaryView rename(UUID actorId, UUID pageId, long version, String rawTitle) {
        String title = WikiTitles.requireValid(rawTitle, "title");
        WikiPage page = access.requireLivePage(actorId, pageId);
        if (page.version() != version) {
            throw versionConflict(page.version());
        }
        if (!title.equals(page.title())) {
            WikiPage renamed = page.rename(title, actorId, clock.instant());
            if (!pages.rename(renamed, version)) {
                long latest = pages.findLiveVersion(pageId).orElseThrow(WikiPageAccess::notFound);
                throw versionConflict(latest);
            }
        }
        return pages.findLiveSummary(pageId).orElseThrow(WikiPageAccess::notFound);
    }

    /**
     * 페이지(와 하위 트리)를 {@code parentId}(null = 루트) 아래 {@code afterPageId}(null = 맨 앞) 바로 뒤로. 원래·대상 형제를 다시 매긴다.
     *
     * @throws DomainException 404(페이지·부모) · 409(afterPageId — {@code currentVersion} = 옮기는 페이지의 지금 판) ·
     *                         422 {@code WIKI_MOVE_INVALID}(자기 뒤·자기 아래·자손 아래) · 422 {@code LIMIT_EXCEEDED}(결과 깊이)
     */
    @Transactional
    public WikiPageSummaryView move(UUID actorId, UUID pageId, UUID parentId, UUID afterPageId) {
        WikiPage page = access.requireLivePage(actorId, pageId);
        UUID workspaceId = page.workspaceId();
        workspaceAccess.lockForUpdate(workspaceId);
        access.requireMemberOf(actorId, workspaceId);
        WikiTree tree = WikiTree.of(pages.lockLiveTree(workspaceId));
        if (!tree.contains(pageId) || (parentId != null && !tree.contains(parentId))) {
            throw WikiPageAccess.notFound();
        }
        if (afterPageId != null && !tree.isChildOf(afterPageId, parentId)) {
            throw staleTree(tree.versionOf(pageId));
        }
        if (pageId.equals(afterPageId)) {
            throw new DomainException(ErrorCode.WIKI_MOVE_INVALID, ErrorCode.WIKI_MOVE_INVALID.defaultDetail());
        }
        WikiTreeRules.requireMovable(tree.parentById(), pageId, parentId);

        UUID oldParentId = tree.parentOf(pageId);
        Map<UUID, Integer> positions = new LinkedHashMap<>();
        if (!Objects.equals(oldParentId, parentId)) {
            positions.putAll(tree.changedPositions(without(tree.childrenOf(oldParentId), pageId)));
        }
        List<UUID> order = WikiSiblingOrder.insertAfter(without(tree.childrenOf(parentId), pageId), pageId, afterPageId);
        positions.putAll(tree.changedPositions(order));
        positions.remove(pageId);
        pages.updatePositions(workspaceId, positions);
        pages.updateParentAndPosition(pageId, parentId, order.indexOf(pageId));
        return pages.findLiveSummary(pageId).orElseThrow();
    }

    private static List<UUID> without(List<UUID> ids, UUID excluded) {
        List<UUID> copy = new ArrayList<>(ids);
        copy.remove(excluded);
        return copy;
    }

    private static DomainException versionConflict(long currentVersion) {
        return DomainException.versionConflict("The wiki page was modified by another request.", currentVersion);
    }

    /** {@code afterPageId} 가 대상 부모의 살아 있는 자식이 아님 — 화면의 트리가 낡았다(다시 받는다, D-123). */
    private static DomainException staleTree(long currentVersion) {
        return DomainException.versionConflict("The wiki tree was changed by another request.", currentVersion);
    }
}
