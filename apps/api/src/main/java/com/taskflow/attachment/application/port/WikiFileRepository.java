package com.taskflow.attachment.application.port;

import com.taskflow.attachment.domain.WikiFile;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * {@code wiki_files} 저장소 포트 (스키마 명세 §2.36, ADR-013 §3.8 — D-125). W6 이 본문의 파일 참조 판정에 쓰는 읽기 하나({@link #workspaceOf})를
 * 들였고, W7 이 업로드·목록·삭제·영구 삭제로 넓혔다. 워크스페이스 첨부 용량의 합은 두 표를 함께 세는
 * {@link AttachmentRepository#sumActiveSizeByWorkspace} 에 있고, 고아 정리의 활성 키는 {@link ActiveStorageKeys} 가 두 표를 함께 본다.
 */
public interface WikiFileRepository {

    /**
     * 주어진 ID 중 {@code wiki_files} 에 행이 있는 것의 워크스페이스(삭제 여부 무관). 없는 ID 는 결과에 없다.
     *
     * @return 파일 ID → 워크스페이스 ID
     */
    Map<UUID, UUID> workspaceOf(Collection<UUID> fileIds);

    void insert(WikiFile file);

    /** 삭제되지 않은 위키 파일 하나(잠그지 않음). 없거나 삭제됐으면 비어 있다. */
    Optional<WikiFile> findActive(UUID fileId);

    /** 그 페이지의 삭제되지 않은 위키 파일 전부 — {@code createdAt} 내림차순 → {@code id} 내림차순(계약 {@code listWikiPageFiles}). */
    List<WikiFile> listActiveByPage(UUID workspaceId, UUID pageId);

    /** 그 페이지의 삭제되지 않은 위키 파일 수. */
    int countActiveByPage(UUID workspaceId, UUID pageId);

    /** 소프트 삭제 — 아직 삭제되지 않은 경우에만({@code deleted_at IS NULL} 조건). 바뀌었으면 true. */
    boolean softDelete(UUID fileId, UUID deletedBy, Instant deletedAt);

    /**
     * 그 페이지들의 위키 파일 행을 <b>모두</b>(소프트 삭제된 것 포함) 잠그고({@code FOR UPDATE}) 지운 뒤, 지운 행을 돌려준다 — 영구 삭제 ①
     * (ADR-013 §3.3). 같은 워크스페이스의 행만.
     */
    List<WikiFile> deleteByPages(UUID workspaceId, Collection<UUID> pageIds);
}
