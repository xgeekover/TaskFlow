package com.taskflow.wiki.infrastructure.files;

import com.taskflow.wiki.application.port.WikiPurgeFileCleanup;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * W5 의 자리 표시 구현 — 아무것도 하지 않는다. <b>카드 W7 이 바꾼다</b>: attachment 의 위키 파일 서비스로 묶음 페이지의 {@code wiki_files} 행을
 * 지우고 커밋 뒤 파일을 지운다({@link WikiPurgeFileCleanup} — ADR-013 §3.3 ①·⑤). 그 전에는 {@code wiki_files} 행을 만드는 API 가 없다.
 */
@Component
class PendingWikiPurgeFileCleanup implements WikiPurgeFileCleanup {

    @Override
    public void purgeFilesOf(UUID workspaceId, List<UUID> pageIds) {
        // W7: 위키 파일 행 삭제 + 커밋 뒤 파일 삭제(D-078). W5 에는 위키 파일이 없다.
    }
}
