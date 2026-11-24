package com.taskflow.wiki.application.port;

import com.taskflow.wiki.application.WikiViews.WikiPageDetailView;
import com.taskflow.wiki.application.WikiViews.WikiPageSummaryView;
import com.taskflow.wiki.domain.WikiPage;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * {@code wiki_pages} 저장소 포트 (스키마 명세 §2.35, ADR-013 §3.2·§3.3). "살아 있는" = 휴지통에 없는({@code deleted_at IS NULL}) 페이지.
 */
public interface WikiPageRepository {

    /** 구조 판정에 쓰는 살아 있는 페이지 한 행 — 잠근 뒤 읽은 값. */
    record TreeNode(UUID id, UUID parentId, int position, long version) {
    }

    /** 살아 있는 페이지(본문 제외). 휴지통·없음이면 empty. */
    Optional<WikiPage> findLive(UUID pageId);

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
}
