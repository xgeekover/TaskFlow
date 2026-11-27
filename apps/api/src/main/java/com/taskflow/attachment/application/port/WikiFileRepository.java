package com.taskflow.attachment.application.port;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * {@code wiki_files} 저장소 포트 (스키마 명세 §2.36, ADR-013 §3.8 — D-125). 카드 W6 은 본문의 파일 참조 판정에 쓰는 <b>읽기 하나</b>만 들인다 —
 * 업로드·목록·삭제·영구 삭제는 카드 W7 이 넓힌다.
 */
public interface WikiFileRepository {

    /**
     * 주어진 ID 중 {@code wiki_files} 에 행이 있는 것의 워크스페이스(삭제 여부 무관). 없는 ID 는 결과에 없다.
     *
     * @return 파일 ID → 워크스페이스 ID
     */
    Map<UUID, UUID> workspaceOf(Collection<UUID> fileIds);
}
