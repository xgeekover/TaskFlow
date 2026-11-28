package com.taskflow.wiki.infrastructure.files;

import com.taskflow.attachment.application.WikiFileService;
import com.taskflow.wiki.application.port.WikiPurgeFileCleanup;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * 영구 삭제의 파일 단계 (ADR-013 §3.3 ①·⑤ — 카드 W7, W5 의 자리 표시 구현을 바꿨다): attachment 의 {@link WikiFileService#purgeByPages} 가 묶음
 * 페이지의 {@code wiki_files} 행을 <b>호출자의 트랜잭션 안에서</b> 모두 지우고(페이지 FK 가 RESTRICT 라 페이지보다 먼저), 저장 파일은 그 트랜잭션이
 * <b>커밋된 뒤</b> 지운다(D-078 — 롤백이면 행·파일 모두 남는다).
 */
@Component
class WikiFilePurgeCleanup implements WikiPurgeFileCleanup {

    private final WikiFileService files;

    WikiFilePurgeCleanup(WikiFileService files) {
        this.files = files;
    }

    @Override
    public void purgeFilesOf(UUID workspaceId, List<UUID> pageIds) {
        files.purgeByPages(workspaceId, pageIds);
    }
}
