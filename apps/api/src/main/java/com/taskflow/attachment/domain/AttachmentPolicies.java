package com.taskflow.attachment.domain;

/**
 * 첨부 개수 상한 (D-048 A-23·D-049, 계약 README §4.1 — 앱 강제, 넘으면 422 {@code LIMIT_EXCEEDED}). 둘 다 <b>삭제되지 않은</b> 첨부를
 * 센다. 동시 업로드가 경쟁해도 넘지 않게 Task 행(·댓글 행)을 잠근 뒤 센다(ADR-011 §3.4).
 */
public final class AttachmentPolicies {

    /** Task 하나의 첨부 — <b>그 Task 의 댓글 첨부 포함</b>(README §17.4-15: {@code listTaskAttachments} 가 댓글 첨부까지 돌려주므로). */
    public static final int MAX_PER_TASK = 100;

    /** 댓글 하나의 첨부. 댓글 첨부 업로드는 이것과 {@link #MAX_PER_TASK} 를 모두 검사한다. */
    public static final int MAX_PER_COMMENT = 10;

    /** 위키 페이지 하나의 살아 있는(소프트 삭제되지 않은) 위키 파일 — FR-355, ADR-013 §3.8. */
    public static final int MAX_PER_WIKI_PAGE = 100;

    private AttachmentPolicies() {
    }
}
