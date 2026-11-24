package com.taskflow.wiki.application.port;

import java.util.List;
import java.util.UUID;

/**
 * 영구 삭제의 파일 단계 — <b>카드 W7 이 채우는 자리</b> (ADR-013 §3.3 영구 삭제 순서 ①·⑤, FR-354, D-078·D-125).
 *
 * <p>{@code purgeWikiPage} 는 묶음 페이지를 지우기 전에 같은 트랜잭션 안에서 이것을 부른다. W7 의 구현은 attachment 의 위키 파일 서비스로
 * ① 그 페이지들의 {@code wiki_files} 행을 지우고(페이지 FK 가 RESTRICT 라 먼저), ⑤ 저장된 파일은 <b>커밋 뒤</b> 지우도록 예약한다(롤백이면
 * 남긴다 — D-078). W5 의 구현({@code PendingWikiPurgeFileCleanup})은 아무것도 하지 않는다: W7 전에는 어떤 API 도 {@code wiki_files} 행을
 * 만들지 않고, 혹시 행이 있으면 {@code fk_wiki_files__wiki_pages} 가 페이지 DELETE 를 막아 영구 삭제 전체가 롤백된다(실패하면 닫힌다 —
 * 파일·행이 고아가 되지 않는다).
 */
public interface WikiPurgeFileCleanup {

    /**
     * @param workspaceId 묶음의 워크스페이스
     * @param pageIds     영구 삭제하는 묶음의 페이지 전부(뿌리 포함)
     */
    void purgeFilesOf(UUID workspaceId, List<UUID> pageIds);
}
