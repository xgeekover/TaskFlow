package com.taskflow.attachment.application;

import com.taskflow.attachment.application.port.WikiFileRepository;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 위키 파일 읽기 전용 조회 (ADR-013 §3.7·§3.8, D-125 — 카드 W6). wiki 가 본문에 새로 넣은 파일 참조(링크 href·이미지 src 의
 * {@code /api/v1/wiki/files/{id}/…})가 같은 워크스페이스의 위키 파일인지 판정할 때 쓴다. 권한 판정은 하지 않는다 — 호출자(wiki)가 페이지 접근을
 * 이미 판정했다. attachment 는 위키 페이지가 무엇인지 모른다.
 */
@Service
public class WikiFileQueryService {

    private final WikiFileRepository files;

    WikiFileQueryService(WikiFileRepository files) {
        this.files = files;
    }

    /**
     * 파일 ID → 그 파일의 워크스페이스 ID. 파일의 상태(소프트 삭제)와 무관하고, 행이 없는 ID(무작위·영구 삭제)는 결과에 없다.
     */
    @Transactional(readOnly = true)
    public Map<UUID, UUID> workspaceOf(Collection<UUID> fileIds) {
        return fileIds.isEmpty() ? Map.of() : files.workspaceOf(fileIds);
    }
}
