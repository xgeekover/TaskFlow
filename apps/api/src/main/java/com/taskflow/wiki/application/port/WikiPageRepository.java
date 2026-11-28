package com.taskflow.wiki.application.port;

import com.taskflow.wiki.application.WikiViews.WikiPageDetailView;
import com.taskflow.wiki.application.WikiViews.WikiPageSummaryView;
import com.taskflow.wiki.application.WikiViews.WikiTrashEntryView;
import com.taskflow.wiki.domain.WikiPage;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * {@code wiki_pages} 저장소 포트 (스키마 명세 §2.35, ADR-013 §3.2·§3.3). "살아 있는" = 휴지통에 없는({@code deleted_at IS NULL}) 페이지.
 * "휴지통 묶음" = 같은 {@code trash_root_id} 를 가진 페이지들, 그 뿌리는 {@code trash_root_id = id} 인 페이지(휴지통 항목).
 */
public interface WikiPageRepository {

    /** 구조 판정에 쓰는 살아 있는 페이지 한 행 — 잠근 뒤 읽은 값. */
    record TreeNode(UUID id, UUID parentId, int position, long version) {
    }

    /** 휴지통 묶음의 한 페이지 — 잠근 뒤 읽은 값. 뿌리의 {@code parentId} 는 묶음 밖(원래 부모 — 살아 있거나, 휴지통이거나, null). */
    record BundleMember(UUID id, UUID parentId) {
    }

    /** 살아 있는 페이지(본문 제외). 휴지통·없음이면 empty. */
    Optional<WikiPage> findLive(UUID pageId);

    /**
     * 살아 있는 페이지 행 하나를 {@code FOR UPDATE} 로 잠그고 읽는다(본문 제외) — 위키 파일 업로드가 워크스페이스 행을 잠근 <b>뒤에만</b> 부른다
     * (L3a — workspaces 행보다 먼저 wiki_pages 행을 잠그지 않는다). 휴지통·없음이면 empty.
     */
    Optional<WikiPage> lockLive(UUID pageId);

    /** 살아 있는 페이지의 표현(만든 사람·바꾼 사람 이름 포함, 본문 제외). */
    Optional<WikiPageSummaryView> findLiveSummary(UUID pageId);

    /** 살아 있는 페이지의 표현 + 저장된 본문 그대로. */
    Optional<WikiPageDetailView> findLiveDetail(UUID pageId);

    /** 살아 있는 페이지의 지금 {@code version}. */
    OptionalLong findLiveVersion(UUID pageId);

    /** 워크스페이스의 살아 있는 페이지 전부(본문 제외) — 부모(루트 먼저) → {@code position} → {@code id}, SQL 한 문장(NFR-227). */
    List<WikiPageSummaryView> listLive(UUID workspaceId);

    /**
     * 워크스페이스의 살아 있는 페이지 행 전부를 {@code FOR UPDATE} 로 잠그고 읽는다 — 호출자가 워크스페이스 행을 먼저 잠근 뒤(ADR-011 §3.4,
     * ADR-013 §3.3). 부모 → {@code position} → {@code id} 순.
     */
    List<TreeNode> lockLiveTree(UUID workspaceId);

    /** 워크스페이스의 살아 있는 + 휴지통 페이지 수(FR-355 의 2,000 상한이 세는 범위). */
    int countAll(UUID workspaceId);

    /** 새 페이지 행 — {@code content} 는 서버가 쓰는 정규형 본문(DB 기본값 없음 — V10). */
    void insert(WikiPage page, String content);

    /** 형제의 {@code position} 을 바꾼다({@code version} 그대로 — 계약 {@code WikiPageSummary.position}). 비면 아무것도 하지 않는다. */
    void updatePositions(UUID workspaceId, Map<UUID, Integer> positions);

    /** 부모와 자리를 바꾼다 — 이동은 {@code version}·{@code updated_*} 를 바꾸지 않는다(ADR-013 §3.3). */
    void updateParentAndPosition(UUID pageId, UUID parentId, int position);

    /**
     * 제목 바꾸기 — {@code version = expectedVersion} 이고 살아 있을 때만(D-009), {@code version + 1}·바꾼 사람·시각.
     *
     * @return 바뀌었으면 true, 그사이 다른 요청이 바꿨거나 휴지통으로 갔으면 false
     */
    boolean rename(WikiPage renamed, long expectedVersion);

    // ── 본문 (카드 W6 — ADR-013 §3.6) ─────────────────────────────────────────────────────────

    /** 살아 있는 페이지의 저장된 정규형 본문. 휴지통·없음이면 empty. */
    Optional<String> findLiveContent(UUID pageId);

    /**
     * 본문 바꾸기 — {@code version = expectedVersion} 이고 살아 있을 때만(D-009), {@code version + 1}·바꾼 사람·시각.
     *
     * @param canonicalDoc 검증한 정규형 본문(≤ 1,048,576 UTF-8 바이트 — 저장 CHECK 는 마지막 방어선)
     * @return 바뀌었으면 true, 그사이 다른 요청이 바꿨거나 휴지통으로 갔으면 false
     */
    boolean replaceContent(UUID pageId, long expectedVersion, String canonicalDoc, UUID updatedBy, Instant updatedAt);

    // ── 휴지통 (카드 W5 — FR-354, ADR-013 §3.3) ─────────────────────────────────────────────

    /** 휴지통 묶음의 뿌리({@code trash_root_id = id}). 살아 있는 페이지·묶음 안의 뿌리가 아닌 페이지·없음이면 empty. */
    Optional<WikiPage> findTrashRoot(UUID pageId);

    /** 휴지통 항목 하나(계약 {@code WikiTrashEntry}) — 보낸 사람 이름·묶음 페이지 수와 함께. 뿌리가 아니면 empty. */
    Optional<WikiTrashEntryView> findTrashEntry(UUID rootId);

    /** 워크스페이스의 휴지통 묶음 뿌리 전부 — {@code deleted_at} 내림차순 → {@code id} 내림차순, SQL 한 문장(페이지 수는 상관 부분 질의). */
    List<WikiTrashEntryView> listTrash(UUID workspaceId);

    /**
     * 묶음의 페이지 전부(뿌리 포함)를 {@code FOR UPDATE} 로 잠그고 읽는다 — 호출자가 워크스페이스 행을 먼저 잠근 뒤(ADR-013 §3.3). 뿌리가 아니면
     * 빈 목록.
     */
    List<BundleMember> lockBundle(UUID workspaceId, UUID rootId);

    /**
     * 살아 있는 페이지들을 한 묶음으로 휴지통에 — 세 컬럼을 함께({@code ck_wiki_pages__deleted_triple}), {@code trash_root_id = rootId}.
     * {@code version}·{@code updated_*} 는 그대로(README §17.5).
     */
    void trash(UUID workspaceId, UUID rootId, List<UUID> pageIds, UUID actorId, Instant deletedAt);

    /**
     * 묶음을 되돌린다 — 뿌리를 {@code parentId}(null = 루트) 아래 {@code position} 에 두고, 묶음 전체의 세 컬럼을 비운다. {@code version}·
     * {@code updated_*} 는 그대로(README §17.5).
     *
     * @param pageCount 잠근 묶음의 페이지 수 — 되돌린 행 수와 다르면 실패(롤백)
     */
    void restore(UUID workspaceId, UUID rootId, UUID parentId, int position, int pageCount);

    /**
     * 영구 삭제 ② — 부모가 {@code purgedPageIds} 안인 <b>다른</b> 휴지통 묶음의 뿌리를 루트로({@code parent_id = NULL}). 페이지를 지우기 전에
     * 부른다(RESTRICT 자기 FK — INV-48, C2-1).
     *
     * @return 루트로 옮긴 묶음 수
     */
    int detachOtherBundles(UUID workspaceId, UUID rootId, List<UUID> purgedPageIds);

    /** 영구 삭제 ③ — 묶음의 뿌리가 아닌 페이지들을 지운다. 호출자가 잎부터(깊은 층부터) 층마다 부른다. 지운 행 수가 다르면 실패. */
    void deleteBundlePages(UUID workspaceId, UUID rootId, List<UUID> pageIds);

    /**
     * 영구 삭제 ④ — 묶음에 뿌리만 남았을 때: 뿌리의 세 컬럼을 한 UPDATE 로 비운 뒤(자기 FK {@code trash_root_id = id} 도 RESTRICT 가 참조로
     * 센다 — INV-48 실측) DELETE 한다.
     */
    void deleteTrashRoot(UUID workspaceId, UUID rootId);
}
