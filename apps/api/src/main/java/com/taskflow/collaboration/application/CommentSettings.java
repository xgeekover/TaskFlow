package com.taskflow.collaboration.application;

/**
 * collaboration 설정값 (application 이 쓰는 값 — 설정 바인딩은 infrastructure 가 한다).
 *
 * @param replyPreviewSize 댓글 목록({@code listComments})이 스레드마다 싣는 대댓글 수 — 작성순({@code createdAt} → {@code id}) 앞쪽부터,
 *                         삭제 자리 표시 포함(D-080 응답 상한, 기본 {@value #DEFAULT_REPLY_PREVIEW_SIZE}). 나머지는
 *                         {@code listCommentReplies} 가 페이지로 준다. 1 ~ {@value #MAX_REPLY_PREVIEW_SIZE} — 0 이하는 스레드가 비어 보이고,
 *                         {@value #MAX_REPLY_PREVIEW_SIZE} 를 넘기면 응답 상한이 대댓글 상한 500 쪽으로 되돌아가므로(P6-S-04 의 증폭) 기동하지
 *                         않는다
 */
public record CommentSettings(int replyPreviewSize) {

    public static final int DEFAULT_REPLY_PREVIEW_SIZE = 5;

    /** 미리보기 상한 — {@code listCommentReplies} 한 페이지의 최대 크기(계약 {@code Size.maximum})와 같다. */
    public static final int MAX_REPLY_PREVIEW_SIZE = 100;

    public CommentSettings {
        if (replyPreviewSize < 1 || replyPreviewSize > MAX_REPLY_PREVIEW_SIZE) {
            throw new IllegalArgumentException("taskflow.collaboration.reply-preview-size 는 1 ~ "
                    + MAX_REPLY_PREVIEW_SIZE + " 이어야 한다 (D-080): " + replyPreviewSize);
        }
    }

    public static CommentSettings defaults() {
        return new CommentSettings(DEFAULT_REPLY_PREVIEW_SIZE);
    }
}
