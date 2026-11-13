package com.taskflow.attachment.application.port;

import java.util.Collection;
import java.util.Set;

/**
 * 저장 키의 활성 행 묶음 조회 — 고아 파일 정리(P8-T22)용 영속성 포트. 어댑터는 {@code attachments} JDBC 어댑터
 * ({@code JdbcAttachmentRepository}) 다.
 *
 * <p>"활성" = {@code deleted_at IS NULL} 인 행. 소프트 삭제된 행만 있는 키는 활성이 아니다 — D-079 는 소프트 삭제가 커밋된 뒤 파일을
 * 지우므로 그때 남은 파일은 지우기 실패·종료로 남은 고아다.
 */
public interface ActiveStorageKeys {

    /** 한 번에 물을 수 있는 키 수의 상한(쿼리 하나 — {@code IN} 목록 크기). */
    int MAX_BATCH = 500;

    /**
     * 주어진 키 중 활성 행이 있는 키 — 쿼리 하나({@code uq_attachments__storage_key}). 비어 있으면 묻지 않는다.
     *
     * @throws IllegalArgumentException 키가 {@link #MAX_BATCH} 개를 넘는다
     */
    Set<String> activeAmong(Collection<String> storageKeys);
}
