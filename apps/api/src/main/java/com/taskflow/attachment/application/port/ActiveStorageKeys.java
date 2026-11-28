package com.taskflow.attachment.application.port;

import java.util.Collection;
import java.util.Set;

/**
 * 저장 키의 활성 행 묶음 조회 — 고아 파일 정리(P8-T22)용 영속성 포트. 어댑터는 {@code attachments} JDBC 어댑터
 * ({@code JdbcAttachmentRepository}) 다. 두 표 — {@code attachments} ∪ {@code wiki_files}(카드 W7, ADR-013 §3.8 ②) — 를 함께 본다: 위키 파일도
 * 같은 저장소에 같은 키 모양({@code StorageKeys.forAttachment})으로 있으므로, 한 표만 보면 다른 표의 살아 있는 파일이 고아로 지워진다.
 *
 * <p>"활성" = {@code deleted_at IS NULL} 인 행. 소프트 삭제된 행만 있는 키는 활성이 아니다 — D-079 는 소프트 삭제가 커밋된 뒤 파일을
 * 지우므로 그때 남은 파일은 지우기 실패·종료로 남은 고아다.
 */
public interface ActiveStorageKeys {

    /** 한 번에 물을 수 있는 키 수의 상한(쿼리 하나 — {@code IN} 목록 크기). */
    int MAX_BATCH = 500;

    /**
     * 주어진 키 중 활성 행이 있는 키 — 두 표의 {@code UNION} 쿼리 하나({@code uq_attachments__storage_key}·{@code uq_wiki_files__storage_key}).
     * 비어 있으면 묻지 않는다.
     *
     * @throws IllegalArgumentException 키가 {@link #MAX_BATCH} 개를 넘는다
     */
    Set<String> activeAmong(Collection<String> storageKeys);

    /**
     * {@code attachments} 또는 {@code wiki_files} 표에 행이 <b>하나라도</b> 있는가 — 소프트 삭제된 행 포함({@code deleted_at} 으로 거르지 않는다), 쿼리 하나. 고아 파일
     * 정리의 대량 삭제 브레이크(P8-FIX-B8, T22 리뷰 R1): 앱은 첨부 행을 지우지 않고(소프트 삭제만 — 위키 파일 행은 그 페이지의 영구 삭제
     * 때만 지운다) 행이 0 개인데 저장소에 파일이 있으면 잘못된·빈
     * DB 를 가리킨다는 신호다.
     */
    boolean hasAnyRow();
}
